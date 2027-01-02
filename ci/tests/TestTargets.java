import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import javax.net.ssl.SSLSession;

final class TestTargets extends TestRelease {
    private static final String OWNER = "000000000000", BUCKET = "site", KMS = "arn:aws:kms:ca-central-1:"+OWNER+":key/test";
    private static final String ARN = "arn:aws:lambda:ca-central-1:"+OWNER+":function:project-gee-web-prod-switch:12";
    private static Path synthetic;
    private static final String STACK = "arn:aws:cloudformation:ca-central-1:"+OWNER+":stack/";
    private static final String PATIENT_ID = STACK+ReleaseCloud.PATIENT+"/one";
    private static final String TEMPLATE = readTemplate("gee-com/Site.yml");
    private static final String OLD = pageKey(bytes("prior")), TOKEN = "GeeWeb-"+"a".repeat(32);
    private static final Map<String,String> ENV = Map.of("PATIENT_STACK",PATIENT_ID,"BUCKET",BUCKET,"OWNER",OWNER,
            "KEY_ARN",KMS,"STACK_ROLE","","AWS_LAMBDA_FUNCTION_VERSION","12");

    private static String readTemplate(String name) {
        try { return Files.readString(ROOT.resolve("outputs/AWS").resolve(name)); } catch (Exception e) { throw new AssertionError(e); }
    }
    /** All service calls terminate here, including Aws.request via exchange. */
    private static final class Transport extends Aws {
        String operation, method, path;
        Map<String,?> arguments;
        Map<String,String> headers, query;
        Map<String,Object> result=Map.of();
        Response response;
        byte[] body;
        int failure;
        String block, versioning;
        @Override public Map<String,Object> call(String service,String op,Map<String,?> args) {
            ok(service.equals(op.equals("GetCallerIdentity")?"sts":"cloudformation"));
            operation=op;
            arguments=args;
            return result;
        }
        @Override public Response exchange(String service,String verb,String uri,Map<String,String> params,
                                           Map<String,String> fields,byte[] payload) {
            ok(service.equals(verb.equals("POST")?"lambda":"s3"));
            method=verb;
            path=uri;
            query=params;
            headers=fields;
            body=payload;
            if (failure!=0) throw new Failure("Synthetic",failure);
            if (uri.equals("/"+BUCKET)) {
                ok(verb.equals("GET") && fields.equals(Map.of("x-amz-expected-bucket-owner",OWNER)));
                String xml=switch (params.keySet().iterator().next()) {
                    case "publicAccessBlock" -> block;
                    case "versioning" -> versioning;
                    default -> throw new AssertionError();
                };
                return new Response(200,Map.of(),bytes(xml));
            }
            return Objects.requireNonNull(response);
        }
    }

    private static void stackCalls() throws Exception {
        var transport=new Transport();
        var cloud=new ReleaseCloud(transport) {
            int pauses;
            @Override void pause() { pauses++; }
        };
        for (var account : List.of("invalid",OWNER)) {
            transport.result=Map.of("Account",account);
            reject(cloud::account,"Unexpected AWS account");
            ok(transport.operation.equals("GetCallerIdentity") && transport.arguments.isEmpty());
        }
        ok(ReleaseCloud.verifyAccount(OWNER,digest(bytes(OWNER))).equals(OWNER));
        var row=new HashMap<String,Object>(Map.of("StackId",PATIENT_ID,"StackStatus","CREATE_COMPLETE","CreationTime","t0"));
        transport.result=Map.of("Stacks",List.of(row));
        var created=cloud.stack(PATIENT_ID);
        ok(created.equals(new ReleaseCloud.Stack(PATIENT_ID,"t0","",Map.of(),Map.of())));
        ok(transport.operation.equals("DescribeStacks") && transport.arguments.equals(Map.of("StackName",PATIENT_ID)));
        var param=Map.of("ParameterKey","Website","ParameterValue",BUCKET);
        row.putAll(Map.of("LastUpdatedTime","t1","RoleARN","role","StackStatus","UPDATE_COMPLETE",
                "Parameters",List.of(param),"Outputs",List.of(Map.of("OutputKey","Gateway","OutputValue","gw"))));
        ok(cloud.stack(PATIENT_ID).equals(new ReleaseCloud.Stack(PATIENT_ID,"t1","role",
                Map.of("Website",BUCKET),Map.of("Gateway","gw"))));
        row.put("Parameters",List.of(param,param));
        reject(() -> cloud.stack(PATIENT_ID),"Duplicate stack");
        cloud.await(PATIENT_ID);
        for (var state : List.of("UPDATE_IN_PROGRESS","UPDATE_COMPLETE_CLEANUP_IN_PROGRESS")) {
            row.put("StackStatus",state);
            cloud.pauses=0;
            reject(() -> cloud.await(PATIENT_ID),"did not complete");
            ok(cloud.pauses==150);
        }
        row.put("StackStatus","UPDATE_FAILED");
        reject(() -> cloud.await(PATIENT_ID),"not accepted");
        reject(() -> cloud.stack(PATIENT_ID),"not ready");
        transport.result=Map.of("Stacks",List.of());
        reject(() -> cloud.describe(PATIENT_ID),"Unexpected stack selection");
        transport.result=Map.of("TemplateBody",TEMPLATE);
        ok(cloud.template(PATIENT_ID).equals(TEMPLATE) && transport.operation.equals("GetTemplate"));
        ok(transport.arguments.equals(Map.of("StackName",PATIENT_ID,"TemplateStage","Original")));
        transport.result=Map.of("StackId",PATIENT_ID);
        cloud.updatePage(PATIENT_ID,OLD,TOKEN,ReleaseCloud.PARAMETERS);
        ok(transport.operation.equals("UpdateStack") && transport.arguments.get("UsePreviousTemplate").equals(true)
                && transport.arguments.get("ClientRequestToken").equals(TOKEN));
        var parameters=list(transport.arguments.get("Parameters"));
        ok(parameters.size()==ReleaseCloud.PARAMETERS.size());
        for (String key : ReleaseCloud.PARAMETERS)
            ok(parameters.contains(key.equals("PageKey")?Map.of("ParameterKey",key,"ParameterValue",OLD)
                    :Map.of("ParameterKey",key,"UsePreviousValue",true)));
        cloud.updatePage(PATIENT_ID,OLD,TOKEN,ReleaseCloud.INLINE);
        ok(list(transport.arguments.get("Parameters")).size()==6);
        ok(ReleaseCloud.reviewedSite(ReleaseCloud.INLINE,ReleaseCloud.INLINE_HASH,"other"));
        ok(!ReleaseCloud.reviewedSite(ReleaseCloud.INLINE,"other","other"));
        ok(!ReleaseCloud.reviewedSite(ReleaseCloud.PARAMETERS,ReleaseCloud.INLINE_HASH,"other"));
        transport.result=Map.of("StackId","other");
        reject(() -> cloud.updatePage(PATIENT_ID,OLD,TOKEN,ReleaseCloud.PARAMETERS),"Unexpected stack update");
        var event=Map.of("PhysicalResourceId",PATIENT_ID,"ResourceType","AWS::CloudFormation::Stack",
                "ResourceStatus","UPDATE_COMPLETE","ClientRequestToken",TOKEN);
        var events=new ArrayList<Map<String,String>>();
        for (String key : List.of("PhysicalResourceId","ResourceType","ResourceStatus"))
            events.add(changed(event,key,"other"));
        transport.result=Map.of("StackEvents",events);
        reject(() -> cloud.latestToken(PATIENT_ID),"ownership");
        events.add(event);
        ok(cloud.latestToken(PATIENT_ID).equals(TOKEN) && transport.operation.equals("DescribeStackEvents"));
        transport.response=new Aws.Response(200,Map.of(),bytes("{}"));
        ok(cloud.invoke(ARN,Map.of("token",TOKEN))==transport.response);
        ok(transport.path.equals("/2015-03-31/functions/"+ARN+"/invocations")
                && transport.headers.get("x-amz-invocation-type").equals("RequestResponse")
                && Json.parse(text(transport.body)).equals(Map.of("token",TOKEN)));
    }

    private static void storageCalls() throws Exception {
        var transport=new Transport();
        var cloud=new ReleaseCloud(transport);
        String shield="<config>\n<BlockPublicAcls>true</BlockPublicAcls><IgnorePublicAcls>true</IgnorePublicAcls>"
                +"<BlockPublicPolicy>true</BlockPublicPolicy><RestrictPublicBuckets>true</RestrictPublicBuckets></config>";
        transport.block=shield;
        transport.versioning="<config><Status>Enabled</Status></config>";
        cloud.storage(BUCKET,OWNER);
        ok(transport.query.equals(Map.of("versioning","")));
        for (var bad : List.of("<config/>",shield.replaceFirst("true","false"))) {
            transport.block=bad;
            reject(() -> cloud.storage(BUCKET,OWNER),"Storage requires");
        }
        transport.block=shield.replace("</config>","<BlockPublicAcls>true</BlockPublicAcls></config>");
        reject(() -> cloud.storage(BUCKET,OWNER),"Duplicate storage");
        transport.block=shield;
        transport.versioning="<config><Status>Suspended</Status></config>";
        reject(() -> cloud.storage(BUCKET,OWNER),"Storage requires");
        var data=bytes("old");
        var valid=new Cloud().record(data,"v1",Map.of("content-type","text/html"));
        transport.response=valid;
        ok(cloud.get(BUCKET,OLD,OWNER)==valid && transport.path.equals("/"+BUCKET+"/"+OLD)
                && transport.method.equals("GET") && transport.headers.equals(Map.of("x-amz-expected-bucket-owner",OWNER)));
        for (var bad : List.of(new Aws.Response(404,valid.headers(),data),new Aws.Response(200,valid.headers(),new byte[0]),
                new Aws.Response(200,valid.headers(),new byte[6_000_001]),
                new Aws.Response(200,changed(valid.headers(),"x-amz-version-id"," "),data)))
            reject(() -> ReleaseCloud.verifyObject(bad,"text/html",KMS),"Unexpected website object");
        for (String field : List.of("x-amz-version-id","content-type")) {
            var headers=new HashMap<>(valid.headers());
            headers.remove(field);
            reject(() -> ReleaseCloud.verifyObject(new Aws.Response(200,headers,data),"text/html",KMS),"Unexpected website object");
        }
        ok(cloud.put(BUCKET,OLD,OWNER,data,Map.of(),KMS,"etag").equals("v1"));
        ok(transport.method.equals("PUT") && transport.headers.get("if-match").equals("etag")
                && !transport.headers.containsKey("if-none-match") && transport.headers.get("x-amz-server-side-encryption").equals("aws:kms")
                && transport.headers.get("x-amz-server-side-encryption-aws-kms-key-id").equals(KMS)
                && transport.headers.get("x-amz-checksum-sha256").equals(Base64.getEncoder().encodeToString(hash(data))));
        for (var headers : List.of(Map.<String,String>of(),Map.of("x-amz-version-id"," "),Map.of("x-amz-version-id","null"))) {
            transport.response=new Aws.Response(200,headers,new byte[0]);
            reject(() -> cloud.put(BUCKET,OLD,OWNER,data,Map.of(),KMS,null),"Missing object version");
        }
        transport.response=new Aws.Response(200,Map.of(),new byte[0]);
        ok(cloud.put(BUCKET,OLD,OWNER,data,Map.of(),null,null)==null);
        ok(transport.headers.get("if-none-match").equals("*") && !transport.headers.containsKey("if-match")
                && transport.headers.get("x-amz-server-side-encryption").equals("AES256")
                && !transport.headers.containsKey("x-amz-server-side-encryption-aws-kms-key-id"));
        transport.failure=412;
        ok(cloud.put(BUCKET,OLD,OWNER,data,Map.of(),KMS,null)==null);
        reject(() -> cloud.put(BUCKET,OLD,OWNER,data,Map.of(),KMS,"etag"),"412");
        transport.failure=403;
        reject(() -> cloud.put(BUCKET,OLD,OWNER,data,Map.of(),KMS,null),"403");
    }
    private static class Cloud extends ReleaseCloud {
        final Map<String,String> params = new HashMap<>();
        final Map<String,Aws.Response> objects = new HashMap<>();
        final List<String> changes = new ArrayList<>();
        String latest="", fail="", lost="";
        int switches, checks, reads, previews;
        Cloud() {
            super(null);
            PARAMETERS.forEach(k -> params.put(k,"x"));
            params.putAll(Map.of("Website",BUCKET,"KeyArn",KMS,"PageKey",OLD));
            MIME.forEach((name,mime) -> objects.put(name.equals(PAGE)?OLD:name,
                    record(bytes("prior"),"initial",Map.of("content-type",mime,"x-amz-meta-prior","1","cache-control","no-store"))));
        }
        private Aws.Response record(byte[] data,String version,Map<String,String> input) {
            var h = new HashMap<>(input);
            h.putAll(Map.of("x-amz-version-id",version,"etag","etag-"+version,"content-length",""+data.length,
                    "x-amz-server-side-encryption","aws:kms","x-amz-server-side-encryption-aws-kms-key-id",KMS));
            return new Aws.Response(200,h,data);
        }
        @Override String account() { return OWNER; }
        @Override Stack stack(String name) {
            if (name.equals(PATIENT_ID)) name=PATIENT;
            String stamp=fail.equals("concurrent") && ++checks>1?"changed":"initial";
            var p = switch(name) {
                case PATIENT -> Map.copyOf(params);
                case ANSWERS -> Map.of("Gateway",fail.equals("gateway")?"other":"gateway");
                case FOUNDER -> Map.<String,String>of();
                default -> throw new AssertionError();
            };
            var o = switch(name) {
                case PATIENT -> Map.of("Gateway","gateway");
                case ANSWERS -> Map.of("Revision",fail.equals("revision")?"other":ANSWER);
                case FOUNDER -> Map.of("Bucket",BUCKET,"KeyArn",KMS);
                default -> throw new AssertionError();
            };
            return new Stack(fail.equals("id")?"other":STACK+name+"/one",stamp,fail.equals("role")?"other":"",p,o);
        }
        @Override String template(String id) {
            if (fail.equals("template")) return TEMPLATE+"\n";
            return id.startsWith(STACK+PATIENT+"/")?TEMPLATE:"synthetic handoff";
        }
        @Override void storage(String bucket, String owner) {
            ok(bucket.equals(BUCKET) && owner.equals(OWNER));
            require(!fail.equals("public"),"Unexpected access.");
        }
        @Override Aws.Response get(String bucket,String key,String owner) {
            reads++;
            ok(bucket.equals(BUCKET) && owner.equals(OWNER));
            return objects.get(key);
        }
        @Override String put(String bucket,String key,String owner,byte[] data,Map<String,String> h,String kms,String etag) {
            ok(bucket.equals(BUCKET) && owner.equals(OWNER) && kms.equals(KMS));
            if (key.startsWith("gee-com/")) {
                ok(etag==null && key.equals(pageKey(data)));
                if (objects.containsKey(key)) return null;
            } else ok(etag.equals(objects.get(key).header("etag")));
            changes.add(key);
            String version = "v"+changes.size();
            objects.put(key,record(data,version,h));
            if (lost.equals(key)) { lost=""; throw new IllegalStateException("Lost response"); }
            return version;
        }
        @Override void updatePage(String id, String key, String token, Set<String> fields) {
            ok(fields.equals(params.keySet()));
            ok(id.equals(PATIENT_ID) && key.equals(pageKey(objects.get(key).body())));
            params.put("PageKey",key);
            switches++;
            latest=token;
            changes.add("switch");
        }
        @Override Aws.Response invoke(String arn, Map<String,String> request) {
            ok(ARN.equals(arn));
            if (fail.equals("invoke")) return new Aws.Response(202,Map.of(),new byte[0]);
            var receipt=PageSwitch.switchPage(new HashMap<>(request),ENV,digest(bytes(TEMPLATE)),this);
            return new Aws.Response(200,Map.of("x-amz-executed-version","12"),
                    bytes(fail.equals("receipt") && switches==1?"{}":Json.stringify(receipt)));
        }
        @Override void await(String id) { if (fail.equals("other")) latest="other"; }
        @Override String latestToken(String id) { return latest; }
        void preview(Map<String,byte[]> files,String answer) {
            previews++;
            if (fail.equals("race")) {
                latest="other";
                objects.put("index.html",record(bytes("prior"),"newer",Map.of("content-type","text/html")));
                throw new IllegalStateException();
            }
            require(!fail.equals("probe"),"Preview failed.");
        }
        SiteTargets targets(Map<String,byte[]> files) {
            return new SiteTargets(this,new SitePackage.Candidate(files,ANSWER),SHA,ARN,synthetic);
        }
        void publish(Map<String,byte[]> files) throws Exception {
            var plan = targets(files).inspect();
            targets(files).apply(plan,this::preview);
        }
    }

    private static void policy() throws Exception {
        String access=Files.readString(ROOT.resolve("ci/production-access.yml"));
        ok(access.contains("Runtime: java21") && access.contains("Handler: PageSwitch::handleRequest")
                && access.contains("S3ObjectVersion: !Ref SwitchVersion") && !access.contains("ZipFile:"));
        String role=access.split("\n  ReleaseRole:\n")[1];
        for (String token : List.of("token.actions.githubusercontent.com:environment: prod",
                "token.actions.githubusercontent.com:ref: refs/heads/main",
                "token.actions.githubusercontent.com:workflow: 'Release Project Gee website'",
                "repo:Project-Gee-MH-Advocacy@375974457/GeeBackendService@1520090859:environment:prod",
                "s3:if-none-match: '*'","Resource: !Ref SwitchVersion4"))
            ok(role.contains(token));
        ok(!role.contains("Founder") && !role.contains("Action: iam:") && !role.contains("UpdateStack"));
        var actions = new TreeSet<String>();
        var match = Pattern.compile("(?m)^ +Action: (.+)$").matcher(role);
        while (match.find())
            for (var action : match.group(1).replace("[","").replace("]","").split(",")) actions.add(action.strip());
        ok(actions.equals(Set.of("sts:AssumeRoleWithWebIdentity","cloudformation:DescribeStacks","cloudformation:GetTemplate",
                "cloudformation:DescribeStackEvents","lambda:InvokeFunction","s3:GetBucketPublicAccessBlock","s3:GetBucketVersioning",
                "s3:GetObject","s3:PutObject","kms:Decrypt","kms:GenerateDataKey")));
        var params = new TreeSet<String>();
        var fields = Pattern.compile("(?m)^  (\\w+):").matcher(TEMPLATE.split("Resources:")[0]);
        while (fields.find()) params.add(fields.group(1));
        ok(params.equals(ReleaseCloud.PARAMETERS));
    }
    private static void switchTests() throws Exception {
        var line="const catalog={}";
        ok(SiteTargets.catalogue(bytes(line+SitePackage.ESSAY+line)).equals(line));
        reject(() -> SiteTargets.catalogue(bytes(line)));
        reject(() -> SiteTargets.catalogue(bytes(line+SitePackage.ESSAY)));
        reject(() -> SiteTargets.catalogue(bytes(line+SitePackage.ESSAY+line+" ")));
        String target=pageKey(bytes("synthetic"));
        var request=Map.<String,Object>of("stack_id",PATIENT_ID,"previous_key",OLD,"page_key",target,"token",TOKEN);
        String expected=digest(bytes(TEMPLATE));
        var c = new Cloud();
        for (var key : request.keySet()) {
            reject(() -> PageSwitch.switchPage(changed(request,key,null),ENV,expected,c));
            var missing = new HashMap<>(request);
            missing.remove(key);
            reject(() -> PageSwitch.switchPage(missing,ENV,expected,c));
        }
        for (var change : List.of(Map.entry("stack_id","other"),Map.entry("previous_key",target),Map.entry("token","invalid"),
                Map.entry("previous_key","bad"),Map.entry("previous_key",pageKey(bytes("another"))),
                Map.entry("token",TOKEN+"-extra"),Map.entry("TemplateBody","other"),Map.entry("RoleARN","other"),
                Map.entry("page_key",OLD),Map.entry("page_key","../index.html"),Map.entry("page_key",target+"\n")))
            reject(() -> PageSwitch.switchPage(changed(request,change.getKey(),change.getValue()),ENV,expected,c));
        for (String version : List.of("$LATEST","0","01","test"))
            reject(() -> PageSwitch.switchPage(request,changed(ENV,"AWS_LAMBDA_FUNCTION_VERSION",version),expected,c));
        for (String failure : List.of("id","role","template")) {
            c.fail=failure;
            reject(() -> PageSwitch.switchPage(request,ENV,expected,c));
        }
        c.fail="";
        for (var key : List.of("BUCKET","KEY_ARN"))
            reject(() -> PageSwitch.switchPage(request,changed(ENV,key,"different"),expected,c),"Page stack changed");
        for (String key : List.of("Website","KeyArn","PageKey","Daily")) {
            var value=c.params.remove(key);
            reject(() -> PageSwitch.switchPage(request,ENV,expected,c));
            c.params.put(key,value);
        }
        ok(c.reads==0 && c.switches==0);
        var valid=c.record(bytes("synthetic"),"test",Map.of("content-type","text/html; charset=utf-8"));
        for (var key : List.of("content-type","x-amz-version-id","content-length","content-encoding",
                "x-amz-server-side-encryption","x-amz-server-side-encryption-aws-kms-key-id")) {
            c.objects.put(target,new Aws.Response(200,changed(valid.headers(),key,"null"),valid.body()));
            reject(() -> PageSwitch.switchPage(request,ENV,expected,c));
        }
        c.objects.put(target,c.record(bytes("different"),"test",Map.of("content-type","text/html")));
        reject(() -> PageSwitch.switchPage(request,ENV,expected,c),"Page or stack changed");
        c.objects.put(target,valid);
        c.fail="concurrent";
        reject(() -> PageSwitch.switchPage(request,ENV,expected,c));
        ok(c.switches==0);
        c.fail="";
        String packagedHash=PageSwitch.readTemplateHash(new ByteArrayInputStream(bytes(expected+"\n")));
        ok(packagedHash.equals(expected));
        ok(PageSwitch.switchPage(request,ENV,packagedHash,c)
                .equals(Map.of("accepted",true,"token",TOKEN,"stack_id",PATIENT_ID)));
        ok(PageSwitch.switchPage(Map.of("stack_id",PATIENT_ID,"previous_key",target,"page_key",OLD,"token",TOKEN+"-restore"),
                ENV,expected,c).get("token").equals(TOKEN+"-restore"));

        var good=Map.of("x-amz-executed-version","12");
        String json=Json.stringify(Map.of("accepted",true,"token",TOKEN,"stack_id",PATIENT_ID));
        SiteTargets.checkReceipt(new Aws.Response(200,good,bytes(json)),ARN,PATIENT_ID,TOKEN);
        for (String wrong : List.of("[]","null","{","x".repeat(2049),json.replace("true","1"),json.replace("true","false"),
                json.replace(TOKEN,"other"),json.replace(PATIENT_ID,"other"),"{\"token\":\"other\","+json.substring(1),
                "{\"extra\":1,"+json.substring(1)))
            reject(() -> SiteTargets.checkReceipt(new Aws.Response(200,good,bytes(wrong)),ARN,PATIENT_ID,TOKEN));
        for (var invalid : List.of(new Aws.Response(202,good,bytes(json)),new Aws.Response(200,good,null),
                new Aws.Response(200,Map.of("x-amz-executed-version","11"),bytes(json)),
                new Aws.Response(200,changed(good,"x-amz-function-error","Unhandled"),bytes(json))))
            reject(() -> SiteTargets.checkReceipt(invalid,ARN,PATIENT_ID,TOKEN));
    }
    private static void retryTests(Map<String,byte[]> files) throws Exception {
        var headers=Map.of("x-amz-executed-version","12","x-amz-function-error","Unhandled");
        var trace=List.of("Aws.exchange(Aws.java:165)","Aws.request(Aws.java:169)","Aws.call(Aws.java:205)",
                "ReleaseCloud.describe(ReleaseCloud.java:51)","ReleaseCloud.stack(ReleaseCloud.java:56)",
                "PageSwitch.switchPage(PageSwitch.java:26)","PageSwitch.handleRequest(PageSwitch.java:10)");
        String error=Json.stringify(Map.of("errorType","Aws$Failure","errorMessage","AWS operation failed (0)","stackTrace",trace));
        var readFailure=new Aws.Response(200,headers,bytes(error));
        ok(SiteTargets.failedStackRead(readFailure,ARN));
        for (var invalid : List.of(new Aws.Response(202,headers,bytes(error)),
                new Aws.Response(200,changed(headers,"x-amz-executed-version","11"),bytes(error)),
                new Aws.Response(200,Map.of("x-amz-executed-version","12"),bytes(error)),
                new Aws.Response(200,headers,null),new Aws.Response(200,headers,new byte[8193])))
            ok(!SiteTargets.failedStackRead(invalid,ARN));
        for (String wrong : List.of(error.replace("Aws$Failure","Other"),error.replace("(0)","(403)"),
                error.replace(Json.stringify(trace),"[]"),error.replace("ReleaseCloud.describe","ReleaseCloud.updatePage"),
                error.replace("PageSwitch.handleRequest","PageSwitch.other")))
            ok(!SiteTargets.failedStackRead(new Aws.Response(200,headers,bytes(wrong)),ARN));
        reject(() -> SiteTargets.failedStackRead(new Aws.Response(200,headers,bytes("{")),ARN));
        for (String scenario : List.of("cold","twice","drift","replaced","write","restore")) {
            var cloud=new Cloud() {
                int calls;
                Map<String,String> first;
                @Override Aws.Response invoke(String arn,Map<String,String> request) {
                    ok(ARN.equals(arn));
                    if (scenario.equals("restore") && switches==0) return super.invoke(arn,request);
                    if (++calls==1) {
                        first=Map.copyOf(request);
                        if (scenario.equals("drift")) params.put("Daily","changed");
                        if (scenario.equals("replaced")) objects.get(OLD).headers().put("etag","changed");
                        if (scenario.equals("write")) return new Aws.Response(200,headers,
                                bytes(error.replace("ReleaseCloud.describe","ReleaseCloud.updatePage")));
                        return readFailure;
                    }
                    ok(calls==2 && first.equals(request));
                    if (scenario.equals("twice")) return readFailure;
                    return super.invoke(arn,request);
                }
            };
            if (scenario.equals("cold")) {
                cloud.publish(files);
                ok(cloud.calls==2 && cloud.switches==1 && cloud.changes.equals(List.of(pageKey(files.get(PAGE)),"switch")));
            } else if (scenario.equals("restore")) {
                cloud.fail="probe";
                reject(() -> cloud.publish(files),"Preview failed");
                ok(cloud.calls==2 && cloud.switches==2 && cloud.latest.endsWith("-restore") && OLD.equals(cloud.params.get("PageKey")));
            } else {
                reject(() -> cloud.publish(files));
                ok(cloud.calls==(scenario.equals("twice")?2:1) && cloud.switches==0);
            }
        }
    }
    private static void commands(Path tmp) throws Exception {
        reject(() -> Release.execute(new String[]{"rehearse","alpha","--sha",SHA,"--folder","unused"},
                Map.of(),null,null,synthetic,null),"Expected a SHA-256 digest");
        for (var args : List.of(new String[]{},new String[]{"invalid"},new String[]{"rehearse"},
                new String[]{"fetch-release","--sha"},new String[]{"fetch-release"},
                new String[]{"fetch-release","--sha"," "},
                new String[]{"rehearse","fetch","--sha",SHA,"--folder","unused","--digest",DIGEST})) {
            reject(() -> Release.execute(args,Map.of(),null,null,synthetic,null));
        }
        var folder=tmp.resolve("verified-sites");
        var source=new GitHub(folder);
        source.files.put("gee-answer.json",bytes(Json.stringify(Map.of("Outputs",Map.of("Revision",Map.of("Value",ANSWER))))));
        source.files.put(PAGE,bytes(patient(RECORDS).replace("const data=","\nconst catalog=").replace("</script>","\n</script>")));
        source.files.put("public.zip",zip(founder()));
        source.set(zip(source.files));
        String digest="sha256:"+digest(source.blob);
        var output=tmp.resolve("digest");
        var summary=tmp.resolve("summary");
        var env=new HashMap<>(Map.of("GITHUB_SHA",SHA,"GITHUB_REF","refs/heads/main","GITHUB_RUN_ATTEMPT","1",
                "GITHUB_REPOSITORY","Project-Gee-MH-Advocacy/GeeBackendService","RELEASE_APPROVAL","PUBLISH "+SHA,"GITHUB_EVENT_NAME","workflow_dispatch",
                "GEE_SWITCH_FUNCTION_ARN",ARN,"GITHUB_OUTPUT",output.toString(),"GITHUB_STEP_SUMMARY",summary.toString()));
        env.put("GITHUB_REPOSITORY_ID","1520090859");
        env.put("GITHUB_REPOSITORY_OWNER_ID","375974457");
        var cloud=new Cloud();
        var log=new ByteArrayOutputStream();
        var stdout=System.out;
        try (var capture=new PrintStream(log)) {
            System.setOut(capture);
            for (boolean pinned : List.of(false,true)) {
                var target=tmp.resolve("download-"+pinned);
                var args=new ArrayList<>(List.of("fetch-release","--sha",SHA,"--run-id","18","--output",target.toString()));
                if (pinned) args.addAll(List.of("--artifact-id","87"));
                Release.execute(args.toArray(String[]::new),Map.of(),source,null,synthetic,null);
                ok(Arrays.equals(Files.readAllBytes(target.resolve(PAGE)),source.files.get(PAGE)));
            }
            Release.execute(new String[]{"promote","fetch","--sha",SHA,"--run","18","--folder",folder.toString(),
                    "--digest",digest},env,source,null,synthetic,null);
            ok(Files.readString(output).equals("digest="+digest+"\n") && source.downloads==3);
            var rehearsal=tmp.resolve("rehearsal");
            Release.execute(new String[]{"rehearse","alpha","--sha",SHA,"--digest",digest,"--folder",folder.toString(),
                    "--output",rehearsal.toString()},Map.of(),null,null,synthetic,null);
            var alpha=tmp.resolve("simulated-alpha");
            var webDigest="sha256:"+digest(bytes(digest(source.files.get(PAGE))+digest(source.files.get("public.zip"))));
            reject(() -> SitePackage.website(folder,true,DIGEST),"package changed");
            ok(SitePackage.website(folder,true,webDigest).files().size()==1);
            Release.execute(new String[]{"promote","alpha","--sha",SHA,"--run","18","--folder",folder.toString(),
                    "--digest",webDigest,"--source","website","--output",alpha.toString()},env,null,
                    timeout -> { ok(timeout==8); return new Stage.Memory(); },synthetic,null);
            for (String name : MIME.keySet()) ok(Files.mismatch(alpha.resolve(name),rehearsal.resolve(name))==-1);
            var webArgs=new String[]{"promote","inspect","--sha",SHA,"--run","18","--folder",folder.toString(),
                    "--digest",webDigest,"--source","website","--scope","both"};
            reject(() -> Release.execute(webArgs,env,null,timeout -> cloud,synthetic,cloud::preview),"patient page");
            webArgs[webArgs.length-1]="patient";
            reject(() -> Release.execute(webArgs,env,null,timeout -> cloud,synthetic,cloud::preview),"Missing page or story");
            var readOnly = new Cloud();
            var current = source.files.get(PAGE);
            readOnly.params.put("PageKey",pageKey(current));
            readOnly.objects.put(pageKey(current),readOnly.record(current,"live",Map.of("content-type","text/html")));
            Release.execute(webArgs,changed(env,"RELEASE_APPROVAL",""),null,timeout -> readOnly,synthetic,cloud::preview);
            ok(readOnly.changes.isEmpty() && readOnly.switches==0);
            Release.execute(new String[]{"promote","inspect","--sha",SHA,"--run","18","--folder",folder.toString(),
                    "--digest",digest,"--scope","patient"},changed(env,"RELEASE_APPROVAL",""),null,
                    timeout -> cloud,synthetic,cloud::preview);
            ok(cloud.changes.isEmpty() && cloud.switches==0);
            Release.execute(new String[]{"promote","prod","--sha",SHA,"--run","18","--folder",folder.toString(),
                    "--digest",digest,"--scope","patient"},env,null,
                    timeout -> { ok(timeout==55); return cloud; },synthetic,cloud::preview);
        } finally { System.setOut(stdout); }
        ok(cloud.switches==1 && cloud.previews==1 && cloud.changes.equals(List.of(pageKey(source.files.get(PAGE)),"switch")));
        var lines=log.toString().lines().toList();
        ok(lines.size()==8 && lines.get(0).endsWith("artifact 87 "+digest));
        ok(object(Json.parse(lines.get(5))).get("stage").equals("inspect"));
        ok(object(Json.parse(lines.get(2))).get("sha256").equals(digest));
        ok(object(Json.parse(lines.get(3))).get("aws_deployed").equals(false));
        ok(object(Json.parse(lines.get(4))).get("aws_deployed").equals(true));
        ok(object(Json.parse(lines.get(5))).get("verified").equals(List.of(PAGE)));
        var receipts=Files.readString(summary);
        ok(receipts.contains(lines.get(2)) && receipts.contains(lines.get(4)) && receipts.contains(lines.get(5)));
    }

    private static void inspectionChecks(Path tmp, Map<String,byte[]> files) throws Exception {
        var candidate=new SitePackage.Candidate(files,ANSWER);
        reject(() -> new SiteTargets(new Cloud(),candidate,SHA,null,synthetic),"pinned version");
        reject(() -> new Cloud().targets(Map.of(PAGE,new byte[6_000_001])),"Invalid public file size");
        for (String revision : new String[]{null,"invalid"})
            reject(() -> SiteTargets.validate(new SitePackage.Candidate(files,revision),SHA),"answer version");
        for (var token : List.of(SitePackage.ESSAY,SitePackage.ROUTE,"GEE_NONCE")) {
            var altered=changed(files,PAGE,bytes(text(files.get(PAGE)).replace(token,"")));
            reject(() -> new Cloud().targets(altered),"Unexpected patient document");
        }
        for (var name : FOUNDER_FILES)
            reject(() -> new Cloud().targets(changed(files,name,bytes("invalid"))),"Unexpected founder assets");
        var extra=Files.writeString(tmp.resolve("extra-pin"),"{\"unreviewed\":true}");
        ok(!SiteTargets.reviewedHandoff(extra,bytes("portable"),bytes("deployed")));
        for (var name : List.of("Daily","PageKey","Website","KeyArn")) {
            var cloud=new Cloud();
            if (name.equals("Daily")) cloud.params.remove(name);
            else cloud.params.put(name,"invalid!");
            reject(() -> cloud.targets(files).inspect(),
                    name.equals("Daily") ? "separate review" :
                    name.equals("Website") || name.equals("KeyArn") ? "Unexpected storage" : "incompatible");
            ok(cloud.changes.isEmpty());
        }
        for (var change : List.of("missing","blank","wrong body")) {
            var cloud=new Cloud();
            var prior=cloud.objects.get(OLD);
            var headers=new HashMap<>(prior.headers());
            switch (change) {
                case "blank" -> headers.put("etag"," ");
                case "missing" -> headers.remove("etag");
                case "wrong body" -> prior=cloud.record(bytes("other"),"initial",headers);
            }
            cloud.objects.put(OLD,new Aws.Response(200,headers,prior.body()));
            reject(() -> cloud.targets(files).inspect(),"Unexpected object version or content");
            ok(cloud.changes.isEmpty());
        }
    }

    private record Reply(HttpRequest request, HttpHeaders headers, InputStream body) implements HttpResponse<InputStream> {
        public int statusCode() { return 200; }
        public URI uri() { return request.uri(); }
        public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
        public Optional<SSLSession> sslSession() { return Optional.empty(); }
        public Optional<HttpResponse<InputStream>> previousResponse() { return Optional.empty(); }
    }
    private static HttpHeaders headers(String type) {
        return HttpHeaders.of(Map.of("Content-Type",List.of(type),"Content-Security-Policy", List.of("script-src 'nonce-x'"),
                "Cache-Control",List.of("no-store")),(k,v)->true);
    }
    private static void publicChecks(Map<String,byte[]> files) throws Exception {
        var paths=new ArrayList<String>();
        SiteTargets.Fetch fetch=request -> {
            var uri=request.uri();
            paths.add(uri.toString());
            ok(request.method().equals("GET") && request.timeout().orElseThrow().toSeconds()==20);
            for (String name : List.of("Purpose","Sec-Purpose"))
                ok(request.headers().firstValue(name).orElseThrow().equals("prefetch"));
            for (String name : List.of("DNT","Sec-GPC"))
                ok(request.headers().firstValue(name).orElseThrow().equals("1"));
            ok(request.headers().firstValue("Accept-Encoding").orElseThrow().equals("identity"));
            String name=uri.getPath().substring(1);
            byte[] body=switch (name) {
                case "" -> bytes("<html>"+ANSWER);
                case "rights" -> bytes("<html>Rights");
                case "landing" -> bytes("<html>gee-launch");
                default -> files.get(name);
            };
            return new Reply(request,headers(MIME.getOrDefault(name,"text/html")),new ByteArrayInputStream(body));
        };
        SiteTargets.verifyPublic(Map.of(PAGE,files.get(PAGE)),ANSWER,fetch);
        SiteTargets.verifyPublic(founder(),ANSWER,fetch);
        ok(paths.equals(List.of("https://projectgee.com/","https://projectgee.com/rights",
                "https://www.projectgee.com/","https://www.projectgee.com/rights",
                "https://gabrielisntcrazy.com/landing","https://gabrielisntcrazy.com/Project-G.svg",
                "https://gabrielisntcrazy.com/style.css","https://www.gabrielisntcrazy.com/landing",
                "https://www.gabrielisntcrazy.com/Project-G.svg","https://www.gabrielisntcrazy.com/style.css")));
        var html=headers("text/html");
        SiteTargets.response(200,html,bytes("example"),"text/html","example",null);
        reject(() -> SiteTargets.response(302,html,bytes("example"),"text/html","example",null),"public response");
        reject(() -> SiteTargets.response(200,html,bytes("data"),"text/css","",null),"public response");
        reject(() -> SiteTargets.response(200,headers("text/css"),bytes("x"),"text/css","",bytes("y")),"public response");
        for (var invalid : List.of(new byte[0],new byte[6_000_001]))
            reject(() -> SiteTargets.response(200,html,invalid,"text/html","example",null),"public response");
        for (var invalid : List.of("missing","example <!--GEE_","example GEE_NONCE","example /statistics/health"))
            reject(() -> SiteTargets.response(200,html,bytes(invalid),"text/html","example",null),"privacy headers");
        for (String missing : List.of("Cache-Control","Content-Security-Policy")) {
            var incomplete=HttpHeaders.of(html.map(),(name,value) -> !name.equalsIgnoreCase(missing));
            reject(() -> SiteTargets.response(200,incomplete,bytes("example"),"text/html","example",null),"privacy headers");
        }
    }

    private static void assetRecovery() throws Exception {
        String index="index.html";
        Map<String,byte[]> files=founder();
        for (String fault : List.of("before write","reported version","written bytes","restore version",
                "restore bytes","restore headers")) {
            var cloud=new Cloud() {
                @Override String put(String bucket,String key,String owner,byte[] data,Map<String,String> headers,
                                     String kms,String etag) {
                    if (!key.equals(index)) return super.put(bucket,key,owner,data,headers,kms,etag);
                    boolean restore=headers.containsKey("x-amz-meta-prior");
                    if (fault.equals("before write")) throw new Refused("Write refused");
                    if (fault.equals(restore?"restore bytes":"written bytes")) data=bytes("wrong");
                    if (restore && fault.equals("restore headers")) headers=changed(headers,"cache-control","other");
                    String version=super.put(bucket,key,owner,data,headers,kms,etag);
                    return fault.equals(restore?"restore version":"reported version")?"incorrect":version;
                }
            };
            cloud.fail="probe";
            // A bad readback can leave a version we cannot safely overwrite.
            reject(() -> cloud.publish(files),fault.equals("before write")?"Write refused":"Manual recovery required for "+index);
            ok(cloud.previews==(fault.startsWith("restore")?1:0));
            ok(Collections.frequency(cloud.changes,index)==(fault.startsWith("restore")?2:fault.equals("before write")?0:1));
            for (String name : List.of("style.css","Project-G.svg"))
                ok(text(cloud.objects.get(name).body()).equals("prior"));
        }

        // Compare every saved property even when the service repeats an earlier version ID.
        for (String fault : List.of("etag","metadata","bytes","new version")) {
            var cloud=new Cloud();
            var prior=cloud.objects.get(index);
            String plan=cloud.targets(files).inspect();
            reject(() -> cloud.targets(files).apply(plan,(published,answer) -> {
                var current=cloud.objects.get(index);
                var concurrent=switch (fault) {
                    case "etag" -> new Aws.Response(200,changed(prior.headers(),"etag","other"),prior.body());
                    case "metadata" -> new Aws.Response(200,changed(prior.headers(),"cache-control","other"),prior.body());
                    case "bytes" -> new Aws.Response(200,prior.headers(),bytes("other"));
                    default -> new Aws.Response(200,changed(current.headers(),"x-amz-version-id","newer"),current.body());
                };
                cloud.objects.put(index,concurrent);
                throw new Refused("Verification failed");
            }),"Manual recovery required for "+index);
            ok(Collections.frequency(cloud.changes,index)==1);
        }
    }

    private static void pageRecovery(Map<String,byte[]> files) throws Exception {
        var patient=Map.of(PAGE,files.get(PAGE));
        for (String fault : List.of("configuration","stack identity","previous version")) {
            var cloud=new Cloud() {
                int readsAtPreview;
                @Override void updatePage(String id,String key,String token,Set<String> fields) {
                    super.updatePage(id,key,token,fields);
                    if (fault.equals("configuration")) params.put("Daily","changed");
                }
                @Override Stack stack(String name) {
                    var current=super.stack(name);
                    if (previews==0 || !fault.equals("stack identity")) return current;
                    return new Stack(current.id()+"-replacement",current.stamp(),current.role(),current.params(),current.outputs());
                }
                @Override void preview(Map<String,byte[]> published,String answer) {
                    readsAtPreview=reads;
                    if (fault.equals("previous version")) {
                        var prior=objects.get(OLD);
                        objects.put(OLD,new Aws.Response(200,changed(prior.headers(),"x-amz-version-id","other"),prior.body()));
                    }
                    super.preview(published,answer);
                }
            };
            cloud.fail="probe";
            reject(() -> cloud.publish(patient),"Manual recovery required for "+PAGE);
            ok(cloud.switches==1 && cloud.previews==(fault.equals("configuration")?0:1));
            if (fault.equals("stack identity")) ok(cloud.reads==cloud.readsAtPreview);
            if (fault.equals("previous version")) ok(cloud.reads==cloud.readsAtPreview+1);
            ok(cloud.params.get("PageKey").equals(pageKey(files.get(PAGE))));
        }
    }

    static void run(Path tmp) throws Exception {
        synthetic = Files.createDirectories(tmp.resolve("outputs/AWS"));
        Files.createDirectories(synthetic.resolve("prod"));
        Files.createDirectories(synthetic.resolve("gee-com"));
        Files.writeString(synthetic.resolve("gee-com/Site.yml"),TEMPLATE);
        byte[] source = bytes("portable"), deployed = bytes("synthetic handoff");
        Files.write(synthetic.resolve("prod/Regional.yml"),source);
        Path pin = Files.createDirectories(tmp.resolve("ci")).resolve("founder-handoff.json");
        Files.writeString(pin,Json.stringify(Map.of("source",digest(source),"deployed",digest(deployed))));
        ok(SiteTargets.reviewedHandoff(pin,source,deployed));
        ok(!SiteTargets.reviewedHandoff(pin,bytes("portable "),deployed));
        ok(!SiteTargets.reviewedHandoff(pin,source,bytes("synthetic handoff ")));
        ok(!SiteTargets.reviewedHandoff(pin,source,source));
        ok(!SiteTargets.reviewedHandoff(ROOT.resolve("ci/founder-handoff.json"),source,deployed));
        policy();
        stackCalls();
        storageCalls();
        switchTests();
        commands(tmp);
        var files=all();
        retryTests(Map.of(PAGE,files.get(PAGE)));
        inspectionChecks(tmp,files);
        publicChecks(files);
        assetRecovery();
        pageRecovery(files);
        var candidate = new SitePackage.Candidate(files,ANSWER);
        var c = new Cloud();
        String key=pageKey(files.get(PAGE));
        c.publish(files);
        ok(c.changes.equals(List.of(key,"switch","Project-G.svg","style.css","index.html")) && c.previews==1);
        c.changes.clear();
        c.publish(files);
        ok(c.changes.isEmpty());
        var single = new Cloud();
        single.publish(founder());
        ok(single.changes.equals(FOUNDER_FILES));
        single.changes.clear();
        single.publish(Map.of(PAGE,files.get(PAGE)));
        ok(single.changes.equals(List.of(key,"switch")));
        for (var bad : List.of(Map.of("workers.zip",bytes("private")),Map.of("index.html",bytes("partial")),
                changed(files,PAGE,bytes("bad")),changed(files,"style.css",new byte[0])))
            reject(() -> c.targets(bad));
        reject(() -> new SiteTargets(c,new SitePackage.Candidate(files,"c".repeat(16)),SHA,ARN,synthetic));
        for (var arn : List.of("",ARN.replace(":12",""),ARN.replace(OWNER,"1".repeat(12)),
                ARN.replace("ca-central-1","us-east-1"),ARN.replace("prod","gamma"),ARN+":1",ARN+"\n",
                ARN.replace(":12",":0"),ARN.replace(":12",":01"),ARN.replace(":12",":$LATEST")))
            reject(() -> new SiteTargets(c,candidate,SHA,arn,synthetic));
        var stale=new Cloud();
        String plan=stale.targets(files).inspect();
        reject(() -> new SiteTargets(stale,candidate,SHA,ARN.replace(":12",":13"),synthetic).apply(plan,stale::preview),"Stale");
        stale.objects.put("index.html",stale.record(bytes("prior"),"changed",Map.of("content-type","text/html")));
        reject(() -> stale.targets(files).apply(plan,stale::preview),"Stale");
        ok(stale.changes.isEmpty());
        for (String fail : List.of("template","gateway","revision","public","id")) {
            var bad=new Cloud();
            bad.fail=fail;
            reject(() -> bad.publish(files));
            ok(bad.changes.isEmpty());
        }
        for (String fail : List.of("invoke","receipt","probe","lost")) {
            var bad=new Cloud();
            bad.fail=fail;
            if (fail.equals("lost")) bad.lost="style.css";
            reject(() -> bad.publish(files));
            ok(bad.params.get("PageKey").equals(OLD));
            for (String name : FOUNDER_FILES) {
                ok(Arrays.equals(bad.objects.get(name).body(),bytes("prior")));
                ok(bad.objects.get(name).header("x-amz-meta-prior").equals("1"));
            }
            ok(fail.equals("invoke") ? bad.switches==0 : bad.latest.endsWith("-restore"));
            bad.fail="";
            bad.publish(files);
            ok(Collections.frequency(bad.changes,key)==1);
        }
        for (String fail : List.of("other","race")) {
            var bad=new Cloud();
            bad.fail=fail;
            reject(() -> bad.publish(files),"Manual recovery required for "+(fail.equals("race")?"index.html, ":"")+PAGE);
            ok(bad.switches==1 && bad.latest.equals("other"));
            if (fail.equals("race")) ok(bad.objects.get("index.html").header("x-amz-version-id").equals("newer"));
        }
    }
}
