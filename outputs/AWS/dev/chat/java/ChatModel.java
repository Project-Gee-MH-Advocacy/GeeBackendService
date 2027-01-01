import java.util.*;
import java.util.function.Supplier;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Allow only a fixed topic and an integer response. The browser cannot supply the prompt. */
final class ChatModel extends Dev {
    private record Usage(long at, int maximum) {}
    private final Deque<Usage> usage = new ArrayDeque<>();
    private final Supplier<Map<String,Object>> settings;
    private final Supplier<Map<String,Map<String,Object>>> evidence;
    private final Supplier<String> contract;
    private Aws client;
    String status = "AI off · Prepared replies";

    ChatModel() {
        this(() -> parse(resource("bedrock.json")), ChatSources::evidence, ChatSources::contract);
    }
    ChatModel(Supplier<Map<String,Object>> settings, Supplier<Map<String,Map<String,Object>>> evidence,
              Supplier<String> contract) {
        this.settings = settings;
        this.evidence = evidence;
        this.contract = contract;
    }
    boolean connected() { return client != null; }

    void connect(Aws aws) {
        client = null;
        status = "AI off · Prepared replies";
        require(aws.isProfile(PROFILE) && ACCOUNT.equals(aws.call("sts","GetCallerIdentity",Map.of()).get("Account")));
        var config = settings.get();
        var state = Sonnet.check(aws,null,false,config,epoch()).get("state");
        if ("pending".equals(state)) {
            status = "AI unavailable · AWS quota below target";
            return;
        }
        if (!"ready".equals(state) || !Boolean.TRUE.equals(config.get("enableChatSuggestions"))) return;
        contract.get();
        client = aws;
        status = "AI available on request";
    }
    synchronized void budget(int cost) {
        budget(cost,System.nanoTime());
    }
    synchronized void budget(int cost,long now) {
        while (!usage.isEmpty() && now - usage.getFirst().at >= 60_000_000_000L) usage.removeFirst();
        require(cost > 0 && usage.stream().mapToLong(Usage::maximum).sum() + cost <= Sonnet.LIMIT);
        usage.addLast(new Usage(now,cost));
    }
    int suggest(String key) {
        Aws aws = client;
        require(aws != null && ChatSources.TOPICS.containsKey(key));
        contract.get();
        var refs = evidence.get();
        var topic = ChatSources.TOPICS.get(key);
        var options = ChatSources.STEPS.get(key);
        var context = new ArrayList<Map<String,Object>>();
        for (Object fact : (List<?>) topic.get(1)) {
            var row = new LinkedHashMap<>(refs.get(fact.equals("panel") ? "hearing" : fact));
            row.put("claim",ChatSources.FACTS.get(fact));
            context.add(row);
        }
        String request = Json.stringify(map("question",topic.getFirst(),"public_sources",context,"options",options));
        budget(request.getBytes(UTF_8).length + Sonnet.SYSTEM.getBytes(UTF_8).length + 2048);
        var config = settings.get();
        require(Boolean.TRUE.equals(config.get("enableChatSuggestions")) &&
                "ready".equals(Sonnet.check(aws,null,false,config,epoch()).get("state")));
        String table = str(outputs(aws,"project-g-identity-dev"),"SessionTable");
        require(Sonnet.reserve(aws,table,epoch()));
        return Sonnet.choose(aws,request,options.size());
    }

    static Map<String,Object> fictional(String key) {
        return fictional(key,parse(resource("bedrock.json")),Dev::local);
    }
    static Map<String,Object> fictional(String key,Map<String,?> config,Supplier<Aws> clients) {
        require(Boolean.TRUE.equals(config.get("awsActivation")) && REGION.equals(config.get("region"))
                && Sonnet.MODEL.equals(config.get("modelId")));
        require("status".equals(key) || FictionalChat.TOPICS.containsKey(key));
        return "status".equals(key) ? FictionalChat.invoke(clients.get(),"status","map") : FictionalChat.invoke(clients.get(),"chat",key);
    }
}
