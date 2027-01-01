import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.*;

/** Synthetic GitHub artifacts and public pages. No live GitHub, AWS, browser, credentials or dispatch. */
class TestRelease extends ReleaseSupport {
    static final String SHA = "a".repeat(40), DIGEST = "sha256:"+"b".repeat(64), ANSWER = "0123456789abcdef";
    static final String RECORDS = "[{\"title\":\"Guide\",\"note\":\"Public reference\",\"url\":\"https://example.invalid/guide\"}]";
    static final String KB_END = "</div>mountKnowledgeBase /rights/data-sources";
    static final String FRAME = "<!doctype html><html><title>Project Gee</title>";
    static final Path ROOT = Path.of(System.getProperty("gee.root"));
    static int assertions;
    interface Action { void run() throws Exception; }
    static void ok(boolean condition) {
        assertions++;
        if (!condition) throw new AssertionError("Check failed");
    }
    static void reject(Action action) { reject(action,null); }
    static void reject(Action action, String reason) {
        assertions++;
        try { action.run(); }
        catch (Exception e) {
            if (reason!=null && !String.valueOf(e.getMessage()).contains(reason)) throw new AssertionError(e);
            return;
        }
        throw new AssertionError("Unexpected success");
    }
    static <K,V> Map<K,V> changed(Map<K,V> base, K key, V value) {
        var copy = new HashMap<>(base);
        copy.put(key,value);
        return copy;
    }
    static byte[] zip(Map<String,byte[]> entries) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var writer = new ZipOutputStream(bytes)) {
            for (var entry : entries.entrySet()) {
                writer.putNextEntry(new ZipEntry(entry.getKey()));
                writer.write(entry.getValue());
                writer.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
    static byte[] link(byte[] data) {
        byte[] forged = data.clone();
        for (int i=0; i<data.length-46; i++) {
            if (data[i]=='P' && data[i+1]=='K' && data[i+2]==1 && data[i+3]==2) {
                forged[i+41]=(byte)0xa1;
                return forged;
            }
        }
        throw new AssertionError();
    }
    static String patient(String records) throws Exception {
        var data = new ByteArrayOutputStream();
        try (var out = new DeflaterOutputStream(data)) { out.write(bytes(records)); }
        String common = FRAME+"<style nonce=\"GEE_NONCE\"></style>VISITORS"
                +"<script nonce=\"GEE_NONCE\">const data={\"version\":\""+ANSWER+"\"}</script>";
        return common+SitePackage.ROUTE.repeat(4)+SitePackage.KB+Base64.getEncoder().encodeToString(data.toByteArray())
                +KB_END+"</html>"+SitePackage.ESSAY+common+"</html>";
    }
    static Map<String,byte[]> founder() {
        var roles = new StringBuilder();
        for (int i=0;i<4;i++) roles.append("<input name=\"role\" type=\"radio\" value=\"").append(i).append("\">");
        String index = FRAME+"<link href=\"/Project-G.svg\"><link href=\"/style.css\"><button class=\"gee-launch\"></button>"
                +"<form id=\"auth\" method=\"post\" action=\"/rights\">"+roles+"</form>"
                +"<script nonce=\"ENTRY_NONCE\"></script><script nonce=\"BOOK_NONCE\"></script>"
                +SitePackage.KB+RECORDS+KB_END+"</html>";
        return Map.of("index.html",bytes(index),"style.css",bytes("body{color:navy}"),
                "Project-G.svg",bytes("<svg xmlns=\"http://www.w3.org/2000/svg\"><path d=\"M0 0\"/></svg>"));
    }
    static Map<String,byte[]> all() throws Exception {
        return changed(founder(),PAGE,bytes(patient(RECORDS)));
    }
    private static void pageBoundaries() throws Exception {
        var index=text(founder().get("index.html"));
        var article=patient(RECORDS).split(SitePackage.ESSAY)[1];
        SitePackage.page(index.replace("</form>","<input name=nickname /><input name=role type=text /></form>")
                .replace("</script>","if (a < b) {} </script>"),null);
        for (var invalid : List.of(index.substring(1),index+"</html>",index.replace("Project Gee","Other"),
                index.replace("Gee","Gee\0"),index.replace("<button","<!--<button"),
                index.replace("<button","<button ="),index.replace("<button","<button formaction='/other'"),
                index.replace("<button","<button CLASS='other'"),index.replace("<script","<script src='/other'"),
                index.replace("</script>",""),index.replace("id=\"auth\"","id='other'"),
                index.replace("post","get"),index.replace("radio","r&#97;dio"),
                index.replace("<form ","<section "),index.replace("gee-launch","other")))
            reject(() -> SitePackage.page(invalid,null),"Unexpected public page");
        for (var invalid : List.of(article.replace("VISITORS","<form>VISITORS"),
                article.replace("<script ","<script  "),article.replace("<style ","<style  "),
                article.replace("version","revision"),article.replace(ANSWER,SHA.substring(0,16)),
                article.replace("</script>","\"version\":\""+ANSWER+"\"</script>")))
            reject(() -> SitePackage.page(invalid,ANSWER),"Unexpected public page");
        // The tag scanner is also bounded on incomplete input, before a closing tag is available.
        ok(SitePackage.scanTags(FRAME+"<",true,new ArrayList<>())==0);
        for (var end : List.of("<button","<button  "))
            reject(() -> SitePackage.scanTags(FRAME+end,false,new ArrayList<>()),"Unexpected public page");

        var masks=java.util.regex.Pattern.compile("url\\(data:image/svg\\+xml;base64,[A-Za-z0-9+/=]+\\)")
                .matcher(Files.readString(ROOT.resolve("outputs/style.css"))).results().map(m -> m.group()).toList();
        ok(masks.size()==2);
        for (var mask : masks) SitePackage.assets(changed(founder(),"style.css",bytes("a{mask:"+mask+"}")));
        for (var css : List.of("body","body{"))
            reject(() -> SitePackage.assets(changed(founder(),"style.css",bytes(css))),"Unexpected public page");
        String svg="<svg xmlns='http://www.w3.org/2000/svg'>";
        SitePackage.assets(changed(founder(),"Project-G.svg",bytes(svg+"<use href='#mask'/></svg>")));
        for (var invalid : List.of("<!DOCTYPE svg>"+svg+"</svg>","<g><path/></g>",svg+"</svg>","<svg><path/></svg>",
                svg+"<path onload='x'/></svg>",svg+"<path style='x'/></svg>",svg+"<path fill='url(other)'/></svg>"))
            reject(() -> SitePackage.assets(changed(founder(),"Project-G.svg",bytes(invalid))),"Unexpected public page");
        for (var invalid : List.of(index.replace(SitePackage.KB,""),index.replace("/rights/data-sources",""),
                index.replace(RECORDS,""),index.replace("Guide"," "),index.replace("Public reference"," ")))
            reject(() -> SitePackage.catalogue(invalid,false),"Unexpected public page");
        reject(() -> SitePackage.catalogue(patient("body{\0"+RECORDS),true),"Unexpected public page");
        var packed=patient(RECORDS);
        var data=packed.substring(packed.indexOf(SitePackage.KB)+SitePackage.KB.length(),packed.indexOf(KB_END));
        var compressed=Base64.getDecoder().decode(data);
        for (int delta : List.of(-1,1)) {
            String damaged=Base64.getEncoder().encodeToString(Arrays.copyOf(compressed,compressed.length+delta));
            reject(() -> SitePackage.catalogue(packed.replace(data,damaged),true),"Unexpected public page");
        }
    }

    private static void fileChecks(Path tmp) throws Exception {
        ok(!pageKeyValid(null));
        reject(() -> checkSha(null),"reviewed GitHub SHA");
        reject(() -> checkDigest(null),"SHA-256 digest");
        reject(() -> text(new byte[]{(byte)0xff}),"Invalid UTF-8");
        reject(() -> positive("1"),"positive integer");
        reject(() -> object(List.of()),"Expected an object");
        reject(() -> list(Map.of()),"Expected a list");
        reject(() -> newFolder(tmp.resolve("absent/child")),"existing parent");
        var file=Files.createFile(tmp.resolve("bounded"));
        reject(() -> read(file,1),"Invalid file size");
        Files.writeString(file,"ok");
        reject(() -> read(file,1),"Invalid file size");
        for (var size : List.of(1,3))
            reject(() -> read(new ByteArrayInputStream(bytes("ok")),size),"Release file changed");
        var files=new LinkedHashMap<String,byte[]>();
        files.put("first",bytes("one"));
        files.put("absent/second",bytes("two"));
        var target=tmp.resolve("partial");
        reject(() -> save(target,files),"second");
        ok(Files.notExists(target));
    }

    private static ByteBuffer little(byte[] data) {
        return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
    }
    private static void archiveChecks(Path tmp) throws Exception {
        var limits=Map.of("a",4);
        var bytes=new ByteArrayOutputStream();
        try (var out=new ZipOutputStream(bytes)) {
            var entry=new ZipEntry("a");
            var crc=new CRC32();
            crc.update(bytes("data"));
            entry.setMethod(ZipEntry.STORED);
            entry.setSize(4);
            entry.setCrc(crc.getValue());
            out.putNextEntry(entry);
            out.write(bytes("data"));
        }
        var zip=bytes.toByteArray();
        int end=zip.length-22, dir=little(zip).getInt(end+16);
        zip[dir+41]=(byte)0x80; // regular Unix file
        ok(text(ReleaseArchive.unpack(zip,limits,4).get("a")).equals("data"));
        reject(() -> ReleaseArchive.unpack(zip,limits,3),"Invalid release ZIP");
        var empty=zip(Map.of());
        for (var bad : List.of(new byte[65558],empty,Arrays.copyOf(zip,zip.length+1)))
            reject(() -> ReleaseArchive.unpack(bad,limits,4),"Invalid release ZIP");
        // Corrupt one end record, directory field, local header or CRC at a time.
        for (int offset : new int[]{end+4,end+10,end+12,dir,dir+8,dir+32,dir+16,dir+24,0,6,8,26,30}) {
            var bad=zip.clone();
            bad[offset]^=1;
            reject(() -> ReleaseArchive.unpack(bad,limits,4),"Invalid release ZIP");
        }
        for (var bad : List.of(little(zip.clone()).putInt(dir+24,3).array(),
                little(zip.clone()).putInt(end+16,0).array(),little(zip.clone()).putInt(end+12,0).array(),
                little(zip.clone()).putInt(dir+42,dir).array(),little(zip.clone()).putShort(dir+38,(short)16).array()))
            reject(() -> ReleaseArchive.unpack(bad,limits,4),"Invalid release ZIP");

        // One member, with a ZIP64 end-of-directory record and its locator.
        var wide=little(new byte[zip.length+76]);
        wide.put(zip,0,end).putInt(0x06064b50).putLong(44).putShort((short)45).putShort((short)45)
                .putLong(0).putLong(1).putLong(1).putLong(end-dir).putLong(dir)
                .putInt(0x07064b50).putInt(0).putLong(end).putInt(1).put(zip,end,22);
        ok(text(ReleaseArchive.unpack(wide.array(),limits,4).get("a")).equals("data"));
        for (int offset : new int[]{0,16,24,32,60,72}) {
            var bad=wide.array().clone();
            bad[end+offset]^=1;
            reject(() -> ReleaseArchive.unpack(bad,limits,4),"Invalid release ZIP");
        }
        var duplicate=zip(new TreeMap<>(Map.of("a",bytes("one"),"b",bytes("two"))));
        int second=little(duplicate).getInt(duplicate.length-6)+47;
        duplicate[second+46]=duplicate[little(duplicate).getInt(second+42)+30]='a';
        reject(() -> ReleaseArchive.unpack(duplicate,Map.of("a",3,"b",3),6),"Invalid release ZIP");

        // The JDK rejects unknown methods during open. Check the reader's own guard separately.
        var file=Files.write(tmp.resolve("stored.zip"),zip);
        try (var archive=new ZipFile(file.toFile()) {
            @Override public Enumeration<? extends ZipEntry> entries() {
                var unknown=new ZipEntry("a");
                unknown.setSize(4);
                return Collections.enumeration(List.of(unknown));
            }
        }) {
            reject(() -> ReleaseArchive.unpack(archive,Map.of(),4),"Invalid release ZIP");
            reject(() -> ReleaseArchive.unpack(archive,limits,4),"Invalid release ZIP");
        }
    }

    private static void downloadChecks() throws Exception {
        var command=FetchRelease.command("runs/18");
        ok(command.command().equals(List.of("gh","api","--hostname","github.com","--method","GET",
                "repos/"+REPO+"/actions/runs/18")));
        ok(command.environment().get("GH_PROMPT_DISABLED").equals("1")
                && command.environment().get("GH_NO_UPDATE_NOTIFIER").equals("1"));
        class Download extends Process {
            boolean destroyed;
            final int exit;
            Download(int exit) { this.exit=exit; }
            @Override public OutputStream getOutputStream() { return OutputStream.nullOutputStream(); }
            @Override public InputStream getInputStream() { return new ByteArrayInputStream(bytes("abc")); }
            @Override public InputStream getErrorStream() { throw new AssertionError(); }
            @Override public int waitFor() { throw new AssertionError(); }
            @Override public boolean waitFor(long n,TimeUnit unit) { ok(unit.toSeconds(n)==2); return exit>=0; }
            @Override public int exitValue() { ok(exit>=0); return exit; }
            @Override public void destroy() { destroyed=true; }
        }
        for (int exit : List.of(-1,0,1)) {
            var child=new Download(exit);
            if (exit==0) ok(text(FetchRelease.download(child,3)).equals("abc"));
            else reject(() -> FetchRelease.download(child,3),"GitHub download failed");
            ok(child.destroyed);
        }
        var large=new Download(0);
        reject(() -> FetchRelease.download(large,2),"GitHub download failed");
        ok(large.destroyed);
    }
    static void packages(Path tmp) throws Exception {
        Path answer=tmp.resolve("gee-answer.json"), publicZip=tmp.resolve("public.zip"), page=tmp.resolve(PAGE);
        String revision = "{\"Outputs\":{\"Revision\":{\"Value\":\""+ANSWER+"\"}}}";
        String html = patient(RECORDS);
        Files.writeString(page,html);
        Files.writeString(answer,revision);
        Files.write(publicZip,zip(founder()));
        for (String scope : List.of("both","founder","patient","kb")) {
            var candidate = SitePackage.readPackage(tmp,scope);
            SiteTargets.validate(candidate,SHA);
            ok(candidate.answer().equals(ANSWER));
            var expected = all();
            if (scope.equals("patient")) expected.keySet().retainAll(Set.of(PAGE));
            if (scope.equals("founder")) expected.remove(PAGE);
            ok(candidate.files().keySet().equals(expected.keySet()));
            expected.forEach((name,data) -> ok(Arrays.equals(data,candidate.files().get(name))));
        }
        reject(() -> SitePackage.readPackage(tmp,"all"));
        for (var other : List.of("\"X\"","null","123","\"0000000000000000\"","\"zero\",\"Value\":\""+ANSWER+"\"")) {
            Files.writeString(answer,revision.replace("\""+ANSWER+"\"",other));
            reject(() -> SitePackage.readPackage(tmp,"both"));
        }
        Files.writeString(answer,revision);
        for (var other : List.of(changed(founder(),"other",bytes("extra")), changed(founder(),"style.css",new byte[0]),
                changed(founder(),"Project-G.svg",new byte[MIB/4+1]))) {
            Files.write(publicZip,zip(other));
            reject(() -> SitePackage.readPackage(tmp,"founder"));
        }
        for (var invalid : List.of(link(zip(founder())),bytes("bad"))) {
            Files.write(publicZip,invalid);
            reject(() -> SitePackage.readPackage(tmp,"founder"));
        }
        for (var change : List.of(
                List.of("index.html","/rights","/private"),
                List.of("index.html","</form>","<input type='password'></form>"),
                List.of("index.html","</form>","<input type='file'></form>"),
                List.of("index.html","</form>","<input name='address'></form>"),
                List.of("index.html","ENTRY_NONCE","invalid"),
                List.of("index.html","<button ","<button onclick='x' "),
                List.of("index.html","<button ","<iframe "),
                List.of("index.html","value=\"0\"","value=\"3\""),
                List.of("style.css","navy","url(https://example.invalid/)"),
                List.of("style.css","navy","url(data:image/svg+xml;base64,AAAA)"),
                List.of("Project-G.svg","</svg>","<script>bad</script></svg>"),
                List.of("Project-G.svg","</svg>","<use href='https://example.invalid/'/></svg>"))) {
            String key=change.get(0);
            var altered=changed(founder(),key,bytes(text(founder().get(key)).replace(change.get(1),change.get(2))));
            Files.write(publicZip,zip(altered));
            reject(() -> SitePackage.readPackage(tmp,"founder"));
        }
        Files.write(publicZip,zip(founder()));
        for (String token : List.of("VISITORS",SitePackage.ROUTE,SitePackage.ESSAY,"GEE_NONCE","</html>","mountKnowledgeBase")) {
            Files.writeString(page,html.replace(token,""));
            reject(() -> SitePackage.readPackage(tmp,"kb"));
        }
        Files.writeString(page,patient("body{color:navy}\0"+RECORDS));
        SitePackage.readPackage(tmp,"kb");
        for (String invalid : List.of("body{}\0[]","body{}\0\0"+RECORDS,"\0"+RECORDS,
                "body{background:url(https://example.invalid/)}\0"+RECORDS,"[]",RECORDS.replace("Guide","Changed"),
                "bad",RECORDS.replace("https:","http:"),"x".repeat(4*MIB+1))) {
            Files.writeString(page,patient(invalid));
            reject(() -> SitePackage.readPackage(tmp,"kb"));
        }
        Files.delete(page);
        Files.createSymbolicLink(page,answer);
        reject(() -> SitePackage.readPackage(tmp,"patient"));
    }

    static final class GitHub implements FetchRelease.Source {
        static final String NAME = "verified-"+SHA+"-2";
        final Map<String,Object> repo = new HashMap<>(Map.of("id",41,"private",true,"full_name",REPO));
        final Map<String,Object> run = new HashMap<>(Map.of("id",18,"run_attempt",2,"event","push","path",FetchRelease.WORKFLOW,
                "head_sha",SHA,"head_branch","main","status","completed","conclusion","success",
                "head_repository",Map.of("id",41),"repository",repo));
        final Map<String,Object> origin = new HashMap<>(Map.of("id",18,"repository_id",41,"head_repository_id",41,
                "head_sha",SHA,"head_branch","main"));
        final Map<String,Object> item = new HashMap<>(Map.of("id",87,"expired",false,"name",NAME,"workflow_run",origin));
        final Map<String,Object> listing = new HashMap<>(Map.of("total_count",1,"artifacts",List.of(item)));
        final Map<String,byte[]> files = new TreeMap<>();
        byte[] blob;
        int runs,downloads;
        boolean rerun;
        final Path output;
        GitHub(Path output) throws Exception {
            this.output=output;
            FetchRelease.FILES.forEach(name -> files.put(name,bytes(name)));
            set(zip(files));
        }
        void set(byte[] data) {
            blob=data;
            item.put("size_in_bytes",blob.length);
            item.put("digest","sha256:"+digest(blob));
        }
        @Override public byte[] get(String endpoint,int limit) {
            return switch (endpoint) {
                case "runs/18" -> { runs++; yield bytes(Json.stringify(run)); }
                case String value when value.equals("runs/18/artifacts?name="+NAME) -> bytes(Json.stringify(listing));
                case "artifacts/87/zip" -> {
                    downloads++;
                    if (rerun) run.put("run_attempt",3);
                    yield blob;
                }
                default -> throw new AssertionError("Unexpected GitHub path.");
            };
        }
        FetchRelease.Receipt fetch() throws Exception { return new FetchRelease(this).fetch(SHA,18,output,87L,""); }
        void invalid() {
            reject(this::fetch);
            ok(Files.notExists(output,LinkOption.NOFOLLOW_LINKS));
        }
        void badFields(Map<String,Object> record, Map<String,Object> mutations) {
            mutations.forEach((key,value) -> {
                Object old=record.put(key,value);
                invalid();
                record.put(key,old);
            });
        }
    }
    static void fetch(Path tmp) throws Exception {
        var output = tmp.resolve("verified");
        var source = new GitHub(output);
        var service = new FetchRelease(source);
        reject(() -> service.fetch("not-sha",18,output,87L,""));
        reject(() -> service.fetch(SHA,0,output,87L,""));
        reject(() -> service.fetch(SHA,18,output,-1L,""));
        Files.createDirectory(output);
        reject(source::fetch);
        Files.delete(output);
        Files.createSymbolicLink(output,Path.of("missing"));
        reject(source::fetch);
        Files.delete(output);
        ok(source.runs==0);
        source.badFields(source.run,Map.of("id",19,"run_attempt",0,"event","pull_request","head_branch","dev","head_sha","b".repeat(40),
                "path","other","status","in_progress","conclusion","failure","head_repository",Map.of("id",42)));
        source.badFields(source.repo,Map.of("private",false,"full_name","elsewhere","id",-1));
        source.badFields(source.listing,Map.of("total_count",2,"artifacts",List.of(source.item,source.item)));
        source.badFields(source.item,Map.of("id",88,"name","other","expired",true,"digest","","size_in_bytes",FetchRelease.MAX_ARCHIVE+1));
        source.badFields(source.origin,Map.of("id",19,"head_sha","c".repeat(40),"head_branch","elsewhere",
                "repository_id",1,"head_repository_id",2));
        reject(() -> service.fetch(SHA,18,output,87L,DIGEST),"Artifact changed");
        ok(source.downloads==0);
        source.badFields(source.item,Map.of("digest",DIGEST,"size_in_bytes",13));
        byte[] valid = source.blob;
        reject(() -> ReleaseArchive.unpack(valid,Map.of("public.zip",1000),8));
        source.set(bytes("invalid"));
        source.invalid();
        source.set(link(valid));
        source.invalid();
        var corrupted = valid.clone();
        corrupted[30+source.files.keySet().iterator().next().length()] ^= 1;
        source.set(corrupted);
        source.invalid();
        for (String name : List.of("../escape","/unexpected","folder/name","dir\\name","hidden","identity-dev.yml")) {
            var files = new HashMap<>(source.files);
            files.put(name,files.remove(PAGE));
            source.set(zip(files));
            source.invalid();
        }
        source.set(zip(changed(source.files,"extra",bytes("extra"))));
        source.invalid();
        source.set(zip(changed(source.files,PAGE,new byte[0])));
        source.invalid();
        source.set(valid);
        source.rerun=true;
        source.invalid();
        source.rerun=false;
        source.run.put("run_attempt",2);
        source.runs=0;
        var receipt = source.fetch();
        ok(receipt.attempt()==2 && receipt.artifact()==87 && receipt.digest().equals("sha256:"+digest(valid)) && source.runs==2);
        ok(Files.getPosixFilePermissions(output).equals(PosixFilePermissions.fromString("rwx------")));
        try (var children=Files.list(output)) { ok(children.count()==10); }
        for (var name : FetchRelease.FILES) {
            ok(Files.getPosixFilePermissions(output.resolve(name)).equals(PosixFilePermissions.fromString("rw-------")));
            ok(Files.readString(output.resolve(name)).equals(name));
        }
    }

    public static void main(String[] args) throws Exception {
        var tmp = Files.createTempDirectory("gee-release-test-");
        try {
            fileChecks(tmp);
            downloadChecks();
            archiveChecks(tmp);
            pageBoundaries();
            fetch(tmp);
            packages(tmp);
            TestStage.run(tmp);
            TestTargets.run(tmp);
            System.out.printf("PASS %d offline release checks covering artifacts, sites, switch, approval, Alpha, Gamma and rollback%n",
                    assertions);
        } finally {
            try (var walk = Files.walk(tmp)) {
                for (var path : walk.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }
}
