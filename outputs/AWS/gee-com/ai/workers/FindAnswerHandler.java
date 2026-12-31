import java.io.IOException;
import java.util.Map;
import java.util.Set;

/** Drafts a general, guided or follow-up answer. Only the fixed synthetic channel uses submit_body. */
public final class FindAnswerHandler {
    private final ModelWorker worker;

    public FindAnswerHandler() throws IOException { this(new ModelWorker()); }
    FindAnswerHandler(ModelWorker worker) { this.worker = worker; }

    public Map<String,Object> handleRequest(Map<String,Object> event) {
        return worker.run(event, "gee-find-answer", FindAnswerHandler::validate);
    }

    private static void validate(String tool, Map<String,Object> payload, Set<String> fields) {
        if ("submit_body".equals(tool) && fields.equals(Set.of("body")) && payload.containsKey("message")) return;
        if (!"answer_rights".equals(tool)) throw new IllegalArgumentException();
        if (payload.keySet().equals(Set.of("topic", "task", "already_discussed", "style"))
                && fields.equals(Set.of("message", "alternative"))
                && payload.get("style") instanceof String style && !style.isBlank() && style.length() <= 128) return;
        if (payload.keySet().equals(Set.of("topic", "task", "already_discussed"))
                || payload.keySet().equals(Set.of("topic", "task", "already_discussed", "evidence"))) {
            if (fields.size() == 2 && fields.contains("alternative")
                    && fields.stream().anyMatch(Set.of("explanation", "message", "response")::contains)) return;
        } else if (payload.keySet().equals(Set.of("question", "style", "sources", "focus"))) {
            if (fields.equals(Set.of("answer", "source"))) return;
        } else if (payload.keySet().equals(Set.of("question", "style", "sources"))) {
            if (fields.equals(Set.of("answer", "source", "ask")) || fields.equals(Set.of("answer", "cite", "ask"))) return;
            var sources = ModelWorker.object(payload.get("sources"));
            if (!sources.isEmpty() && sources.size() <= 6 && fields.size() == sources.size() + 1
                    && fields.contains("ask") && fields.containsAll(sources.keySet())
                    && sources.keySet().stream().allMatch(k -> k.matches("claim[1-6]"))) return;
        }
        throw new IllegalArgumentException("Invalid drafting request");
    }
}
