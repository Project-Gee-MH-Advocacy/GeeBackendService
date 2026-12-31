import java.util.*;
import java.util.regex.Pattern;

/** IAM-only chat. User-controlled text never reaches the model. */
public final class FictionalChat extends Dev {
    static final String NAME="project-g-fixture-sonnet-chat";
    static final String ARN="arn:aws:lambda:"+REGION+":"+ACCOUNT+":function:"+NAME;
    record Topic(String question,String scenario,String word) {}
    static final Map<String,Topic> TOPICS=Map.of(
        "map",new Topic("Help me ask for a map at the library.","The fictional library has printed maps at its welcome desk. Write a polite request using the word map.","map"),
        "quiet",new Topic("How can I ask for a quieter seat?","In a fictional library, ask to move to a quiet seat. Use the word quiet.","quiet"),
        "book",new Topic("Recommend an imaginary book about the sea.","Invent a whimsical book title about the sea and explain the story in one sentence. Include the word sea.","sea"));
    static final String SYSTEM="You are Gee in a fictional library role-play. Answer the example directly in plain English, in one or two short sentences under forty words. "+
        "Use only letters, spaces and simple punctuation. No markup, names of people, contact details, URLs or advice about law or health.";
    static boolean valid(Map<String,?> row) {
        return "verified".equals(row.get("state")) && Sonnet.MODEL.equals(row.get("model")) && Objects.equals(row.get("chatVersion"),2)
            && row.get("quota") instanceof Number n && n.doubleValue()>=Sonnet.LIMIT;
    }
    static String checked(String topic,String text) {
        require(TOPICS.containsKey(topic) && text.matches("[A-Za-z ,.!?'’“”\"—–-]{10,350}") &&
            Pattern.compile("(?i)\\b"+TOPICS.get(topic).word()+"\\b").matcher(text).find() && !text.matches("(?i).*[a-z]\\.[a-z].*"));
        return text;
    }
    static Map<String,Object> turn(Aws aws,String table,Map<String,?> event,long now) {
        require(event.keySet().equals(Set.of("operation","topic")));
        String op=str(event,"operation"),key=str(event,"topic");
        require(Set.of("status","chat","activate").contains(op) && TOPICS.containsKey(key) && (op.equals("chat") || key.equals("map")));
        var status=Sonnet.readiness(aws);
        if(!"ready".equals(status.get("state"))) return map("state",status.get("state"));
        boolean active=valid(Sonnet.row(aws,table));
        if(op.equals("status")) return map("state",active?"ready":"pending");
        if(op.equals("activate") && active) return map("state","already");
        if(op.equals("chat") && !active) return map("state","pending");
        if(!Sonnet.reserve(aws,table,now)) return map("state","cooldown");
        var topic=TOPICS.get(key);
        String text=Sonnet.converse(aws,SYSTEM,topic.scenario()+" "+topic.question(),160);
        return map("state","answered","topic",key,"model",Sonnet.MODEL,"reply",checked(key,text));
    }
    static Map<String,Object> invoke(Aws aws,String op,String key) {
        require(TOPICS.containsKey(key) && Set.of("status","chat","activate").contains(op));
        var result=aws.exchange("lambda","POST","/2015-03-31/functions/"+ARN+"/invocations",Map.of(),Map.of("content-type","application/json"),
            bytes(map("operation",op,"topic",key)));
        require(result.status()==200 && result.header("x-amz-function-error")==null);
        var data=parse(result.body());
        String state=str(data,"state");
        if(state.equals("answered")) {
            require(!op.equals("status") && key.equals(data.get("topic")) && Sonnet.MODEL.equals(data.get("model")));
            return map("state",state,"reply",checked(key,str(data,"reply")));
        }
        require(Set.of("cooldown","pending","ready","routing","logging").contains(state));
        return map("state",state);
    }
    static String environment(String name) {
        require(name.equals(System.getenv("AWS_LAMBDA_FUNCTION_NAME")) && REGION.equals(System.getenv("AWS_REGION"))
            && ACCOUNT.equals(System.getenv("DEV_ACCOUNT")));
        String table=System.getenv("TABLE");
        require(table!=null && table.startsWith("project-g-identity-dev-Sessions-"));
        return table;
    }
    public Map<String,Object> handleRequest(Map<String,Object> event) {
        try { return turn(new Aws(null,REGION,24),environment(NAME),event,epoch()); }
        catch(RuntimeException e) { throw new IllegalStateException("DEV chat blocked"); }
    }
}
