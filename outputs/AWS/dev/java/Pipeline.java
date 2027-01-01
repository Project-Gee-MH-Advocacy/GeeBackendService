import java.time.LocalDate;
import java.util.*;

/** Synthetic intake, malware-scan gate, derived files and approval transaction. */
public final class Pipeline extends Dev {
    static final List<String> MATTERS=List.of("Divorce","Criminal","Medical");
    static final Map<String,List<String>> SCOPES=Map.of("Medical Treatment Provider",List.of("Medical"),
        "Friend or Family Member",List.of("Medical","Divorce"),"Retained Legal Counsel",MATTERS);
    static boolean allows(String role,Object matters) {
        return matters instanceof List<?> list && !list.isEmpty() && SCOPES.getOrDefault(role,List.of()).containsAll(list);
    }
    static Map<String,Object> intake(DevStore store,byte[] data,String category,List<String> matters,String reporter,
                                     String description,String occurrence,List<String> people,String desk) {
        String sha=digest(data),id=token(16).toUpperCase(Locale.ROOT),at=now();
        require(!matters.isEmpty() && matters.size()<=3 && MATTERS.containsAll(matters) && !reporter.isBlank());
        require(!description.isBlank() && description.strip().length()<=480 && Media.FIXTURES.containsKey(sha)
            && Media.COLORS.containsKey(category) && Media.validSize(data.length));
        if(!occurrence.isEmpty()) LocalDate.parse(occurrence);
        var record=map("draft",true,"id",id,"seq",0,"created",at.substring(0,10),"event",occurrence,
            "sortDate",occurrence.isEmpty()?"UNKNOWN":occurrence,"updated",at,"category",category,"matters",matters,
            "description",description,"reporter",reporter,"sha",sha,"status","SCAN","people",people,"grants",List.of());
        if(desk!=null) record.putAll(map("desk",desk,"positionNs",stamp()));
        record.put("version",store.put("intake/"+id,data));
        store.insert(record);
        return record;
    }
    static void route(DevStore store,String id,String version) {
        var r=store.get(id);
        require(version.equals(r.get("version")) && Set.of("SCAN","QUEUED").contains(r.get("status")));
        String kind=Media.detect(store.original(r));
        store.update(id,"#s=:q, kind=:k","(#s=:scan OR #s=:q) AND #v=:v",map("#s","status","#v","version"),
            map(":q","QUEUED",":scan","SCAN",":v",version,":k",kind));
        store.enqueue(kind,map("id",id,"version",version));
    }
    static String work(DevStore store,String kind,Map<String,?> msg) {
        String id=str(msg,"id"),version=str(msg,"version");
        var row=store.get(id);
        require(version.equals(row.get("version")) && kind.equals(row.get("kind")));
        if(Set.of("TRANSCRIBING","REVIEW","REJECTED","APPROVED","DELETED").contains(row.get("status"))) return "duplicate";
        require("QUEUED".equals(row.get("status")));
        byte[] input=store.original(row);
        var result=Media.process(kind,input,row);
        result.files().put("metadata.json",bytes(result.metadata()));
        String prefix="derived/"+kind+"/"+id+"/"+token(12)+"/";
        var versions=map();
        result.files().forEach((name,content)->versions.put(name,store.put(prefix+name,content)));
        byte[] audio=Set.of("audio","video").contains(kind)?Speech.extract(input):null;
        if(audio!=null) Speech.start(store,prefix,audio);
        String status=audio==null?"REVIEW":"TRANSCRIBING";
        store.update(id,"#s=:r, outputs=:o, prefixKey=:p","#s=:q AND #v=:v AND kind=:k",
            map("#s","status","#v","version"),map(":q","QUEUED",":v",version,":k",kind,":r",status,":o",versions,":p",prefix));
        return status.toLowerCase(Locale.ROOT);
    }
    static String review(DevStore store,String id,String version,List<Map<String,Object>> grants,String approver,String comment) {
        var current=store.get(id);
        require(!approver.isBlank() && comment.length()<=1000 && "REVIEW".equals(current.get("status")) && version.equals(current.get("version")));
        require(current.get("matters") instanceof List<?> matters && !matters.isEmpty());
        for(var grant:grants) require(!str(grant,"account").isBlank() && allows(str(grant,"role"),current.get("matters")));
        String asset=token(4).toUpperCase(Locale.ROOT);
        var approved=new LinkedHashMap<>(current);
        approved.putAll(map("id",asset,"draft",false,"approval",map("actor",approver,"stamp",now(),"comment",comment),
            "grants",grants,"status","APPROVED","timeline","approved","job",id));
        var result=Media.process(str(current,"kind"),store.original(current),approved);
        String key="approved/"+asset+"/"+token(16)+"/copy.pdf";
        approved.putAll(map("pageUIDs",result.metadata().get("pageUIDs"),"copyKey",key,"copyVersion",store.put(key,result.files().get("copy.pdf"))));
        store.save(approved,current,true);
        return asset;
    }
    static List<Map<String,Object>> lookup(DevStore store,String account,String role,boolean active,String person,String category,String start,String end) {
        require(active && !account.isBlank() && !role.isBlank());
        var results=new ArrayList<Map<String,Object>>();
        for(var row:store.timeline()) {
            if(!"APPROVED".equals(row.get("status")) || !allows(role,row.get("matters")) ||
                !rows(row.get("grants")).contains(map("account",account,"role",role))) continue;
            if(person!=null && !((List<?>)row.get("people")).contains(person) || category!=null && !category.equals(row.get("category"))) continue;
            String event=str(row,"event");
            if(start!=null && event.compareTo(start)<0 || end!=null && (event.isEmpty() || event.compareTo(end)>0)) continue;
            var entry=map();
            for(String field:List.of("id","seq","created","event","updated","category","matters","people","kind")) entry.put(field,row.get(field));
            results.add(entry);
        }
        return results;
    }
    static List<Map<String,Object>> selfTest(DevStore store,String kind) {
        return exercise(store,kind,true);
    }
    private static List<Map<String,Object>> exercise(DevStore store,String kind,boolean publish) {
        var results=new ArrayList<Map<String,Object>>();
        for(String sha:Media.FIXTURES.keySet()) {
            byte[] data=Media.sample(sha);
            if(!Media.detect(data).equals(kind)) continue;
            String id=sha.substring(0,8).toUpperCase(Locale.ROOT),prefix="selftest/"+kind+"/"+id+"/";
            var record=map("draft",true,"id",id,"seq",0,"category","Contemporaneous Evidence","matters",List.of("Medical"),
                "reporter","SELF","description","Fictional "+kind+" processing sample.","event","2026-12-30","created",now().substring(0,10),"updated",now());
            var result=Media.process(kind,data,record);
            var files=result.files();
            files.put("metadata.json",bytes(result.metadata())); files.put("record.json",bytes(record)); files.put("fixture.bin",data);
            if(publish) files.forEach((name,body)->store.put(prefix+name,body));
            var report=map("id",id,"files",files.keySet().stream().sorted().toList());
            if(Set.of("audio","video").contains(kind)) {
                byte[] audio=Speech.extract(data);
                if(publish && audio!=null) report.put("job",Speech.start(store,prefix+token(12)+"/",audio));
            }
            results.add(report);
        }
        require(!results.isEmpty());
        return results;
    }
    static Object handle(DevStore store,String kind,String arn,Map<String,?> event) {
        require(TYPES.contains(kind));
        if(Set.of("audio","video").contains(kind) && "aws.transcribe".equals(event.get("source")))
            return Speech.complete(store,kind,obj(event,"detail"));
        if(event.equals(Map.of("deploymentCheck",true)))
            return map("kind",kind,"fixtures",exercise(store,kind,false).size());
        if(event.equals(Map.of("selfTest",true))) return selfTest(store,kind);
        require(event.get("Records") instanceof List<?>);
        var failures=new ArrayList<Map<String,Object>>();
        for(var entry:rows(event.get("Records"))) {
            try {
                require(arn!=null && arn.equals(entry.get("eventSourceARN")));
                work(store,kind,obj(Json.parse(str(entry,"body"))));
            } catch(RuntimeException e) {
                failures.add(map("itemIdentifier",str(entry,"messageId")));
            }
        }
        return map("batchItemFailures",failures);
    }
    public Object handleRequest(Map<String,Object> event) {
        return handle(DevStore.lambda(),System.getenv("KIND"),System.getenv("SOURCE_ARN"),event);
    }
}
