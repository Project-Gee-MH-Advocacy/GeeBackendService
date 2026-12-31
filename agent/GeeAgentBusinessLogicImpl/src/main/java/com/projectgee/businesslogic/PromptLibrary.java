package com.projectgee.businesslogic;

import com.projectgee.orchestration.AgentOrchestrator.Selection;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** The build verifies the source commit and all rendered bytes before packaging. */
final class PromptLibrary {
    private final String single = read("single");
    private final String multiple = read("multiple");
    private final String audit = read("audit");
    private final String formAudit = read("audit-form");
    private final String template = read("question");
    private final String separator = read("separator");
    private final List<String> intents = read("intents").lines().toList();
    private final Map<String, String> styles = Map.of(
            "plain", read("plain"), "next", read("next"),
            "written", read("written"), "words", read("words"));

    String generation(boolean several) {
        return several ? multiple : single;
    }

    String verification(boolean form) {
        return form ? formAudit : audit;
    }

    String question(Selection choice, Map<Integer, String> labels) {
        List<String> topics = choice.topics().stream().map(labels::get).toList();
        if (topics.stream().anyMatch(java.util.Objects::isNull)) {
            throw new IllegalArgumentException("Unknown topic");
        }
        return template.replace("{intent}", intents.get(choice.intent()))
                .replace("{topics}", String.join(separator, topics));
    }

    String style(String key) {
        String result = styles.get(key);
        if (result == null) throw new IllegalArgumentException("Unknown answer style");
        return result;
    }

    private static String read(String key) {
        try (InputStream input = PromptLibrary.class.getResourceAsStream("/prompts/" + key + ".txt")) {
            if (input == null) throw new IllegalStateException("Missing prompt resource");
            byte[] data = input.readNBytes(16_385);
            if (data.length == 0 || data.length > 16_384) throw new IllegalStateException("Invalid prompt size");
            return new String(data, StandardCharsets.UTF_8);
        } catch (IOException error) {
            throw new UncheckedIOException("Cannot read prompt resource", error);
        }
    }
}
