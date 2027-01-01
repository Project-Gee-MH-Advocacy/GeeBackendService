import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.function.Function;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Bounded AWS transport shared by the gateway and the slot router.
 * Fixed endpoints only, no credential discovery, proxy, redirects, request logs or application retries.
 * Uses Lambda's temporary role and the AWS Signature Version 4 header protocol.
 */
final class AwsClient implements Answer.Aws {
    private static final String HOME = Answer.REGION;
    private static final Set<String> DESTINATIONS = Set.of(HOME, "ca-west-1", "us-east-1", "us-east-2", "us-west-2");
    private static final DateTimeFormatter STAMP = DateTimeFormatter
        .ofPattern("yyyyMMdd'T'HHmmss'Z'", java.util.Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final HexFormat HEX = HexFormat.of();
    private static final int MAX_BYTES = 1024 * 1024;
    // One 23-second budget per invocation, including parallel readiness checks and the optional tally.
    private final long deadline;
    private static final HttpClient HTTP = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .followRedirects(HttpClient.Redirect.NEVER)
        .proxy(HttpClient.Builder.NO_PROXY)
        .connectTimeout(Duration.ofSeconds(2)).build();

    @FunctionalInterface
    interface Transport {
        CompletableFuture<HttpResponse<byte[]>> send(HttpRequest request, HttpResponse.BodyHandler<byte[]> handler);
    }

    private final Function<String,String> lookup;
    private final Transport transport;

    AwsClient() { this(System.nanoTime() + TimeUnit.SECONDS.toNanos(23)); }
    AwsClient(long deadline) { this(deadline, System::getenv, HTTP::sendAsync); }
    AwsClient(long deadline, Function<String,String> lookup, Transport transport) {
        this.deadline = deadline;
        this.lookup = lookup;
        this.transport = transport;
    }

    private long remaining(Operation op) {
        long nanos = Math.min(deadline - System.nanoTime(), TimeUnit.SECONDS.toNanos(op.timeout()));
        if (nanos <= 0) throw unavailable();
        return nanos;
    }

    static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> sink = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private int remaining = MAX_BYTES;
        public CompletionStage<byte[]> getBody() { return sink.getBody(); }
        public void onSubscribe(Flow.Subscription s) {
            subscription = s;
            sink.onSubscribe(s);
        }
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (buffer.remaining() > remaining) {
                    subscription.cancel();
                    sink.onError(unavailable());
                    return;
                }
                remaining -= buffer.remaining();
            }
            sink.onNext(buffers);
        }
        public void onError(Throwable failure) { sink.onError(failure); }
        public void onComplete() { sink.onComplete(); }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("AWS request unavailable");
    }

    private String environment(String name) {
        String value = lookup.apply(name);
        if (value == null || value.isBlank()) throw unavailable();
        return value;
    }

    // Only the model IDs in the reviewed profiles are permitted as path segments.
    private static String model(Map<String,Object> input, String key, boolean profile) {
        Object value = input.remove(key);
        int offset = profile ? 0 : 3;
        if (!Answer.PROFILE.substring(offset).equals(value) && !Answer.SONNET.substring(offset).equals(value)) throw unavailable();
        return ((String)value).replace(":", "%3A");
    }

    record Operation(String host, String signingName, String region, String path, String target, String body, int timeout) {
        Operation(String host, String signingName, String region, String path, String target, String body) {
            this(host, signingName, region, path, target, body, "lambda".equals(signingName) ? 11 : 3);
        }
        String method() { return body.isEmpty() ? "GET" : "POST"; }
        boolean worker() { return signingName.equals("lambda"); }
        String contentType() {
            if (target.isEmpty()) return "application/json";
            return signingName.equals("dynamodb") ? "application/x-amz-json-1.0" : "application/x-amz-json-1.1";
        }
    }

    static Operation operation(String service, String region, String operation, Map<String,Object> input) {
        if (!DESTINATIONS.contains(region)) throw unavailable();
        var payload = new LinkedHashMap<>(input);
        String path = "/", target = "";
        String endpoint = service;
        boolean get = service.equals("bedrock");
        String action = service + "/" + operation;
        if (!region.equals(HOME) && !action.equals("bedrock/get_model_invocation_logging_configuration")) throw unavailable();
        switch (action) {
            case "bedrock/get_model_invocation_logging_configuration" -> path = "/logging/modelinvocations";
            case "bedrock/get_inference_profile" ->
                path = "/inference-profiles/" + model(payload, "inferenceProfileIdentifier", true);
            case "bedrock/get_foundation_model_availability" ->
                path = "/foundation-model-availability/" + model(payload, "modelId", false);
            case "lambda/invoke" -> {
                // The REST Invoke API carries the function name in its path and only the event in its body.
                if (!payload.keySet().equals(Set.of("FunctionName", "InvocationType", "Payload"))
                        || !"RequestResponse".equals(payload.get("InvocationType"))
                        || !(payload.get("Payload") instanceof Map<?, ?> event)
                        || !event.keySet().equals(Set.of("version", "profile", "request"))
                        || !(event.get("version") instanceof String version && version.matches("[0-9a-f]{16}"))
                        || !(event.get("profile") instanceof String profile && Answer.ROUTES.containsKey(profile))
                        || !(event.get("request") instanceof Map<?, ?> request)
                        || !request.keySet().equals(Set.of("system", "messages", "toolConfig", "inferenceConfig"))) {
                    throw unavailable();
                }
                String worker = Answer.workerFor(request);
                if (!worker.equals(payload.get("FunctionName"))) throw unavailable();
                return new Operation("lambda." + HOME + ".amazonaws.com", "lambda", HOME,
                        "/2015-03-31/functions/" + worker + Answer.SLOT + "/invocations", "", Json.stringify(event));
            }
            case "service-quotas/get_service_quota" -> {
                endpoint = "servicequotas";
                target = "ServiceQuotasV20190624.GetServiceQuota";
            }
            case "dynamodb/update_item" -> target = "DynamoDB_20120810.UpdateItem";
            case "dynamodb/put_item" -> target = "DynamoDB_20120810.PutItem";
            case "dynamodb/get_item" -> target = "DynamoDB_20120810.GetItem";
            default -> throw unavailable();
        }
        if (get && !payload.isEmpty()) throw unavailable();
        String host = endpoint + "." + region + ".amazonaws.com";
        return new Operation(host, endpoint, region, path, target, get ? "" : Json.stringify(payload));
    }

    private static String digest(String value) throws GeneralSecurityException {
        return HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(UTF_8)));
    }

    private static byte[] hmac(byte[] key, String data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data.getBytes(UTF_8));
    }

    // https://docs.aws.amazon.com/IAM/latest/UserGuide/reference_sigv-create-signed-request.html
    static HttpRequest signed(Operation op, Instant now, String id, String secret, String token) {
        String stamp = STAMP.format(now), day = stamp.substring(0, 8);
        var headers = new TreeMap<String,String>();
        headers.put("host", op.host());
        headers.put("x-amz-date", stamp);
        headers.put("x-amz-security-token", token);
        if (op.worker()) headers.put("x-amz-invocation-type", "RequestResponse");
        if (!op.target().isEmpty()) headers.put("x-amz-target", op.target());
        if (!op.body().isEmpty()) headers.put("content-type", op.contentType());
        StringBuilder canonicalHeaders = new StringBuilder();
        headers.forEach((name,value) -> canonicalHeaders.append(name).append(':').append(value).append('\n'));
        String names = String.join(";", headers.keySet());
        String scope = day + "/" + op.region() + "/" + op.signingName() + "/aws4_request";
        String signature;
        try {
            // Bedrock uses standard SigV4 double encoding of an escaped model ID in the canonical URI.
            String canonical = String.join("\n", op.method(), op.path().replace("%", "%25"), "",
                    canonicalHeaders, names, digest(op.body()));
            String toSign = String.join("\n", "AWS4-HMAC-SHA256", stamp, scope, digest(canonical));
            byte[] dateKey = hmac(("AWS4" + secret).getBytes(UTF_8), day);
            byte[] serviceKey = hmac(hmac(dateKey, op.region()), op.signingName());
            signature = HEX.formatHex(hmac(hmac(serviceKey, "aws4_request"), toSign));
        } catch (GeneralSecurityException e) {
            throw unavailable();
        }
        var builder = HttpRequest.newBuilder(URI.create("https://" + op.host() + op.path()))
            .timeout(Duration.ofSeconds(op.timeout()))
            .header("Authorization", "AWS4-HMAC-SHA256 Credential=" + id + "/" + scope
                + ", SignedHeaders=" + names + ", Signature=" + signature);
        headers.remove("host"); // HttpClient derives the Host header from the URI.
        headers.forEach(builder::header);
        return (op.body().isEmpty() ? builder.GET() : builder.POST(HttpRequest.BodyPublishers.ofString(op.body()))).build();
    }

    @SuppressWarnings("unchecked")
    private static Map<String,Object> objectBody(byte[] data) {
        if (data.length > MAX_BYTES) throw unavailable();
        try {
            String raw = UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
            if (!(Json.parse(raw) instanceof Map<?,?> value)) throw unavailable();
            return (Map<String,Object>) value;
        } catch (IOException | IllegalArgumentException e) {
            throw unavailable();
        }
    }

    static Map<String,Object> decode(int status, byte[] data, String requestId) {
        if (status != 200) throw unavailable();
        var result = objectBody(data);
        result.remove("ResponseMetadata");
        if (requestId != null) result.put("ResponseMetadata", Map.of("RequestId", requestId));
        return result;
    }

    static Map<String,Object> decodeWorker(int status, byte[] data, boolean functionError) {
        // Lambda can return HTTP 200 for a failed invocation. Do not parse or expose the error payload.
        if (functionError) return Map.of("StatusCode", status, "FunctionError", true);
        if (status != 200) return Map.of("StatusCode", status);
        try {
            // Preserve the entire envelope for strict validation, including any unexpected fields.
            // The nested response carries the model receipt. Lambda's request ID is unrelated.
            return Map.of("StatusCode", status, "Payload", objectBody(data));
        } catch (IllegalStateException malformed) {
            throw new Answer.IncompleteCheck();
        }
    }

    // Separate entry point from the gateway's strictly typed worker API. The router's execution
    // role can invoke only the two stack-owned answers. The HTTP integration times out at 27s.
    static Operation slotOperation(String function, Map<String,Object> event) {
        if (!function.matches("[A-Za-z0-9_-]{1,64}")) throw unavailable();
        return new Operation("lambda." + HOME + ".amazonaws.com", "lambda", HOME,
                "/2015-03-31/functions/" + function + "/invocations", "", Json.stringify(event), 26);
    }

    static Map<String,Object> invokeSlot(String function, Map<String,Object> event) {
        var client = new AwsClient(System.nanoTime() + TimeUnit.SECONDS.toNanos(26));
        return client.slotReply(function, event);
    }

    @SuppressWarnings("unchecked")
    Map<String,Object> slotReply(String function, Map<String,Object> event) {
        var result = send(slotOperation(function, event));
        if (!(result.get("Payload") instanceof Map<?,?> reply)) throw unavailable();
        return (Map<String,Object>) reply;
    }

    @Override public Map<String,Object> call(String service, String region, String name, Map<String,Object> input) {
        return send(operation(service, region, name, input));
    }

    private Map<String,Object> send(Operation op) {
        remaining(op);
        var request = signed(op, Instant.now(), environment("AWS_ACCESS_KEY_ID"),
            environment("AWS_SECRET_ACCESS_KEY"), environment("AWS_SESSION_TOKEN"));
        remaining(op);
        var pending = transport.send(request, response -> new LimitedBody());
        try {
            var response = pending.get(remaining(op), TimeUnit.NANOSECONDS);
            if (op.worker()) return decodeWorker(response.statusCode(), response.body(),
                    response.headers().firstValue("x-amz-function-error").isPresent());
            return decode(response.statusCode(), response.body(),
                response.headers().firstValue("x-amzn-requestid").orElse(null));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            throw unavailable();
        } finally {
            if (!pending.isDone()) pending.cancel(true);
        }
    }
}
