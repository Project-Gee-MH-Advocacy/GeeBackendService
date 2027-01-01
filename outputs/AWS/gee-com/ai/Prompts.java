import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Only fixed, reviewed classpath resources are loaded. A lookup never opens a caller-supplied path. */
final class Prompts {
    private Prompts() {}

    static final List<String> FILES = List.of(
        "answer", "audit", "channel", "chat", "follow-up", "grounded", "plain-language", "probe", "question",
        "verify-follow-up", "verify-grounded", "answer-parts", "edits-parts", "fields-parts",
        "follow-parts", "goals-parts", "probe-parts", "variants-parts", "welcome-parts");
    private static final Map<String, String> TEXT = load();

    private static Map<String, String> load() {
        var prompts = new LinkedHashMap<String, String>();
        for (String name : FILES) {
            String path = "/prompts/" + name + ".md";
            try (var in = Prompts.class.getResourceAsStream(path)) {
                if (in == null) throw new IllegalStateException("Missing " + path);
                byte[] bytes = in.readNBytes(65_537);
                if (bytes.length > 65_536) throw new IllegalStateException("Oversized " + path);
                String body = UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                if (!body.endsWith("\n") || body.isBlank() || body.contains("\r"))
                    throw new IllegalStateException("Invalid " + path);
                if (name.endsWith("-parts")) {
                    String prefix = name.substring(0, name.length() - "-parts".length());
                    sections(body).forEach((id, value) -> prompts.put(prefix + "#" + id, value));
                } else {
                    prompts.put(name, body.substring(0, body.length() - 1));
                }
            } catch (IOException failure) {
                throw new UncheckedIOException("Cannot read " + path, failure);
            }
        }
        return Map.copyOf(prompts);
    }

    // Heading names are identifiers. Only the body is sent to the model.
    static Map<String, String> sections(String body) {
        var result = new LinkedHashMap<String, String>();
        for (String block : body.split("(?m)(?=^## )")) {
            int boundary = block.indexOf("\n\n");
            if (!block.startsWith("## ") || boundary < 4)
                throw new IllegalStateException("Expected a Markdown prompt heading");
            String key = block.substring(3, boundary);
            String value = block.substring(boundary + 2).stripTrailing();
            if (!key.matches("[a-z0-9-]+") || value.isBlank() || result.putIfAbsent(key, value) != null)
                throw new IllegalStateException("Invalid or duplicate prompt section " + key);
        }
        return result;
    }

    static String text(String key) {
        return Objects.requireNonNull(TEXT.get(key), "Missing prompt " + key);
    }

    static List<String> list(String key, int count) {
        var lines = text(key).lines().toList();
        if (lines.size() != count || lines.stream().anyMatch(s -> !s.startsWith("- ") || s.substring(2).isBlank()))
            throw new IllegalStateException("Invalid prompt list " + key);
        return lines.stream().map(s -> s.substring(2)).toList();
    }
}
