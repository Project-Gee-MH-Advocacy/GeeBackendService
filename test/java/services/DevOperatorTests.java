import java.nio.file.*;
import java.util.*;

/** Exercise operator workflows against the same versioned in-memory store as the service contracts. */
public final class DevOperatorTests extends DevOfflineTests {
    static final Drills.Pause PAUSE=millis->check(millis==4000 || millis==5000);
    static Map<String,Object> turn(String speaker,int start,int end) {
        return map("speaker",speaker,"text","Example","start",start,"end",end);
    }
    static final class Worker extends DevTests.Local {
        int queued;
        Worker() { tag="NO_THREATS_FOUND"; }
        @Override void enqueue(String kind,Map<String,?> message) {
            queued++;
            var row=records.get(message.get("id"));
            // The batch drill polls metadata only. Model the worker's completed versioned response.
            if (String.valueOf(row.get("desk")).startsWith("batch-")) {
                String prefix="derived/"+row.get("id")+"/";
                String version=put(prefix+"metadata.json",bytes(map("pageUIDs",List.of())));
                row.putAll(map("prefixKey",prefix,"outputs",map("metadata.json",version),"status","REVIEW"));
                return;
            }
            if (Pipeline.work(this,kind,message).equals("transcribing")) {
                String prefix=str(row,"prefixKey"),name=str(((DevTests.Cloud)aws).last,"TranscriptionJobName");
                var a=DevDataTests.word("Good",0,1); a.put("speaker_label","spk_0");
                var b=DevDataTests.word("morning",1,2); b.put("speaker_label","spk_1");
                put(prefix+"transcript.json",bytes(map("jobName",name,"results",map("items",List.of(a,b)))));
                Speech.complete(this,kind,map("TranscriptionJobName",name));
            }
        }
        void command(String... args) throws Exception {
            DevCommand.run(args,()->this,()->aws,PAUSE,System::nanoTime);
        }
    }
    static void integration() throws Exception {
        Path dir=Files.createTempDirectory("receipts"), receipts=dir.resolve("jobs"), link=dir.resolve("link");
        var worker=new Worker();
        try {
            worker.tag="";
            Drills.Pause resume=new Drills.Pause() {
                int attempts;
                public void sleep(long millis) { eq(millis,5000L); if (++attempts==2) worker.tag="NO_THREATS_FOUND"; }
            };
            DevCommand.run(new String[]{"integration",receipts.toString()},()->worker,()->worker.aws,resume,System::nanoTime);
            var jobs=parse(Files.readAllBytes(receipts));
            eq(jobs.size(),Media.FIXTURES.size());
            worker.command("integration",receipts.toString());
            eq(worker.queued,jobs.size());
            Files.createSymbolicLink(link,receipts);
            denied(()->worker.command("integration",link.toString()));
            var row=worker.records.get(jobs.values().iterator().next());
            for (var change:List.of(map("timeline","approved"),map("draft",false),map("sha","unknown"))) {
                var copy=new LinkedHashMap<>(row); row.putAll(change);
                denied(()->worker.command("integration",receipts.toString()));
                row.clear(); row.putAll(copy);
            }
        } finally {
            Files.deleteIfExists(link); Files.deleteIfExists(receipts); Files.delete(dir);
        }
    }
    static void speech() throws Exception {
        var cloud=new DevTests.Cloud() {
            int calls;
            boolean failed;
            @Override public Map<String,Object> call(String service,String op,Map<String,?> args) {
                if (op.equals("GetTranscriptionJob")) return map("TranscriptionJob",map("TranscriptionJobStatus",
                        failed?"FAILED":++calls==1?"IN_PROGRESS":"COMPLETED"));
                return super.call(service,op,args);
            }
        };
        var a=turn("A",0,1); var b=turn("B",1,2);
        var store=new DevTests.Local(cloud) {
            boolean forbidden;
            int reads;
            Map<String,Object> output=map("reviewRequired",true,"turns",List.of(a,b));
            @Override byte[] read(String key,String version) {
                check(key.endsWith("/speakers.json"));
                if (forbidden) throw new Aws.Failure("Denied",403);
                if (++reads==1) throw new Aws.Failure("NoSuchKey",404);
                return bytes(output);
            }
        };
        Action checkSpeech=()->DevCommand.run(new String[]{"dev_speech"},()->store,()->cloud,PAUSE,System::nanoTime);
        checkSpeech.run();
        eq(cloud.calls,3);
        for (var change:List.of(map("end",1),map("start",-1),map("text",""),map("speaker","A"),map("speaker","Unassigned"))) {
            var original=new LinkedHashMap<>(b); b.putAll(change);
            denied(checkSpeech);
            b.clear(); b.putAll(original);
        }
        store.output.put("reviewRequired",false); denied(checkSpeech);
        store.forbidden=true; expect(Aws.Failure.class,checkSpeech);
        cloud.failed=true; denied(checkSpeech);
    }
    /** Broken desk responses must fail the operator's independent checks, even after a successful poll. */
    static class Responses extends Desk {
        final String fault;
        final Map<String,Object> state=map();
        int count;
        Responses(String fault) { super(new DevTests.Local(),"local"); this.fault=fault; }
        @Override String intake(String sha) { return fault.equals("duplicate")?"same":Media.FIXTURES.get(sha)+"-"+(++count); }
        @Override Map<String,Object> get(String id) {
            var row=map("draft",!fault.equals("published"),"grants",fault.equals("grants")?List.of(map()):List.of(),"sha","x");
            if (fault.equals("timeline")) row.put("timeline","approved");
            if (fault.equals("uids")) row.put("pageUIDs",List.of("unexpected"));
            if (id.equals("12345678") && !fault.equals("noTimeline") && (!Objects.equals(state.get("seq"),2) || fault.equals("deleted")))
                row.put("timeline","approved");
            return row;
        }
        @Override Map<String,Object> poll(String id) { return map("status","REVIEW","output",output(get(id))); }
        @Override Map<String,Object> output(Map<String,Object> row) {
            var a=turn("A",0,1);
            var b=turn("B",fault.equals("negative")?-1:1,fault.equals("reversed")?0:2);
            return map("kind","wrong","pageUIDs",fault.equals("pages")?List.of("unexpected"):List.of(),
                    "turns",fault.equals("oneSpeaker")?List.of(a):List.of(a,b));
        }
        @Override boolean decide(String job,String action) { state.put("action",action); return true; }
        @Override Map<String,Object> save(Map<String,Object> input,String actor,String job) {
            require(!input.get("roles").toString().contains("Provider") && (job==null || !state.containsKey("seq")));
            int seq=num(input,"seq");
            state.put("seq",seq);
            var result=new LinkedHashMap<>(input);
            result.put("id",fault.equals("id")?"bad":"12345678");
            result.put("pageUIDs",switch(fault) {
                case "noPages" -> List.of();
                case "duplicatePages" -> List.of("same","same");
                case "unchanged" -> List.of("old");
                default -> List.of("page-"+seq);
            });
            return result;
        }
        @Override String inline(String id,int seq,String role,int page) {
            if (!id.equals("12345678")) {
                require(role.equals("admin") && !"reject".equals(state.get("action")));
                return fault.equals("emptyDraft")?"":"data";
            }
            require(Objects.equals(state.get("seq"),seq) && (seq==0 && role.startsWith("Friend") || seq==3 && role.startsWith("Retained")));
            return fault.equals("empty"+seq)?"":"data";
        }
        @Override Map<String,Object> hydrate() {
            return map("jobs",fault.equals("leftover")?List.of(map()):List.of(),"records",List.of());
        }
    }
    static void records() throws Exception {
        var worker=new Worker();
        worker.command("dev_records");
        eq(worker.queued,Media.FIXTURES.size());
        for (String fault:List.of("timeline","uids","pages","oneSpeaker","negative","reversed","emptyDraft","id",
                "noPages","duplicatePages","noTimeline","empty0","unchanged","deleted","empty3","leftover","history")) {
            var desk=new Responses(fault) {
                @Override String intake(String sha) {
                    state.clear();
                    return super.intake(sha);
                }
                @Override Map<String,Object> poll(String id) {
                    state.clear(); return super.poll(id);
                }
                @Override Map<String,Object> get(String id) {
                    if (!id.equals("12345678")) state.clear();
                    return super.get(id);
                }
            };
            denied(()->DevCommand.records(desk,PAUSE));
        }
    }
    static void batch() throws Exception {
        var worker=new Worker();
        worker.command("dev_batch");
        eq(worker.queued,100);
        for (String fault:List.of("duplicate","published","timeline","grants","wrong","pages","missing","records")) {
            var desk=new Responses(fault) {
                @Override Map<String,Object> poll(String job) {
                    var state=super.poll(job);
                    if (!fault.equals("wrong")) obj(state,"output").put("kind",Media.detect(Media.sample(DevTests.sha(job.split("-")[0]))));
                    return state;
                }
                @Override Map<String,Object> hydrate() {
                    return map("jobs",Collections.nCopies(fault.equals("missing")?99:100,map()),"records",List.of(map()));
                }
            };
            denied(()->DevCommand.batch(desk,PAUSE,System::nanoTime));
        }
        var clock=new java.util.concurrent.atomic.AtomicLong();
        denied(()->DevCommand.batch(new Responses("timeout"),PAUSE,()->clock.getAndAdd(900_000_000_000L)));
    }
    public static void main(String[] args) throws Exception {
        denied(()->DevCommand.main(new String[0]));
        denied(()->DevCommand.main(new String[]{"integration"}));
        invalid(()->DevCommand.main(new String[]{"unknown"}));
        denied(()->DevCommand.main(new String[]{"prepare-media","missing/offline-decoder"}));
        integration(); speech(); records(); batch();
        System.out.println("PASS offline DEV operator workflows");
    }
}
