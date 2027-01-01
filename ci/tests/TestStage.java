import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

final class TestStage extends TestRelease {
    private static class Storage extends Stage.Memory {
        final List<Long> starts = new ArrayList<>();
        final Map<String,Integer> counts = new HashMap<>();
        final AtomicInteger active = new AtomicInteger(), peak = new AtomicInteger();
        String error = "";
        int writes;
        @Override String put(String bucket, String key, String owner, byte[] data,
                            Map<String,String> headers,String kms,String etag) {
            ok(key.equals("releases/"+SHA+"/"+DIGEST.substring(7)+"/"+key.substring(key.lastIndexOf('/')+1)));
            ok(MIME.get(key.substring(key.lastIndexOf('/')+1)).equals(headers.get("content-type")));
            writes++;
            return super.put(bucket,key,owner,data,headers,kms,etag);
        }
        @Override Aws.Response get(String bucket, String key, String owner) {
            int i;
            synchronized (this) {
                starts.add(System.nanoTime());
                i=starts.size();
                counts.merge(key,1,Integer::sum);
                peak.accumulateAndGet(active.incrementAndGet(),Math::max);
            }
            try {
                if (bucket.endsWith("gamma") && i>=5 && i<=8) {
                    try { Thread.sleep(660); } catch (InterruptedException e) { throw new AssertionError(e); }
                }
                var result=super.get(bucket,key,owner);
                return switch (error) {
                    case "bytes" -> new Aws.Response(200,result.headers(),bytes("unexpected"));
                    case "throw" -> throw new IllegalStateException("private diagnostic");
                    case "" -> result;
                    default -> new Aws.Response(200,changed(result.headers(),error,"unexpected"),result.body());
                };
            } finally { active.decrementAndGet(); }
        }
    }
    static void run(Path tmp) throws Exception {
        var files = all();
        for (String stage : List.of("alpha","gamma")) {
            var store = new Storage();
            var output = tmp.resolve(stage);
            var report = new Stage(stage,SHA,DIGEST,files,store,System::nanoTime).deploy(output);
            int repeats = stage.equals("gamma") ? 6 : 1;
            ok(store.writes==4 && store.starts.size()==4*repeats && store.counts.size()==4);
            ok(store.counts.values().stream().allMatch(n->n==repeats));
            ok(store.peak.get()<=3 && report.get("requests")==4*repeats && report.get("assets")==4 && report.get("failed")==0);
            ok(report.get("bytes")==files.values().stream().mapToLong(a -> a.length).sum()*repeats);
            ok(report.values().stream().allMatch(n -> n>=0));
            for (int i=4; i<store.starts.size(); i++)
                ok(store.starts.get(i)-store.starts.get(i-4)>=1_000_000_000L);
            for (String name : files.keySet()) ok(Arrays.equals(Files.readAllBytes(output.resolve(name)),files.get(name)));
        }
        var store = new Storage();
        reject(() -> new Stage("prod",SHA,DIGEST,files,store,System::nanoTime));
        reject(() -> new Stage("alpha","../",DIGEST,files,store,System::nanoTime));
        reject(() -> new Stage("alpha",SHA,"sha256:../",files,store,System::nanoTime));
        for (var invalid : List.of(founder(),changed(files,"extra",bytes("data")),
                changed(files,"style.css",new byte[0]), changed(files,"Project-G.svg",new byte[MIB/4+1])))
            reject(() -> new Stage("alpha",SHA,DIGEST,invalid,store,System::nanoTime));
        ok(store.starts.isEmpty() && store.writes==0);
        var output = tmp.resolve("failed");
        for (String fault : List.of("content-length","x-amz-server-side-encryption","bytes","throw")) {
            var bad = new Storage();
            bad.error=fault;
            reject(() -> new Stage("gamma",SHA,DIGEST,files,bad,System::nanoTime).deploy(output),"Stage read failed");
            ok(bad.starts.size()==1 && Files.notExists(output));
        }
        reject(() -> new Stage("alpha",SHA,DIGEST,changed(files,"index.html",bytes("bad")),store,System::nanoTime)
                .deploy(output),"integration");
        for (long seconds : new long[]{6,11}) {
            var calls = new AtomicInteger();
            reject(() -> new Stage("alpha",SHA,DIGEST,files,new Storage(),()->calls.incrementAndGet()>2?seconds*1_000_000_000L:0L)
                    .deploy(output),seconds==6?"p95":"maximum latency");
        }
        var env = Map.of("GITHUB_SHA",SHA,"GITHUB_REF","refs/heads/main","GITHUB_RUN_ATTEMPT","1",
                "GITHUB_REPOSITORY",ReleaseSource.REPO,"GITHUB_REPOSITORY_ID","1520090859",
                "GITHUB_REPOSITORY_OWNER_ID","375974457","RELEASE_APPROVAL","PUBLISH "+SHA,"GITHUB_EVENT_NAME","workflow_dispatch");
        for (var stage : List.of("alpha","gamma","prod")) {
            Release.authorize(stage,SHA,env);
            for (var field : List.of("GITHUB_REPOSITORY","GITHUB_REPOSITORY_ID","GITHUB_REPOSITORY_OWNER_ID")) {
                var missing = new HashMap<>(env);
                missing.remove(field);
                reject(() -> Release.authorize(stage,SHA,missing));
            }
        }
        for (var k : env.keySet()) reject(() -> Release.authorize("prod",SHA,changed(env,k,"invalid")));
        for (var k : List.of("AWS_ACCESS_KEY_ID","AWS_SECRET_ACCESS_KEY","AWS_SESSION_TOKEN","AWS_WEB_IDENTITY_TOKEN_FILE"))
            reject(() -> Release.ensureOffline(Map.of(k,"x")));
        reject(() -> Release.execute(new String[]{"rehearse","prod","--folder","never","--sha",SHA,"--digest",DIGEST}));
        reject(() -> Release.execute(new String[]{"fetch-release","--sha",SHA,"--sha",SHA}));
    }
}
