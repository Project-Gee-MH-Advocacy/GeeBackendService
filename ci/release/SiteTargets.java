import java.io.InputStream;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;

import static java.net.http.HttpResponse.BodyHandlers;

/** Recheck a reviewed plan, switch immutable patient content, publish founder HTML last, and recover on failure. */
final class SiteTargets extends ReleaseSupport {
    private static final String PATIENT = ReleaseCloud.PATIENT, FOUNDER = ReleaseCloud.FOUNDER, ANSWERS = ReleaseCloud.ANSWERS;
    private static final String REGION = ReleaseCloud.REGION;
    private static final Map<String,String> TEMPLATES = Map.of(PATIENT, "gee-com/Site.yml", FOUNDER, "prod/Regional.yml");
    private static final Set<String> HEADERS = Set.of("content-type", "content-language", "cache-control");
    private final ReleaseCloud cloud;
    private final Map<String,byte[]> files;
    private final String sha, answer, owner, arn;
    private final Path root;
    private final String token = "GeeWeb-" + UUID.randomUUID().toString().replace("-","");
    private boolean attempted;
    private final Map<String,ReleaseCloud.Stack> stacks = new TreeMap<>();
    private final Map<String,Storage> storage = new TreeMap<>();
    private final Map<String,Saved> old = new TreeMap<>();
    private final LinkedHashMap<String,String> writes = new LinkedHashMap<>();
    private record Storage(String bucket, String kms) {}
    private record Saved(byte[] data, String version, String etag, Map<String,String> headers) {
        boolean same(Saved other) {
            return version.equals(other.version) && etag.equals(other.etag)
                    && headers.equals(other.headers) && Arrays.equals(data,other.data);
        }
    }

    SiteTargets(ReleaseCloud cloud, SitePackage.Candidate candidate, String sha, String function, Path root) {
        this.cloud = cloud;
        this.files = candidate.files();
        this.answer = candidate.answer();
        this.sha = sha;
        this.root = root;
        validate(candidate,sha);
        owner = cloud.account();
        arn = files.containsKey(PAGE) ? function : "";
        if (files.containsKey(PAGE)) {
            require(arn != null && arn.matches("arn:aws:lambda:"+REGION+":"+owner+":function:project-gee-web-prod-switch:[1-9][0-9]*"),
                    "Expected a pinned version of the production page switch function.");
        }
    }
    static void validate(SitePackage.Candidate candidate, String sha) {
        checkSha(sha);
        var files = candidate.files();
        var names = files.keySet();
        require(names.equals(Set.of(PAGE)) || names.equals(SitePackage.FOUNDER.keySet()) || names.equals(MIME.keySet()),
                "Unexpected site selection.");
        for (byte[] value : files.values()) {
            require(value.length>0 && value.length<=6_000_000, "Invalid public file size.");
            text(value);
        }
        if (files.containsKey(PAGE)) {
            String page = text(files.get(PAGE)), revision = candidate.answer();
            require(revision != null && revision.matches("[0-9a-f]{16}") && page.contains("\"version\":\""+revision+"\"")
                    && count(page,SitePackage.ROUTE)==4 && count(page,SitePackage.ESSAY)==1 && count(page,"GEE_NONCE")==4,
                    "Unexpected patient document or answer version.");
        }
        if (files.containsKey("index.html")) {
            String index = text(files.get("index.html"));
            require(List.of("ENTRY_NONCE","BOOK_NONCE","gee-launch","id=\"auth\"").stream().allMatch(index::contains)
                    && text(files.get("Project-G.svg")).contains("<svg") && text(files.get("style.css")).contains("{"),
                    "Unexpected founder assets.");
        }
    }

    // Post-handoff domain mappings differ from the portable Regional template.
    // Never substitute a matching local template for a separately reviewed deployment.
    static boolean reviewedHandoff(Path pin, byte[] source, byte[] deployed) throws Exception {
        var hashes = object(Json.parse(text(read(pin,1024))));
        return hashes.keySet().equals(Set.of("source","deployed")) && !Arrays.equals(source,deployed)
                && digest(source).equals(hashes.get("source")) && digest(deployed).equals(hashes.get("deployed"));
    }
    private ReleaseCloud.Stack stack(String name) throws Exception {
        var state = cloud.stack(name);
        require(state.id().startsWith("arn:aws:cloudformation:"+REGION+":"+owner+":stack/"+name+"/"),
                "Unexpected stack target.");
        if (TEMPLATES.containsKey(name)) {
            var source = read(root.resolve(TEMPLATES.get(name)), MIB);
            var deployed = bytes(cloud.template(state.id()));
            require(name.equals(FOUNDER) ? reviewedHandoff(root.resolve("../../ci/founder-handoff.json").normalize(),source,deployed)
                    : ReleaseCloud.reviewedSite(state.params().keySet(),digest(deployed),digest(source)),
                    "The source and deployed templates require separate review.");
        }
        return state;
    }
    private void storage(String bucket, String kms, List<String> names) throws Exception {
        require(kms.startsWith("arn:aws:kms:"+REGION+":"+owner+":key/") && bucket.matches("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]"),
                "Unexpected storage.");
        cloud.storage(bucket,owner);
        for (String name : names) storage.put(name,new Storage(bucket,kms));
    }
    private Saved get(String name, String key) {
        var store = storage.get(name);
        var reply = cloud.get(store.bucket,key,owner);
        ReleaseCloud.verifyObject(reply, MIME.get(name), store.kms);
        String etag = reply.header("etag");
        require(etag != null && !etag.isBlank() && (!name.equals(PAGE) || key.equals(pageKey(reply.body()))),
                "Unexpected object version or content.");
        var headers = new TreeMap<String,String>();
        reply.headers().forEach((k,v) -> { if (HEADERS.contains(k) || k.startsWith("x-amz-meta-")) headers.put(k,v); });
        return new Saved(reply.body(),reply.header("x-amz-version-id"),etag,Map.copyOf(headers));
    }
    private Saved get(String name) {
        return get(name, name.equals(PAGE) ? stacks.get(PATIENT).params().get("PageKey") : name);
    }

    // Include every property that can change the destination. Only hashes leave this method.
    String inspect() throws Exception {
        if (files.containsKey(PAGE)) {
            var web = stack(PATIENT);
            var answers = stack(ANSWERS);
            stacks.put(PATIENT,web);
            stacks.put(ANSWERS,answers);
            var params = web.params();
            require(pageKeyValid(params.get("PageKey"))
                    && answer.equals(answers.outputs().get("Revision"))
                    && string(answers.params().get("Gateway")).equals(web.outputs().get("Gateway")),
                    "Patient page and answer gateway are incompatible.");
            storage(params.get("Website"),params.get("KeyArn"),List.of(PAGE));
        }
        if (files.containsKey("index.html")) {
            var founder = stack(FOUNDER);
            stacks.put(FOUNDER,founder);
            storage(founder.outputs().get("Bucket"),founder.outputs().get("KeyArn"),FOUNDER_FILES);
        }
        var plan = new TreeMap<String,Object>();
        plan.put("source",List.of(sha,Objects.toString(answer,""),owner,arn,REGION));
        stacks.forEach((k,s) -> plan.put(k,List.of(s.id(),s.stamp(),s.role(),s.params(),s.outputs())));
        for (var item : files.entrySet()) {
            var prior = get(item.getKey());
            old.put(item.getKey(),prior);
            plan.put(item.getKey(),List.of(prior.version,prior.etag,prior.headers,digest(prior.data),digest(item.getValue())));
        }
        return digest(bytes(Json.stringifySorted(plan)));
    }
    // A website-only change must keep the complete live catalogue on the page and story.
    void checkCatalogues() {
        require(catalogue(old.get(PAGE).data).equals(catalogue(files.get(PAGE))),
                "Catalogue changed. Use a paired gateway release.");
    }
    static String catalogue(byte[] page) {
        var docs = text(page).split(SitePackage.ESSAY,-1);
        require(docs.length==2,"Missing page or story.");
        var rows = new HashSet<String>();
        for (String doc : docs) {
            var lines = doc.lines().filter(s -> s.startsWith("const catalog={")).toList();
            require(lines.size()==1, "Expected one catalogue.");
            rows.add(lines.getFirst());
        }
        require(rows.size()==1,"Page and story catalogues differ.");
        return rows.iterator().next();
    }
    private void stable() throws Exception {
        for (var state : stacks.entrySet())
            require(state.getValue().equals(stack(state.getKey())), "Another release changed a stack.");
    }
    private String put(String name, String key, byte[] data, Map<String,String> headers, String etag) {
        var dest = storage.get(name);
        return cloud.put(dest.bucket,key,owner,data,headers,dest.kms,etag);
    }
    static void checkReceipt(Aws.Response r, String arn, String id, String token) {
        require(r.status()==200 && r.header("x-amz-function-error")==null
                && arn.substring(arn.lastIndexOf(':')+1).equals(r.header("x-amz-executed-version")),
                "Page switch invocation failed.");
        require(r.body()!=null && r.body().length<=2048 &&
                Map.of("accepted",true,"stack_id",id,"token",token).equals(Json.parse(text(r.body()))),
                "Mismatched switch receipt.");
    }
    // Only a synchronous failure inside the pinned switcher's DescribeStacks is
    // unambiguous. Never replay a lost response, a write failure or a bad receipt.
    static boolean failedStackRead(Aws.Response r, String arn) {
        if (r.status()!=200 || !arn.substring(arn.lastIndexOf(':')+1).equals(r.header("x-amz-executed-version"))
                || !Set.of("Handled","Unhandled").contains(r.headers().getOrDefault("x-amz-function-error",""))
                || r.body()==null || r.body().length>8192) return false;
        var error = object(Json.parse(text(r.body())));
        if (!"Aws$Failure".equals(error.get("errorType"))
                || !"AWS operation failed (0)".equals(error.get("errorMessage"))) return false;
        var trace = list(error.get("stackTrace"));
        var frames = List.of("Aws.exchange","Aws.request","Aws.call","ReleaseCloud.describe",
                "ReleaseCloud.stack","PageSwitch.switchPage","PageSwitch.handleRequest");
        if (trace.size()<frames.size()) return false;
        for (int i=0;i<frames.size();i++) {
            String method = frames.get(i);
            String prefix = method+"("+method.substring(0,method.indexOf('.'))+".java:";
            if (!string(trace.get(i)).matches(java.util.regex.Pattern.quote(prefix)+"[0-9]+\\)")) return false;
        }
        return true;
    }
    private void switchPage(String key, String requestToken) throws Exception {
        var web = stacks.get(PATIENT);
        var request = Map.of("stack_id",web.id(),"previous_key",web.params().get("PageKey"),
                "page_key",key,"token",requestToken);
        var reply = cloud.invoke(arn,request);
        if (failedStackRead(reply,arn)) {
            stable();
            require(old.get(PAGE).same(get(PAGE,pageKey(old.get(PAGE).data))), "Prior page changed before retry.");
            System.out.println("Page switch stack read failed before update. Retrying once.");
            reply = cloud.invoke(arn,request);
        }
        checkReceipt(reply,arn,web.id(),requestToken);
        cloud.await(web.id());
        var current = stack(PATIENT);
        require(current.equals(web.updated(key,current.stamp())) && requestToken.equals(cloud.latestToken(web.id())),
                "Unexpected page configuration or another publisher owns the stack.");
        stacks.put(PATIENT,current);
    }
    private void patient() throws Exception {
        byte[] data = files.get(PAGE);
        String key = pageKey(data);
        put(PAGE,key,data,Map.of("content-type","text/html; charset=utf-8","cache-control","no-store",
                "x-amz-meta-revision",sha),null);
        require(Arrays.equals(get(PAGE,key).data,data), "Patient staging mismatch.");
        stable();
        require(old.get(PAGE).same(get(PAGE)), "Prior page changed during staging.");
        attempted = true;
        switchPage(key,token);
    }
    private void founder(String name) throws Exception {
        var prior = old.get(name);
        stable();
        require(prior.same(get(name)), "An asset changed before publication.");
        var headers = new TreeMap<>(prior.headers);
        headers.keySet().removeIf(k -> k.startsWith("x-amz-meta-"));
        headers.put("x-amz-meta-revision",sha);
        headers.put("x-amz-meta-gee-transaction",token);
        writes.put(name,null); // A timeout after upload may still have written a version.
        String version = put(name,name,files.get(name),headers,prior.etag);
        writes.put(name,version);
        var current = get(name);
        require(current.version.equals(version) && Arrays.equals(current.data,files.get(name)), "Asset readback failed.");
    }
    private void undoAsset(String name) {
        var prior = old.get(name);
        var current = get(name);
        if (prior.same(current)) return;
        require(token.equals(current.headers.get("x-amz-meta-gee-transaction"))
                && Arrays.equals(current.data,files.get(name))
                && (writes.get(name)==null || current.version.equals(writes.get(name))), "Another publisher owns this asset.");
        String restored = put(name,name,prior.data,prior.headers,current.etag);
        var check = get(name);
        require(check.version.equals(restored) && Arrays.equals(check.data,prior.data) && check.headers.equals(prior.headers),
                "Asset restore failed.");
    }
    private void undoPatient() throws Exception {
        String key = pageKey(old.get(PAGE).data);
        var now = stack(PATIENT);
        var saved = stacks.get(PATIENT);
        require(now.id().equals(saved.id()) && old.get(PAGE).same(get(PAGE,key)), "Prior page changed.");
        if (key.equals(now.params().get("PageKey"))) return;
        require(token.equals(cloud.latestToken(now.id())) && now.equals(saved.updated(pageKey(files.get(PAGE)),now.stamp())),
                "Another publisher owns the stack.");
        stacks.put(PATIENT,now);
        switchPage(key,token+"-restore");
        require(old.get(PAGE).same(get(PAGE)), "Page restore failed.");
    }

    interface Probe { void verify(Map<String,byte[]> files, String answer) throws Exception; }

    void apply(String expected, Probe probe) throws Exception {
        require(inspect().equals(expected), "Stale or mismatched release plan.");
        stable();
        try {
            if (files.containsKey(PAGE) && !Arrays.equals(old.get(PAGE).data,files.get(PAGE))) patient();
            for (String name : FOUNDER_FILES)
                if (files.containsKey(name) && !Arrays.equals(old.get(name).data,files.get(name))) founder(name);
            stable();
            for (var item : files.entrySet())
                require(Arrays.equals(get(item.getKey()).data,item.getValue()), "Site changed during verification.");
            probe.verify(files,answer);
            stable();
        } catch (Exception failure) {
            var manual = new ArrayList<String>();
            for (String name : writes.reversed().keySet()) {
                try { undoAsset(name); } catch (Exception ignored) { manual.add(name); }
            }
            if (attempted) {
                try { undoPatient(); } catch (Exception ignored) { manual.add(PAGE); }
            }
            if (!manual.isEmpty()) throw new Refused("Manual recovery required for " + String.join(", ",manual));
            throw failure;
        }
    }

    static void response(int status, HttpHeaders headers, byte[] body, String mime, String marker, byte[] expected) {
        require(status==200 && headers.firstValue("content-type").orElse("").split(";",2)[0].equals(mime)
                && body.length>0 && body.length<=6_000_000 && (expected==null || Arrays.equals(expected,body)),
                "Unexpected public response.");
        if (mime.equals("text/html")) {
            String page = text(body);
            require(page.contains(marker) && !page.contains("<!--GEE_") && !page.contains("GEE_NONCE")
                    && !page.contains("/statistics/health") && headers.firstValue("cache-control").orElse("").contains("no-store")
                    && headers.firstValue("content-security-policy").orElse("").contains("nonce-"),
                    "Unexpected public page or privacy headers.");
        }
    }
    interface Fetch { HttpResponse<InputStream> send(HttpRequest request) throws Exception; }
    private static void probe(Fetch client, String url, String mime, String marker, byte[] expected) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url)).GET().timeout(Duration.ofSeconds(20))
                .headers("Sec-Purpose","prefetch","Purpose","prefetch","DNT","1","Sec-GPC","1","Accept-Encoding","identity").build();
        var reply = client.send(request);
        try (var in = reply.body()) {
            response(reply.statusCode(),reply.headers(),in.readNBytes(6_000_001),mime,marker,expected);
        }
    }
    static void verifyPublic(Map<String,byte[]> files, String answer) throws Exception {
        try (var client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(5)).proxy(HttpClient.Builder.NO_PROXY).build()) {
            verifyPublic(files,answer,request -> client.send(request, BodyHandlers.ofInputStream()));
        }
    }
    static void verifyPublic(Map<String,byte[]> files, String answer, Fetch client) throws Exception {
        for (String host : List.of("https://","https://www.")) {
            if (files.containsKey(PAGE)) {
                probe(client,host+"projectgee.com/","text/html",answer,null);
                probe(client,host+"projectgee.com/rights","text/html","<html",null);
            }
            if (files.containsKey("index.html")) {
                String base = host+"gabrielisntcrazy.com/";
                probe(client,base+"landing","text/html","gee-launch",null);
                for (String name : List.of("Project-G.svg","style.css"))
                    probe(client,base+name,MIME.get(name),"",files.get(name));
            }
        }
    }
}
