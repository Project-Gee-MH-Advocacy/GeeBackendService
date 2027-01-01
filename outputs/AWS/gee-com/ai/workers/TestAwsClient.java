import static java.nio.charset.StandardCharsets.UTF_8;

import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.CompletableFuture;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Offline request and response fixtures. No credentials or network required. */
public final class TestAwsClient {
    private static final String NOVA = "us.amazon.nova-2-lite-v1:0";
    private static final String SONNET = "ca.anthropic.claude-sonnet-5-5";

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Bedrock transport contract failed");
    }

    private static void reject(Runnable action) {
        try { action.run(); } catch (IllegalStateException expected) { return; }
        throw new AssertionError("Unexpected acceptance");
    }

    private static HttpRequest sign(String id, Map<String,Object> body) {
        return AwsClient.signed(id, body, Instant.parse("2025-12-31T00:00:00Z"), "EXAMPLE", "example", "session");
    }

    private static void verify(String model, String segment, String signature) {
        var request = sign(model, Map.of("messages", List.of()));
        check(request.uri().toString().equals("https://bedrock-runtime.ca-central-1.amazonaws.com/model/"
            + segment + "/converse"));
        check(request.method().equals("POST") && request.timeout().orElseThrow().equals(Duration.ofSeconds(9)));
        check(request.bodyPublisher().orElseThrow().contentLength() == "{\"messages\":[]}".getBytes(UTF_8).length);
        check(request.headers().firstValue("content-type").orElseThrow().equals("application/json"));
        check(request.headers().firstValue("x-amz-security-token").orElseThrow().equals("session"));
        check(request.headers().firstValue("x-amz-date").orElseThrow().equals("20251231T000000Z"));
        check(request.headers().firstValue("authorization").orElseThrow().equals(
            "AWS4-HMAC-SHA256 Credential=EXAMPLE/20251231/ca-central-1/bedrock/aws4_request, "
            + "SignedHeaders=content-type;host;x-amz-date;x-amz-security-token, Signature=" + signature));
    }

    public static void main(String[] args) {
        reject(() -> AwsClient.required(null));
        reject(() -> AwsClient.required(" "));
        check(AwsClient.required("fixture").equals("fixture"));
        reject(() -> sign(NOVA, null));
        var pending = new CompletableFuture<HttpResponse<byte[]>>();
        Thread.currentThread().interrupt();
        try {
            reject(() -> AwsClient.await(pending));
            check(Thread.currentThread().isInterrupted() && pending.isCancelled());
        } finally {
            Thread.interrupted();
        }
        reject(() -> AwsClient.await(CompletableFuture.failedFuture(new java.io.IOException())));
        // Independent Node crypto fixtures with fictional credentials and a fixed JSON body.
        verify(NOVA, "us.amazon.nova-2-lite-v1%3A0", "970c1611e0b138055a539bdbbcf0f6db7de77902b8bbcfc8cc57c7e5e1658fd8");
        verify(SONNET, SONNET, "38d65eb005a80f1f9411486b5c35981ac453910c2f49b49e51796643d0210c02");
        for (String id : List.of("", "amazon.nova-2-lite-v1:0", NOVA + "/extra", SONNET + "?route=other"))
            reject(() -> sign(id, Map.of()));
        reject(() -> sign(null, Map.of()));
        reject(() -> sign(NOVA, Map.of("modelId", SONNET)));

        var empty = HttpHeaders.of(Map.of(), (k,v) -> true);
        var receipt = HttpHeaders.of(Map.of("X-Amzn-RequestId", List.of("service-id")), (k,v) -> true);
        byte[] data = "{\"output\":{},\"ResponseMetadata\":{\"RequestId\":\"from-body\"}}".getBytes(UTF_8);
        check(AwsClient.decode(200, data, empty).equals(Map.of("output", Map.of())));
        var blank = HttpHeaders.of(Map.of("x-amzn-requestid", List.of(" ")), (k,v) -> true);
        check(AwsClient.decode(200, data, blank).equals(Map.of("output", Map.of())));
        check(AwsClient.decode(200, data, receipt).equals(
            Map.of("output", Map.of(), "ResponseMetadata", Map.of("RequestId", "service-id"))));
        for (int status : List.of(202, 302, 403, 429, 500))
            reject(() -> AwsClient.decode(status, data, receipt));
        for (String invalid : List.of("", "null", "[]", "{", "{\"x\":1,\"x\":0}"))
            reject(() -> AwsClient.decode(200, invalid.getBytes(UTF_8), empty));
        reject(() -> AwsClient.decode(200, new byte[]{(byte)0xff}, empty));
        reject(() -> AwsClient.decode(200, new byte[1024 * 1024 + 1], empty));
        System.out.println("PASS Bedrock Converse routes, signing, receipt and failure handling");
    }
}
