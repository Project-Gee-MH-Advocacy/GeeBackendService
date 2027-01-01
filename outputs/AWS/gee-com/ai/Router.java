import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Same-origin API Gateway entry point. Forward a permitted request to one verified slot, once. */
public final class Router {
    private static final Pattern CODE = Pattern.compile(
        "status|ask/[0-9]{1,4}/[0-9]{1,4}(?:[.][0-9]{1,4}){0,7}/(?:plain|words|written|next)/[01](?:/[shnwpdrocm]{1,10})?");
    private static final Set<String> BLOCKED = Set.of("authorization", "cookie", "referer");
    private record Target(String function, boolean chat) {}
    private final Map<String, Target> targets;
    private final BiFunction<String, Map<String,Object>, Map<String,Object>> invoke;

    public Router() { this(System.getenv(), AwsClient::invokeSlot); }

    Router(Map<String,String> environment, BiFunction<String, Map<String,Object>, Map<String,Object>> invoke) {
        var routes = new HashMap<String,Target>();
        for (String color : List.of("BLUE", "GREEN")) {
            String revision = environment.get(color);
            if (revision == null) continue;
            String function = environment.get(color + "_FN");
            boolean chat = revision.equals(environment.get(color + "_CHAT"));
            if (!revision.matches("[0-9a-f]{16}") || function == null || !function.matches("[A-Za-z0-9_-]{1,64}")
                    || routes.put(revision, new Target(function, chat)) != null)
                throw new IllegalStateException("Invalid route configuration");
        }
        targets = Map.copyOf(routes);
        this.invoke = invoke;
    }

    private static boolean text(Object value, int max) {
        // Include non-breaking spaces and NEXT LINE, which String.isBlank() skips.
        return value instanceof String s && s.codePointCount(0, s.length()) <= max
                && s.codePoints().anyMatch(cp -> !Character.isWhitespace(cp) && !Character.isSpaceChar(cp) && cp != 0x85);
    }

    // Only validate the envelope here. The gateway screens the original, unmodified text.
    private static boolean chatEnvelope(String body) {
        if (body.length() > 16_384 || body.getBytes(UTF_8).length > 16_384) return false;
        try {
            if (!(Json.parse(body.substring(5)) instanceof Map<?,?> data)
                    || !data.keySet().equals(Set.of("consent", "message", "history"))
                    || !Boolean.TRUE.equals(data.get("consent")) || !text(data.get("message"), 480)
                    || !(data.get("history") instanceof List<?> history) || history.size() > 3) return false;
            for (Object item : history) {
                if (!(item instanceof Map<?,?> pair) || !pair.keySet().equals(Set.of("user", "assistant"))
                        || !text(pair.get("user"), 480) || !text(pair.get("assistant"), 720)) return false;
            }
            return true;
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    private static Map<String,Object> response(int code) {
        return Map.of("statusCode", code, "body", code == 200 ? "{\"state\":\"offline\"}" : "{}",
                "headers", Map.of("cache-control", "no-store", "content-type", "application/json",
                        "x-content-type-options", "nosniff"));
    }

    public Map<String,Object> handleRequest(Map<String,Object> event) {
        if (event == null || !"/gee-answer".equals(event.get("rawPath"))
                || !(event.get("requestContext") instanceof Map<?,?> context)
                || !(context.get("http") instanceof Map<?,?> http) || !"POST".equals(http.get("method"))
                || !(context.get("domainName") instanceof String domain)
                || !("projectgee.com".equals(domain) || "www.projectgee.com".equals(domain))
                || !(event.get("headers") instanceof Map<?,?> headers)
                || !("https://" + domain).equals(headers.get("origin"))
                || (headers.containsKey("sec-fetch-site") && !"same-origin".equals(headers.get("sec-fetch-site")))
                || headers.keySet().stream().anyMatch(key -> !(key instanceof String name)
                        || BLOCKED.contains(name.toLowerCase(Locale.ROOT)))
                || (event.get("cookies") != null && !List.of().equals(event.get("cookies")))
                || (event.get("rawQueryString") != null && !"".equals(event.get("rawQueryString")))
                || (event.get("isBase64Encoded") != null && !Boolean.FALSE.equals(event.get("isBase64Encoded")))
                || !(headers.get("x-gee-answer") instanceof String revision) || !targets.containsKey(revision))
            return response(403);
        Target target = targets.get(revision);
        if (!(event.get("body") instanceof String body)
                || !(body.startsWith("chat/") ? target.chat && chatEnvelope(body) : CODE.matcher(body).matches()))
            return response(400);

        // Exclude client address, optional headers and private invocation fields.
        Map<String,Object> clean = Map.of("rawPath", "/gee-answer", "body", body,
                "headers", Map.of("origin", "https://" + domain, "x-gee-answer", revision),
                "requestContext", Map.of("domainName", domain, "http", Map.of("method", "POST")));
        try {
            var reply = invoke.apply(target.function, clean);
            if (reply.get("statusCode") instanceof Integer status && (status == 200 || status == 400 || status == 403)
                    && reply.get("body") instanceof String) return reply;
        } catch (RuntimeException unavailable) {
            // Never replay or log the request, response or exception text.
        }
        return response(200);
    }
}
