import java.util.*;
import java.util.regex.*;
import static java.nio.charset.StandardCharsets.*;

/** Offline service contracts. No AWS profile, network, external decoder or live account. */
public final class DevTests extends Dev {
    private static final String TABLE="project-g-identity-dev-Sessions-Test",OWNER="mailbox@example.invalid";
    private static final String FRIEND="Friend or Family Member",PROVIDER="Medical Treatment Provider";
    static void check(boolean ok) { if(!ok) throw new AssertionError(); }
    static void eq(Object a,Object b) { if(!Objects.equals(a,b)) throw new AssertionError("Contract mismatch"); }
    static void denied(Runnable fn) {
        try { fn.run(); } catch(SecurityException | IllegalArgumentException | Aws.Failure ok) { return; }
        throw new AssertionError("Operation should have been denied");
    }
    /** Exercise the same signed request fields the workers send, without leaving the JVM. */
    static void objectBoundary() {
        String kms="arn:aws:kms:"+REGION+":"+ACCOUNT+":key/fixture";
        String id="A".repeat(32),version="first",path="/"+BUCKET+"/intake/"+id;
        byte[] original=Media.sample(sha("note.txt"));
        var s3=new Aws() {
            String serverKey=kms,serverVersion=version,scan="NO_THREATS_FOUND";
            byte[] source=original;
            @Override public Response exchange(String service,String method,String uri,Map<String,String> query,Map<String,String> headers,byte[] body) {
                eq(service,"s3"); eq(uri,path);
                var response=Map.of("x-amz-version-id",serverVersion,
                    "x-amz-server-side-encryption","aws:kms","x-amz-server-side-encryption-aws-kms-key-id",serverKey);
                if(method.equals("PUT")) {
                    check(Arrays.equals(original,body) && query.isEmpty());
                    eq(headers.get("x-amz-server-side-encryption"),"aws:kms");
                    eq(headers.get("x-amz-server-side-encryption-aws-kms-key-id"),kms);
                    eq(headers.get("x-amz-checksum-sha256"),Base64.getEncoder().encodeToString(HexFormat.of().parseHex(digest(original))));
                    return new Response(200,response,new byte[0]);
                }
                eq(method,"GET"); eq(query.get("versionId"),version);
                if(query.containsKey("tagging")) {
                    var xml="<Tagging><TagSet><Tag><Key>GuardDutyMalwareScanStatus</Key><Value>"+scan+"</Value></Tag></TagSet></Tagging>";
                    return new Response(200,response,xml.getBytes(UTF_8));
                }
                return new Response(200,response,source);
            }
        };
        var store=new DevStore(s3,"project-g-synthetic-dev-Records-Test",BUCKET,kms,Map.of());
        var record=map("id",id,"sha",digest(original),"version",version);
        eq(store.put("intake/"+id,original),version);
        check(Arrays.equals(store.original(record),original));
        s3.serverVersion="other"; denied(()->store.original(record));
        s3.serverVersion="null"; denied(()->store.put("intake/"+id,original));
        s3.serverVersion=version; s3.serverKey="wrong"; denied(()->store.original(record));
        s3.serverKey=kms; s3.scan="THREATS_FOUND"; denied(()->store.original(record));
        s3.scan="NO_THREATS_FOUND"; s3.source="tampered".getBytes(UTF_8); denied(()->store.original(record));
    }
    static void watchPackage() {
        var code=map("S3Bucket",BUCKET,"S3Key","build/sonnet-watch/"+"a".repeat(64)+".zip","S3ObjectVersion","pinned");
        var template=DeployWatch.template(TABLE,OWNER,code,"logs-key","table-key");
        var resources=obj(template,"Resources");
        eq(obj(resources,"Chat","Properties").get("Handler"),"FictionalChat::handleRequest");
        eq(obj(resources,"Check","Properties").get("Handler"),"SonnetWatch::handleRequest");
        for(String name:List.of("Check","Chat")) {
            var properties=obj(resources,name,"Properties");
            eq(properties.get("Runtime"),"java21"); eq(properties.get("Code"),code);
            eq(obj(properties,"Environment","Variables").get("DEV_ACCOUNT"),map("Ref","AWS::AccountId"));
        }
        check(!Json.stringify(resources.get("ChatRole")).contains("ses:"));
        check(!Json.stringify(resources.get("Role")).contains("bedrock:InvokeModel"));
        try {
            byte[] archive=DeployWatch.archive();
            check(Arrays.equals(archive,DeployWatch.archive()));
            try(var zip=new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(archive))) {
                var members=new HashSet<String>();
                for(var next=zip.getNextEntry();next!=null;next=zip.getNextEntry()) {
                    check(members.add(next.getName()));
                    if(next.getName().endsWith(".md")) {
                        check(Arrays.equals(zip.readAllBytes(),resource(next.getName())));
                        continue;
                    }
                    check(next.getName().endsWith(".class"));
                    var in=new java.io.DataInputStream(zip);
                    check(in.readInt()==0xcafebabe && in.readUnsignedShort()==0 && in.readUnsignedShort()==65);
                }
                eq(members,Set.of("Aws.class","Aws$Failure.class","Aws$Response.class","Dev.class","Json.class",
                    "Sonnet.class","Invitations.class","SonnetWatch.class","FictionalChat.class","FictionalChat$Topic.class",
                    "DevPrompt.class","prompts/selection.md","prompts/probe.md","prompts/library.md",
                    "prompts/library-map.md","prompts/library-quiet.md","prompts/library-book.md"));
            }
        } catch(java.io.IOException error) { throw new AssertionError(error); }
    }
    static class Cloud extends Aws {
        boolean logging,wrongModel,invalidRoute,disabled,failMail,duplicateMailbox,tagged=true,verified=true,wrongProfile;
        int quota=100_000,calls,deliveries,requests;
        String reply="Could I have a printed map, please?";
        long until;
        Map<String,Object> row=map(),sent=map(),last=map();
        Cloud() { super(PROFILE); }
        @Override public boolean isProfile(String value) { return !wrongProfile && super.isProfile(value); }
        @Override public Map<String,Object> call(String service,String op,Map<String,?> args) {
            return switch(service+"."+op) {
                case "service-quotas.GetServiceQuota" -> {
                    eq(args,map("ServiceCode","bedrock","QuotaCode","L-94A31E46"));
                    yield map("Quota",map("Value",quota));
                }
                case "dynamodb.GetItem" -> {
                    eq(args,map("TableName",TABLE,"ConsistentRead",true,"Key",attributes(map("pk",Sonnet.ACTIVATION))));
                    yield map("Item",attributes(row));
                }
                case "dynamodb.PutItem" -> {
                    eq(args.get("TableName"),TABLE);
                    var data=item(args.get("Item"));
                    if("dev#sonnet-probe".equals(data.get("pk"))) {
                        eq(args.get("ConditionExpression"),"attribute_not_exists(pk) OR untilEpoch <= :now");
                        long now=((Number)item(args.get("ExpressionAttributeValues")).get(":now")).longValue();
                        if(now<until) throw new Aws.Failure("ConditionalCheckFailedException",400);
                        until=((Number)data.get("untilEpoch")).longValue(); eq(until,now+61);
                    } else { eq(data.get("pk"),Sonnet.ACTIVATION); row=data; }
                    yield map();
                }
                case "dynamodb.UpdateItem" -> {
                    eq(args.get("TableName"),TABLE);
                    row.put(str(args,"UpdateExpression").split(" ")[1],true);
                    yield map();
                }
                case "events.DisableRule" -> { eq(args.get("Name"),SonnetWatch.NAME); disabled=true; yield map(); }
                case "cloudformation.DescribeStacks" -> {
                    eq(args.get("StackName"),"project-g-identity-dev");
                    yield map("Stacks",List.of(map("StackStatus","CREATE_COMPLETE","Tags",List.of(map("Key","Environment","Value","DEV")),
                        "Outputs",List.of(map("OutputKey","SessionTable","OutputValue",TABLE)))));
                }
                case "transcribe.StartTranscriptionJob" -> { last=obj(args); yield map(); }
                case "transcribe.GetTranscriptionJob" -> {
                    eq(args.get("TranscriptionJobName"),last.get("TranscriptionJobName"));
                    yield map("TranscriptionJob",map("TranscriptionJobStatus","COMPLETED","Media",last.get("Media")));
                }
                default -> throw new AssertionError(service+"."+op);
            };
        }
        @Override public Response exchange(String service,String method,String path,Map<String,String> query,Map<String,String> headers,byte[] body) {
            requests++;
            Object result=switch(service+" "+method+" "+path) {
                case "email POST /v2/email/list-identities" -> {
                    var p=map("EmailIdentities",List.of(map("IdentityType","EMAIL_ADDRESS","IdentityName",OWNER)));
                    if(duplicateMailbox && parse(body).isEmpty()) p.put("NextToken","more");
                    yield p;
                }
                case "email GET /v2/email/identities/"+OWNER -> map("VerifiedForSendingStatus",verified,
                    "Tags",tagged?List.of(map("Key","ProjectGee","Value","SoleDevMailbox")):List.of());
                case "email POST /v2/email/outbound-emails" -> {
                    if(failMail) throw new Aws.Failure("Unavailable",503);
                    deliveries++; sent=parse(body);
                    eq(sent.get("Destination"),map("ToAddresses",List.of(OWNER))); eq(sent.get("FromEmailAddress"),OWNER);
                    yield map("MessageId","test");
                }
                case "bedrock GET /inference-profiles/"+Sonnet.MODEL -> map("status","ACTIVE","inferenceProfileId",Sonnet.MODEL,
                    "models",(invalidRoute?List.of("us-east-1"):Sonnet.DESTINATIONS).stream().map(arn->map("modelArn",arn)).toList());
                case "bedrock GET /logging/modelinvocations" -> map("loggingConfig",map("textDataDeliveryEnabled",logging));
                case "bedrock-runtime POST /model/"+Sonnet.MODEL+"/converse" -> {
                    calls++; last=parse(body);
                    yield map("stopReason","end_turn","output",map("message",map("content",List.of(map("text",reply)))));
                }
                case "lambda POST /2015-03-31/functions/"+FictionalChat.ARN+"/invocations" -> wrongModel?
                    map("state","answered","model","other","topic","map","reply","A printed map."):
                    FictionalChat.turn(this,TABLE,parse(body),1000);
                default -> throw new AssertionError(service+" "+method+" "+path);
            };
            return new Response(200,Map.of(),bytes(result));
        }
        String watch() { return SonnetWatch.run(this,TABLE,OWNER); }
        String chat(String key,long now) { return str(FictionalChat.turn(this,TABLE,map("operation","chat","topic",key),now),"state"); }
        String probe(Map<String,?> config,boolean run) { return str(Sonnet.check(this,TABLE,run,config,1000),"state"); }
    }
    private static void model(String test) {
        var c=new Cloud();
        String alias="member@example.invalid",password="Aa1!"+token(16);
        var cfg=parse(resource("bedrock.json"));
        cfg.putAll(map("enabled",true,"awsActivation",false));
        switch(test) {
            case "dev_mail.routing" -> {
                eq(Invitations.send(c,alias,password),"test"); eq(c.deliveries,1);
                check(str(obj(c.sent,"Content","Simple","Body","Text"),"Data").contains(password));
            }
            case "dev_mail.block" -> {
                for(String a:List.of("member@elsewhere.example","admin@example.invalid","a@example.invalid\nb@example.invalid"))
                    denied(()->Invitations.send(c,a,password));
                denied(()->Invitations.send(c,alias,"bad"));
                c.verified=false; denied(()->Invitations.send(c,alias,password));
                c.verified=true; c.tagged=false; denied(()->Invitations.send(c,alias,password));
                c.tagged=true; c.duplicateMailbox=true; denied(()->Invitations.send(c,alias,password));
                eq(c.deliveries,0);
            }
            case "dev_sonnet.switch_and_quota" -> {
                eq(c.probe(cfg,false),"ready"); cfg.put("enabled",false); eq(c.probe(cfg,true),"disabled");
                cfg.put("enabled",true);
                for(int quota:List.of(0,99999)) { c.quota=quota; eq(c.probe(cfg,true),"pending"); }
                eq(c.calls,0); eq(c.until,0L);
            }
            case "dev_sonnet.boundaries" -> {
                c.logging=true; eq(c.probe(cfg,true),"logging");
                c.invalidRoute=true; eq(c.probe(cfg,true),"routing");
                c.wrongProfile=true; denied(()->c.probe(cfg,true));
                c.wrongProfile=false; cfg.put("modelId","global.anthropic.claude-sonnet-5-5"); denied(()->c.probe(cfg,true));
                eq(c.calls,0);
            }
            case "dev_sonnet.unexpected_text_withheld" -> { c.reply="unexpected reply"; eq(c.probe(cfg,true),"invalid"); }
            case "dev_sonnet.sdk_and_shared_reservation" -> {
                c.reply="4"; eq(c.probe(cfg,true),"passed"); eq(c.probe(cfg,true),"cooldown"); eq(c.calls,1);
                eq(c.last,map("inferenceConfig",map("maxTokens",64),"messages",List.of(map("role","user","content",List.of(map("text",Sonnet.PROMPT))))));
                c.reply="{\"choice\":1}"; eq(Sonnet.choose(c,"example",2),1);
                for(String bad:List.of("{\"choice\":2}","{\"choice\":false}","{\"choice\":1,\"extra\":1}","{\"choice\":-1}")) {
                    c.reply=bad; denied(()->Sonnet.choose(c,"example",2));
                }
            }
            case "test_sonnet_watch.chat" -> {
                eq(c.chat("map",1000),"pending"); eq(c.calls,0); eq(c.watch(),"verified"); eq(c.chat("map",1001),"cooldown");
                long now=1000;
                var examples=new TreeMap<String,String>();
                for(var entry:FictionalChat.TOPICS.entrySet()) {
                    c.reply="What a lovely "+entry.getValue().word()+"!";
                    eq(c.chat(entry.getKey(),now+=61),"answered");
                    eq(c.last.get("system"),List.of(map("text",FictionalChat.SYSTEM)));
                    var message=rows(c.last.get("messages")).getFirst();
                    examples.put(entry.getKey(),str(rows(message.get("content")).getFirst(),"text"));
                }
                // Pin the exact rendered requests without copying their wording into the tests.
                eq(digest(bytes(List.of(Sonnet.SYSTEM,Sonnet.PROMPT,FictionalChat.SYSTEM,examples))),
                    "8c0a8db32b2bc00712d6b024a73a325f9d206c317f78499316dfd4797e651b17");
                denied(()->DevPrompt.read(DevPrompt.MAP.path,1));
                denied(()->DevPrompt.read(DevPrompt.SELECTION.path,2));
                eq(c.calls,4); c.quota=0; eq(c.chat("map",1400),"pending"); eq(c.calls,4);
            }
            case "test_sonnet_watch.no_caller_text" -> {
                for(var event:List.of(map("operation","chat","topic","map","text","secret"),map("operation","chat","topic","unknown"),
                        map("operation","activate","topic","book"))) denied(()->FictionalChat.turn(c,TABLE,event,1000));
                eq(c.calls,0); eq(c.requests,0);
                for(String text:List.of("Map","<script>map</script>","Call me at 1234567 map","Read map.example","Unrelated text."))
                    denied(()->FictionalChat.checked("map",text));
            }
            case "test_sonnet_watch.wrong_model" -> { c.wrongModel=true; denied(c::watch); check(!c.disabled); }
            case "test_sonnet_watch.pending" -> { c.quota=0; eq(c.watch(),"pending"); eq(c.calls,0); eq(c.deliveries,0); }
            case "test_sonnet_watch.success" -> {
                watchPackage();
                eq(c.watch(),"verified"); eq(c.watch(),"verified"); eq(c.calls,1); eq(c.deliveries,1); check(c.disabled);
                check(Sonnet.cloudEnabled(c,map("awsActivation",true)) && !Sonnet.cloudEnabled(c,map()));
            }
            case "test_sonnet_watch.invalid" -> {
                c.reply="Unrelated reply."; denied(c::watch); eq(c.watch(),"cooldown"); check(!c.disabled && !c.row.containsKey("state"));
            }
            case "test_sonnet_watch.no_repeat_on_delivery_error" -> {
                c.failMail=true; denied(c::watch); c.failMail=false; eq(c.watch(),"verified"); eq(c.calls,1); eq(c.deliveries,1);
            }
            case "test_sonnet_watch.blocked" -> {
                c.logging=true; denied(c::watch); denied(c::watch); eq(c.deliveries,1); eq(c.calls,0); check(!c.disabled);
            }
            case "test_sonnet_watch.route" -> { c.invalidRoute=true; denied(c::watch); eq(c.calls,0); }
            default -> throw new AssertionError("Unknown case");
        }
    }
    /** Double at the AWS protocol boundary, including version and condition checks. */
    static class Local extends DevStore {
        final Map<String,Map<String,Object>> records=new HashMap<>();
        final Map<String,byte[]> objects=new HashMap<>();
        final Map<String,String> latest=new HashMap<>();
        String tag="";
        boolean wrongKey;
        Map<String,?> message;
        Local() { this(new Cloud()); }
        Local(Aws client) { super(client,"project-g-synthetic-dev-Records-Test",BUCKET,"arn:aws:kms:"+REGION+":"+ACCOUNT+":key/test",Map.of()); }
        @Override String put(String key,byte[] data) {
            String version=token(8); latest.put(key,version); objects.put(key+"#"+version,data.clone()); return version;
        }
        @Override byte[] read(String key,String version) {
            require(!wrongKey); return Objects.requireNonNull(objects.get(key+"#"+(version==null?latest.get(key):version))).clone();
        }
        @Override String scanStatus(String id,String version) { return tag; }
        @Override void enqueue(String kind,Map<String,?> msg) { message=msg; }
        @Override Map<String,Object> db(String op,Map<String,?> args) {
            if(args.containsKey("TableName")) eq(args.get("TableName"),table);
            switch(op) {
                case "PutItem" -> {
                    var data=item(args.get("Item"));
                    if(args.get("ConditionExpression").equals("attribute_not_exists(id)")) check(!records.containsKey(str(data,"id")));
                    else {
                        var current=records.get(str(data,"id"));
                        var values=item(args.get("ExpressionAttributeValues"));
                        eq(current.get("seq"),values.get(":prior")); eq(current.get("desk"),values.get(":d"));
                    }
                    records.put(str(data,"id"),data);
                }
                case "GetItem" -> {
                    eq(args.get("ConsistentRead"),true);
                    var record=records.get(item(args.get("Key")).get("id"));
                    return record==null?map():map("Item",attributes(record));
                }
                case "UpdateItem" -> {
                    var row=records.get(item(args.get("Key")).get("id"));
                    var values=item(args.get("ExpressionAttributeValues")); var names=obj(args,"ExpressionAttributeNames");
                    String guard=str(args,"ConditionExpression");
                    var condition=Pattern.compile("(#?\\w+)=(:\\w+)").matcher(guard);
                    while(condition.find()) {
                        var key=names.getOrDefault(condition.group(1),condition.group(1));
                        if(guard.contains(" OR ") && key.equals("status")) check(Set.of("SCAN","QUEUED").contains(row.get(key)));
                        else eq(row.get(key),values.get(condition.group(2)));
                    }
                    for(String assignment:str(args,"UpdateExpression").substring(4).split(", ")) {
                        var pair=assignment.split("=");
                        row.put((String)names.getOrDefault(pair[0],pair[0]),values.get(pair[1]));
                    }
                }
                case "TransactWriteItems" -> {
                    var items=rows(args.get("TransactItems")); eq(items.size(),2);
                    for(var operation:items) operation.forEach((k,v)->db(k+"Item",obj(v)));
                }
                case "Scan" -> {
                    String desk=str(item(args.get("ExpressionAttributeValues")),":d");
                    return map("Items",records.values().stream().filter(r->desk.equals(r.get("desk"))).map(Dev::attributes).toList());
                }
                case "Query" -> {
                    eq(args.get("IndexName"),"Timeline");
                    return map("Items",records.values().stream().filter(r->"approved".equals(r.get("timeline")))
                        .map(r->attributes(map("id",r.get("id")))).toList());
                }
                case "BatchGetItem" -> {
                    var query=obj(args,"RequestItems",table); eq(query.get("ConsistentRead"),true);
                    return map("Responses",map(table,rows(query.get("Keys")).stream().map(k->attributes(records.get(item(k).get("id")))).toList()));
                }
                default -> throw new AssertionError(op);
            }
            return map();
        }
    }
    static String sha(String name) {
        return Media.FIXTURES.entrySet().stream().filter(e->e.getValue().equals(name)).findFirst().orElseThrow().getKey();
    }
    static void work(Local store,Map<String,Object> r) {
        store.tag="NO_THREATS_FOUND";
        Pipeline.route(store,str(r,"id"),str(r,"version"));
        eq(store.message,map("id",r.get("id"),"version",r.get("version")));
        eq(Pipeline.work(store,"text",store.message),"review");
        eq(Pipeline.work(store,"text",store.message),"duplicate");
    }
    static List<String> pages(Media.Result result) {
        String pdf=new String(result.files().get("copy.pdf"),ISO_8859_1);
        check(pdf.startsWith("%PDF-1.4") && pdf.endsWith("%%EOF\n"));
        int xref=Integer.parseInt(pdf.substring(pdf.lastIndexOf("startxref\n")+10).split("\n")[0]);
        String[] rows=pdf.substring(xref).split("\n");
        int count=Integer.parseInt(rows[1].split(" ")[1]);
        var objects=new HashMap<Integer,String>();
        for(int i=1;i<count;i++) {
            int offset=Integer.parseInt(rows[i+2].split(" ")[0]);
            String body=pdf.substring(offset,pdf.indexOf("endobj",offset));
            check(body.startsWith(i+" 0 obj")); objects.put(i,body);
        }
        var out=new ArrayList<String>();
        for(int i=1;i<count;i++) {
            var matcher=Pattern.compile("/Type /Page .*?/Contents (\\d+) 0 R").matcher(objects.get(i));
            if(matcher.find()) out.add(objects.get(Integer.valueOf(matcher.group(1))));
        }
        check(!out.isEmpty()); return out;
    }
    static void processing(String test) {
        var store=new Local();
        var data=Media.sample(sha("note.txt"));
        var r=Pipeline.intake(store,data,"Legal Document",List.of("Medical","Divorce"),"SELF","A fictional review item.","2026-12-30",List.of(),null);
        String id=str(r,"id"),version=str(r,"version");
        switch(test) {
            case "processing.approval" -> {
                work(store,r);
                check(Pipeline.lookup(store,"guest",FRIEND,true,null,null,null,null).isEmpty());
                denied(()->Pipeline.review(store,id,version,List.of(map("account","guest","role",PROVIDER)),"Admin",""));
                String asset=Pipeline.review(store,id,version,List.of(map("account","guest","role",FRIEND)),"Admin","Reviewed.");
                check(asset.length()==8 && !asset.equals(id));
                eq(Pipeline.lookup(store,"guest",FRIEND,true,null,null,null,null).getFirst().get("id"),asset);
                check(Pipeline.lookup(store,"guest",PROVIDER,true,null,null,null,null).isEmpty());
                check(Pipeline.lookup(store,"guest",FRIEND,true,null,null,"2026-12-31",null).isEmpty());
                check(Pipeline.lookup(store,"other",FRIEND,true,null,null,null,null).isEmpty());
                denied(()->Pipeline.lookup(store,"guest",FRIEND,false,null,null,null,null));
                denied(()->Pipeline.review(store,id,version,List.of(),"Admin",""));
                eq(((List<?>)store.get(asset).get("pageUIDs")).size(),1);
                store.records.get(asset).put("grants",List.of());
                check(Pipeline.lookup(store,"guest",FRIEND,true,null,null,null,null).isEmpty());
            }
            case "processing.workstation" -> {
                var desk=new Desk(store,"suite"); var other=new Desk(store,"different");
                String job=desk.intake(digest(data));
                eq(desk.poll(job).get("status"),"SCAN"); check(desk.index(FRIEND).isEmpty()); denied(()->other.poll(job));
                store.tag="THREATS_FOUND"; eq(desk.poll(job).get("status"),"QUARANTINED");
                work(store,desk.get(job)); desk.decide(job,"defer"); eq(desk.hydrate().get("records"),List.of());
                var record=map("title","Synthetic","seq",0,"matters",List.of("Medical","Divorce"),"category","Legal Document",
                    "created","2026-12-30","event","","reporter",map("key","00000000"),"description","Fictional test.",
                    "people",List.of(),"roles",List.of(PROVIDER),"approval",map("job",job,"comment","Synthetic approval"),
                    "file",map("name","note.txt","fixture",digest(data)));
                denied(()->desk.save(record,"Admin",job)); record.put("roles",List.of(FRIEND));
                var a=desk.save(record,"Admin",job); String asset=str(a,"id");
                eq(desk.index(FRIEND),map(asset,0)); check(other.index(FRIEND).isEmpty() && desk.index(PROVIDER).isEmpty());
                denied(()->desk.save(record,"Admin",job)); check(!desk.inline(asset,0,FRIEND,0).isEmpty());
                a.put("seq",1); a.put("deleted",a.remove("file")); var deleted=desk.save(a,"Admin",null);
                check(desk.index(FRIEND).isEmpty()); denied(()->desk.inline(asset,1,FRIEND,0));
                deleted.put("seq",2); deleted.put("file",deleted.remove("deleted")); desk.save(deleted,"Admin",null);
                eq(desk.index(FRIEND),map(asset,2)); eq(rows(desk.hydrate().get("records")).size(),3);
            }
            case "processing.scan" -> {
                objectBoundary();
                for(String v:List.of("","THREATS_FOUND","UNSUPPORTED","ACCESS_DENIED","FAILED")) {
                    store.tag=v; denied(()->Pipeline.route(store,id,version));
                }
                store.tag="NO_THREATS_FOUND"; denied(()->Pipeline.route(store,id,"old")); store.wrongKey=true;
                denied(()->Pipeline.route(store,id,version));
            }
            case "processing.misroute" -> {
                work(store,r); denied(()->Pipeline.work(store,"audio",r));
                denied(()->Pipeline.intake(store,"not allowlisted".getBytes(UTF_8),"Medical Record",List.of("Medical"),"self","A sample.","",List.of(),null));
                denied(()->Media.detect(new byte[]{0,1}));
                var bad=map("messageId","m1","eventSourceARN","wrong","body",Json.stringify(store.message));
                var good=map("messageId","m2","eventSourceARN","allowed","body",Json.stringify(store.message));
                eq(Pipeline.handle(store,"text","allowed",map("Records",List.of(bad,good))),map("batchItemFailures",List.of(map("itemIdentifier","m1"))));
            }
            case "processing.render" -> {
                for(var entry:Media.FIXTURES.entrySet()) {
                    byte[] source=Media.sample(entry.getKey()); eq(digest(source),entry.getKey());
                    String kind=Media.detect(source);
                    var draft=Media.process(kind,source,r);
                    eq(draft.metadata().get("pageUIDs"),List.of()); check(pages(draft).getFirst().contains("DRAFT"));
                    var copy=new LinkedHashMap<>(r); copy.putAll(map("draft",false,"id","ABCDEF01"));
                    var result=Media.process(kind,source,copy); var pages=pages(result);
                    var uids=(List<?>)result.metadata().get("pageUIDs"); eq(uids.size(),pages.size());
                    for(int i=0;i<pages.size();i++) check(pages.get(i).contains((String)uids.get(i)) && pages.get(i).contains("DO NOT SHARE OR REDISTRIBUTE"));
                    if(kind.equals("video")) {
                        eq(Speech.extract(source)!=null,entry.getValue().equals("dialogue.mp4"));
                        check(Media.clean(result.files().get("poster.jpg")).getWidth()==480);
                    }
                    if(entry.getValue().equals("Fictional-Record.pdf")) check(result.metadata().get("pages").toString().contains("silver lantern"));
                    if(kind.equals("image")) check(Media.clean(result.files().get("display.png")).getWidth()>0);
                }
                for(var kind:TYPES) {
                    check(!Pipeline.selfTest(store,kind).isEmpty());
                    // No store available. A deployment check must never write or start transcription.
                    check(Pipeline.handle(null,kind,null,Map.of("deploymentCheck",true))
                        .equals(Map.of("kind",kind,"fixtures",kind.equals("image")?1:2)));
                }
            }
            case "processing.pagination" -> {
                r.put("draft",false);
                var result=Media.process("text","Hello\n".repeat(100).getBytes(UTF_8),r);
                var ids=(List<?>)result.metadata().get("pageUIDs"); eq(new HashSet<>(ids).size(),3);
                eq(pages(result).size(),3); eq(ids.getFirst(),Media.uid(r,1));
                r.put("seq",1); check(!ids.getFirst().equals(Media.uid(r,1)));
            }
            case "processing.limits" -> {
                for(Object n:Arrays.asList(0,-1,20_000_000_001L,true,1.5,null)) check(!Media.validSize(n));
                for(Object n:List.of(1,19_999_999_999L,20_000_000_000L)) check(Media.validSize(n));
            }
            case "processing.silent" -> {
                eq(Speech.turns(map("results",map("speaker_labels",null,"items",List.of()))),List.of());
                store.tag="NO_THREATS_FOUND";
                var audio=Pipeline.intake(store,Media.sample(sha("signal.wav")),"Medical Record",List.of("Medical"),"SELF","Demo","",List.of(),null);
                String key=str(audio,"id"); Pipeline.route(store,key,str(audio,"version"));
                eq(Pipeline.work(store,"audio",store.message),"transcribing");
                String name=str(((Cloud)store.aws).last,"TranscriptionJobName"),prefix=str(store.get(key),"prefixKey");
                var item=map("type","pronunciation","start_time","0","end_time","1","speaker_label","spk_0","alternatives",List.of(map("content","Hello")));
                var punctuation=map("type","punctuation","alternatives",List.of(map("content",".")));
                store.put(prefix+"transcript.json",bytes(map("jobName",name,"results",map("items",List.of(item,punctuation)))));
                eq(Speech.complete(store,"audio",map("TranscriptionJobName",name)).get("turns"),1);
                eq(store.get(key).get("status"),"REVIEW");
                var turn=rows(parse(store.read(prefix+"speakers.json",null)).get("turns")).getFirst();
                eq(turn.get("speaker"),"Speaker 1"); eq(turn.get("text"),"Hello.");
            }
            default -> throw new AssertionError("Unknown case");
        }
    }
    static final List<String> IDS=List.of(
        "dev_mail.routing","dev_mail.block","dev_sonnet.switch_and_quota","dev_sonnet.boundaries",
        "dev_sonnet.unexpected_text_withheld","dev_sonnet.sdk_and_shared_reservation",
        "test_sonnet_watch.chat","test_sonnet_watch.no_caller_text","test_sonnet_watch.wrong_model",
        "test_sonnet_watch.pending","test_sonnet_watch.success","test_sonnet_watch.invalid",
        "test_sonnet_watch.no_repeat_on_delivery_error","test_sonnet_watch.blocked","test_sonnet_watch.route",
        "processing.approval","processing.workstation","processing.scan","processing.misroute",
        "processing.render","processing.pagination","processing.limits","processing.silent");
    public static void main(String[] args) {
        require(args.length==1);
        boolean ran=false;
        for(String id:IDS) if(args[0].equals("all") || id.equals(args[0]) || id.startsWith(args[0]+".")) {
            if(id.startsWith("processing.")) processing(id); else model(id);
            System.out.println("PASS "+id); ran=true;
        }
        require(ran);
    }
}
