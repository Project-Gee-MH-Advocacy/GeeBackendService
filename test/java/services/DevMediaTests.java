import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static java.nio.charset.StandardCharsets.*;

/** Local media policy, decoder process contract and acceptance of newly reviewed fixtures. */
public final class DevMediaTests extends DevOfflineTests {
    static Map<String,Object> record() {
        return map("kind","text","id","1234ABCD","seq",1,"category","Legal Document","event","","draft",true);
    }
    static void boundaries() {
        eq(Media.text("\ufefftest\r\n\t".getBytes(UTF_8)),"test\r\n\t");
        invalid(()->Media.text(new byte[]{(byte)255}));
        denied(()->Media.detect(new byte[0]));
        denied(()->Media.detect(new byte[Media.PART+1]));
        eq(Media.detect("ÿØÿ".getBytes(ISO_8859_1)),"image");
        eq(Media.detect("ÿû".getBytes(ISO_8859_1)),"audio");
        eq(Media.detect("ID3".getBytes(UTF_8)),"audio");
        for (String text:List.of("RIFFnot wave","1234ftypdata"))
            eq(Media.detect(text.getBytes(UTF_8)),"text");
        eq(Media.wrap("a".repeat(91)),List.of("a".repeat(90),"a"));
        eq(Media.wrap("b ".repeat(46)),List.of("b ".repeat(45).stripTrailing(),"b "));
        denied(()->Media.wrap("x\n".repeat(13501)));
        denied(()->Media.wrap("x\n".repeat(13500)+"a".repeat(91)));
        denied(()->Media.pageMetadata(map(),"text",record(),Collections.nCopies(301,"line")));
        var metadata=map();
        Media.pageMetadata(metadata,"text",record(),Collections.nCopies(300,"line"));
        eq(metadata.get("pageCount"),300);
        Media.pageMetadata(metadata,"text",record(),List.of(" "));
        eq(metadata.get("needsOCR"),true);
        var note=DevDataTests.sample("note.txt");
        var row=record();
        denied(()->DevPdf.preview(row,note,-1));
        denied(()->DevPdf.preview(row,note,1));
        row.put("category","unknown");
        denied(()->Media.process("text",note,row));
        denied(()->new DevPdf(row).importPage(note));
        var original=DevDataTests.sample("Fictional-Record.pdf");
        var pdf=new DevPdf(record());
        check(pdf.importPage(original).contains("silver lantern"));
        denied(()->pdf.importPage(original));
        // Invalid logical pixel extents must be rejected before allocating the raster.
        for (String dimensions:List.of("00000100","01000000","ffff0002")) {
            byte[] gif=HexFormat.of().parseHex("47494638396101000100800000000000ffffff2c00000000"+dimensions+"0002024401003b");
            denied(()->Media.clean(gif));
        }
        String frame="2c0000000001000100000202440100";
        var animated=HexFormat.of().parseHex("47494638396101000100800000000000ffffff"+frame+frame+"3b");
        denied(()->Media.clean(animated));
    }
    static final class Decoder extends Process implements PrepareMedia.Decoder {
        String duration="00:00:02.5",failure="";
        int status,started;
        boolean killed;
        @Override public Process start(ProcessBuilder builder) throws IOException {
            started++;
            var args=builder.command();
            eq(args.subList(6,10),List.of("-protocol_whitelist","pipe","-i","pipe:0"));
            var output=Path.of(args.getLast());
            String name=builder.redirectInput().file().getName();
            check(output.getFileName().toString().startsWith(name+"."));
            boolean audio=args.contains("-vn");
            eq(args.get(args.indexOf("-map")+1),audio?"0:a:0":"0:v:0");
            check(audio?args.contains("16000"):args.contains("scale=480:-2"));
            boolean silent=audio && name.equals("pattern.mp4");
            boolean error=failure.equals(audio?"audio":"image");
            status=error||silent?1:0;
            Files.writeString(builder.redirectError().file().toPath(),silent || error && failure.equals("image")?
                    "matches no streams":error?"decoder failed":"Duration: "+duration);
            if (status==0) Files.writeString(output,"converted "+name);
            return this;
        }
        @Override public boolean waitFor(long timeout,TimeUnit unit) {
            eq(timeout,45L); eq(unit,TimeUnit.SECONDS);
            return !failure.equals("timeout");
        }
        @Override public int waitFor() { return status; }
        @Override public int exitValue() { return status; }
        @Override public void destroy() { killed=true; }
        @Override public InputStream getInputStream() { throw new UnsupportedOperationException(); }
        @Override public InputStream getErrorStream() { throw new UnsupportedOperationException(); }
        @Override public OutputStream getOutputStream() { throw new UnsupportedOperationException(); }
    }
    static void prepare() throws Exception {
        Path dir=Files.createTempDirectory("decoder");
        try {
            var decoder=new Decoder();
            String[] args={Path.of(System.getProperty("java.home"),"bin","java").toString()};
            Action run=()->PrepareMedia.prepare(args,dir,decoder);
            denied(()->PrepareMedia.main(new String[0]));
            decoder.failure="timeout"; expect(IllegalStateException.class,run); check(decoder.killed);
            for (String error:List.of("image","audio")) {
                decoder.failure=error; expect(IllegalStateException.class,run);
            }
            decoder.failure="";
            for (String duration:List.of("00:00:00","24:00:01","unknown")) {
                decoder.duration=duration; denied(run);
            }
            check(!Files.exists(dir.resolve("manifest.json")));
            decoder.started=0; decoder.duration="00:00:02.5";
            run.run(); eq(decoder.started,6);
            var manifest=parse(Files.readAllBytes(dir.resolve("manifest.json")));
            eq(manifest.keySet(),Media.MEDIA.keySet());
            for (String sha:manifest.keySet()) {
                var actual=obj(manifest,sha);
                eq(actual.keySet(),obj(Media.MEDIA,sha).keySet());
                eq(decimal(actual.get("duration")),2.5);
                for (String key:actual.keySet()) if (!key.equals("duration"))
                    eq(actual.get(key),digest(Files.readAllBytes(dir.resolve(Media.FIXTURES.get(sha)+"."+key))));
            }
        } finally {
            try (var files=Files.list(dir)) { for (Path file:files.toList()) Files.delete(file); }
            Files.delete(dir);
        }
    }
    static void synthetic(Path dir) throws Exception {
        check(Files.isSameFile(dir,Path.of(".")) && ROOT.equals(dir.resolve("outputs/AWS/dev")));
        Files.write(ROOT.resolve("fixtures.json"),bytes(map(digest("note".getBytes(UTF_8)),"note.txt")));
        DevCommand.main(new String[]{"prepare-media",Path.of(System.getProperty("java.home"),"bin","java").toString()});
        eq(parse(Files.readAllBytes(ROOT.resolve("media/manifest.json"))),map());
        Path prompt=ROOT.resolve("new.md");
        for (String bad:List.of(" "," leading","\ufeffbad","bad\ttext")) {
            Files.writeString(prompt,bad);
            invalid(()->DevPrompt.read("new.md",1));
        }
        Files.write(prompt,new byte[]{(byte)255});
        invalid(()->DevPrompt.read("new.md",1));
        Files.writeString(prompt,"one\r\n\r\ntwo");
        eq(DevPrompt.read("new.md",2),List.of("one","two"));
        var fixtures=map(digest(new byte[0]),"empty.txt");
        var media=map();
        for (int seconds:List.of(0,86401)) {
            byte[] audio=("ID3"+seconds).getBytes(UTF_8);
            String sha=digest(audio);
            fixtures.put(sha,"recording"+seconds+".mp3");
            media.put(sha,map("duration",seconds));
        }
        String page="%PDF-1.4\n/Count 1 /MediaBox [ 0 0 612 792 ]\n";
        var pdfs=new ArrayList<String>(List.of("%PDF-","%PDF-/Count 1",page+"/Encrypt",page));
        for (int i=1;i<=5;i++) page+="\n"+i+" 0 obj\nexample\nendobj\n";
        page+="/Resources << >> /Rotate 0\n10 0 obj\nstream\n";
        for (String stream:List.of("!z","v","\u0001","!"," z","!!~"))
            pdfs.add(page+stream+"endstream");
        for (String pdf:pdfs) fixtures.put(digest(pdf.getBytes(ISO_8859_1)),"Fictional-Record.pdf");
        Files.write(ROOT.resolve("fixtures.json"),bytes(fixtures));
        Files.write(ROOT.resolve("media/manifest.json"),bytes(media));
        denied(()->Pipeline.intake(new DevTests.Local(),new byte[0],"Legal Document",List.of("Medical"),"A","Test","",List.of(),null));
        for (int seconds:List.of(0,86401)) {
            byte[] audio=("ID3"+seconds).getBytes(UTF_8);
            denied(()->Media.process("audio",audio,record()));
            for (String type:List.of("speech.flac","poster.jpg"))
                expect(UncheckedIOException.class,()->Media.derivative(digest(audio),type));
        }
        for (String pdf:pdfs) {
            Action parse=()->new DevPdf(record()).importPage(pdf.getBytes(ISO_8859_1));
            if (pdf.endsWith(" zendstream") || pdf.endsWith("!!~endstream")) expect(UncheckedIOException.class,parse);
            else denied(parse);
        }
    }
    public static void main(String[] args) throws Exception {
        if (args.length!=0) { synthetic(Path.of(args[1])); return; }
        boundaries(); prepare();
        isolated(DevMediaTests.class,"synthetic",true);
        System.out.println("PASS DEV media, decoder, prompt and PDF boundaries");
    }
}
