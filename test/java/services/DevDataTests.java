import java.io.*;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Store, approval and transcription boundaries, using only in-memory service doubles. */
public final class DevDataTests extends DevOfflineTests {
    static final String ROLE="Friend or Family Member", CATEGORY="Legal Document";
    static final String TABLE="project-g-synthetic-dev-Records-Test", KEY="arn:aws:kms:"+REGION+":"+ACCOUNT+":key/test";
    static byte[] sample(String name) { return Media.sample(DevTests.sha(name)); }

    static void encoding() {
        for (String bad:List.of("bad name","../outside","/absolute")) denied(()->resource(bad));
        check(resource("Dev.class").length>0);
        expect(UncheckedIOException.class,()->resource("not-a-resource"));
        expect(UncheckedIOException.class,()->resource("broken",path->new InputStream() {
            @Override public int read() throws IOException { throw new IOException("read failed"); }
        }));
        eq(rows(null),List.of());
        invalid(()->str(map(),"missing"));
        eq(item(null),map());
        eq(unpack(attribute(null)),null);
        invalid(()->attribute(Set.of()));
        invalid(()->unpack(map("X","value")));
        denied(()->unpack(map("S","one","N","1")));
    }
    static class Storage extends Aws {
        final Map<String,String> headers=new HashMap<>(Map.of("x-amz-server-side-encryption","aws:kms",
                "x-amz-server-side-encryption-aws-kms-key-id",KEY,"x-amz-version-id","v1"));
        byte[] body={1};
        int batch, sent;
        boolean stuck;
        @Override public Response exchange(String service,String method,String path,Map<String,String> query,
                                            Map<String,String> request,byte[] input) {
            eq(service,"s3"); eq(method,"GET");
            check(path.startsWith("/"+BUCKET+"/"));
            return new Response(200,headers,body);
        }
        @Override public Map<String,Object> call(String service,String op,Map<String,?> args) {
            return switch(service+"."+op) {
                case "sqs.SendMessage" -> {
                    eq(args.get("MessageBody"),"{\"id\":\"A\"}"); sent++; yield map();
                }
                case "dynamodb.Scan","dynamodb.Query" -> {
                    eq(args.get("TableName"),TABLE);
                    boolean next=args.containsKey("ExclusiveStartKey");
                    if (next) eq(args.get("ExclusiveStartKey"),attributes(map("id","A")));
                    yield map("Items",List.of(attributes(map("id",next?"B":"A"))),
                            "LastEvaluatedKey",next?map():attributes(map("id","A")));
                }
                case "dynamodb.BatchGetItem" -> {
                    var request=obj(args,"RequestItems");
                    var query=obj(request,TABLE);
                    eq(query.get("ConsistentRead"),true);
                    batch++;
                    yield stuck || batch==1 ? map("Responses",map(),"UnprocessedKeys",request)
                            :map("Responses",map(TABLE,query.get("Keys")));
                }
                default -> throw new AssertionError(op);
            };
        }
    }
    static void storage() {
        var aws=new Storage();
        denied(()->new DevStore(aws,"other",BUCKET,KEY,Map.of()));
        denied(()->new DevStore(aws,TABLE,"other",KEY,Map.of()));
        denied(()->new DevStore(aws,TABLE,BUCKET,"other",Map.of()));
        var store=new DevStore(aws,TABLE,BUCKET,KEY,Map.of("text","https://sqs."+REGION+".amazonaws.com/"+ACCOUNT+"/test","audio","wrong"));
        for (String kind:List.of("audio","video")) denied(()->store.enqueue(kind,map()));
        store.enqueue("text",map("id","A")); eq(aws.sent,1);
        var expected=List.of(map("id","A"),map("id","B"));
        eq(store.scan(TABLE,null),expected);
        eq(store.timeline(),expected); eq(aws.batch,3);
        aws.batch=0; aws.stuck=true;
        denied(store::timeline); eq(aws.batch,4);
        Thread.currentThread().interrupt();
        try { expect(IllegalStateException.class,store::timeline); check(Thread.interrupted()); }
        finally { Thread.interrupted(); }
        for (String bad:List.of("a b","../x")) denied(()->store.read(bad,null));
        eq(store.read("key",null)[0],(byte)1);
        aws.body=new byte[Media.PART+1];
        denied(()->store.read("key",null));
        aws.body="<TagSet><Tag><Key>other</Key><Value>v</Value></Tag></TagSet>".getBytes(UTF_8);
        eq(store.scanStatus("A","v1"),"");
        aws.body="<TagSet><Tag/></TagSet>".getBytes(UTF_8);
        expect(IllegalStateException.class,()->store.scanStatus("A","v1"));
        aws.headers.remove("x-amz-version-id");
        denied(()->store.read("key",null));
        aws.headers.put("x-amz-version-id"," ");
        denied(()->store.read("key",null));
        aws.headers.put("x-amz-version-id","v1");
        aws.headers.put("x-amz-server-side-encryption","AES256");
        denied(()->store.read("key",null));
    }

    static Map<String,Object> intake(DevStore store,List<String> matters,String reporter,String desc,String category) {
        return Pipeline.intake(store,sample("note.txt"),category,matters,reporter,desc,"2026-01-02",List.of("P"),null);
    }
    static void pipeline() {
        var store=new DevTests.Local();
        var matters=List.of("Medical");
        check(!Pipeline.allows(ROLE,null) && !Pipeline.allows(ROLE,List.of()));
        for (var bad:List.of(List.<String>of(),Collections.nCopies(4,"Medical"),List.of("unknown")))
            denied(()->intake(store,bad,"A","test",CATEGORY));
        denied(()->intake(store,matters," ","test",CATEGORY));
        denied(()->intake(store,matters,"A"," ",CATEGORY));
        denied(()->intake(store,matters,"A","a".repeat(481),CATEGORY));
        denied(()->intake(store,matters,"A","test","other"));
        check(store.records.isEmpty());
        var row=intake(store,matters,"A","test",CATEGORY);
        String id=str(row,"id"),v=str(row,"version");
        DevTests.work(store,row);
        denied(()->Pipeline.route(store,id,v));
        denied(()->Pipeline.work(store,"text",map("id",id,"version","stale")));
        denied(()->Pipeline.review(store,id,v,List.of()," ",""));
        denied(()->Pipeline.review(store,id,v,List.of(),"A","x".repeat(1001)));
        denied(()->Pipeline.review(store,id,"old",List.of(),"A",""));
        denied(()->Pipeline.review(store,id,v,List.of(map("account","","role",ROLE)),"A",""));
        for (Object bad:List.of("invalid",List.of())) {
            store.records.get(id).put("matters",bad);
            denied(()->Pipeline.review(store,id,v,List.of(),"A",""));
        }
        store.records.get(id).put("matters",matters);
        String asset=Pipeline.review(store,id,v,List.of(map("account","U","role",ROLE)),"A","");
        denied(()->Pipeline.lookup(store,"",ROLE,true,null,null,null,null));
        denied(()->Pipeline.lookup(store,"U","",true,null,null,null,null));
        eq(Pipeline.lookup(store,"U",ROLE,true,"P",CATEGORY,"2026-01-02","2026-01-02").getFirst().get("id"),asset);
        for (String[] filters:List.of(new String[]{"other",null,null},new String[]{null,"other",null},new String[]{null,null,"2026-01-01"}))
            check(Pipeline.lookup(store,"U",ROLE,true,filters[0],filters[1],null,filters[2]).isEmpty());
        var approved=store.records.get(asset);
        approved.put("event","");
        check(Pipeline.lookup(store,"U",ROLE,true,null,null,null,"2026-01-03").isEmpty());
        approved.put("status","DELETED");
        check(Pipeline.lookup(store,"U",ROLE,true,null,null,null,null).isEmpty());
        approved.put("sha","unknown");
        denied(()->store.original(approved));
        denied(()->Pipeline.handle(store,"x",null,map()));
        denied(()->Pipeline.handle(store,"text",null,map()));
        eq(Pipeline.handle(store,"text",null,map("Records",List.of(map("messageId","bad")))),
                map("batchItemFailures",List.of(map("itemIdentifier","bad"))));
        eq(rows(Pipeline.handle(store,"text",null,map("selfTest",true))).size(),2);
        denied(()->Pipeline.selfTest(store,"unsupported"));
    }
    static Map<String,Object> word(String text,int start,int end) {
        return map("start_time",start,"end_time",end,"alternatives",List.of(map("content",text)));
    }
    static void speech() {
        var first=word("One",0,1);
        var second=word("two",3,4); second.put("speaker_label","");
        var third=word("three",7,8); third.put("speaker_label","spk_1");
        var mark=map("type","punctuation","alternatives",List.of(map("content",".")));
        var segment=map("speaker_label","spk_1","items",List.of(first,second));
        var result=map("speaker_labels",map("segments",List.of(segment)),
                "items",List.of(mark,first,second,mark,third,word("Unknown",8,9)));
        eq(Speech.turns(map("results",result)),List.of(
                map("speaker","Speaker 2","start",0.0,"end",4.0,"text","One two."),
                map("speaker","Speaker 2","start",7.0,"end",8.0,"text","three"),
                map("speaker","Unassigned","start",8.0,"end",9.0,"text","Unknown")));
        for (var bad:List.of(word("a",-1,1),word("b",2,1),word("c",0,86401)))
            denied(()->Speech.turns(map("results",map("items",List.of(bad)))));
        var store=new DevTests.Local();
        String prefix="selftest/video/1234ABCD/"+"a".repeat(24)+"/";
        denied(()->Speech.start(store,"bad",new byte[]{1}));
        denied(()->Speech.start(store,prefix,new byte[0]));
        String job=Speech.start(store,prefix,new byte[]{1});
        var detail=map("TranscriptionJobName",job);
        denied(()->Speech.complete(store,"audio",detail));
        denied(()->Speech.complete(store,"text",detail));
        store.put(prefix+"transcript.json",new byte[8388609]);
        denied(()->Speech.complete(store,"video",detail));
        store.put(prefix+"transcript.json",bytes(map("jobName","other")));
        denied(()->Speech.complete(store,"video",detail));
        store.put(prefix+"transcript.json",bytes(map("jobName",job,"results",result)));
        eq(Pipeline.handle(store,"video",null,map("source","aws.transcribe","detail",detail)),
                map("id","1234ABCD","turns",3,"speakers",2L));
        eq(parse(store.read(prefix+"speakers.json",null)).get("reviewRequired"),true);
    }
    static void desk() {
        var store=new DevTests.Local();
        denied(()->new Desk(store,null)); denied(()->new Desk(store," "));
        var desk=new Desk(store,"test");
        denied(()->desk.request("unknown",map()));
        var intake=map("sha",DevTests.sha("note.txt"));
        String job=(String)desk.request("intake",intake);
        String other=desk.intake(DevTests.sha("desk.png"));
        eq(rows(obj(desk.request("hydrate",map())).get("jobs")).size(),2);
        denied(()->desk.decide(job,"reject"));
        denied(()->desk.decide(job,"unknown"));
        denied(()->desk.inline(job,0,"admin",0));
        store.tag="NO_THREATS_FOUND";
        var request=map("job",job);
        eq(obj(desk.request("poll",request)).get("status"),"SCAN");
        eq(Pipeline.work(store,"text",store.message),"review");
        eq(obj(desk.request("poll",request),"output").get("kind"),"text");
        denied(()->desk.inline(job,0,ROLE,0));
        var view=map("id",job,"seq",0,"role","admin");
        check(!desk.request("inline",view).toString().isEmpty());
        view.put("page",0);
        check(!desk.request("inline",view).toString().isEmpty());
        var preview=desk.get(job);
        String copy=preview.get("prefixKey")+"copy.pdf#"+obj(preview,"outputs").get("copy.pdf");
        byte[] original=store.objects.put(copy,new byte[0]);
        denied(()->desk.request("inline",view));
        store.objects.put(copy,original);
        var record=map("seq",0,"category",CATEGORY,"matters",List.of("Medical"),"roles",List.of(ROLE),
                "created","2026-01-01","event","2026-01-01","reporter","A","description","Example",
                "approval",map(),"file",map("name","note.txt"),"people",List.of(map("key","A")));
        denied(()->desk.save(record," ",job));
        for (var change:List.of(map("matters",false),map("matters",List.of()),map("matters",List.of("bad")),
                map("category","bad"),map("seq",1),map("speakers",map("unknown","A")))) {
            var invalid=new LinkedHashMap<>(record); invalid.putAll(change);
            denied(()->desk.save(invalid,"A",job));
        }
        var draft=store.records.get(job.toUpperCase(Locale.ROOT));
        draft.put("speakersVersion",store.put(draft.get("prefixKey")+"speakers.json",
                bytes(map("turns",List.of(map("speaker","Speaker 1"))))));
        record.put("speakers",map("Speaker 1","Other"));
        denied(()->desk.save(record,"A",job));
        record.put("speakers",map("Speaker 1","A"));
        var result=obj(desk.request("save",map("record",record,"actor","Admin","job",job)));
        String id=str(result,"id");
        eq(desk.request("index",map("role","admin")),map(id,0));
        denied(()->desk.save(result,"A",""));
        denied(()->desk.save(result,"A",id));
        result.put("id",other);
        denied(()->desk.save(result,"A",null));
        var row=store.records.get(id);
        row.put("id","different");
        result.put("id",id);
        denied(()->desk.save(result,"A",null));
        row.put("id",id);
        row.put("roleScopes",null);
        denied(()->desk.inline(id,0,ROLE,0));
        row.put("roleScopes",List.of(ROLE)); row.put("matters",List.of("Criminal"));
        denied(()->desk.inline(id,0,ROLE,0));
        denied(()->desk.inline(id,1,"admin",0));
        row.put("status","CORRUPT");
        check(desk.index(ROLE).isEmpty());
        check(rows(desk.hydrate().get("records")).isEmpty());
        row.put("sha","unknown");
        denied(()->desk.get(id));
        desk.poll(other);
        eq(Pipeline.work(store,"image",store.message),"review");
        check(!desk.inline(other,0,"admin",0).isEmpty());
        eq(desk.request("decide",map("job",other,"action","reject")),true);
        check(rows(desk.hydrate().get("jobs")).isEmpty());
    }
    public static void main(String[] args) {
        encoding(); storage(); pipeline(); speech(); desk();
        System.out.println("PASS DEV storage, pipeline, desk and speech");
    }
}
