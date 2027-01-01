import java.util.*;
import java.util.function.Consumer;

/** Incomplete samples must hide just the affected source, never publish misleading totals. */
final class SummaryBoundaryTests extends Web {
    static final long DAY=86400, MIDNIGHT=21000*DAY, NOW=MIDNIGHT+3600;
    static void reject(String service,Consumer<Map<String,Object>> damage) {
        var aws=new Aws() {
            final PublicSummaryTests.Fixture valid=new PublicSummaryTests.Fixture();
            @Override public Map<String,Object> call(String name,String op,Map<String,?> args) {
                var reply=valid.call(name,op,args);
                if(name.equals(service)) {
                    try {damage.accept(reply);}
                    catch(RuntimeException badFixture) {throw new AssertionError(badFixture);}
                }
                return reply;
            }
        };
        String body=new PublicSummary(aws,"daily","api").snapshot(NOW);
        boolean chat=service.equals("cloudwatch");
        for(int period=0;period<3;period++) {
            PublicTests.eq(PublicSummaryTests.period(body,period,chat?"chat":"web"),null);
            require(PublicSummaryTests.period(body,period,chat?"web":"chat")!=null);
        }
    }
    static void series(Consumer<Map<String,Object>> change) {
        reject("cloudwatch",data->change.accept(obj(list(data.get("MetricDataResults")).getFirst())));
    }
    static void summary() {
        var valid=new PublicSummaryTests.Fixture();
        var cached=new PublicSummary(valid,"daily","api");
        for(long time:List.of(MIDNIGHT-1,MIDNIGHT+1,MIDNIGHT)) {
            String body=cached.snapshot(time);
            PublicTests.eq(number(Json.parse(body),"at"),time);
        }
        require(valid.metrics==3&&valid.reads==3);
        reject("cloudwatch",data->data.put("NextToken","more"));
        reject("cloudwatch",data->data.put("Messages",List.of("warning")));
        series(row->row.put("Id","unknown"));
        series(row->row.put("Values",List.of()));
        series(row->row.putAll(map("Timestamps",Collections.nCopies(31,stamp(MIDNIGHT)),"Values",Collections.nCopies(31,1))));
        for(long time:List.of(MIDNIGHT-30*DAY,NOW,MIDNIGHT+1))
            series(row->row.putAll(map("Timestamps",List.of(stamp(time)),"Values",List.of(1))));
        series(row->row.putAll(map("Timestamps",Collections.nCopies(2,stamp(MIDNIGHT)),"Values",List.of(1,2))));
        for(String bad:List.of("-1","1000000000001","1.5"))
            series(row->row.putAll(map("Timestamps",List.of(stamp(MIDNIGHT)),"Values",List.of(bad))));
        for(int age:List.of(-1,30)) reject("dynamodb",data->{
            var today=obj(list(at(data,"Responses","daily")).getFirst());
            today.put("day",map("N",""+(NOW/DAY-age)));
        });
        reject("dynamodb",data->{
            Object today=list(at(data,"Responses","daily")).getFirst();
            data.put("Responses",map("daily",List.of(today,today)));
        });
        reject("dynamodb",data->data.put("Responses",map("daily",List.of(MemberAuth.encode(
            map("day",NOW/DAY,"expires",NOW+DAY,"com_entry",100))))));
    }
    static void metrics() {
        var cloud=new PublicTests.Cloud();
        var api=new AnswerMetrics(cloud);
        String host=PublicTests.FOUNDER;
        var headers=map("origin","https://"+host,"content-type","text/plain","x-gee-metrics","1");
        var http=map("method","POST");
        var event=map("headers",headers,"requestContext",map("domainName",host,"http",http),"rawPath","/answer-metrics","body","a40007");
        PublicTests.eq(api.handleRequest(map()).get("statusCode"),403);
        for(String key:List.of("origin","x-gee-metrics","content-type")) {
            Object old=headers.put(key,"invalid");
            PublicTests.eq(api.handleRequest(event).get("statusCode"),key.equals("content-type")?400:403);
            headers.put(key,old);
        }
        for(var change:map("cookies",List.of("session"),"isBase64Encoded",true,"rawPath","/other").entrySet()) {
            var invalid=new HashMap<>(event);
            invalid.put(change.getKey(),change.getValue());
            PublicTests.eq(api.handleRequest(invalid).get("statusCode"),change.getKey().equals("cookies")?403:400);
        }
        http.put("method","GET");PublicTests.eq(api.handleRequest(event).get("statusCode"),400);
        http.put("method","POST");require(cloud.metrics==null);
        PublicTests.invalid(()->AnswerMetrics.counts("a400071"));
        PublicTests.eq(AnswerMetrics.counts("a40007").get("NoFactualClaim"),1);
        PublicTests.eq(AnswerMetrics.counts("a400279").get("ClaimRouteBlocked"),1);
        for(String code:List.of("a400178","a400278")) {
            var values=AnswerMetrics.counts(code);
            PublicTests.eq(values.get("ClaimAuditIncomplete"),1);
            for(String key:List.of("ClaimsPresented","ClaimRepliesPassed","ClaimRepliesBlocked")) PublicTests.eq(values.get(key),0);
        }
    }
    public static void main(String[] args) {
        summary();metrics();
        System.out.println("PASS SummaryBoundaryTests");
    }
}
