import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Offline checks for the live tools. Every AWS method used here is intercepted. */
final class IdentityChecks extends Web {
    private static final class Fixtures extends Aws {
        String fault="", user="", secret="", grant="", stage="";
        boolean deleted,revoked,cleared,stream,removedPool,removedTable;
        Fixtures() { super(IdentityTools.PROFILE); }
        private Map<String,Object> stacks(String name) {
            var outputs=new ArrayList<Map<String,Object>>();
            for (var k : List.of("Pool","SessionTable","LoginFunction","Client","Answers"))
                outputs.add(map("OutputKey",k,"OutputValue",k));
            return map("Stacks",List.of(map("StackName",name,"StackStatus","UPDATE_COMPLETE","Outputs",outputs,
                    "EnableTerminationProtection",!fault.equals("stack"),
                    "Tags",fault.equals("dev-tag")?List.of():List.of(map("Key","Environment","Value","DEV")))));
        }
        @Override public Map<String,Object> call(String service,String op,Map<String,?> data) {
            return switch (op) {
                case "GetCallerIdentity" -> map("Account",fault.equals("account")?"unrelated":Dev.ACCOUNT);
                case "DescribeStacks" -> stacks(str(data,"StackName"));
                case "DescribeUserPool" -> map("UserPool",map("Name",fault.equals("production")?"project-g-production":IdentityTools.DEV_NAME,
                        "DeletionProtection","ACTIVE","AdminCreateUserConfig",map("AllowAdminCreateUserOnly",true),
                        "Policies",map("PasswordPolicy",map("MinimumLength",15))));
                case "GetUserPoolMfaConfig" -> map("MfaConfiguration","ON","SoftwareTokenMfaConfiguration",map("Enabled",true));
                case "DescribeUserPoolClient" -> map("UserPoolClient",map("ClientSecret","fixture","EnableTokenRevocation",true,
                        "ExplicitAuthFlows",List.of("ALLOW_ADMIN_USER_PASSWORD_AUTH"),"PreventUserExistenceErrors","ENABLED"));
                case "DescribeTable" -> {
                    if (removedTable) throw new Failure("ResourceNotFoundException",400);
                    yield map("Table",map("TableStatus","ACTIVE","DeletionProtectionEnabled",true,
                            "SSEDescription",map("Status","ENABLED","KMSMasterKeyArn","key")));
                }
                case "GetKeyRotationStatus" -> map("KeyRotationEnabled",true);
                case "DescribeTimeToLive" -> map("TimeToLiveDescription",map("TimeToLiveStatus","ENABLED"));
                case "DescribeContinuousBackups" -> map("ContinuousBackupsDescription",
                        map("PointInTimeRecoveryDescription",map("PointInTimeRecoveryStatus","ENABLED")));
                case "AdminCreateUser" -> {
                    user=str(data,"Username");
                    require(user.matches("[a-f0-9]{12}-[a-z0-9_.-]{1,19}") && "SUPPRESS".equals(data.get("MessageAction")));
                    yield map("User",map("Attributes",List.of(map("Name","sub","Value","test-sub"))));
                }
                case "PutItem" -> {
                    grant=str(data,"Item","pk","S");
                    require("grant#test-sub".equals(grant) && "attribute_not_exists(pk)".equals(data.get("ConditionExpression")));
                    yield map();
                }
                case "UpdateItem" -> {
                    require(grant.equals(str(data,"Key","pk","S"))
                            && Boolean.FALSE.equals(at(data,"ExpressionAttributeValues",":off","BOOL")));
                    revoked=true;
                    yield map();
                }
                case "DeleteItem" -> { require(grant.equals(str(data,"Key","pk","S"))); grant=""; yield map(); }
                case "AdminDisableUser" -> { require(revoked && user.equals(data.get("Username"))); yield map(); }
                case "AdminDeleteUser" -> { require(grant.isEmpty() && user.equals(data.get("Username"))); deleted=true; yield map(); }
                case "PutSecretValue" -> {
                    stage=(String)list(data.get("VersionStages")).getFirst();
                    require(stage.startsWith("test-"));
                    secret=str(data,"SecretString");
                    yield map("VersionId","session");
                }
                case "GetSecretValue" -> { require("session".equals(data.get("VersionId"))); yield map("SecretString",secret); }
                case "UpdateSecretVersionStage" -> {
                    require(stage.equals(data.get("VersionStage")) && "session".equals(data.get("RemoveFromVersionId")));
                    cleared=true;
                    yield map();
                }
                case "PutLogEvents" -> {
                    if (!stream) throw new Failure("ResourceNotFoundException",404);
                    require(!Json.stringify(data).contains("excluded"));
                    yield map();
                }
                case "CreateLogStream" -> { stream=true; yield map(); }
                case "DescribeAlarms" -> map("MetricAlarms",List.of(map("AlarmName","fixture")));
                case "CreateTable","DeleteTable" -> {
                    require(str(data,"TableName").matches("project-g-synthetic-login-[0-9a-f]{10}"));
                    if (op.equals("DeleteTable")) removedTable=true;
                    yield map();
                }
                case "CreateUserPool" -> map("UserPool",map("Id","disposable"));
                case "SetUserPoolMfaConfig" -> throw new Failure("SimulatedError",500);
                case "DeleteUserPool" -> { require("disposable".equals(data.get("UserPoolId"))); removedPool=true; yield map(); }
                default -> throw new AssertionError("Unexpected identity API.");
            };
        }
        @Override public Response exchange(String service,String method,String path,Map<String,String> query,
                                             Map<String,String> headers,byte[] body) {
            require(service.equals("lambda") && method.equals("POST") && path.equals("/2015-03-31/functions/LoginFunction/invocations"));
            var request=obj(Json.parse(new String(body,UTF_8)));
            require(user.equals(form(request,4096,3).get("username")) && str(request,"headers","origin").equals("https://127.0.0.1:47921"));
            return new Response(200,Map.of("x-amzn-requestid","fixture"),
                    Json.stringify(map("statusCode",200,"cookies",List.of(),"body","{}")).getBytes(UTF_8));
        }
    }
    static void run() throws Exception {
        var aws=new Fixtures();
        for (String bad : List.of("production","account","dev-tag")) {
            aws.fault=bad;
            AuthTests.denied(()->new IdentityBridge(aws,true));
        }
        aws.fault="production";
        IdentityTools.verify(aws);
        aws.fault="stack";
        AuthTests.denied(()->IdentityTools.verify(aws));
        aws.fault="";
        AuthTests.denied(()->IdentityTools.verify(aws));
        var broker=new IdentityBridge(aws,true);
        try {
            var create=map("op","create","username","friend","email","friend@example.invalid","role",AuthTests.ROLE,"password","fixture");
            var bad=new HashMap<>(create);
            bad.put("email","friend@example.org");
            AuthTests.denied(()->broker.request(bad));
            bad.put("email",create.get("email"));
            bad.put("username","admin");
            AuthTests.denied(()->broker.request(bad));
            require("test-sub".equals(broker.request(create)));
            var response=broker.request(map("op","invoke","path","/sign-in","cookies",List.of(),
                    "body","username=friend&password=fixture&role=friend"));
            require(number(response,"status")==200 && str(response,"requestId").equals("fixture"));
            require(Boolean.TRUE.equals(broker.request(map("op","answers","keys",List.of("fixture")))));
            require(List.of("fixture").equals(broker.request(map("op","answers"))));
            require(List.of("fixture").equals(broker.request(map("op","alarms"))));
            var event=map("uid","a".repeat(32),"other","excluded");
            for (String field : List.of("stamp","account","action","target","source","result","sessionRef","chain"))
                event.put(field,"data");
            require(Boolean.TRUE.equals(broker.request(map("op","audit","event",event))));
            require(Boolean.TRUE.equals(broker.request(map("op","revoke","sub","test-sub"))));
        } finally { broker.cleanup(); }
        require(aws.revoked && aws.deleted && aws.cleared && aws.stream);
        try { CognitoLive.run(aws); throw new AssertionError(); }
        catch (Aws.Failure expected) { require("SimulatedError".equals(expected.code)); }
        require(aws.removedPool && aws.removedTable);
    }
}
