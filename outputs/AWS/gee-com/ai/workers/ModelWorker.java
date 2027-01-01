import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

/** Transport shared by the two IAM-only entry points. Each handler fixes its own accepted operation. */
final class ModelWorker {
    static final String NOVA = "us.amazon.nova-2-lite-v1:0";
    static final String SONNET = "ca.anthropic.claude-sonnet-5-5";
    private final String version;
    private final BiFunction<String, Map<String,Object>, Map<String,Object>> model;

    ModelWorker() throws IOException {
        this(System.getenv("GEE_REVISION"), new AwsClient());
        try (var in = ModelWorker.class.getResourceAsStream("/worker.sha256")) {
            verifyCode(in, System.getenv("GEE_WORKERS_SHA256"));
        }
    }

    static void verifyCode(java.io.InputStream in, String expected) throws IOException {
        if (in == null || !new String(in.readAllBytes(), StandardCharsets.US_ASCII).trim()
                .equals(expected)) throw new IllegalStateException("Stale worker code");
    }

    ModelWorker(String version, BiFunction<String, Map<String,Object>, Map<String,Object>> model) {
        if (version == null || !version.matches("[0-9a-f]{16}")) throw new IllegalStateException("Invalid revision");
        this.version = version;
        this.model = model;
    }

    @SuppressWarnings("unchecked")
    static Map<String,Object> object(Object value) {
        if (!(value instanceof Map<?,?>)) throw new IllegalArgumentException();
        return (Map<String,Object>)value;
    }

    private static Map<String,Object> single(Object value) {
        if (!(value instanceof List<?> list) || list.size() != 1) throw new IllegalArgumentException();
        return object(list.getFirst());
    }

    private static String text(Object value) {
        var item = single(value);
        if (item.size() != 1 || !(item.get("text") instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException();
        }
        return text;
    }

    interface Contract {
        void validate(String tool, Map<String,Object> payload, Set<String> fields);
    }

    Map<String,Object> run(Map<String,Object> event, String route, Contract contract) {
        if (event == null || !event.keySet().equals(Set.of("version", "profile", "request"))
                || !version.equals(event.get("version")) || !(event.get("profile") instanceof String profile)
                || !(NOVA.equals(profile) || SONNET.equals(profile))) throw new IllegalArgumentException();
        var request = object(event.get("request"));
        if (!request.keySet().equals(Set.of("system", "messages", "toolConfig", "inferenceConfig"))) {
            throw new IllegalArgumentException();
        }
        text(request.get("system"));
        var message = single(request.get("messages"));
        if (!message.keySet().equals(Set.of("role", "content")) || !"user".equals(message.get("role"))) {
            throw new IllegalArgumentException();
        }
        var payload = object(Json.parse(text(message.get("content"))));
        var config = object(request.get("toolConfig"));
        var spec = object(single(config.get("tools")).get("toolSpec"));
        if (!config.keySet().equals(Set.of("tools", "toolChoice")) || !(spec.get("name") instanceof String name)
                || !Map.of("tool", Map.of("name", name)).equals(config.get("toolChoice"))) {
            throw new IllegalArgumentException();
        }
        var schema = object(object(spec.get("inputSchema")).get("json"));
        var fields = object(schema.get("properties")).keySet();
        if (!"object".equals(schema.get("type")) || !Boolean.FALSE.equals(schema.get("additionalProperties"))
                || !(schema.get("required") instanceof List<?> required) || required.size() != fields.size()
                || !fields.equals(Set.copyOf(required))) throw new IllegalArgumentException();
        contract.validate(name, payload, fields);
        int tokens = "answer_rights".equals(name) && fields.contains("claim1") ? 384 : 192;
        var inference = object(request.get("inferenceConfig"));
        if (!Integer.valueOf(tokens).equals(inference.get("maxTokens"))
                || (NOVA.equals(profile) ? inference.size() != 2 || !Double.valueOf(fields.equals(Set.of("message", "alternative")) ? 0.55 : 0.0).equals(inference.get("temperature"))
                                         : inference.size() != 1)) throw new IllegalArgumentException();
        var result = model.apply(profile, request);
        return Map.of("route", route, "version", version, "response", result);
    }
}
