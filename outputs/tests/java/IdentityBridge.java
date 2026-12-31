import java.io.*;
import java.net.URLEncoder;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Private DEV broker. One JSON request per stdin line, no listening socket or credential logging. */
final class IdentityBridge extends Web {
    private static final String HOST="127.0.0.1:47921", ACTIVITY="/aws/lambda/project-g-fixture-activity";
    private final String run=IdentityTools.random(6), stage="test-"+run, stream="desk-"+run;
    private final Aws aws;
    private final boolean testing;
    private final Map<String,String> users=new LinkedHashMap<>();
    private final String table,pool,login,answers;
    private String version;
    private Desk desk;

    IdentityBridge(Aws aws,boolean testing) {
        this.aws=aws;
        this.testing=testing;
        var out=IdentityTools.stack(aws,true);
        pool=str(out,"Pool");
        table=str(out,"SessionTable");
        login=str(out,"LoginFunction");
        answers=str(out,"Answers");
        var details=aws.call("cognito-idp","DescribeUserPool",Map.of("UserPoolId",pool));
        require(IdentityTools.DEV_NAME.equals(str(details,"UserPool","Name")));
    }
    private String alias(String name) {
        if (!testing) return name;
        // Preserve the 32 character login limit even for the longest fixture names.
        String suffix=name.length()<=19 ? name : Aws.hash(name.getBytes(UTF_8)).substring(0,19);
        return run+"-"+suffix;
    }
    private Map<String,Object> key(String subject) { return Map.of("pk",MemberAuth.field("grant#"+subject)); }
    private void remove(String subject) {
        String user=Objects.requireNonNull(users.get(subject));
        aws.call("dynamodb","DeleteItem",Map.of("TableName",table,"Key",key(subject)));
        aws.call("cognito-idp","AdminDeleteUser",Map.of("UserPoolId",pool,"Username",user));
        users.remove(subject);
    }
    private String create(Map<String,Object> r) {
        String user=str(r,"username"), role=str(r,"role"), email=str(r,"email");
        require(user.matches("[a-z0-9._-]{3,32}") && email.matches("[a-z0-9._+-]+@example[.]invalid"));
        require(MemberAuth.ROLES.contains(role) && user.equals("admin")==role.equals("admin"));
        user=alias(user);
        String subject=IdentityTools.create(aws,pool,user,str(r,"password"),email);
        users.put(subject,user);
        try {
            aws.call("dynamodb","PutItem",Map.of("TableName",table,"Item",IdentityTools.grant(subject,role,true),
                    "ConditionExpression","attribute_not_exists(pk)"));
            return subject;
        } catch (RuntimeException failure) {
            remove(subject);
            throw failure;
        }
    }
    private boolean revoke(String subject) {
        String user=Objects.requireNonNull(users.get(subject));
        require(!user.equals(alias("admin")));
        aws.call("dynamodb","UpdateItem",map("TableName",table,"Key",key(subject),"UpdateExpression","SET active=:off ADD #v :one",
                "ExpressionAttributeNames",Map.of("#v","version"),"ExpressionAttributeValues",MemberAuth.encode(map(":off",false,":one",1)),
                "ConditionExpression","attribute_exists(pk)"));
        aws.call("cognito-idp","AdminDisableUser",Map.of("UserPoolId",pool,"Username",user));
        return true;
    }
    private boolean audit(Map<String,Object> row) {
        require(str(row,"uid").matches("[a-f0-9]{32}"));
        var data=map();
        for (var k : List.of("uid","stamp","account","action","target","source","result","sessionRef","chain")) {
            require(row.containsKey(k));
            data.put(k,row.get(k));
        }
        var args=map("logGroupName",ACTIVITY,"logStreamName",stream,"logEvents",
                List.of(map("timestamp",System.currentTimeMillis(),"message",Json.stringify(data))));
        Map<String,Object> result;
        try { result=aws.call("logs","PutLogEvents",args); }
        catch (Aws.Failure e) {
            if (!"ResourceNotFoundException".equals(e.code)) throw e;
            aws.call("logs","CreateLogStream",Map.of("logGroupName",ACTIVITY,"logStreamName",stream));
            result=aws.call("logs","PutLogEvents",args);
        }
        return obj(result.get("rejectedLogEventsInfo")).isEmpty();
    }
    private Object answers(Map<String,Object> r) {
        if (r.containsKey("keys")) {
            var args=map("SecretId",answers,"SecretString",Json.stringify(map(run,r.get("keys"))),
                    "ClientRequestToken",UUID.randomUUID().toString());
            if (testing) args.put("VersionStages",List.of(stage));
            version=str(aws.call("secretsmanager","PutSecretValue",args),"VersionId");
            require(!version.isBlank());
            return true;
        }
        require(version!=null);
        var reply=aws.call("secretsmanager","GetSecretValue",Map.of("SecretId",answers,"VersionId",version));
        var data=obj(Json.parse(str(reply,"SecretString")));
        require(data.containsKey(run));
        return data.get(run);
    }
    private Map<String,Object> invoke(Map<String,Object> r) {
        String path=str(r,"path"), body=str(r,"body");
        if (testing && Set.of("/admin","/sign-in").contains(path)) {
            var params=new StringJoiner("&");
            form(r,4096,3).forEach((key,value)->params.add(URLEncoder.encode(key,UTF_8)+"="+
                    URLEncoder.encode(key.equals("username")?alias(value):value,UTF_8)));
            body=params.toString();
        }
        var event=map("rawPath",path,"headers",Map.of("origin","https://"+HOST,"content-type","application/x-www-form-urlencoded"),
                "requestContext",map("domainName",HOST,"http",Map.of("method","POST","sourceIp","127.0.0.1")),
                "body",body,"cookies",list(r.get("cookies")));
        var reply=aws.exchange("lambda","POST","/2015-03-31/functions/"+login+"/invocations",Map.of(),
                Map.of("content-type","application/json"),Json.stringify(event).getBytes(UTF_8));
        require(reply.status()==200 && reply.header("x-amz-function-error")==null);
        var result=obj(Json.parse(new String(reply.body(),UTF_8)));
        require(result.get("statusCode") instanceof Number && result.get("cookies") instanceof List<?>);
        return map("status",result.get("statusCode"),"body",Json.parse(str(result,"body")),
                "cookies",result.get("cookies"),"requestId",reply.header("x-amzn-requestid"));
    }
    Object request(Map<String,Object> r) {
        return switch (str(r,"op")) {
            case "alarms" -> list(aws.call("cloudwatch","DescribeAlarms",
                    Map.of("AlarmNamePrefix","ProjectGee-DEV-","StateValue","ALARM")).get("MetricAlarms"))
                    .stream().map(a->str(a,"AlarmName")).toList();
            case "records" -> {
                if (desk==null) desk=new Desk(System.getenv("GEE_DESK"));
                yield desk.request(str(r,"task"),obj(r.get("args")));
            }
            case "audit" -> audit(obj(r.get("event")));
            case "invite" -> Invitations.send(aws,str(r,"email"),str(r,"password"));
            case "create" -> create(r);
            case "revoke" -> revoke(str(r,"sub"));
            case "answers" -> answers(r);
            case "invoke" -> invoke(r);
            default -> throw new IllegalArgumentException();
        };
    }
    void cleanup() {
        int failures=0;
        for (String sub : List.copyOf(users.keySet())) {
            try { remove(sub); } catch (RuntimeException e) { failures++; }
        }
        if (testing && version!=null)
            aws.call("secretsmanager","UpdateSecretVersionStage",
                    Map.of("SecretId",answers,"VersionStage",stage,"RemoveFromVersionId",version));
        if (failures>0) throw new IllegalStateException("DEV cleanup incomplete.");
    }
    void serve() throws IOException {
        try (var input=new BufferedReader(new InputStreamReader(System.in,UTF_8))) {
            for (String line; (line=input.readLine())!=null; ) {
                try { System.out.println(Json.stringify(map("result",request(obj(Json.parse(line)))))); }
                catch (RuntimeException e) { System.out.println("{\"error\":true}"); }
                System.out.flush();
            }
        } finally { cleanup(); }
    }
}
