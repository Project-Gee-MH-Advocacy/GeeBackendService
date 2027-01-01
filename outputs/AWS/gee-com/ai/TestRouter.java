import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** Exercise the actual Java router in the assembled gateway JAR, without contacting AWS. */
public final class TestRouter {
    private static final String A = "a".repeat(16), B = "b".repeat(16), C = "c".repeat(16);
    private static final Map<String,String> ENV = Map.of("BLUE", A, "BLUE_FN", "old", "GREEN", B,
            "GREEN_FN", "new", "GREEN_CHAT", B, "BLUE_CHAT", C);
    private static final Map<String,Object> PAIR = Map.of("user", "Why is the sky blue?", "assistant", "Scattering.");
    private static final Map<String,Object> CHAT = Map.of("consent", true, "message", "Why?", "history", List.of(PAIR));

    private static Map<String,Object> event(String revision, String body) {
        return Map.of("rawPath", "/gee-answer", "body", body, "check", "fictional",
                "headers", Map.of("origin", "https://projectgee.com", "x-gee-answer", revision, "extra", "ignored"),
                "requestContext", Map.of("domainName", "projectgee.com", "http", Map.of("method", "POST", "sourceIp", "ignored")));
    }

    private static Map<String,Object> with(Map<String,Object> source, String key, Object value) {
        var copy = new LinkedHashMap<>(source);
        copy.put(key, value);
        return copy;
    }

    private static void check(boolean ok) { if (!ok) throw new AssertionError("Router check failed"); }

    private static void status(Router router, Map<String,Object> event, int code) {
        check(Integer.valueOf(code).equals(router.handleRequest(event).get("statusCode")));
    }

    private static void forward() {
        var calls = new ArrayList<String>();
        var router = new Router(ENV, (name, payload) -> {
            check(payload.size() == 4 && !payload.containsKey("check") && !Json.stringify(payload).contains("ignored"));
            var operation = AwsClient.slotOperation(name, payload);
            check(operation.timeout() == 26 && Json.parse(operation.body()).equals(payload));
            var request = AwsClient.signed(operation, Instant.EPOCH, "EXAMPLE", "example", "session");
            check(request.uri().toString().equals("https://lambda.ca-central-1.amazonaws.com/2015-03-31/functions/" + name + "/invocations"));
            check(request.headers().firstValue("x-amz-invocation-type").orElseThrow().equals("RequestResponse"));
            calls.add(name);
            return Map.of("statusCode", 200, "body", "{}");
        });
        status(router, event(A, "status"), 200);
        var ask = event(B, "ask/0/337/words/0/sw");
        status(router, ask, 200);
        var www = with(ask, "headers", Map.of("origin", "https://www.projectgee.com", "x-gee-answer", B));
        status(router, with(www, "requestContext", Map.of("domainName", "www.projectgee.com", "http", Map.of("method","POST"))), 200);
        status(router, null, 403);
        for (var edit : Map.of("rawPath", "/", "cookies", List.of("x"), "rawQueryString", "x", "isBase64Encoded", true,
                "requestContext", Map.of("domainName", "projectgee.com", "http", Map.of("method", "GET"))).entrySet())
            status(router, with(ask, edit.getKey(), edit.getValue()), 403);
        for (var edit : Map.of("x-gee-answer", C, "origin", "https://example.org", "referer", "x", "Authorization", "x",
                "sec-fetch-site", "cross-site", "Cookie", "x").entrySet()) {
            status(router, with(ask, "headers", with(Slots.map(ask, "headers"), edit.getKey(), edit.getValue())), 403);
        }
        for (Object bad : List.of("private text", "status\n", "ask/0/337/words/0/z", "ask/0/1/words/0/sssssssssss", 42))
            status(router, with(ask, "body", bad), 400);
        check(calls.equals(List.of("old", "new", "new")));

        var failures = new AtomicInteger();
        var failing = new Router(ENV, (name, payload) -> switch (failures.incrementAndGet()) {
            case 1 -> throw new IllegalStateException("timeout");
            case 2 -> Map.of("statusCode", 500, "body", "no");
            case 3 -> Map.of("statusCode", 200, "body", false);
            default -> throw new AssertionError("Replay");
        });
        for (int i = 1; i <= 3; i++) {
            var unavailable = failing.handleRequest(ask);
            check(failures.get() == i && "{\"state\":\"offline\"}".equals(unavailable.get("body")));
        }
        try {
            new Router(Map.of("BLUE", A, "GREEN", A, "BLUE_FN", "same", "GREEN_FN", "other"), (n,e) -> Map.of());
            throw new AssertionError("Duplicate route");
        } catch (IllegalStateException expected) { /* ambiguous revision */ }
    }

    private static void singleSlot() {
        for (var bad : List.of(Map.of("BLUE", "stale", "BLUE_FN", "old"),
                Map.of("BLUE", A), Map.of("BLUE", A, "BLUE_FN", "old/alias"))) {
            try {
                new Router(bad, (n, e) -> Map.of());
                throw new AssertionError("Accepted invalid slot");
            } catch (IllegalStateException expected) {
                check(expected.getMessage().equals("Invalid route configuration"));
            }
        }
        var calls = new AtomicInteger();
        var router = new Router(Map.of("GREEN", B, "GREEN_FN", "new"), (name, payload) -> {
            check(name.equals("new"));
            return switch (calls.incrementAndGet()) {
                case 1 -> Map.of("statusCode", 400, "body", "{}");
                case 2 -> Map.of("statusCode", 403, "body", "{}");
                case 3 -> Map.of("statusCode", "200", "body", "private");
                default -> throw new AssertionError("Unexpected forwarding");
            };
        });
        var base = event(B, "status");
        var ctx = Slots.map(base, "requestContext");
        var headers = Slots.map(base, "headers");
        status(router, event(A, "status"), 403);
        for (Object item : List.of(false, with(ctx, "http", 1), with(ctx, "domainName", 1),
                with(ctx, "domainName", "invalid.example")))
            status(router, with(base, "requestContext", item), 403);
        var mixed = new LinkedHashMap<Object,Object>(headers);
        mixed.put(42, "ignored");
        for (Object item : List.of(false, mixed, with(headers, "x-gee-answer", 1)))
            status(router, with(base, "headers", item), 403);
        check(calls.get() == 0);
        var full = with(base, "headers", with(headers, "sec-fetch-site", "same-origin"));
        full.put("cookies", List.of());
        full.put("rawQueryString", "");
        full.put("isBase64Encoded", false);
        status(router, full, 400);
        status(router, full, 403);
        check(router.handleRequest(full).get("body").equals("{\"state\":\"offline\"}"));
        check(calls.get() == 3);
    }

    private static void chat() {
        var received = new ArrayList<Map<String,Object>>();
        var router = new Router(ENV, (name, payload) -> {
            check(name.equals("new"));
            received.add(payload);
            return Map.of("statusCode", 200, "body", "{}");
        });
        String good = Json.stringify(CHAT);
        status(router, event(A, "chat/" + good), 400);
        for (var invalid : List.of(with(CHAT, "consent", false), with(CHAT, "consent", 1), with(CHAT, "message", " "),
                with(CHAT, "message", "😀".repeat(481)), with(CHAT, "history", List.of(PAIR, PAIR, PAIR, PAIR)),
                with(CHAT, "history", List.of(with(PAIR, "assistant", "x".repeat(721)))),
                with(CHAT, "history", List.of(with(PAIR, "user", 4))),
                with(CHAT, "history", List.of(with(PAIR, "extra", "x"))),
                with(CHAT, "history", List.of(false)), with(CHAT, "history", "bad"), with(CHAT, "extra", true)))
            status(router, event(B, "chat/" + Json.stringify(invalid)), 400);
        for (String invalid : List.of("plain text", "[]", good + " ".repeat(16_384),
                "{\"consent\":false," + good.substring(1), "[".repeat(1500),
                Json.stringify(with(CHAT, "message", "😀".repeat(480))) + " ".repeat(15_000)))
            status(router, event(B, "chat/" + invalid), 400);
        for (String blank : List.of("\u0085", "\u00a0", "\u2007", "\u202f", " \t\u00a0\u0085")) {
            status(router, event(B, "chat/" + Json.stringify(with(CHAT, "message", blank))), 400);
            for (String field : List.of("user", "assistant")) {
                var history = List.of(with(PAIR, field, blank));
                status(router, event(B, "chat/" + Json.stringify(with(CHAT, "history", history))), 400);
            }
        }
        check(received.isEmpty());
        String original = "chat/" + good;
        status(router, event(B, original), 200);
        check(received.size() == 1 && original.equals(received.getFirst().get("body")));
        check(!Json.stringify(received).contains("ignored"));
        status(router, event(B, "chat/" + Json.stringify(with(CHAT,"message","😀".repeat(480)))), 200);
        check(received.size() == 2);
    }

    public static void main(String[] args) {
        forward();
        singleSlot();
        chat();
        System.out.println("PASS packaged router, origin and chat boundaries, redaction, signed invoke and no replay");
    }
}
