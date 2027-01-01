import java.nio.file.*;
import java.util.*;
import java.util.function.*;

/** Standalone DEV operator commands. Service verification never calls these entry points. */
final class DevCommand extends Dev {
    static String sha(String filename) {
        return Media.FIXTURES.entrySet().stream().filter(e->filename.equals(e.getValue())).findFirst().orElseThrow().getKey();
    }
    static void denied(Runnable operation) {
        try { operation.run(); } catch(SecurityException expected) { return; }
        throw new AssertionError("DEV policy should have denied this request");
    }
    static void batch(Desk desk,Drills.Pause pause,LongSupplier nanos) throws Exception {
        var inputs=Map.of("note.txt","text","desk.png","image","signal.wav","audio","pattern.mp4","video");
        var jobs=new HashMap<String,String>();
        for(int i=0;i<25;i++) inputs.forEach((name,kind)->jobs.put(desk.intake(sha(name)),kind));
        require(jobs.size()==100);
        var waiting=new HashSet<>(jobs.keySet());
        long end=nanos.getAsLong()+900_000_000_000L;
        while(!waiting.isEmpty() && nanos.getAsLong()<end) {
            for(String job:List.copyOf(waiting)) {
                var state=desk.poll(job);
                require(Set.of("SCAN","QUEUED","TRANSCRIBING","REVIEW").contains(state.get("status")));
                if(!"REVIEW".equals(state.get("status"))) continue;
                var row=desk.get(job); var output=obj(state,"output");
                require(Boolean.TRUE.equals(row.get("draft")) && !row.containsKey("timeline") && rows(row.get("grants")).isEmpty());
                require(jobs.get(job).equals(output.get("kind")) && List.of().equals(output.get("pageUIDs")));
                waiting.remove(job);
            }
            System.out.println("Outputs ready "+(100-waiting.size()));
            if(!waiting.isEmpty()) pause.sleep(5000);
        }
        require(waiting.isEmpty());
        var snapshot=desk.hydrate();
        require(rows(snapshot.get("jobs")).size()==100 && rows(snapshot.get("records")).isEmpty());
        for(String role:Pipeline.SCOPES.keySet()) require(desk.index(role).isEmpty());
    }
    static void speech(DevStore store,Drills.Pause pause) throws Exception {
        String sha=sha("dialogue.mp4"),prefix="selftest/audio/"+sha.substring(0,8).toUpperCase(Locale.ROOT)+"/"+token(12)+"/";
        String name=Speech.start(store,prefix,Speech.extract(Media.sample(sha)));
        Drills.waitFor(80,4,pause,()->{
            String status=str(obj(store.aws.call("transcribe","GetTranscriptionJob",map("TranscriptionJobName",name)),"TranscriptionJob"),"TranscriptionJobStatus");
            require(!status.equals("FAILED"));
            if(!status.equals("COMPLETED")) return false;
            Map<String,Object> output;
            try { output=parse(store.read(prefix+"speakers.json",null)); }
            catch(Aws.Failure e) { if(e.code.equals("NoSuchKey")) return false; throw e; }
            var turns=rows(output.get("turns"));
            var labels=new HashSet<String>();
            for(var turn:turns) {
                labels.add(str(turn,"speaker"));
                require(decimal(turn.get("end"))>decimal(turn.get("start")) && decimal(turn.get("start"))>=0 && !str(turn,"text").isBlank());
            }
            require(Boolean.TRUE.equals(output.get("reviewRequired")) && labels.size()>=2 && !labels.contains("Unassigned"));
            return true;
        });
    }
    static void records(Desk desk,Drills.Pause pause) throws Exception {
        var jobs=new LinkedHashMap<String,String>();
        Media.FIXTURES.forEach((key,name)->jobs.put((String)name,desk.intake(key)));
        Drills.waitFor(95,4,pause,()->{
            var states=jobs.values().stream().map(job->desk.poll(job).get("status")).toList();
            return new HashSet<>(states).equals(Set.of("REVIEW"));
        });
        require(rows(desk.hydrate().get("records")).isEmpty());
        String member="Friend or Family Member",provider="Medical Treatment Provider",lawyer="Retained Legal Counsel";
        jobs.forEach((name,job)->{
            var row=desk.get(job);
            var output=desk.output(row);
            require(!row.containsKey("timeline") && !row.containsKey("pageUIDs") && List.of().equals(output.get("pageUIDs")));
            denied(()->desk.inline(job,0,member,0));
            require(!desk.inline(job,0,"admin",0).isEmpty());
            if(name.equals("signal.mp3")) { desk.decide(job,"reject"); denied(()->desk.inline(job,0,"admin",0)); return; }
            var turns=rows(output.get("turns"));
            if(name.equals("dialogue.mp4")) {
                require(turns.stream().map(t->t.get("speaker")).distinct().count()>=2);
                for(var t:turns) require(decimal(t.get("end"))>=decimal(t.get("start")) && decimal(t.get("start"))>=0);
            }
            desk.decide(job,"defer");
            var input=map("title","Synthetic fixture","seq",0,"matters",List.of("Medical","Divorce"),
                "category","Legal Document","created","2026-12-30","event","","reporter",map("key","00000000"),"description","A fictional test.",
                "people",List.of(map("key","10000000","kind","Friend","name","Alex","icon","U")),"roles",List.of(provider),
                "approval",map("job",job,"comment","Synthetic approval"),"file",map("name",name,"fixture",row.get("sha")));
            if(!turns.isEmpty()) input.put("speakers",map(turns.getFirst().get("speaker"),"10000000"));
            denied(()->desk.save(input,"Admin",job));
            input.put("roles",List.of(member));
            var a=desk.save(input,"Admin",job);
            denied(()->desk.save(input,"Admin",job));
            String id=str(a,"id"); var uids=(List<?>)a.get("pageUIDs");
            require(id.matches("[0-9A-F]{8}") && !uids.isEmpty() && new HashSet<>(uids).size()==uids.size());
            require("approved".equals(desk.get(id).get("timeline")) && !desk.inline(id,0,member,0).isEmpty());
            denied(()->desk.inline(id,0,provider,0));
            a.putAll(map("seq",1,"title","Updated","roles",List.of(lawyer),"category","Medical Record"));
            var revision=desk.save(a,"Admin",null);
            require(!uids.equals(revision.get("pageUIDs")));
            denied(()->desk.inline(id,1,member,0)); denied(()->desk.inline(id,0,"admin",0));
            revision.put("deleted",revision.remove("file")); revision.put("seq",2);
            var deleted=desk.save(revision,"Admin",null);
            require(!desk.get(id).containsKey("timeline")); denied(()->desk.inline(id,2,"admin",0));
            deleted.put("file",deleted.remove("deleted")); deleted.put("seq",3);
            desk.save(deleted,"Admin",null);
            require(!desk.inline(id,3,lawyer,0).isEmpty());
        });
        var snapshot=desk.hydrate();
        require(rows(snapshot.get("jobs")).isEmpty() && rows(snapshot.get("records")).size()==(jobs.size()-1)*4);
    }
    public static void main(String[] args) throws Exception {
        run(args,DevStore::configure,Dev::local,Thread::sleep,System::nanoTime);
    }
    static void run(String[] args,Supplier<DevStore> stores,Supplier<Aws> clients,Drills.Pause pause,LongSupplier nanos) throws Exception {
        require(args.length>0);
        int count=switch(args[0]) {
            case "integration","vault_restore","deploy_sonnet_watch","prepare-media" -> 2;
            default -> 1;
        };
        require(args.length==count);
        switch(args[0]) {
            case "integration" -> Drills.integration(Path.of(args[1]),stores.get(),pause);
            case "vault_restore" -> Drills.vault(args[1],stores,pause);
            case "recovery" -> Drills.recovery(stores.get(),pause);
            case "deploy_sonnet_watch" -> DeployWatch.deploy(args[1],clients,pause);
            case "sonnet" -> Sonnet.run(new String[0],clients);
            case "dev_operations" -> Drills.operations(stores.get(),pause);
            case "dev_speech" -> speech(stores.get(),pause);
            case "dev_records" -> records(new Desk(stores.get(),"suite-"+token(8)),pause);
            case "dev_batch" -> batch(new Desk(stores.get(),"batch-"+token(10)),pause,nanos);
            case "prepare-media" -> PrepareMedia.main(new String[]{args[1]});
            default -> throw new IllegalArgumentException("Unknown DEV command");
        }
    }
}
