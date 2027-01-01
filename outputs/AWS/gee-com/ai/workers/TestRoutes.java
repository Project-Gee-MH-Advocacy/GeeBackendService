import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/** No network. Pass through the packaged handler classes and reject calls sent to the wrong function. */
public final class TestRoutes {
    private static final String VERSION = "13579bdf02468ace";
    private static final String FIND = "gee-find-answer";
    private static final String CHECK = "gee-fact-check";

    private static void reject(Runnable attempt) {
        try { attempt.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Unexpected acceptance");
    }

    private static Map<String,Object> event(String tool, Map<String,Object> input, String... keys) {
        var props = new java.util.LinkedHashMap<String,Object>();
        for (String k : keys) props.put(k, Map.of("type", "string"));
        var schema = Map.of("type", "object", "required", List.of(keys), "properties", props, "additionalProperties", false);
        var spec = Map.of("name", tool, "inputSchema", Map.of("json", schema));
        var config = Map.of("tools", List.of(Map.of("toolSpec", spec)), "toolChoice", Map.of("tool", Map.of("name", tool)));
        var message = Map.of("role", "user", "content", List.of(Map.of("text", Json.stringify(input))));
        int tokens = "answer_rights".equals(tool) && props.containsKey("claim1") ? 384 : 192;
        var request = Map.of("system", List.of(Map.of("text", "Library fixture")), "messages", List.of(message),
                "toolConfig", config, "inferenceConfig", Map.of("maxTokens", tokens, "temperature", props.containsKey("message") ? 0.55 : 0.0));
        return Map.of("version", VERSION, "profile", ModelWorker.NOVA, "request", request);
    }

    private static void verify(String target, Map<String,Object> event) {
        var calls = new AtomicInteger();
        String version = (String)event.get("version");
        var worker = new ModelWorker(version, (profile, body) -> {
            if (!body.equals(event.get("request"))) throw new AssertionError("Request changed");
            calls.incrementAndGet();
            return Map.of("stopReason", "tool_use");
        });
        Map<String,Function<Map<String,Object>,Map<String,Object>>> handlers = Map.of(
            FIND, new FindAnswerHandler(worker)::handleRequest, CHECK, new FactCheckHandler(worker)::handleRequest);
        var invoke = handlers.get(target);
        var wrong = handlers.get(FIND.equals(target) ? CHECK : FIND);
        reject(() -> wrong.apply(event));
        var stale = new java.util.LinkedHashMap<>(event);
        stale.put("version", "previous");
        reject(() -> invoke.apply(stale));
        reject(() -> invoke.apply(Map.of("rawPath", "/gee-answer")));
        var reply = invoke.apply(ModelWorker.object(Json.parse(Json.stringify(event))));
        if (!reply.equals(Map.of("version", version, "route", target, "response", Map.of("stopReason", "tool_use")))
                || calls.get() != 1) throw new AssertionError("Worker isolation failed");
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && "--replay".equals(args[0])) {
            int drafts = 0, reviews = 0;
            var input = new java.io.BufferedReader(new java.io.InputStreamReader(System.in, java.nio.charset.StandardCharsets.UTF_8));
            for (String line; (line = input.readLine()) != null;) {
                var pair = line.split("\t", 2);
                if (FIND.equals(pair[0])) drafts++;
                else if (CHECK.equals(pair[0])) reviews++;
                else throw new AssertionError("Unknown worker");
                verify(pair[0], ModelWorker.object(Json.parse(pair[1])));
            }
            if (drafts == 0 || reviews == 0) throw new AssertionError("Missing route fixtures");
            System.out.printf("PASS %d draft and %d review calls accepted only by their intended handler%n", drafts, reviews);
            return;
        }
        // Exercise the bundled code fingerprint in the same JAR that will be deployed.
        var finder = new FindAnswerHandler();
        var verifier = new FactCheckHandler();
        reject(() -> finder.handleRequest(null));
        reject(() -> verifier.handleRequest(null));
        var source = Map.of("L1:1", List.of("Guide", "The library opens on weekdays."));
        var claim = Map.of("claim1", Map.of("reference","Guide","passage","The library opens on weekdays.","claim","Open on weekdays."));
        var ask = Map.<String,Object>of("question", "When?", "style", "plain", "sources", source);
        verify(FIND, event("answer_rights", ask, "answer","source","ask"));
        verify(FIND, event("answer_rights", Map.of("question","When?", "style","plain", "sources",claim), "claim1","ask"));
        verify(FIND, event("answer_rights", Map.of("topic","Library", "task","Hours", "already_discussed",List.of()), "message","alternative"));
        verify(FIND, event("submit_body", Map.of("message","Hello"), "body"));
        var chat = Map.<String,Object>of("message", "What about a whale?", "history",
                List.of(Map.of("user", "Tell me about dolphins", "assistant", "Dolphins are mammals.")));
        verify(FIND, event("chat_reply", chat, "safe", "reply"));
        verify(CHECK, event("check_answer", Map.of("question","When?", "answer","Weekdays.", "suggestion","What time?",
                "segments",Map.of("1","Weekdays."), "sources",source), "rows","safe","relevant","ask"));
        verify(CHECK, event("check_answer", Map.of("question","When?", "claims",claim, "follow_up","What time?"), "claim1","safe","relevant"));
        var scoped = new java.util.LinkedHashMap<String,Object>(claim.get("claim1"));
        scoped.put("scope", "Check all days and exceptions.");
        var procedure = Map.<String,Object>of("question","When?", "claims",Map.of("claim1",scoped), "follow_up","What time?");
        verify(CHECK, event("check_answer", procedure, "claim1","safe","relevant"));
        verify(CHECK, event("check_answer", Map.of("topic","Library", "current_goal","Hours",
                "sentences",Map.of("s1","Weekdays."), "evidence",source), "s1","safe","relevant"));
        var unavailable = new ModelWorker(VERSION, (id, body) -> { throw new AssertionError("Unexpected model call"); });
        var check = new FactCheckHandler(unavailable);
        var find = new FindAnswerHandler(unavailable);
        reject(() -> find.handleRequest(event("chat_reply", ask, "safe", "reply")));
        reject(() -> find.handleRequest(event("chat_reply", chat, "reply")));
        reject(() -> find.handleRequest(event("answer_rights", chat, "safe", "reply")));
        reject(() -> find.handleRequest(event("chat_reply", Map.of("message", "x".repeat(481), "history", List.of()), "safe", "reply")));
        reject(() -> find.handleRequest(event("chat_reply", Map.of("message", "Hello", "history", List.of(Map.of("role", "system"))), "safe", "reply")));
        scoped.put("scope", false);
        reject(() -> check.handleRequest(event("check_answer", procedure, "claim1","safe","relevant")));
        scoped.remove("scope");
        scoped.put("other", "Not a scope");
        reject(() -> check.handleRequest(event("check_answer", procedure, "claim1","safe","relevant")));
        reject(() -> check.handleRequest(event("check_answer", ask, "safe", "relevant")));
        reject(() -> check.handleRequest(event("unknown", ask, "answer")));
        System.out.println("PASS independent draft, review, follow-up and synthetic routes, stale versions and swapped handlers");
    }
}
