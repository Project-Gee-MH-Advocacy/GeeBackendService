import java.net.http.HttpHeaders;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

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
    private static final class Cloud extends ReleaseCloud {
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
            return id.equals(PATIENT_ID)?TEMPLATE:"synthetic handoff";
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
        @Override void updatePage(String id, String key, String token) {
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

    private static void checkTrust(String role, String scope) {
        String issuer="token.actions.githubusercontent.com:";
        String subject="repo:"+ReleaseSource.REPO.replace("/", "@"+ReleaseSource.OWNER_ID+"/")+"@"+ReleaseSource.ID;
        for (var claim : List.of("aud: sts.amazonaws.com","ref: refs/heads/main",
                "repository_id: '"+ReleaseSource.ID+"'","repository_owner_id: '"+ReleaseSource.OWNER_ID+"'",
                "workflow: 'Promote verified websites'","sub: '"+subject+":"+scope+"'"))
            ok(count(role,issuer+claim)==1);
    }
    private static void policy() throws Exception {
        String promotion=Files.readString(ROOT.resolve(ReleaseSource.WORKFLOWS + ReleaseSource.PROMOTION));
        String verify=promotion.split("\n  verify:\n")[1].split("\n    runs-on:")[0];
        for (String guard : List.of("github.event.repository.private == true",
                "github.repository == '"+ReleaseSource.REPO+"'","github.repository_id == '"+ReleaseSource.ID+"'",
                "github.repository_owner_id == '"+ReleaseSource.OWNER_ID+"'","github.ref == 'refs/heads/main'"))
            ok(verify.contains(guard+" &&"));
        ok(promotion.startsWith("name: Promote verified websites\n"));
        String stage=Files.readString(ROOT.resolve("ci/stage-stack.yml"));
        checkTrust(stage.split("\n  ReleaseRole:\n")[1],"ref:refs/heads/main");
        String access=Files.readString(ROOT.resolve("ci/production-access.yml"));
        ok(access.contains("Runtime: java21") && access.contains("Handler: PageSwitch::handleRequest")
                && access.contains("S3ObjectVersion: !Ref SwitchVersion") && !access.contains("ZipFile:"));
        String role=access.split("\n  ReleaseRole:\n")[1];
        checkTrust(role,"environment:prod");
        for (String token : List.of("token.actions.githubusercontent.com:environment: prod",
                "s3:if-none-match: '*'","s3:if-match: 'false'","Resource: !Ref SwitchVersion4"))
            ok(role.contains(token));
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
    private static void switchTests() {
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
        c.objects.put(target,valid);
        c.fail="concurrent";
        reject(() -> PageSwitch.switchPage(request,ENV,expected,c));
        ok(c.switches==0);
        c.fail="";
        ok(PageSwitch.switchPage(request,ENV,expected,c).equals(Map.of("accepted",true,"token",TOKEN,"stack_id",PATIENT_ID)));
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
        switchTests();
        var files=all();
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
        var headers=HttpHeaders.of(Map.of("Content-Type",List.of("text/html"),"Content-Security-Policy", List.of("script-src 'nonce-x'"),
                "Cache-Control",List.of("no-store")),(k,v)->true);
        SiteTargets.response(200,headers,bytes("example"),"text/html","example",null);
        reject(() -> SiteTargets.response(302,headers,bytes("example"),"text/html","example",null));
        reject(() -> SiteTargets.response(200,headers,bytes("example GEE_NONCE"),"text/html","example",null));
    }
}
