import java.io.IOException;
import java.util.Map;
import java.util.Set;

/** Reviews the draft against its evidence. No generation tool or fallback is available. */
public final class FactCheckHandler {
    private final ModelWorker worker;

    public FactCheckHandler() throws IOException { this(new ModelWorker()); }
    FactCheckHandler(ModelWorker worker) { this.worker = worker; }

    public Map<String,Object> handleRequest(Map<String,Object> event) {
        return worker.run(event, "gee-fact-check", FactCheckHandler::validate);
    }

    private static boolean validClaim(Object value) {
        var claim = ModelWorker.object(value);
        var keys = claim.containsKey("scope") ? Set.of("reference", "passage", "claim", "scope")
                                             : Set.of("reference", "passage", "claim");
        return claim.keySet().equals(keys) && claim.values().stream().allMatch(v -> v instanceof String s && !s.isBlank());
    }

    private static void validate(String tool, Map<String,Object> payload, Set<String> fields) {
        if (!"check_answer".equals(tool) || !fields.containsAll(Set.of("safe", "relevant"))) {
            throw new IllegalArgumentException();
        }
        if (payload.keySet().equals(Set.of("question", "answer", "suggestion", "segments", "sources"))) {
            if (!ModelWorker.object(payload.get("sources")).isEmpty()
                    && !ModelWorker.object(payload.get("segments")).isEmpty()
                    && fields.equals(Set.of("rows", "ask", "safe", "relevant"))) return;
        } else if (payload.keySet().equals(Set.of("question", "claims", "follow_up"))) {
            var claims = ModelWorker.object(payload.get("claims"));
            if (!claims.isEmpty() && claims.size() <= 12 && fields.size() == claims.size() + 2
                    && fields.containsAll(claims.keySet()) && claims.keySet().stream().allMatch(k -> k.matches("claim([1-9]|1[012])"))
                    && claims.values().stream().allMatch(FactCheckHandler::validClaim)) return;
        } else if (payload.keySet().equals(Set.of("topic", "current_goal", "sentences", "evidence"))) {
            var sentences = ModelWorker.object(payload.get("sentences"));
            if (!ModelWorker.object(payload.get("evidence")).isEmpty() && !sentences.isEmpty()
                    && fields.size() == sentences.size() + 2 && fields.containsAll(sentences.keySet())
                    && sentences.keySet().stream().allMatch(k -> k.matches("s[1-4]"))) return;
        }
        throw new IllegalArgumentException("Invalid verification request");
    }
}
