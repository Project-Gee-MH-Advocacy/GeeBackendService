import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Entry point for API Gateway v2, the scheduled check and IAM-only synthetic invocations. */
public final class LambdaHandler {
    private final java.util.function.Supplier<Answer> invocation;

    public LambdaHandler() throws IOException {
        this(System.getenv("TABLE"), AwsClient::new);
    }

    @SuppressWarnings("unchecked")
    LambdaHandler(String table, java.util.function.Supplier<Answer.Aws> clients) throws IOException {
        String version = resource("version.txt");
        if (!version.matches("[0-9a-f]{16}") || table == null || table.isBlank())
            throw new IllegalStateException("Incomplete answer configuration");
        var data = (List<?>)Json.parse(resource("bundle.json"));
        if (data.size() != 3) throw new IllegalStateException("Invalid answer bundle");
        invocation = () -> new Answer((Map<String,Object>)data.get(0), (Map<String,Object>)data.get(1),
            (Map<String,Object>)data.get(2), version, table, clients.get());
    }

    private static String resource(String name) throws IOException {
        try (var in = Objects.requireNonNull(LambdaHandler.class.getResourceAsStream("/" + name))) {
            return new String(in.readAllBytes(), UTF_8);
        }
    }

    public Map<String,Object> handleRequest(Map<String,Object> event) {
        return invocation.get().handle(event == null ? Map.of() : event);
    }
}
