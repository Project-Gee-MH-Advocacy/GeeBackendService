import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/** A fixed, anonymous projection of daily counts. No caller-selected reports, labels or dimensions. */
public final class PublicSummary extends Web {
    private static final int DAY=86400;
    private static final int MIN_REPLIES=5;
    private static final List<Integer> WINDOWS=List.of(1,7,30);
    private static final List<String> PAGES=List.of("entry","help","guide","story","about","sources","privacy","how");
    // Each event in AnswerMetrics emits a full group, including measured zeroes.
    // Ratings, reports and optional claim audits need not occur on every reply day.
    private static final List<String> AUDIT=List.of("ClaimAudits","ClaimsSupported","ClaimsContradicted",
        "ClaimsUnsubstantiated","ClaimsMissingCondition","ClaimsWrongNumber","ClaimsInvalidEvidence",
        "ClaimAuditIncomplete","NoFactualClaim","ClaimRepliesPassed","ClaimRepliesBlocked","ClaimsPresented","ClaimRouteBlocked");
    private static final List<List<String>> GROUPS=List.of(
        List.of("Answers","Confidence","LowConfidence","NoMatch","SlowAnswer","Friction",
            "AutoPass","AutoWrongAnswer","AutoUngraded","AutoCheckError","HighConfidenceMismatch",
            "IntentMismatch","WordingMismatch","SourceMismatch"),
        List.of("RatedAnswer","CorrectAnswer","WrongAnswer"),
        List.of("BugReports","BugAnswer","BugSource","BugInterface","BugOther"),
        AUDIT);
    static final List<String> CHAT=GROUPS.stream().flatMap(List::stream).toList();
    static final List<String> WEB=List.of(
        "entry","help","guide","story","about","sources","privacy","how","restores",
        "traffic_src0","traffic_src1","traffic_src2","traffic_src3","traffic_src4","traffic_src5",
        "traffic_tool0","traffic_tool1","traffic_tool2","traffic_tool3","traffic_tool4","traffic_tool5",
        "traffic_activation","traffic_entrances","traffic_marked_entrances",
        "speed_reports","speed_compact","speed_compactknown","speed_compactslow","speed_wide","speed_wideknown",
        "speed_wideslow","speed_reload","speed_history","speed_first","speed_firstslow","speed_dom","speed_domslow",
        "speed_load","speed_loadslow","speed_paint","speed_paintslow","speed_script","speed_resource","speed_promise");
    private static final String PATH="/statistics/summary";
    private final Aws aws;
    private final String table,apiId;
    private String cached;
    private long generated;

    public PublicSummary() {
        this(new Aws(null,System.getenv().getOrDefault("AWS_REGION","ca-central-1"),3),
            System.getenv("COUNTS"),System.getenv("API_ID"));
    }
    PublicSummary(Aws aws,String table,String apiId) {
        this.aws=aws;
        this.table=table;
        this.apiId=apiId;
    }
    private static Map<String,Object> reply(int status,String body) {
        return map("statusCode",status,"body",body,"headers",Map.of(
            "cache-control","no-store","content-type","application/json; charset=utf-8",
            "strict-transport-security","max-age=31536000","x-content-type-options","nosniff",
            "content-security-policy","default-src 'none'; frame-ancestors 'none'"));
    }
    public Map<String,Object> handleRequest(Map<String,Object> event) {
        var context=obj(event.get("requestContext"));
        if(!Set.of("projectgee.com","www.projectgee.com").contains(str(context,"domainName"))
            ||!str(context,"apiId").equals(apiId)||!str(context,"stage").equals("$default")
            ||!str(event,"rawPath").equals(PATH)) return reply(404,"{}");
        if(!str(context,"http","method").equals("GET")) return reply(405,"{}");
        if(!str(event,"routeKey").equals("GET "+PATH)||!str(event,"rawQueryString").isEmpty()
            ||!obj(event.get("queryStringParameters")).isEmpty()||!str(event,"body").isEmpty()
            ||Boolean.TRUE.equals(event.get("isBase64Encoded"))) return reply(400,"{}");
        return reply(200,snapshot(Instant.now().getEpochSecond()));
    }

    // Cache only the public JSON on this warm instance. Failure of either source cannot erase the other.
    synchronized String snapshot(long now) {
        if(cached!=null&&now>=generated&&now-generated<300&&generated/DAY==now/DAY) return cached;
        Map<Integer,Map<String,Long>> chat,web;
        try {chat=chatDays(aws,now);} catch(RuntimeException unavailable) {chat=Map.of();}
        Map<String,Long> views=null;
        try {
            web=webDays(aws,table,now);
            // Match the portal's three UTC dates. Only a complete read can establish zero.
            var counts=new LinkedHashMap<String,Long>();
            for(String page:PAGES) {
                long n=0;
                for(int age=0;age<3;age++) n+=web.getOrDefault(age,Map.of()).getOrDefault(page,0L);
                counts.put(page,n);
            }
            views=counts;
        } catch(RuntimeException unavailable) {web=Map.of();}
        var periods=new ArrayList<Object>();
        for(int days:WINDOWS) {
            var replies=chatTotals(chat,days);
            periods.add(map("days",days,"chat",replies,"web",totals(web,days,WEB)));
        }
        cached=Json.stringify(map("version",1,"at",now,"periods",periods,"pageViews3d",views));
        generated=now;
        return cached;
    }

    private static Map<String,Long> chatTotals(Map<Integer,Map<String,Long>> rows,int days) {
        var result=totals(rows,days,CHAT);
        if(result==null) return null;
        for(var day:rows.entrySet()) {
            if(day.getKey()>=days) continue;
            var samples=day.getValue();
            // An audit always accompanies a reply. Feedback can arrive on its own.
            if(!samples.containsKey("Answers") && AUDIT.stream().anyMatch(samples::containsKey)) return null;
            for(var group:GROUPS) {
                if(group.stream().noneMatch(samples::containsKey)) continue;
                for(String key:group) if(!samples.containsKey(key)) result.put(key,null);
            }
        }
        return number(result,"Answers")>=MIN_REPLIES?result:null;
    }

    private static Map<String,Long> totals(Map<Integer,Map<String,Long>> rows,int days,List<String> keys) {
        var result=new LinkedHashMap<String,Long>();
        for(var row:rows.entrySet()) if(row.getKey()<days)
            row.getValue().forEach((key,value)->result.merge(key,value,Math::addExact));
        if(result.isEmpty()) return null;
        // Missing metric samples are unknown, even when a measured zero would be a valid result.
        for(String key:keys) result.putIfAbsent(key,null);
        return result;
    }

    private static long count(Object value) {
        long n=new BigDecimal(value.toString()).longValueExact();
        require(n>=0&&n<=1_000_000_000_000L);
        return n;
    }

    private static Map<Integer,Map<String,Long>> chatDays(Aws aws,long now) {
        long first=(now/DAY-29)*DAY;
        var dims=List.of(Map.of("Name","Service","Value","GeeGateway"),Map.of("Name","Suite","Value","LiveAnswers"));
        var queries=new ArrayList<Object>();
        var names=new HashMap<String,String>();
        for(String key:CHAT) {
            String id="m"+queries.size();
            names.put(id,key);
            var metric=map("Namespace","ProjectGee/PROD","MetricName",key,"Dimensions",dims);
            queries.add(map("Id",id,"MetricStat",map("Metric",metric,"Period",DAY,"Stat","Sum"),"ReturnData",true));
        }
        var data=aws.call("cloudwatch","GetMetricData",map("MetricDataQueries",queries,"StartTime",stamp(first),"EndTime",stamp(now)));
        require(str(data,"NextToken").isEmpty()&&list(data.get("Messages")).isEmpty());
        var rows=new HashMap<Integer,Map<String,Long>>();
        for(Object series:list(data.get("MetricDataResults"))) {
            String key=names.remove(str(series,"Id"));
            require(key!=null&&str(series,"StatusCode").equals("Complete"));
            var timestamps=list(at(series,"Timestamps"));
            var values=list(at(series,"Values"));
            require(values.size()==timestamps.size()&&values.size()<=30);
            for(int i=0;i<values.size();i++) {
                long time=Instant.parse((String)timestamps.get(i)).getEpochSecond();
                require(time>=first&&time<now&&time%DAY==0);
                int age=(int)(now/DAY-time/DAY);
                var row=rows.computeIfAbsent(age,unused->new HashMap<>());
                require(row.put(key,count(values.get(i)))==null);
            }
        }
        require(names.isEmpty());
        return rows;
    }

    private static Map<Integer,Map<String,Long>> webDays(Aws aws,String table,long now) {
        long today=now/DAY;
        var keys=new ArrayList<Object>();
        for(int i=0;i<30;i++) keys.add(Map.of("day",Map.of("N",Long.toString(today-i))));
        var names=new LinkedHashMap<String,String>();
        names.put("#day","day");
        names.put("#ttl","expires");
        for(String k:WEB) names.put("#n"+names.size(),"gee_"+k);
        var query=map("Keys",keys,"ProjectionExpression",String.join(",",names.keySet()),"ExpressionAttributeNames",names);
        var data=aws.call("dynamodb","BatchGetItem",Map.of("RequestItems",Map.of(table,query)));
        require(obj(data.get("UnprocessedKeys")).isEmpty());
        var rows=new HashMap<Integer,Map<String,Long>>();
        for(Object item:list(at(data,"Responses",table))) {
            long age=today-number(item,"day","N");
            require(age>=0&&age<30);
            if(number(item,"expires","N")<=now) continue;
            var row=new HashMap<String,Long>();
            // Daily counters are sparse atomic increments. Other sites can share a day key.
            if(WEB.stream().noneMatch(k->obj(item).containsKey("gee_"+k))) continue;
            for(String key:WEB) row.put(key,obj(item).containsKey("gee_"+key)?count(at(item,"gee_"+key,"N")):0L);
            require(rows.put((int)age,row)==null);
        }
        return rows;
    }
}
