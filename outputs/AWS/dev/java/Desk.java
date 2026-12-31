import java.util.*;

/** Desk operations are accessible only after the local broker has checked the actor. */
final class Desk extends Dev {
    final DevStore store;
    final String name;
    Desk(String workspace) { this(DevStore.configure(),workspace); }
    Desk(DevStore store,String workspace) {
        require(workspace!=null && !workspace.isBlank());
        this.store=store; name=workspace;
    }
    Object request(String task,Map<String,?> args) {
        return switch(task) {
            case "intake" -> intake(str(args,"sha"));
            case "poll" -> poll(str(args,"job"));
            case "decide" -> decide(str(args,"job"),str(args,"action"));
            case "save" -> save(obj(args,"record"),str(args,"actor"),(String)args.get("job"));
            case "index" -> index(str(args,"role"));
            case "inline" -> inline(str(args,"id"),num(args,"seq"),str(args,"role"),args.containsKey("page")?num(args,"page"):0);
            case "hydrate" -> hydrate();
            default -> throw new SecurityException("Unknown desk request");
        };
    }
    Map<String,Object> get(String id) {
        var row=store.get(id.toUpperCase(Locale.ROOT));
        require(name.equals(row.get("desk")) && Media.FIXTURES.containsKey(row.get("sha")));
        return row;
    }
    String intake(String sha) {
        var row=Pipeline.intake(store,Media.sample(sha),"Contemporaneous Evidence",List.of("Medical"),"SELF",
            "Fictional DEV intake pending owner review.","",List.of(),name);
        return str(row,"id").toLowerCase(Locale.ROOT);
    }
    Map<String,Object> poll(String job) {
        var row=get(job);
        String status=str(row,"status");
        if(status.equals("SCAN")) {
            String id=str(row,"id"),version=str(row,"version");
            String scan=store.scanStatus(id,version);
            if(scan.equals("NO_THREATS_FOUND")) Pipeline.route(store,id,version);
            else if(!scan.isEmpty()) return map("status","QUARANTINED");
        }
        return map("status",status,"output",status.equals("REVIEW")?output(row):null);
    }
    Map<String,Object> output(Map<String,Object> row) {
        String prefix=str(row,"prefixKey");
        var data=parse(store.read(prefix+"metadata.json",str(obj(row,"outputs"),"metadata.json")));
        data.put("kind",row.get("kind"));
        data.put("turns",row.containsKey("speakersVersion")?
            parse(store.read(prefix+"speakers.json",str(row,"speakersVersion"))).get("turns"):List.of());
        return data;
    }
    boolean decide(String job,String action) {
        var row=get(job);
        require(Set.of("reject","defer").contains(action) && "REVIEW".equals(row.get("status")));
        store.update(str(row,"id"),"#s=:s, positionNs=:p","#s=:ready",map("#s","status"),
            map(":s",action.equals("reject")?"REJECTED":"REVIEW",":ready","REVIEW",":p",stamp()));
        return true;
    }
    Map<String,Object> save(Map<String,Object> input,String actor,String job) {
        var record=parse(bytes(input));
        require(!actor.isBlank() && record.get("matters") instanceof List<?> matters && !matters.isEmpty()
            && Pipeline.MATTERS.containsAll(matters) && Media.COLORS.containsKey(record.get("category")));
        for(Object role:(List<?>)record.get("roles")) require(Pipeline.allows((String)role,record.get("matters")));
        boolean initial=job!=null && !job.isEmpty();
        var current=get(initial?job:str(record,"id"));
        if(initial) {
            require(Boolean.TRUE.equals(current.get("draft")) && "REVIEW".equals(current.get("status")) && Objects.equals(record.get("seq"),0));
            record.put("id",token(4).toUpperCase(Locale.ROOT));
            obj(record,"approval").putAll(map("actor",actor,"stamp",now()));
        } else {
            require(Set.of("APPROVED","DELETED").contains(current.get("status")) && record.get("id").equals(current.get("id"))
                && Objects.equals(record.get("seq"),Math.addExact(num(current,"seq"),1)));
        }
        String source=str(current,initial?"id":"job");
        byte[] original=store.original(current);
        var output=output(current);
        var people=rows(record.get("people")).stream().map(p->str(p,"key")).toList();
        var speakers=obj(record.getOrDefault("speakers",Map.of()));
        require(rows(output.get("turns")).stream().map(t->t.get("speaker")).toList().containsAll(speakers.keySet())
            && people.containsAll(speakers.values()));
        record.putAll(map("updated",now(),"output",output));
        boolean deleted=record.get("file")==null;
        var row=new LinkedHashMap<>(current);
        for(String field:List.of("id","seq","created","event","updated","category","matters","description","reporter","approval")) {
            require(record.containsKey(field));
            row.put(field,record.get(field));
        }
        row.putAll(map("sortDate",str(record,"event").isEmpty()?"UNKNOWN":record.get("event"),"status",deleted?"DELETED":"APPROVED",
            "draft",false,"job",source,"people",people,"roleScopes",record.get("roles")));
        if(deleted) row.remove("timeline"); else row.put("timeline","approved");
        var result=Media.process(str(row,"kind"),original,row);
        for(var target:List.of(row,record,output)) target.put("pageUIDs",result.metadata().get("pageUIDs"));
        String prefix="approved/"+row.get("id")+"/"+token(16)+"/";
        row.putAll(map("copyKey",prefix+"copy.pdf","copyVersion",store.put(prefix+"copy.pdf",result.files().get("copy.pdf")),
            "snapshot",prefix+"record.json","snapshotVersion",store.put(prefix+"record.json",bytes(record))));
        store.save(row,current,initial);
        return record;
    }
    Map<String,Object> hydrate() {
        var records=new ArrayList<Map<String,Object>>();
        var jobs=new ArrayList<Map<String,Object>>();
        for(var row:store.scan(store.table,name)) {
            require(name.equals(row.get("desk")));
            if(Boolean.TRUE.equals(row.get("draft")) && Set.of("SCAN","QUEUED","TRANSCRIBING","REVIEW").contains(row.get("status")))
                jobs.add(map("job",str(row,"id").toLowerCase(Locale.ROOT),"sha",row.get("sha"),"stamp",row.get("positionNs")));
            if(Boolean.FALSE.equals(row.get("draft")) && Set.of("APPROVED","DELETED","HISTORY").contains(row.get("status")))
                records.add(parse(store.read(str(row,"snapshot"),str(row,"snapshotVersion"))));
        }
        jobs.sort(Comparator.comparingLong(j->((Number)j.get("stamp")).longValue()));
        records.sort(Comparator.comparingInt(r->num(r,"seq")));
        return map("records",records,"jobs",jobs);
    }
    private static boolean visible(Map<String,Object> row,String role) {
        return role.equals("admin") || row.get("roleScopes") instanceof List<?> roles &&
            roles.contains(role) && Pipeline.allows(role,row.get("matters"));
    }
    String inline(String id,int seq,String role,int page) {
        var row=get(id);
        boolean draft=Boolean.TRUE.equals(row.get("draft"));
        if(draft) require(role.equals("admin") && "REVIEW".equals(row.get("status")));
        else require("APPROVED".equals(row.get("status")) && seq==num(row,"seq") && visible(row,role));
        byte[] data=store.original(row);
        if(Set.of("image","text").contains(row.get("kind"))) {
            String key=draft?str(row,"prefixKey")+"copy.pdf":str(row,"copyKey");
            String version=draft?str(obj(row,"outputs"),"copy.pdf"):str(row,"copyVersion");
            require(store.read(key,version).length>0);
            data=DevPdf.preview(row,data,page);
        }
        return Base64.getEncoder().encodeToString(data);
    }
    Map<String,Object> index(String role) {
        var ids=map();
        for(var row:store.timeline()) if(name.equals(row.get("desk")) && "APPROVED".equals(row.get("status")) && visible(row,role))
            ids.put(str(row,"id"),row.get("seq"));
        return ids;
    }
}
