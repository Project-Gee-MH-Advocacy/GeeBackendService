import java.util.*;
import java.util.regex.*;

/** Diarization results remain anonymous until owner review. */
final class Speech extends Dev {
    static byte[] extract(byte[] data) { return Media.derivative(digest(data),"speech.flac"); }
    static String start(DevStore store,String prefix,byte[] audio) {
        require(prefix.matches("(?:derived|selftest)/(?:audio|video)/[A-F0-9]{8,32}/[a-f0-9]{24}/") && audio.length>0);
        String key=prefix+"speech.flac";
        store.put(key,audio);
        String job="pg-dev-"+(prefix.contains("/audio/")?"audio-":"video-")+prefix.split("/")[3];
        store.aws.call("transcribe","StartTranscriptionJob",map("TranscriptionJobName",job,
            "Media",map("MediaFileUri","s3://"+store.bucket+"/"+key),"MediaFormat","flac","LanguageCode","en-US",
            "Settings",map("ShowSpeakerLabels",true,"MaxSpeakerLabels",10),"OutputBucketName",store.bucket,
            "OutputKey",prefix+"transcript.json","OutputEncryptionKMSKeyId",store.key));
        return job;
    }
    static List<Map<String,Object>> turns(Map<String,?> payload) {
        var result=obj(payload,"results");
        var labels=new HashMap<String,String>();
        if(result.get("speaker_labels")!=null)
            for(var segment:rows(obj(result,"speaker_labels").get("segments")))
                for(var word:rows(segment.get("items"))) labels.put(word.get("start_time").toString(),str(segment,"speaker_label"));
        var turns=new ArrayList<Map<String,Object>>();
        for(var word:rows(result.get("items"))) {
            String text=str(rows(word.get("alternatives")).getFirst(),"content");
            if("punctuation".equals(word.get("type"))) {
                if(!turns.isEmpty()) turns.getLast().merge("text",text,(a,b)->a.toString()+b);
                continue;
            }
            String label=(String)word.get("speaker_label");
            if(label==null || label.isEmpty()) label=labels.getOrDefault(word.get("start_time").toString(),"");
            String speaker=label.matches("spk_[0-9]+")?"Speaker "+(Integer.parseInt(label.substring(4))+1):"Unassigned";
            double start=decimal(word.get("start_time")),end=decimal(word.get("end_time"));
            require(start>=0 && end>=start && end<=86400);
            if(turns.isEmpty() || !speaker.equals(turns.getLast().get("speaker")) || start-decimal(turns.getLast().get("end"))>2)
                turns.add(map("speaker",speaker,"start",start,"end",end,"text",text));
            else {
                var last=turns.getLast(); last.put("text",last.get("text")+" "+text); last.put("end",end);
            }
        }
        return turns;
    }
    static Map<String,Object> complete(DevStore store,String kind,Map<String,?> detail) {
        String name=str(detail,"TranscriptionJobName");
        require(Set.of("audio","video").contains(kind) && name.matches("pg-dev-(?:"+kind+"-)?[a-f0-9]{24}"));
        var job=obj(store.aws.call("transcribe","GetTranscriptionJob",map("TranscriptionJobName",name)),"TranscriptionJob");
        require("COMPLETED".equals(job.get("TranscriptionJobStatus")));
        String uri=str(obj(job,"Media"),"MediaFileUri");
        var match=Pattern.compile("s3://"+Pattern.quote(store.bucket)+"/((?:derived|selftest)/"+kind+"/([A-F0-9]{8,32})/"+name.substring(name.length()-24)+"/)speech\\.flac").matcher(uri);
        require(match.matches());
        String prefix=match.group(1),id=match.group(2);
        byte[] data=store.read(prefix+"transcript.json",null);
        require(data.length<=8*1024*1024);
        var payload=parse(data);
        require(name.equals(payload.get("jobName")));
        var turns=turns(payload);
        String version=store.put(prefix+"speakers.json",bytes(map("reviewRequired",true,"turns",turns)));
        if(prefix.startsWith("derived/")) store.update(id,"#s=:r, speakersVersion=:v","#s=:p AND prefixKey=:k",
            map("#s","status"),map(":r","REVIEW",":v",version,":p","TRANSCRIBING",":k",prefix));
        return map("id",id,"turns",turns.size(),"speakers",turns.stream().map(r->r.get("speaker")).distinct().count());
    }
}
