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

    private static void jsonBoundaries() {
        String controls = "\"\\/\b\f\n\r\t\u0001🌱";
        if (!controls.equals(Json.parse(Json.stringify(controls)))) throw new AssertionError();
        if (!"A/".equals(Json.parse("\"\\u0041\\/\""))) throw new AssertionError();
        String values = " [null, true, false, [], {}, 1.25, 1e0, 1E2, -2147483649, 2147483648] ";
        var expected = java.util.Arrays.asList(null, true, false, List.of(), Map.of(), 1.25, 1.0, 100.0,
                -2147483649L, 2147483648L);
        if (!expected.equals(Json.parse(values)) || !expected.equals(Json.parse(Json.stringify(expected))))
            throw new AssertionError("JSON scalar types changed");
        for (String invalid : List.of("", "true false", "{x}", "{\"a\" 1}", "{\"a\":null,\"a\":1}",
                "{\"x\":0", "[1", "[?", "\"\n\"", "\"", "\"\\", "\"\\x\"", "\"\\u12\"",
                "\"\\u00X0\"", "\"\\u００００\"", "\"\\ud800\"", "\"\\ud800a\"", "1e999",
                "9223372036854775808", "1".repeat(129), "[".repeat(65) + "0" + "]".repeat(65)))
            reject(() -> Json.parse(invalid));
        for (Object invalid : List.of(Double.NaN, Map.of(1, "bad"), new Object(), "\udc00"))
            reject(() -> Json.stringify(invalid));
        Object nested = 0;
        for (int i = 0; i < 65; i++) nested = List.of(nested);
        Object deep = nested;
        reject(() -> Json.stringify(deep));
    }

    private static void workerVersion() throws Exception {
        for (String version : new String[]{null, "invalid"}) {
            try {
                new ModelWorker(version, (id, body) -> Map.of());
                throw new AssertionError("Accepted invalid revision");
            } catch (IllegalStateException expected) {
                if (!expected.getMessage().equals("Invalid revision")) throw expected;
            }
        }
        var stale = new java.io.ByteArrayInputStream("old".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        for (var stream : new java.io.InputStream[]{null, stale}) {
            try {
                ModelWorker.verifyCode(stream, "new");
                throw new AssertionError("Accepted stale code");
            } catch (IllegalStateException expected) {
                if (!expected.getMessage().equals("Stale worker code")) throw expected;
            }
        }
    }

    private static Map<String,Object> changed(Map<String,Object> before, String key, Object value) {
        var copy = new java.util.LinkedHashMap<>(before);
        copy.put(key, value);
        return copy;
    }

    private static void requestBoundaries(FindAnswerHandler find) {
        var valid = event("submit_body", Map.of("message", "hello"), "body");
        var request = ModelWorker.object(valid.get("request"));
        var config = ModelWorker.object(request.get("toolConfig"));
        var spec = ModelWorker.object(ModelWorker.object(((List<?>)config.get("tools")).getFirst()).get("toolSpec"));
        var schema = ModelWorker.object(ModelWorker.object(spec.get("inputSchema")).get("json"));
        java.util.function.Consumer<Map<String,Object>> invalid = body ->
                reject(() -> find.handleRequest(changed(valid, "request", body)));
        for (Object profile : List.of(1, "unknown")) reject(() -> find.handleRequest(changed(valid, "profile", profile)));
        reject(() -> find.handleRequest(changed(valid, "request", 1)));
        invalid.accept(changed(request, "extra", true));
        for (Object bad : List.of("text", List.of(), List.of(Map.of()), List.of(Map.of("text", 2)),
                List.of(Map.of("text", " ")))) invalid.accept(changed(request, "system", bad));
        for (Object bad : List.of(Map.of(), Map.of("role", "assistant", "content", List.of())))
            invalid.accept(changed(request, "messages", List.of(bad)));
        invalid.accept(changed(request, "toolConfig", changed(config, "extra", 0)));
        invalid.accept(changed(request, "toolConfig", changed(config, "toolChoice", Map.of())));
        java.util.function.Consumer<Map<String,Object>> badSpec = value ->
                invalid.accept(changed(request, "toolConfig", changed(config, "tools", List.of(Map.of("toolSpec", value)))));
        badSpec.accept(changed(spec, "name", 1));
        for (var bad : List.of(changed(schema, "type", "string"), changed(schema, "additionalProperties", true),
                changed(schema, "required", false), changed(schema, "required", List.of()),
                changed(schema, "required", List.of("unknown")))) {
            badSpec.accept(changed(spec, "inputSchema", Map.of("json", bad)));
        }
        for (var inference : List.of(Map.of(), Map.of("maxTokens", 192), Map.of("maxTokens", 192, "temperature", 1.0)))
            invalid.accept(changed(request, "inferenceConfig", inference));
        var sonnet = changed(valid, "profile", ModelWorker.SONNET);
        reject(() -> find.handleRequest(sonnet));
        verify(FIND, changed(sonnet, "request", changed(request, "inferenceConfig", Map.of("maxTokens", 192))));
    }

    private static void drafting(FindAnswerHandler find) {
        var chat = Map.<String,Object>of("message", "hello", "history", List.of());
        for (Object bad : List.of(1, " ", " text", "a\tb"))
            reject(() -> find.handleRequest(event("chat_reply", changed(chat, "message", bad), "safe", "reply")));
        for (Object bad : List.of("history", List.of(1,2,3,4), List.of(Map.of("user","","assistant","a")),
                List.of(Map.of("user","u","assistant","a".repeat(721)))))
            reject(() -> find.handleRequest(event("chat_reply", changed(chat, "history", bad), "safe", "reply")));
        verify(FIND, event("chat_reply", changed(chat, "message", "a\nb"), "safe", "reply"));
        reject(() -> find.handleRequest(event("submit_body", chat, "wrong")));
        reject(() -> find.handleRequest(event("submit_body", Map.of(), "body")));
        var topic = Map.<String,Object>of("topic","Library","task","Hours","already_discussed",List.of());
        var styled = changed(topic, "style", "plain");
        verify(FIND, event("answer_rights", styled, "message", "alternative"));
        for (Object bad : List.of(1, "", "x".repeat(129)))
            reject(() -> find.handleRequest(event("answer_rights", changed(topic, "style", bad), "message", "alternative")));
        reject(() -> find.handleRequest(event("answer_rights", styled, "message")));
        verify(FIND, event("answer_rights", changed(topic, "evidence", List.of()), "alternative", "response"));
        for (var keys : List.of(new String[]{"alternative"}, new String[]{"other","response"},
                new String[]{"alternative","other"})) reject(() -> find.handleRequest(event("answer_rights", topic, keys)));
        var ask = Map.<String,Object>of("question","When?", "style","plain", "sources",Map.of("claim1", "x"));
        var focus = changed(ask, "focus", "hours");
        verify(FIND, event("answer_rights", focus, "answer","source"));
        reject(() -> find.handleRequest(event("answer_rights", focus, "answer")));
        verify(FIND, event("answer_rights", ask, "answer","cite","ask"));
        for (var keys : List.of(new String[]{"ask"}, new String[]{"claim1","other"}, new String[]{"claim2","ask"}))
            reject(() -> find.handleRequest(event("answer_rights", ask, keys)));
        for (Object sources : List.of(Map.of(), Map.of("x", "a"), numbered("claim", 7)))
            reject(() -> find.handleRequest(event("answer_rights", changed(ask, "sources", sources), "ask", "x")));
    }

    private static Map<String,Object> numbered(String prefix, int size) {
        var items = new java.util.LinkedHashMap<String,Object>();
        for (int i = 1; i <= size; i++) items.put(prefix + i, "fixture");
        return items;
    }

    private static void reviews(FactCheckHandler check) {
        var question = Map.<String,Object>of("question","When?", "answer","Weekdays.", "suggestion","What time?",
                "segments", Map.of("1","Weekdays."), "sources",Map.of("s","Guide"));
        reject(() -> check.handleRequest(event("check_answer", question, "relevant")));
        reject(() -> check.handleRequest(event("check_answer", question, "safe", "relevant")));
        for (String key : List.of("segments", "sources"))
            reject(() -> check.handleRequest(event("check_answer", changed(question, key, Map.of()), "safe","relevant","ask","rows")));
        var claims = Map.<String,Object>of("question","Hours", "claims",Map.of("claim1", "x"), "follow_up","Tomorrow?");
        reject(() -> check.handleRequest(event("check_answer", claims, "safe","relevant")));
        for (Object bad : List.of(Map.of(), numbered("claim", 13), Map.of("claim2","x"),
                Map.of("claim1", Map.of("reference","guide","passage"," ","claim","open"))))
            reject(() -> check.handleRequest(event("check_answer", changed(claims,"claims",bad), "safe","relevant","claim1")));
        reject(() -> check.handleRequest(event("check_answer", changed(claims,"claims",Map.of("claim0","x")),
                "safe","relevant","claim0")));
        var topic = Map.<String,Object>of("topic","Library", "current_goal","Hours",
                "sentences",Map.of("s1","Weekdays."), "evidence",Map.of("1","Guide"));
        for (String key : List.of("sentences", "evidence"))
            reject(() -> check.handleRequest(event("check_answer", changed(topic,key,Map.of()), "safe","relevant","s1")));
        reject(() -> check.handleRequest(event("check_answer", topic, "safe","relevant")));
        reject(() -> check.handleRequest(event("check_answer", topic, "safe","relevant","s2")));
        reject(() -> check.handleRequest(event("check_answer", changed(topic,"sentences",Map.of("s5","x")), "safe","relevant","s5")));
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
        jsonBoundaries();
        workerVersion();
        requestBoundaries(find);
        drafting(find);
        reviews(check);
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
