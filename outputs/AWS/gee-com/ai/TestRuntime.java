import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import javax.net.ssl.SSLSession;

/** Exercise the actual JAR, including request marshalling. No external services. */
public final class TestRuntime {
    private static final String HOME = "ca-central-1";

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Runtime contract failed");
    }

    private static void reject(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException | IllegalStateException expected) { return; }
        throw new AssertionError("Unexpected acceptance");
    }

    // Reuse a single packaged handler like a warm Lambda instance. Pass each synthetic AWS
    // exchange through the real request mapper and wire decoder, replacing only the transport.
    private static void warmInvocations(String version) throws Exception {
        var instances = new AtomicInteger();
        var checks = new AtomicInteger();
        var handler = new LambdaHandler("demo", () -> {
            int invocation = instances.incrementAndGet();
            return (service, region, name, input) -> {
                var operation = AwsClient.operation(service, region, name, input);
                Map<String, Object> response = switch (name) {
                    case "get_item" -> {
                        check(operation.target().equals("DynamoDB_20120810.GetItem"));
                        check(Json.parse(operation.body()).equals(input));
                        yield Map.of("Item", Map.of("version", Map.of("S", version),
                                "model", Map.of("S", Answer.PROFILE)));
                    }
                    case "get_foundation_model_availability" -> {
                        check(operation.path().equals("/foundation-model-availability/amazon.nova-2-lite-v1%3A0"));
                        yield Map.of("modelId", "amazon.nova-2-lite-v1", "authorizationStatus", "AUTHORIZED",
                                "agreementAvailability", Map.of("status", "AVAILABLE"),
                                "entitlementAvailability", "AVAILABLE", "regionAvailability", "AVAILABLE");
                    }
                    case "get_inference_profile" -> {
                        check(operation.path().equals("/inference-profiles/us.amazon.nova-2-lite-v1%3A0"));
                        var models = List.of(HOME, "us-east-1", "us-east-2", "us-west-2").stream()
                                .map(r -> Map.of("modelArn", "arn:aws:bedrock:" + r + "::foundation-model/amazon.nova-2-lite-v1:0"))
                                .toList();
                        yield Map.of("status", "ACTIVE", "inferenceProfileId", Answer.PROFILE, "models", models);
                    }
                    case "get_model_invocation_logging_configuration" -> {
                        checks.incrementAndGet();
                        check(operation.host().equals("bedrock." + region + ".amazonaws.com"));
                        if (invocation == 2 && region.equals("us-west-2")) {
                            yield Map.of("loggingConfig", Map.of("textDataDeliveryEnabled", true));
                        }
                        if (invocation == 3 && region.equals("us-east-2")) throw new IllegalStateException("private test marker");
                        if (invocation == 1) yield java.util.Collections.singletonMap("loggingConfig", null);
                        if (invocation == 5 && region.equals("us-east-2")) yield Map.of("loggingConfig", "invalid");
                        yield Map.of();
                    }
                    default -> throw new AssertionError("Status check attempted model input or a write");
                };
                return AwsClient.decode(200, Json.stringify(response).getBytes(UTF_8), "demo");
            };
        });
        var event = Map.<String, Object>of("rawPath", "/gee-answer", "body", "status", "isBase64Encoded", false,
                "headers", Map.of("origin", "https://www.projectgee.com", "x-gee-answer", version),
                "requestContext", Map.of("domainName", "www.projectgee.com", "http", Map.of("method", "POST")));
        for (String state : List.of("ready", "offline", "offline", "ready", "offline")) {
            var result = handler.handleRequest(event);
            check(result.get("statusCode").equals(200));
            check(Json.parse((String) result.get("body")).equals(Map.of("state", state)));
        }
        check(instances.get() == 5 && checks.get() == 20);
    }

    private static Map<String, Object> invocation(String version, String route, String name) {
        var tool = Map.of("toolChoice", Map.of("tool", Map.of("name", name)),
                          "tools", List.of(Map.of("toolSpec", Map.of("name", name))));
        var request = Map.of("system", List.of(Map.of("text", "offline test")),
                "messages", List.of(), "toolConfig", tool, "inferenceConfig", Map.of("maxTokens", 192));
        var event = Map.of("version", version, "profile", Answer.PROFILE, "request", request);
        return Map.of("FunctionName", route, "InvocationType", "RequestResponse", "Payload", event);
    }

    private static void workerTransport(String version) {
        for (String name : List.of("answer_rights", "submit_body", "chat_reply", "check_answer")) {
            String target = name.equals("check_answer") ? "gee-fact-check" : "gee-find-answer";
            var input = invocation(version, target, name);
            var op = AwsClient.operation("lambda", HOME, "invoke", input);
            check(op.host().equals("lambda.ca-central-1.amazonaws.com") && op.signingName().equals("lambda"));
            check(op.method().equals("POST") && op.timeout() == 11);
            check(op.path().equals("/2015-03-31/functions/" + target + Answer.SLOT + "/invocations"));
            check(Json.parse(op.body()).equals(input.get("Payload")));
            var request = AwsClient.signed(op, Instant.parse("2025-12-31T00:00:00Z"), "EXAMPLE", "example", "session");
            check(request.headers().firstValue("x-amz-invocation-type").orElseThrow().equals("RequestResponse"));
            check(request.headers().firstValue("content-type").orElseThrow().equals("application/json"));
            check(request.headers().firstValue("authorization").orElseThrow().contains(
                    "/ca-central-1/lambda/aws4_request, SignedHeaders=content-type;host;x-amz-date;x-amz-invocation-type;x-amz-security-token,"));
            var result = Map.of("ResponseMetadata", Map.of("RequestId", "model-receipt"));
            var envelope = Map.of("version", version, "route", target, "response", result);
            byte[] bytes = Json.stringify(envelope).getBytes(UTF_8);
            check(AwsClient.decodeWorker(200, bytes, false).equals(Map.of("StatusCode", 200, "Payload", envelope)));
            check(!AwsClient.decodeWorker(200, bytes, true).containsKey("Payload"));
            check(!AwsClient.decodeWorker(202, bytes, false).containsKey("Payload"));
            reject(() -> AwsClient.operation("lambda", "us-west-2", "invoke", input));
            var async = new java.util.HashMap<>(input);
            async.put("InvocationType", "Event");
            reject(() -> AwsClient.operation("lambda", HOME, "invoke", async));
        }
        reject(() -> AwsClient.decodeWorker(200, "[]".getBytes(UTF_8), false));
        reject(() -> AwsClient.operation("lambda", HOME, "invoke", invocation(version, "gee-find-answer", "check_answer")));
        reject(() -> AwsClient.operation("lambda", HOME, "invoke", invocation(version, "gee-fact-check", "answer_rights")));
        reject(() -> AwsClient.operation("lambda", HOME, "invoke", invocation(version, "gee-fact-check", "chat_reply")));
        reject(() -> AwsClient.operation("lambda", HOME, "invoke", invocation(version, "other", "submit_body")));
        reject(() -> AwsClient.operation("lambda", HOME, "invoke", invocation(version, "gee-find-answer", "unknown")));
    }

    // Give each cold start one damaged resource without editing the JAR or sharing static caches.
    private static URLClassLoader altered(String file, byte[] bytes) {
        URL location = LambdaHandler.class.getProtectionDomain().getCodeSource().getLocation();
        return new URLClassLoader(new URL[]{location}, ClassLoader.getPlatformClassLoader()) {
            @Override public InputStream getResourceAsStream(String name) {
                if (!file.equals(name)) return super.getResourceAsStream(name);
                return bytes == null ? null : new ByteArrayInputStream(bytes);
            }
        };
    }

    private static void resources() throws Exception {
        for (String table : new String[]{null, " "}) {
            try {
                new LambdaHandler(table, AwsClient::new);
                throw new AssertionError("Missing table accepted");
            } catch (IllegalStateException expected) {
                check(expected.getMessage().equals("Incomplete answer configuration"));
            }
        }
        try {
            check(new LambdaHandler().handleRequest(null).get("statusCode").equals(403));
        } catch (IllegalStateException expected) {
            String table = System.getenv("TABLE");
            check(expected.getMessage().equals("Incomplete answer configuration") && (table == null || table.isBlank()));
        }
        for (String file : List.of("version.txt", "bundle.json")) {
            try (var loader = altered(file, "[]".getBytes(UTF_8))) {
                var constructor = loader.loadClass("LambdaHandler").getDeclaredConstructor(String.class, Supplier.class);
                constructor.setAccessible(true);
                constructor.newInstance("demo", (Supplier<?>) () -> { throw new AssertionError("Unexpected client"); });
                throw new AssertionError("Invalid package accepted");
            } catch (InvocationTargetException failure) {
                check(failure.getCause() instanceof IllegalStateException && failure.getCause().getMessage().equals(
                        file.equals("version.txt") ? "Incomplete answer configuration" : "Invalid answer bundle"));
            }
        }
        for (byte[] bytes : new byte[][]{null, new byte[65537], "a".getBytes(UTF_8), "\n".getBytes(UTF_8),
                "a\r\n".getBytes(UTF_8), {(byte) 0xff}}) {
            try (var loader = altered("prompts/answer.md", bytes)) {
                Class.forName("Prompts", true, loader);
                throw new AssertionError("Invalid prompt accepted");
            } catch (ExceptionInInitializerError failure) {
                check(failure.getCause() instanceof IllegalStateException
                        || failure.getCause() instanceof java.io.UncheckedIOException);
                check(failure.getCause().getMessage().endsWith("/prompts/answer.md"));
            }
        }
        try (var loader = altered("prompts/answer.md", "- \n".getBytes(UTF_8))) {
            var list = loader.loadClass("Prompts").getDeclaredMethod("list", String.class, int.class);
            list.setAccessible(true);
            list.invoke(null, "answer", 1);
            throw new AssertionError("Empty list item");
        } catch (InvocationTargetException failure) {
            check(failure.getCause() instanceof IllegalStateException);
        }
        reject(() -> Prompts.list("variants#styles", 7));
        reject(() -> Prompts.list("question", 1));
    }

    private static void jsonBoundaries() {
        check(Json.parse("-2147483649").equals(-2147483649L));
        check(Json.parse("2E-2").equals(0.02));
        check(Json.parse("2e2").equals(200.0));
        check(Json.stringify("\u0001").equals("\"\\u0001\""));
        for (String value : List.of("{\"a\" 1}", "{\"a\":1", "[1", "9".repeat(129), "9".repeat(30),
                "\"open", "\"\\", "\"\\x\"", "\"\\u123", "\"\\u00aG\"", "\"\\u00０0\"", "\"\\ud800x\""))
            reject(() -> Json.parse(value));
        reject(() -> Json.stringify(Map.of(1, "not a string key")));
        String deepest = "[".repeat(64) + "0" + "]".repeat(64);
        Object nested = Json.parse(deepest);
        check(Json.stringify(nested).equals(deepest));
        reject(() -> Json.stringify(List.of(nested)));
    }

    private static void badOperations(String version) {
        var valid = invocation(version, Answer.FIND, "answer_rights");
        var payload = Stack.map(valid.get("Payload"));
        for (var change : Map.of("version", List.of(1, "wrong"), "profile", List.of(false, "other"),
                "request", List.of(false, Map.of())).entrySet()) {
            for (Object value : change.getValue()) {
                var event = new java.util.HashMap<>(payload);
                event.put(change.getKey(), value);
                var request = new java.util.HashMap<>(valid);
                request.put("Payload", event);
                reject(() -> AwsClient.operation("lambda", HOME, "invoke", request));
            }
        }
        for (Object bad : List.of(false, Map.of())) {
            var request = new java.util.HashMap<>(valid);
            request.put("Payload", bad);
            reject(() -> AwsClient.operation("lambda", HOME, "invoke", request));
        }
        reject(() -> AwsClient.operation("lambda", HOME, "invoke", Map.of()));
        reject(() -> AwsClient.operation("bedrock", HOME, "get_inference_profile", Map.of("inferenceProfileIdentifier", "other")));
        reject(() -> AwsClient.operation("bedrock", HOME, "get_model_invocation_logging_configuration", Map.of("extra", 1)));
        reject(() -> AwsClient.decode(200, new byte[1024 * 1024 + 1], null));
        reject(() -> AwsClient.slotOperation("not/a/slot", Map.of()));
    }

    private record Reply(HttpRequest request, HttpHeaders headers, byte[] body) implements HttpResponse<byte[]> {
        public int statusCode() { return 200; }
        public URI uri() { return request.uri(); }
        public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
        public Optional<HttpResponse<byte[]>> previousResponse() { return Optional.empty(); }
        public Optional<SSLSession> sslSession() { return Optional.empty(); }
    }

    private static void exchanges() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(23);
        for (String missing : new String[]{null, " "}) {
            var unconfigured = new AwsClient(deadline, key -> missing, (request, handler) -> {
                throw new AssertionError("Unsigned request");
            });
            reject(() -> unconfigured.call("dynamodb", HOME, "get_item", Map.of()));
        }
        var client = new AwsClient(deadline, key -> "fictional", (request, handler) -> {
            var subscriber = handler.apply(null);
            subscriber.onSubscribe(new java.util.concurrent.Flow.Subscription() {
                public void request(long count) {}
                public void cancel() { throw new AssertionError("Unexpected cancellation"); }
            });
            subscriber.onNext(List.of(ByteBuffer.wrap("{\"ok\":true}".getBytes(UTF_8))));
            subscriber.onComplete();
            if (request.method().equals("GET")) check(request.headers().firstValue("content-type").isEmpty());
            else if (request.uri().getHost().startsWith("servicequotas."))
                check(request.headers().firstValue("content-type").orElseThrow().equals("application/x-amz-json-1.1"));
            String header = request.uri().getPath().contains("/broken/") ? "x-amz-function-error" : "x-amzn-requestid";
            var headers = HttpHeaders.of(Map.of(header, List.of("receipt")), (k, v) -> true);
            return subscriber.getBody().thenApply(bytes -> (HttpResponse<byte[]>) new Reply(request, headers, bytes))
                    .toCompletableFuture();
        });
        var result = Map.of("ok", true, "ResponseMetadata", Map.of("RequestId", "receipt"));
        check(client.call("bedrock", HOME, "get_model_invocation_logging_configuration", Map.of()).equals(result));
        check(client.call("service-quotas", HOME, "get_service_quota", Map.of()).equals(result));
        check(client.slotReply("working", Map.of()).equals(Map.of("ok", true)));
        reject(() -> client.slotReply("broken", Map.of()));
        var failure = new AwsClient.LimitedBody();
        failure.onError(new java.io.IOException("interrupted stream"));
        check(failure.getBody().toCompletableFuture().isCompletedExceptionally());
        var failed = new AwsClient(deadline, key -> "fictional", (request, handler) ->
                CompletableFuture.failedFuture(new java.io.IOException("unavailable")));
        reject(() -> failed.slotReply("offline", Map.of()));
        var pending = new CompletableFuture<HttpResponse<byte[]>>();
        var interrupted = new AwsClient(deadline, key -> "fictional", (request, handler) -> {
            Thread.currentThread().interrupt();
            return pending;
        });
        reject(() -> interrupted.slotReply("slow", Map.of()));
        check(Thread.interrupted() && pending.isCancelled());
    }

    public static void main(String[] args) throws Exception {
        String version = Files.readString(Path.of(args[0], "version.txt"));
        resources();
        jsonBoundaries();
        badOperations(version);
        exchanges();
        check(Answer.slotSuffix(null).isEmpty() && Answer.slotSuffix("blue").isEmpty());
        check(Answer.slotSuffix("green").equals("-green"));
        try {
            Answer.slotSuffix("green/other");
            throw new AssertionError("invalid slot accepted");
        } catch (IllegalStateException expected) { }
        warmInvocations(version);
        workerTransport(version);
        AtomicInteger reads = new AtomicInteger();
        var handler = new LambdaHandler("demo", () -> (service, region, operation, input) -> {
            check(service.equals("dynamodb") && operation.equals("get_item") && region.equals(HOME));
            check(input.equals(Map.of("TableName", "demo", "Key", Map.of("pk", Map.of("S", Answer.READINESS)),
                "ConsistentRead", true)));
            reads.incrementAndGet();
            return Map.of();
        });
        check(handler.handleRequest(null).get("statusCode").equals(403));
        check(handler.handleRequest(Map.of("body", "status")).get("statusCode").equals(403));
        check(reads.get() == 0);
        var status = handler.handleRequest(Map.of("rawPath", "/gee-answer", "body", "status",
            "headers", Map.of("origin", "https://projectgee.com", "x-gee-answer", version),
            "requestContext", Map.of("domainName", "projectgee.com", "http", Map.of("method", "POST"))));
        check(status.get("statusCode").equals(200) && status.get("body").equals("{\"state\":\"offline\"}"));
        check(reads.get() == 1);

        String text = "{\"a\":[null,true,false,2.25,10000000000,\"🦉\\n\\t\\b\\f\\r\\\"\\\\\"]}";
        check(Json.stringify(Json.parse(text)).equals(text));
        check(Json.parse("1") instanceof Integer && Json.parse("1.0") instanceof Double);
        check(Json.parse("\"\\ud83e\\udd89\"").equals("🦉"));
        for (String invalid : List.of("00", "+1", "1.", "1e999", "[0,]", "true false", "\"\t\"",
                "{\"a\":null,\"a\":1}", "\"\\ud800\"", "\"\\udc00\"", "[", "{x:7}", "[".repeat(80)))
            reject(() -> Json.parse(invalid));
        reject(() -> Json.stringify(Double.NaN));

        var db = AwsClient.operation("dynamodb", HOME, "get_item", Map.of("TableName", "demo"));
        // Derived independently with curl --aws-sigv4 against a loopback recorder, using fictional values.
        var signature = AwsClient.signed(db, Instant.parse("2025-12-31T00:00:00Z"), "EXAMPLE", "example", "session")
            .headers().firstValue("authorization").orElseThrow();
        check(signature.endsWith("Signature=1cbd2206a6a10930d68b3186ffe4a69afddfe20d870716e052228122c5b89542"));
        check(AwsClient.operation("dynamodb", HOME, "put_item", Map.of()).target().equals("DynamoDB_20120810.PutItem"));
        check(AwsClient.operation("dynamodb", HOME, "update_item", Map.of()).target().equals("DynamoDB_20120810.UpdateItem"));
        var quota = AwsClient.operation("service-quotas", HOME, "get_service_quota", Map.of());
        check(quota.target().equals("ServiceQuotasV20190624.GetServiceQuota") && quota.signingName().equals("servicequotas"));
        var log = AwsClient.operation("bedrock", "ca-west-1", "get_model_invocation_logging_configuration", Map.of());
        check(log.host().equals("bedrock.ca-west-1.amazonaws.com") && log.path().equals("/logging/modelinvocations"));
        check(log.timeout() == 3 && log.method().equals("GET"));
        for (String id : List.of(Answer.PROFILE, Answer.SONNET)) {
            String segment = id.replace(":", "%3A");
            check(AwsClient.operation("bedrock", HOME, "get_inference_profile", Map.of("inferenceProfileIdentifier", id))
                .path().equals("/inference-profiles/" + segment));
            check(AwsClient.operation("bedrock", HOME, "get_foundation_model_availability", Map.of("modelId", id.substring(3)))
                .path().equals("/foundation-model-availability/" + segment.substring(3)));
            reject(() -> AwsClient.operation("bedrock-runtime", HOME, "converse", Map.of("modelId", id, "messages", List.of())));
        }
        reject(() -> AwsClient.operation("bedrock-runtime", HOME, "converse", Map.of("modelId", "unknown/route")));
        reject(() -> AwsClient.operation("bedrock", "example.org", "get_model_invocation_logging_configuration", Map.of()));
        reject(() -> AwsClient.operation("dynamodb", "ca-west-1", "get_item", Map.of()));
        reject(() -> AwsClient.operation("dynamodb", HOME, "delete_item", Map.of()));
        reject(() -> new AwsClient(System.nanoTime() - 1).call("dynamodb", HOME, "get_item", Map.of()));
        var limit = new AwsClient.LimitedBody();
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        limit.onSubscribe(new java.util.concurrent.Flow.Subscription() {
            public void request(long count) {}
            public void cancel() { cancelled.set(true); }
        });
        limit.onNext(List.of(java.nio.ByteBuffer.allocate(1024)));
        limit.onNext(List.of(java.nio.ByteBuffer.allocate(1024 * 1024)));
        check(cancelled.get() && limit.getBody().toCompletableFuture().isCompletedExceptionally());
        reject(() -> AwsClient.decode(403, "{}".getBytes(UTF_8), null));
        reject(() -> AwsClient.decode(200, new byte[]{(byte)0xff}, null));
        reject(() -> AwsClient.decode(200, "[]".getBytes(UTF_8), null));
        var untrusted = "{\"ResponseMetadata\":{\"RequestId\":\"body\"}}".getBytes(UTF_8);
        check(AwsClient.decode(200, untrusted, null).isEmpty());
        check(AwsClient.decode(200, untrusted, "header").get("ResponseMetadata").equals(Map.of("RequestId", "header")));
        check(AwsClient.decode(200, "{}".getBytes(UTF_8), "receipt").get("ResponseMetadata").equals(Map.of("RequestId", "receipt")));
        System.out.println("PASS packaged Lambda, JSON boundaries, AWS routing, signing and error handling");
    }
}
