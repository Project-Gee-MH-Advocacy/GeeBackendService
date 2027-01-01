import java.util.*;

/** Activation and watch policy, including a simulated stack update and Lambda protocol errors. */
public final class DevWatchTests extends DevOfflineTests {
    static final String TABLE="project-g-identity-dev-Sessions-Test", OWNER="mailbox@example.invalid";
    static final String KEY=DevDataTests.KEY;
    static final class Watch extends DevTests.Cloud {
        String table=TABLE, encryption="ENABLED", result,action,validated;
        String status="ACTIVE",model=Sonnet.MODEL;
        int polls;
        boolean failWrite;
        Response lambda;
        List<?> blocks;
        @Override public Map<String,Object> call(String service,String op,Map<String,?> args) {
            return switch(service+"."+op) {
                case "cloudformation.DescribeStacks" -> {
                    var stack=str(args,"StackName");
                    if (stack.equals("project-g-synthetic-dev")) yield DevDrillTests.stack(map("Records",DevDataTests.TABLE,
                            "Bucket",BUCKET,"ObjectsKey",KEY,"AudioQueue","a","VideoQueue","v","TextQueue","t","ImageQueue","i"));
                    if (stack.equals(DeployWatch.STACK)) {
                        polls++;
                        String state=polls==1?action+"_IN_PROGRESS":result;
                        yield map("Stacks",List.of(map("StackStatus",state)));
                    }
                    var response=super.call(service,op,args);
                    rows(rows(response.get("Stacks")).getFirst().get("Outputs")).getFirst().put("OutputValue",table);
                    yield response;
                }
                case "cloudformation.ValidateTemplate" -> {
                    validated=str(args,"TemplateBody"); yield map();
                }
                case "cloudformation.CreateStack","cloudformation.UpdateStack" -> {
                    eq(args.get("TemplateBody"),validated); eq(args.get("StackName"),DeployWatch.STACK);
                    action=op.equals("CreateStack")?"CREATE":"UPDATE";
                    yield map();
                }
                case "dynamodb.DescribeTable" -> map("Table",map("SSEDescription",map("Status",encryption,"KMSMasterKeyArn",KEY)));
                case "logs.DescribeLogGroups" -> map("logGroups",List.of(map("logGroupName","other"),
                        map("logGroupName",args.get("logGroupNamePrefix"),"kmsKeyId",KEY)));
                case "dynamodb.PutItem" -> {
                    if (failWrite) throw new Failure("Throttled",429);
                    yield super.call(service,op,args);
                }
                default -> super.call(service,op,args);
            };
        }
        @Override public Response exchange(String service,String method,String path,Map<String,String> query,
                                            Map<String,String> headers,byte[] body) {
            if (service.equals("s3")) {
                eq(method,"PUT"); eq(path,"/"+BUCKET+"/build/sonnet-watch/"+digest(body)+".zip");
                return new Response(200,Map.of("x-amz-server-side-encryption","aws:kms",
                        "x-amz-server-side-encryption-aws-kms-key-id",KEY,"x-amz-version-id","version"),new byte[0]);
            }
            if (service.equals("lambda") && lambda!=null) return lambda;
            if (service.equals("bedrock-runtime") && blocks!=null)
                return new Response(200,Map.of(),bytes(map("stopReason","end_turn","output",map("message",map("content",blocks)))));
            if (path.endsWith("/list-identities"))
                return new Response(200,Map.of(),bytes(map("NextToken","","EmailIdentities",List.of(map("IdentityType","DOMAIN"),
                        map("IdentityType","EMAIL_ADDRESS","IdentityName",OWNER)))));
            if (path.startsWith("/inference-profiles/")) {
                var profile=parse(super.exchange(service,method,path,query,headers,body).body());
                profile.put("status",status); profile.put("inferenceProfileId",model);
                return new Response(200,Map.of(),bytes(profile));
            }
            return super.exchange(service,method,path,query,headers,body);
        }
        void command(String... args) throws Exception {
            DevCommand.run(args,()->{ throw new AssertionError(); },()->this,DevDrillTests.PAUSE,System::nanoTime);
        }
        void deploy(String op) throws Exception { command("deploy_sonnet_watch",op); }
    }
    static void deployment() throws Exception {
        var code=map("S3Bucket",BUCKET,"S3Key","build/sonnet-watch/"+"a".repeat(64)+".zip","S3ObjectVersion","v1");
        denied(()->DeployWatch.template("wrong",OWNER,code,KEY,KEY));
        for (String field:code.keySet()) {
            var bad=new LinkedHashMap<>(code); bad.put(field," ");
            denied(()->DeployWatch.template(TABLE,OWNER,bad,KEY,KEY));
        }
        denied(()->DeployWatch.archive(type->null));
        var readiness=new Watch();
        eq(DevStore.configure(readiness).queues,Map.of("text","t","audio","a","video","v","image","i"));
        readiness.command("sonnet");
        denied(()->Sonnet.main(new String[]{"unexpected"}));
        denied(()->readiness.deploy("delete"));
        readiness.encryption="DISABLED"; denied(()->readiness.deploy("create"));
        readiness.encryption="ENABLED"; readiness.row.put("state","verified");
        denied(()->readiness.deploy("update")); eq(readiness.action,null);
        for (String op:List.of("create","update")) {
            var cloud=new Watch();
            cloud.result=op.toUpperCase(Locale.ROOT)+"_COMPLETE";
            cloud.deploy(op); eq(cloud.polls,2);
            var resources=obj(Json.parse(cloud.validated),"Resources");
            eq(obj(resources,"Chat","Properties","Code").get("S3ObjectVersion"),"version");
            eq(obj(resources,"Check","Properties","Environment","Variables").get("OWNER"),OWNER);
        }
        for (String state:List.of("CREATE_FAILED","ROLLBACK_IN_PROGRESS")) {
            var bad=new Watch(); bad.result=state;
            denied(()->bad.deploy("create")); eq(bad.polls,2);
        }
        var timeout=new Watch(); timeout.result="UPDATE_IN_PROGRESS";
        expect(IllegalStateException.class,()->timeout.deploy("update")); eq(timeout.polls,90);
    }
    static void activation() {
        var c=new Watch();
        var env=new HashMap<>(Map.of("AWS_LAMBDA_FUNCTION_NAME",FictionalChat.NAME,"AWS_REGION",REGION,"DEV_ACCOUNT",ACCOUNT,"TABLE",TABLE));
        eq(FictionalChat.environment(FictionalChat.NAME,env::get),TABLE);
        for (String key:env.keySet()) {
            var bad=new HashMap<>(env); bad.put(key,"other");
            denied(()->FictionalChat.environment(FictionalChat.NAME,bad::get));
        }
        env.remove("TABLE"); denied(()->FictionalChat.environment(FictionalChat.NAME,env::get));
        var cfg=parse(resource("bedrock.json"));
        for (String key:List.of("region","targetTokensPerMinute")) {
            var bad=new LinkedHashMap<>(cfg); bad.put(key,"other");
            denied(()->Sonnet.check(c,TABLE,false,bad,1));
        }
        c.status="INACTIVE"; eq(Sonnet.readiness(c).get("state"),"routing");
        c.status="ACTIVE"; c.model="other"; eq(Sonnet.readiness(c).get("state"),"routing"); c.model=Sonnet.MODEL;
        c.table="other"; check(!Sonnet.cloudEnabled(c,cfg)); c.table=TABLE;
        denied(()->Sonnet.reserve(c,null,0)); denied(()->Sonnet.reserve(c,"other",0));
        c.failWrite=true; expect(Aws.Failure.class,()->Sonnet.reserve(c,TABLE,0)); c.failWrite=false;
        for (var blocks:List.of(List.of(),List.of(map("text","answer","other",true)))) {
            c.blocks=blocks; denied(()->Sonnet.converse(c,"system","test",1));
        }
        c.blocks=null;
        var status=map("operation","status","topic","map");
        eq(FictionalChat.turn(c,TABLE,status,1),map("state","pending"));
        denied(()->FictionalChat.turn(c,TABLE,map("operation","other","topic","map"),1));
        denied(()->FictionalChat.checked("other","May I have a map?"));
        var handler=new SonnetWatch();
        denied(()->handler.handle(c,TABLE,OWNER,map("operation","unknown")));
        eq(handler.handle(c,TABLE,OWNER,map("operation","preflight")),map("state","ready","quota",100000.0,"mail",true));
        eq(c.calls,0);
        eq(handler.handle(c,TABLE,OWNER,map("operation","check-dev-quota")),map("state","verified"));
        eq(c.deliveries,1);
        eq(FictionalChat.turn(c,TABLE,status,1),map("state","ready"));
        eq(FictionalChat.turn(c,TABLE,map("operation","activate","topic","map"),2),map("state","already"));
        eq(Sonnet.check(c,TABLE,false,cfg,1).get("state"),"ready");
        for (var change:List.of(map("model","other"),map("chatVersion",1),map("quota","large"),map("quota",99999))) {
            var bad=new LinkedHashMap<>(c.row); bad.putAll(change);
            check(!FictionalChat.valid(bad));
        }
        var mail=new Watch();
        mail.verified=false; denied(()->SonnetWatch.notice(mail,TABLE,OWNER,true));
        mail.verified=true; mail.tagged=false; denied(()->SonnetWatch.notice(mail,TABLE,OWNER,true));
        mail.logging=true;
        expect(IllegalStateException.class,()->handler.handle(mail,TABLE,OWNER,map("operation","check-dev-quota")));
        eq(mail.deliveries,0);
    }
    static void invocation() {
        var c=new Watch();
        denied(()->FictionalChat.invoke(c,"chat","unknown"));
        denied(()->FictionalChat.invoke(c,"unknown","map"));
        var answer=map("state","answered","model",Sonnet.MODEL,"topic","map","reply","Here is your map.");
        for (var bad:List.of(new Aws.Response(403,Map.of(),bytes(answer)),
                new Aws.Response(200,Map.of("x-amz-function-error","Handled"),bytes(answer)),
                new Aws.Response(200,Map.of(),bytes(map("state","answered","topic","book"))),
                new Aws.Response(200,Map.of(),bytes(map("state","unexpected"))))) {
            c.lambda=bad; denied(()->FictionalChat.invoke(c,"chat","map"));
        }
        c.lambda=new Aws.Response(200,Map.of(),bytes(answer));
        denied(()->FictionalChat.invoke(c,"status","map"));
        var config=parse(resource("bedrock.json"));
        for (String field:List.of("awsActivation","region","modelId")) {
            var bad=new LinkedHashMap<>(config); bad.remove(field);
            denied(()->ChatModel.fictional("map",bad,()->c));
        }
        denied(()->ChatModel.fictional("unknown",config,()->c));
        eq(ChatModel.fictional("map",config,()->c),map("state","answered","reply","Here is your map."));
        c.lambda=new Aws.Response(200,Map.of(),bytes(map("state","ready")));
        eq(ChatModel.fictional("status",config,()->c),map("state","ready"));
    }
    public static void main(String[] args) throws Exception {
        deployment(); activation(); invocation();
        System.out.println("PASS DEV activation, request validation and deployment simulation");
    }
}
