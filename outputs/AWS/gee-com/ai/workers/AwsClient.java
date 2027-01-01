import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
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
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiFunction;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** One signed Bedrock Converse call using the private worker's temporary role. */
final class AwsClient implements BiFunction<String, Map<String,Object>, Map<String,Object>> {
    private static final String REGION = "ca-central-1";
    private static final String HOST = "bedrock-runtime." + REGION + ".amazonaws.com";
    private static final Duration TIMEOUT = Duration.ofSeconds(9);
    private static final DateTimeFormatter STAMP = DateTimeFormatter
        .ofPattern("yyyyMMdd'T'HHmmss'Z'", java.util.Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final HexFormat HEX = HexFormat.of();
    private final HttpClient http = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .followRedirects(HttpClient.Redirect.NEVER)
        .proxy(HttpClient.Builder.NO_PROXY)
        .connectTimeout(Duration.ofSeconds(2)).build();

    private static IllegalStateException unavailable() {
        return new IllegalStateException("Bedrock request unavailable");
    }

    private static String environment(String name) {
        return required(System.getenv(name));
    }

    static String required(String value) {
        if (value == null || value.isBlank()) throw unavailable();
        return value;
    }

    private static String digest(String value) throws GeneralSecurityException {
        return HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(UTF_8)));
    }

    private static byte[] hmac(byte[] key, String data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data.getBytes(UTF_8));
    }

    static HttpRequest signed(String modelId, Map<String,Object> input, Instant now,
                              String id, String secret, String token) {
        if (!ModelWorker.NOVA.equals(modelId) && !ModelWorker.SONNET.equals(modelId))
            throw unavailable();
        if (input == null || input.containsKey("modelId")) throw unavailable();
        String path = "/model/" + modelId.replace(":", "%3A") + "/converse";
        String body = Json.stringify(input);
        String stamp = STAMP.format(now), day = stamp.substring(0, 8);
        var headers = new TreeMap<String,String>();
        headers.put("content-type", "application/json");
        headers.put("host", HOST);
        headers.put("x-amz-date", stamp);
        headers.put("x-amz-security-token", token);
        StringBuilder canonicalHeaders = new StringBuilder();
        headers.forEach((name,value) -> canonicalHeaders.append(name).append(':').append(value).append('\n'));
        String names = String.join(";", headers.keySet());
        String scope = day + "/" + REGION + "/bedrock/aws4_request";
        String signature;
        try {
            // SigV4 encodes the escaped model ID a second time in the canonical URI.
            String canonical = String.join("\n", "POST", path.replace("%", "%25"), "",
                    canonicalHeaders, names, digest(body));
            String toSign = String.join("\n", "AWS4-HMAC-SHA256", stamp, scope, digest(canonical));
            byte[] dateKey = hmac(("AWS4" + secret).getBytes(UTF_8), day);
            byte[] serviceKey = hmac(hmac(dateKey, REGION), "bedrock");
            signature = HEX.formatHex(hmac(hmac(serviceKey, "aws4_request"), toSign));
        } catch (GeneralSecurityException e) {
            throw unavailable();
        }
        var builder = HttpRequest.newBuilder(URI.create("https://" + HOST + path))
            .timeout(TIMEOUT)
            .header("Authorization", "AWS4-HMAC-SHA256 Credential=" + id + "/" + scope
                + ", SignedHeaders=" + names + ", Signature=" + signature);
        headers.remove("host"); // HttpClient derives the Host header from the URI.
        headers.forEach(builder::header);
        return builder.POST(HttpRequest.BodyPublishers.ofString(body, UTF_8)).build();
    }

    @SuppressWarnings("unchecked")
    static Map<String,Object> decode(int status, byte[] data, HttpHeaders headers) {
        if (status != 200 || data.length > 1024 * 1024) throw unavailable();
        try {
            String raw = UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
            if (!(Json.parse(raw) instanceof Map<?,?> value)) throw unavailable();
            var result = (Map<String,Object>)value;
            // The synthetic probe accepts a receipt only from the Bedrock HTTP header.
            result.remove("ResponseMetadata");
            headers.firstValue("x-amzn-requestid").filter(id -> !id.isBlank())
                .ifPresent(id -> result.put("ResponseMetadata", Map.of("RequestId", id)));
            return result;
        } catch (IOException | IllegalArgumentException e) {
            throw unavailable();
        }
    }

    @Override public Map<String,Object> apply(String modelId, Map<String,Object> input) {
        var request = signed(modelId, input, Instant.now(), environment("AWS_ACCESS_KEY_ID"),
            environment("AWS_SECRET_ACCESS_KEY"), environment("AWS_SESSION_TOKEN"));
        return await(http.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray()));
    }

    static Map<String,Object> await(CompletableFuture<HttpResponse<byte[]>> pending) {
        try {
            var response = pending.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            return decode(response.statusCode(), response.body(), response.headers());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (ExecutionException | TimeoutException e) {
            throw unavailable();
        } finally {
            if (!pending.isDone()) pending.cancel(true);
        }
    }
}
