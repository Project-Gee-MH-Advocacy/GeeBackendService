import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/** Four integration reads, followed on Gamma by five more passes with three workers and a shared rate gate. */
final class Stage extends ReleaseSupport {
    private static final List<String> NAMES = List.of("index.html","style.css","Project-G.svg",PAGE);
    private static final long SPACING = 251_000_000L;
    private final String owner, bucket, prefix;
    private final boolean gamma;
    private final Map<String,byte[]> files;
    private final ReleaseCloud cloud;
    private final LongSupplier nanos;
    private final AtomicBoolean failed = new AtomicBoolean();
    private long next;
    private final Map<String,byte[]> verified = new TreeMap<>();

    // No real transport, credentials or network fallback. Used only by the distinct rehearsal command and offline tests.
    static class Memory extends ReleaseCloud {
        private final Map<String,byte[]> objects = new HashMap<>();
        Memory() { super(null); }
        @Override String account() { return "123456789012"; }
        @Override String put(String bucket, String key, String owner, byte[] data,
                             Map<String,String> headers, String kms, String etag) {
            require(kms==null && etag==null && owner.equals(account()) &&
                    bucket.matches("project-gee-web-"+account()+"-(alpha|gamma)"), "Unexpected rehearsal write.");
            objects.putIfAbsent(bucket+"/"+key,data.clone());
            return null;
        }
        @Override Aws.Response get(String bucket, String key, String owner) {
            require(owner.equals(account()), "Unexpected rehearsal owner.");
            var data = objects.get(bucket+"/"+key);
            return new Aws.Response(200, Map.of("content-length",Integer.toString(data.length),
                    "x-amz-server-side-encryption","AES256"),data.clone());
        }
    }

    Stage(String stage, String sha, String digest, Map<String,byte[]> files, ReleaseCloud cloud, LongSupplier nanos) {
        require(Set.of("alpha","gamma").contains(stage), "Unknown test stage.");
        checkSha(sha);
        checkDigest(digest);
        require(files.keySet().equals(LIMITS.keySet()), "Expected all four assets.");
        files.forEach((name,data) -> require(data.length > 0 && data.length <= LIMITS.get(name), "Invalid asset size."));
        this.files = files;
        this.cloud = cloud;
        this.nanos = nanos;
        owner = cloud.account();
        require(owner.matches("[0-9]{12}"), "Invalid stage account.");
        gamma = stage.equals("gamma");
        bucket = "project-gee-web-"+owner+"-"+stage;
        prefix = "releases/"+sha+"/"+digest.substring(7)+"/";
    }
    private synchronized long start() throws InterruptedException {
        if (gamma) {
            long pause;
            while ((pause = next - nanos.getAsLong()) > 0) TimeUnit.NANOSECONDS.sleep(pause);
        }
        require(!failed.get(), "Stage exercise stopped.");
        long now = nanos.getAsLong();
        next = now + SPACING;
        return now;
    }
    private long elapsed(long start) { return Math.ceilDiv(nanos.getAsLong()-start,1_000_000L); }
    private long readObject(String name, boolean capture) throws InterruptedException {
        byte[] expected = files.get(name);
        long time = start();
        try {
            var result = cloud.get(bucket,prefix+name,owner);
            require(result.status()==200 && "AES256".equals(result.header("x-amz-server-side-encryption"))
                    && Integer.toString(expected.length).equals(result.header("content-length"))
                    && Arrays.equals(expected,result.body()), "Invalid stage read.");
            if (capture) verified.put(name,result.body());
            long ms = elapsed(time);
            require(ms<=10_000,"Slow read.");
            return ms;
        } catch (RuntimeException e) {
            failed.set(true);
            throw new Refused("Stage read failed, differed or exceeded maximum latency.");
        }
    }

    private void integration() {
        String home = text(verified.get("index.html")), patient = text(verified.get(PAGE));
        String css = text(verified.get("style.css")), svg = text(verified.get("Project-G.svg"));
        require(home.contains("href=\"/style.css\"") && home.contains("href=\"/Project-G.svg\"")
                && css.contains("{") && css.contains("}") && svg.contains("<svg") && svg.contains("</svg>")
                && count(patient,SitePackage.ESSAY)==1 && count(patient,SitePackage.ROUTE)==4 && patient.contains("GEE_NONCE"),
                "Public page or asset integration failed.");
    }
    Map<String,Long> deploy(Path output) throws Exception {
        newFolder(output);
        for (var name : NAMES)
            cloud.put(bucket,prefix+name,owner,files.get(name),Map.of("content-type",MIME.get(name)),null,null);
        long start = nanos.getAsLong();
        next = start;
        var times = new ArrayList<Long>();
        for (String name : NAMES) times.add(readObject(name,true));
        integration();
        if (gamma) {
            try (var pool = Executors.newFixedThreadPool(3)) {
                var calls = new ArrayList<Future<Long>>();
                for (int i=0; i<5; i++) for (String name : NAMES)
                    calls.add(pool.submit(() -> readObject(name,false)));
                for (var call : calls) times.add(call.get());
            } catch (ExecutionException e) {
                throw new Refused("Gamma read failed, differed or exceeded maximum latency.");
            }
        }
        Collections.sort(times);
        long p95 = times.get((int)Math.ceil(times.size() * 0.95) - 1);
        require(p95<=5000, "Stage read p95 exceeded five seconds.");
        long size = verified.values().stream().mapToLong(b -> b.length).sum();
        var report = Map.of("assets",4L,"requests",(long)times.size(),"failed",0L,"bytes",size*(times.size()/4),
                "p95_ms",p95,"max_ms",times.getLast(),"elapsed_ms",elapsed(start));
        save(output,verified);
        return report;
    }
}
