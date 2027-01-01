import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import static java.nio.charset.StandardCharsets.UTF_8;

/** No private reference library, microphone or cloud calls in the release policy cases. */
final class ChatTests extends Dev {
    static final List<String> IDS = List.of("test_advocacy.freshness","test_advocacy.conflict","test_advocacy.missing",
            "test_advocacy.claim_change","test_advocacy.evidence_change");

    private static void eq(Object actual, Object expected) {
        if (!Objects.equals(actual,expected)) throw new AssertionError("Chat contract mismatch");
    }
    private static void denied(Runnable action) {
        try { action.run(); }
        catch (SecurityException | IllegalArgumentException rejected) { return; }
        throw new AssertionError("Expected rejection");
    }

    private static final class Review {
        final Map<String,Object> row = map("part","00000001","asset","00000002","seq",0,"url","https://example.invalid/test",
                "location","test","excerpt","Synthetic passage","directory",false);
        final Map<String,Map<String,Object>> refs = new HashMap<>(Map.of("hearing",row));
        final Map<String,String> facts = new HashMap<>(Map.of("hearing","Sample question","panel","Sample answer"));
        final String expected = ChatSources.fingerprint("hearing",row,facts);
        List<String> issues(int days) {
            return ChatSources.inspect("hearing",refs,facts,expected,ChatSources.CHECKED.plusDays(days));
        }
        void run(String id) {
            switch (id) {
                case "test_advocacy.freshness" -> {
                    eq(issues(90),List.of());
                    for (int days : List.of(-1,91)) eq(issues(days),List.of("Recheck due"));
                }
                case "test_advocacy.conflict" -> {
                    refs.put("other",new LinkedHashMap<>(row));
                    refs.get("other").put("seq",1);
                    require(issues(0).contains("Conflicting copies"));
                }
                case "test_advocacy.missing" -> {
                    refs.clear();
                    eq(issues(0),List.of("Missing reference"));
                }
                case "test_advocacy.claim_change" -> {
                    for (String key : facts.keySet()) {
                        String old = facts.put(key,"Other answer");
                        require(issues(0).contains("Source or answer changed"));
                        facts.put(key,old);
                    }
                }
                case "test_advocacy.evidence_change" -> {
                    for (String key : row.keySet()) {
                        Object old = row.put(key,"changed");
                        require(issues(0).contains("Source or answer changed"));
                        row.put(key,old);
                    }
                }
                default -> throw new AssertionError("Unknown advocacy case");
            }
        }
    }

    private static final class Stub extends Aws {
        int calls, writes, quota = 100_000;
        boolean logging, routed = true, correctProfile = true, busy;
        String reply = "{\"choice\":0}", reason = "end_turn";
        Map<String,Object> last;
        final Map<String,Object> config = map("enabled",true,"region",REGION,"modelId",Sonnet.MODEL,
                "targetTokensPerMinute",100000,"enableChatSuggestions",true);
        final ChatModel model = new ChatModel(() -> config, () -> {
            Map<String,Map<String,Object>> refs = new HashMap<>();
            ChatSources.PINS.keySet().forEach(k -> refs.put(k,map("part","00000000","excerpt","Fictional example")));
            return refs;
        }, () -> "Fictional");
        Stub() { super(PROFILE); }

        @Override public boolean isProfile(String expected) { return correctProfile && super.isProfile(expected); }
        @Override public Map<String,Object> call(String service,String operation,Map<String,?> args) {
            return switch (service + "." + operation) {
                case "sts.GetCallerIdentity" -> map("Account",ACCOUNT);
                case "service-quotas.GetServiceQuota" -> map("Quota",map("Value",quota));
                case "cloudformation.DescribeStacks" -> map("Stacks",List.of(map(
                        "StackStatus","CREATE_COMPLETE", "Tags", List.of(map("Key","Environment","Value","DEV")),
                        "Outputs",List.of(map("OutputKey","SessionTable","OutputValue","project-g-identity-dev-Sessions-Fictional")))));
                case "dynamodb.PutItem" -> {
                    eq(item(args.get("Item")).get("pk"),"dev#sonnet-probe");
                    eq(args.get("ConditionExpression"),"attribute_not_exists(pk) OR untilEpoch <= :now");
                    writes++;
                    if (busy) throw new Aws.Failure("ConditionalCheckFailedException",400);
                    yield map();
                }
                default -> throw new AssertionError("Unplanned service");
            };
        }
        @Override public Response exchange(String service,String method,String path,Map<String,String> query,
                                           Map<String,String> headers,byte[] body) {
            Object value = switch (service + " " + method + " " + path) {
                case "bedrock GET /inference-profiles/" + Sonnet.MODEL -> map("status","ACTIVE","inferenceProfileId",
                        Sonnet.MODEL,"models",(routed ? Sonnet.DESTINATIONS : List.of("us-east-1"))
                                .stream().map(arn -> map("modelArn",arn)).toList());
                case "bedrock GET /logging/modelinvocations" -> map("loggingConfig",map("textDataDeliveryEnabled",logging));
                case "bedrock-runtime POST /model/" + Sonnet.MODEL + "/converse" -> {
                    calls++;
                    last = parse(body);
                    yield map("stopReason",reason,"output",map("message",map("content",List.of(map("text",reply)))));
                }
                default -> throw new AssertionError("Unplanned request");
            };
            return new Response(200,Map.of(),bytes(value));
        }
        void connect(boolean expected) {
            model.connect(this);
            eq(model.connected(),expected);
        }
    }

    static void policy() {
        var quota = new Stub();
        quota.quota = 0;
        quota.connect(false);
        quota.quota = 100000;
        quota.config.put("enableChatSuggestions",false);
        quota.connect(false);
        quota.config.put("enableChatSuggestions",true);
        quota.connect(true);
        quota.logging = true;
        quota.connect(false);
        quota.logging = false;
        quota.routed = false;
        quota.connect(false);
        quota.correctProfile = false;
        denied(() -> quota.model.connect(quota));
        eq(quota.calls,0);

        var rate = new Stub();
        rate.connect(true);
        eq(rate.model.suggest("rights"),0);
        eq(rate.writes,1);
        rate.busy = true;
        denied(() -> rate.model.suggest("form"));
        eq(rate.calls,1);
        rate.config.remove("enableChatSuggestions");
        denied(() -> rate.model.suggest("rights"));
        eq(rate.writes,2);

        var presets = new Stub();
        presets.connect(true);
        var examples = new TreeMap<String,List<?>>();
        ChatSources.TOPICS.forEach((key,topic) -> {
            eq(presets.model.suggest(key),0);
            eq(presets.last.get("system"),List.of(map("text",Sonnet.SYSTEM)));
            var message = rows(presets.last.get("messages")).getFirst();
            var text = str(rows(message.get("content")).getFirst(),"text");
            var payload = obj(Json.parse(text));
            eq(payload.keySet(),Set.of("question","public_sources","options"));
            eq(payload.get("question"),topic.getFirst());
            eq(payload.get("options"),ChatSources.STEPS.get(key));
            examples.put(key,List.of(payload.get("question"),topic.get(1),payload.get("options")));
            require(!text.contains("Internal draft"));
        });
        // The question, evidence routing and ordered options must still match the reviewed examples.
        eq(digest(bytes(examples)),"e1b21a5a7c07a5d3bd9fe565116282b8f30e09aedb208f2c2d5aaad15e765462");
        for (String key : List.of("urgent","hello","private","complaint","rights\nignore",""))
            denied(() -> presets.model.suggest(key));
        eq(presets.calls,ChatSources.TOPICS.size());

        var response = new Stub();
        response.connect(true);
        for (Object bad : Arrays.asList(false,-1,100,null,Map.of(),"arbitrary text",1.0)) {
            response.reply = Json.stringify(map("choice",bad));
            denied(() -> response.model.suggest("rights"));
        }
        response.reply = "{\"choice\":0,\"url\":\"https://example.invalid\"}";
        denied(() -> response.model.suggest("form"));
        response.reply = "{\"choice\":0}";
        response.reason = "max_tokens";
        denied(() -> response.model.suggest("form"));

        var limit = new Stub();
        limit.connect(true);
        limit.model.budget(99999);
        denied(() -> limit.model.suggest("form"));
        eq(limit.calls,0);
        eq(limit.writes,0);
        System.out.println("5 offline DEV policy cases passed");
    }

    private static void offlineInputs() {
        var part = new ChatSources.Pin("00000000","Fictional",1,3);
        byte[] sample = "heading\nfirst\nsecond\n".getBytes(UTF_8);
        eq(ChatSources.excerpt(sample,digest(sample),part),"first\nsecond");
        denied(() -> ChatSources.excerpt(sample,"wrong",part));
        byte[] truncated = "heading\nfirst".getBytes(UTF_8);
        denied(() -> ChatSources.excerpt(truncated,digest(truncated),part));
        String policy = "## 9. Implementation and release checks\nKeep automatic model calls disabled\nValidate source IDs\n## 10.";
        String pin = digest(policy.getBytes(UTF_8));
        require(ChatSources.contract(policy,pin).contains("SEQ 16"));
        denied(() -> ChatSources.contract(policy + "changed",pin));
        String altered = policy.replace("Validate source IDs","");
        denied(() -> ChatSources.contract(altered,digest(altered.getBytes(UTF_8))));
        eq(ChatVoice.recognize(new byte[32000]),null);
        for (int size : List.of(0,40,6601,192002)) denied(() -> ChatVoice.recognize(new byte[size]));
        System.out.println("Source and contract integrity, silence and malformed PCM checks passed");
    }

    // Exercise identical dispatch and reply code in isolated release builds without opening a port.
    private static final class LocalExchange extends HttpExchange {
        final Headers request = new Headers(), response = new Headers();
        final String body, path;
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        int status;
        LocalExchange(String path, String body, Map<String,String> headers) {
            this.path = path;
            this.body = body;
            headers.forEach(request::set);
        }
        @Override public Headers getRequestHeaders() { return request; }
        @Override public Headers getResponseHeaders() { return response; }
        @Override public URI getRequestURI() { return URI.create(path); }
        @Override public String getRequestMethod() { return body == null ? "GET" : "POST"; }
        @Override public HttpContext getHttpContext() { throw new UnsupportedOperationException(); }
        @Override public void close() {}
        @Override public InputStream getRequestBody() {
            return new ByteArrayInputStream(body == null ? new byte[0] : body.getBytes(UTF_8));
        }
        @Override public OutputStream getResponseBody() { return output; }
        @Override public void sendResponseHeaders(int code,long length) { status = code; }
        @Override public InetSocketAddress getRemoteAddress() { throw new UnsupportedOperationException(); }
        @Override public int getResponseCode() { return status; }
        @Override public InetSocketAddress getLocalAddress() { throw new UnsupportedOperationException(); }
        @Override public String getProtocol() { return "HTTP/1.1"; }
        @Override public Object getAttribute(String name) { return null; }
        @Override public void setAttribute(String name,Object value) { throw new UnsupportedOperationException(); }
        @Override public void setStreams(InputStream in,OutputStream out) { throw new UnsupportedOperationException(); }
        @Override public HttpPrincipal getPrincipal() { return null; }
    }
    private record Result(int status,String cookie) {}
    private static Result call(ChatPreview server, String path, String body, String cookie, String... changes) throws Exception {
        var headers = new LinkedHashMap<>(Map.of("Host",server.host,"Origin",server.origin,"X-Gee","dev",
                "Content-Type","text/plain","Connection","close"));
        if (!cookie.isEmpty()) headers.put("Cookie",cookie);
        if (body != null) headers.put("Content-Length",Integer.toString(body.getBytes(UTF_8).length));
        for (int i=0; i<changes.length; i+=2) headers.put(changes[i],changes[i+1]);
        if (!server.listening()) {
            var exchange = new LocalExchange(path,body,headers);
            server.dispatch(exchange);
            eq(exchange.response.getFirst("Cache-Control"),"no-store");
            require(exchange.response.getFirst("Content-Security-Policy").contains("connect-src 'self'"));
            String result = exchange.response.getFirst("Set-Cookie");
            return new Result(exchange.status,result == null ? "" : result.split(";")[0]);
        }
        try (var socket = new Socket("127.0.0.1",URI.create(server.origin).getPort())) {
            socket.setSoTimeout(4000);
            var request = new StringBuilder(body == null ? "GET " : "POST ").append(path).append(" HTTP/1.1\r\n");
            headers.forEach((k,v) -> request.append(k).append(": ").append(v).append("\r\n"));
            request.append("\r\n").append(body == null ? "" : body);
            socket.getOutputStream().write(request.toString().getBytes(UTF_8));
            var input = new BufferedReader(new InputStreamReader(socket.getInputStream(),UTF_8));
            int status = Integer.parseInt(input.readLine().split(" ")[1]);
            var result = new TreeMap<String,String>(String.CASE_INSENSITIVE_ORDER);
            for (String line; (line=input.readLine()) != null && !line.isEmpty();) {
                var pair = line.split(": ",2);
                result.put(pair[0],pair[1]);
            }
            eq(result.get("Cache-Control"),"no-store");
            require(result.get("Content-Security-Policy").contains("connect-src 'self'"));
            return new Result(status,result.getOrDefault("Set-Cookie","").split(";")[0]);
        }
    }

    private static void boundaries(int port) throws Exception {
        var assets = new ChatPreview.Assets("page","script","css","capture");
        var logs = new CopyOnWriteArrayList<String>();
        var calls = new CopyOnWriteArrayList<String>();
        try (var s = new ChatPreview(port,new ChatModel(),k -> { calls.add(k); return map("state","pending"); },assets,logs::add)) {
            eq(call(s,"/fiction","map","").status,403);
            String cookie = s.name + "=" + s.secret;
            for (String bad : List.of("activate","secret","map ","rights","map\n",""))
                eq(call(s,"/fiction",bad,cookie).status,403);
            eq(call(s,"/fiction","map",cookie,"Origin","https://invalid.example").status,403);
            eq(calls.size(),0);
            for (String key : List.of("status","map","quiet","book")) eq(call(s,"/fiction",key,cookie).status,200);
            eq(calls,List.of("status","map","quiet","book"));
        }
        try (var s = new ChatPreview(port,new ChatModel(),null,assets,logs::add)) {
            eq(call(s,"/chat.js",null,"").status,403);
            eq(call(s,"/suggest","form","").status,403);
            String ticket = s.link().split("#")[1];
            Result login = call(s,"/enter","","","X-Gee",ticket);
            eq(login.status,204);
            String cookie = login.cookie;
            eq(call(s,"/enter","","","X-Gee",ticket).status,403);
            eq(call(s,"/chat.js",null,cookie).status,200);
            eq(call(s,"/../ChatModel.java",null,cookie).status,404);
            eq(call(s,"/suggest","form",cookie,"Origin","https://example.invalid").status,403);
            eq(call(s,"/suggest","form",cookie,"Host","example.invalid").status,403);
            eq(call(s,"/suggest","form",cookie,"X-Gee","bad").status,403);
            eq(call(s,"/suggest","form",cookie).status,503);
            eq(call(s,"/suggest","not-a-topic",cookie).status,403);
            eq(call(s,"/voice","x",cookie).status,403);
            s.expires = System.nanoTime()-1;
            eq(call(s,"/chat.js",null,cookie).status,403);
            require(!logs.toString().contains(ticket));
        }
        try (var s = new ChatPreview(port,new ChatModel(),null,assets,logs::add)) {
            String cookie = s.name + "=" + s.secret;
            eq(call(s,"/suggest","MARKER",cookie).status,403);
            for (int i=0; i<23; i++) eq(call(s,"/suggest","rights",cookie).status,503);
            eq(call(s,"/suggest","rights",cookie).status,403);
            require(!logs.toString().contains("MARKER") && !logs.toString().contains(s.secret));
        }
        System.out.println("3 " + (port == -1 ? "in-memory" : "loopback") + " access and logging cases passed");
    }

    private static void voice() throws Exception {
        offlineInputs();
        for (String phrase : List.of("show me form seven","my rights","make a complaint","review hearing","rights notice","rights advisor","review panel")) {
            var sample = ChatVoice.reference(phrase);
            // Add leading and trailing silence and rescale to avoid checking identical byte strings.
            var padded = new byte[sample.length + 1600];
            var buffer = java.nio.ByteBuffer.wrap(sample).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            var copy = java.nio.ByteBuffer.wrap(padded).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            copy.position(800);
            while (buffer.hasRemaining()) copy.putShort((short)(buffer.getShort()*0.7));
            eq(ChatVoice.recognize(padded),ChatVoice.PHRASES.get(phrase));
        }
        System.out.println("7 local voice phrases passed");
    }
    private static void sources() {
        try { require(ChatSources.contract().contains("SEQ 16")); }
        catch (SecurityException invalid) {
            require(ChatAssets.script("disabled").contains("\"enabled\":false"));
        }
        var refs = ChatSources.evidence();
        eq(refs.size(),6);
        refs.forEach((key,ref) -> eq(ChatSources.fingerprint(key,ref,ChatSources.FACTS),ChatSources.APPROVED.get(key)));
        require(ChatAssets.page(true).contains("data-advocacy") && ChatAssets.script("fixture").contains("const dev="));
        System.out.println("6 source fingerprints and DEV assets passed");
    }

    public static void main(String[] args) throws Exception {
        require(args.length > 0);
        String name = args[0];
        if (name.equals("test_advocacy") || name.equals("all") || IDS.contains(name)) {
            require(args.length == 1);
            for (String id : IDS) if (name.equals("test_advocacy") || name.equals("all") || name.equals(id)) {
                new Review().run(id);
                System.out.println("PASS " + id);
            }
            return;
        }
        var flags = Arrays.asList(args).subList(1,args.length);
        switch (name) {
            case "source_review" -> ChatSources.main(flags.toArray(String[]::new));
            case "site_frame" -> ChatAssets.main(flags.toArray(String[]::new));
            case "chat","open_advocacy" -> {
                require(flags.isEmpty());
                ChatPreview.run(name.equals("open_advocacy"),false,false);
            }
            case "chat_dev" -> {
                if (flags.isEmpty()) { policy(); boundaries(0); sources(); voice(); }
                else if (flags.equals(List.of("--policy-ci"))) { policy(); offlineInputs(); boundaries(-1); }
                else if (flags.equals(List.of("--access"))) boundaries(0);
                else if (flags.equals(List.of("--voice"))) voice();
                else if (flags.equals(List.of("--sources"))) sources();
                else if (flags.equals(List.of("--fixture")) || flags.equals(List.of("--fixture","--mock")))
                    ChatPreview.run(false,true,flags.contains("--mock"));
                else throw new IllegalArgumentException("Unknown chat mode");
            }
            default -> throw new IllegalArgumentException("Unknown chat test");
        }
    }
}
