import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.*;

/**
 * Optional maintainer tool for adding a reviewed fictional audio/video fixture.
 * Existing packages require only the JDK. Decode once with a local, trusted FFmpeg binary,
 * then pin outputs to the source digest. Lambda never runs an external decoder.
 */
final class PrepareMedia extends Dev {
    interface Decoder { Process start(ProcessBuilder command) throws java.io.IOException; }
    public static void main(String[] args) throws Exception {
        prepare(args,ROOT.resolve("media"),ProcessBuilder::start);
    }
    static void prepare(String[] args,Path dest,Decoder decoder) throws Exception {
        require(args.length==1 && Files.isExecutable(Path.of(args[0])));
        var manifest=map();
        Files.createDirectories(dest);
        for (var entry:parse(resource("fixtures.json")).entrySet()) {
            String name=entry.getValue().toString(), sha=entry.getKey();
            if(!name.matches("[A-Za-z0-9_-]+\\.(mp4|mp3|wav)")) continue;
            byte[] data=resource("samples/"+name);
            require(digest(data).equals(sha));
            Path tmp=Files.createTempFile("gee-media-",".log");
            Path input=ROOT.resolve("../../tests/fictional").resolve(name);
            try {
                var details=map();
                for (String type:List.of("poster.jpg","speech.flac")) {
                    if(type.equals("poster.jpg") && !name.endsWith(".mp4")) continue;
                    String out=name+"."+type;
                    var command=new ArrayList<>(List.of(args[0],"-nostdin","-hide_banner","-nostats","-xerror","-y","-protocol_whitelist","pipe","-i","pipe:0"));
                    command.addAll(type.equals("poster.jpg")?List.of("-map","0:v:0","-frames:v","1","-vf","scale=480:-2","-update","1"):
                        List.of("-map","0:a:0","-vn","-ac","1","-ar","16000","-sample_fmt","s16","-map_metadata","-1","-f","flac"));
                    command.add(dest.resolve(out).toString());
                    var proc=decoder.start(new ProcessBuilder(command).redirectInput(input.toFile()).redirectError(tmp.toFile()));
                    if (!proc.waitFor(45,TimeUnit.SECONDS)) { proc.destroyForcibly(); throw new IllegalStateException("Media timeout"); }
                    String info=Files.readString(tmp);
                    if(proc.exitValue()!=0 && type.equals("speech.flac") && info.contains("matches no streams")) continue;
                    if(proc.exitValue()!=0) throw new IllegalStateException(info);
                    if(!details.containsKey("duration")) {
                        var match=Pattern.compile("(?:Duration: |time=)(\\d+):(\\d+):([\\d.]+)").matcher(info);
                        require(match.find());
                        double seconds=3600*decimal(match.group(1))+60*decimal(match.group(2))+decimal(match.group(3));
                        require(seconds>0 && seconds<=86400);
                        details.put("duration",seconds);
                    }
                    details.put(type,digest(Files.readAllBytes(dest.resolve(out))));
                }
                manifest.put(sha,details);
            } finally { Files.deleteIfExists(tmp); }
        }
        Files.write(dest.resolve("manifest.json"),bytes(manifest));
    }
}
