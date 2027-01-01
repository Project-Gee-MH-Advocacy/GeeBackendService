import java.util.*;
import java.util.function.Function;

/** Exercise reporting limits, privacy thresholds and guest joins with local log pages. */
final class WidgetReportTests extends Web {
    static final long NOW=1850000000L, END=NOW*1000, WHEN=END-2000;
    static final List<Integer> HINTS=List.of(5,3,1,4,2,3,2);
    static TotalsWidget logs(Function<Map<String,?>,Map<String,Object>> pages) {
        var aws=new Aws() {
            @Override public Map<String,Object> call(String service,String op,Map<String,?> args) {
                PublicTests.eq(service,"logs");PublicTests.eq(op,"FilterLogEvents");
                return pages.apply(args);
            }
        };
        return new TotalsWidget(aws,"daily","visitors",()->NOW);
    }
    static Object event(long timestamp,Object data) {
        return map("timestamp",timestamp,"message",Json.stringify(data));
    }
    static Object guest(String id) {
        return event(WHEN,map("request",id,"action","guest-access","site",2,"page",1,
            "waiver",FounderHandler.Request.WAIVER,"Traffic",HINTS));
    }
    static Object http(String id,long time) {
        return event(time,map("id",id,"time",time,"route","POST /rights","status","303","latency","-","bytes","","backendMs",7));
    }
    static void projection() {
        var routes=List.of("$default","POST /answer-metrics","POST /rights","POST /rights/privacy",
            "POST /statistics/restore","POST /statistics/health","HEAD /landing","GET /style.css","GET /unknown");
        for(int i=0;i<routes.size();i++) PublicTests.eq(TotalsWidget.route(routes.get(i)),i);
        var metrics=map("Site","ProjectGee","Requests",1,"Operation","entry","Status",200,"HandlerMs",1.234,
            "Traffic",HINTS,"PageLoads",1,"_aws",map("Timestamp",WHEN,"CloudWatchMetrics",List.of(map("Namespace","ProjectGee/PublicWeb"))));
        var row=TotalsWidget.project(metrics,2,WHEN,END);
        PublicTests.eq(row.traffic(),List.of(5L,3L,1L,4L,2L,3L,2L));
        PublicTests.eq(row.data().subList(0,5),List.of(WHEN,1,200L,1.23,1L));
        for(var change:List.of(map("Site","Founder"),map("Requests",2),map("HandlerMs",-1),map("HandlerMs",120001),
                map("Operation","unknown"),map("SlowPaint",50),map("Traffic",List.of(1,0,1,0,0,0,0)))) {
            var bad=new HashMap<>(metrics);
            bad.putAll(change);
            PublicTests.invalid(()->TotalsWidget.project(bad,2,WHEN,END));
        }
        PublicTests.invalid(()->TotalsWidget.bounded(1.5,0,2));
    }
    static void pagination() {
        var never=logs(args->{throw new AssertionError("Expired deadline issued a read");});
        PublicTests.eq(never.read(0,END,false,Long.MIN_VALUE).status(),1);
        int[] calls={0};
        var endless=logs(args->map("events",List.of(),"nextToken","page"+ ++calls[0]));
        PublicTests.eq(endless.read(0,END,false,Long.MAX_VALUE).status(),1);
        PublicTests.eq(calls[0],24);
        calls[0]=0;
        var repeated=logs(args->{
            calls[0]++;
            return map("events",List.of(),"nextToken","same");
        });
        PublicTests.eq(repeated.read(0,END,true,Long.MAX_VALUE).status(),1);
        PublicTests.eq(calls[0],2);
        var partial=logs(args->{
            if(args.containsKey("nextToken")) throw new Aws.Failure("Unavailable",503);
            return map("events",List.of(http("one",WHEN)),"nextToken","next");
        }).read(1,END,false,Long.MAX_VALUE);
        PublicTests.eq(partial.status(),1);PublicTests.eq(partial.rows().size(),1);
        var complete=logs(args->map("events",number(args,"endTime")==END?
            List.of(http("earlier",WHEN-1),http("latest",WHEN)):List.of(http("older",END-310000))));
        var sorted=complete.read(0,END,false,Long.MAX_VALUE);
        PublicTests.eq(sorted.status(),0);
        PublicTests.eq(sorted.rows().stream().map(TotalsWidget.Row::stamp).toList(),List.of(WHEN,WHEN-1,END-310000));
        var invalid=List.of(guest("x".repeat(129)),map("message","x".repeat(4097)),guest("ok"));
        var batch=logs(args->map("events",invalid)).read(0,END,true,Long.MAX_VALUE);
        PublicTests.eq(batch.status(),1);PublicTests.eq(batch.ids(),List.of("ok"));
        var large=logs(args->map("events",Collections.nCopies(5001,guest("sample")),"nextToken","more"));
        var guests=large.read(0,END,true,Long.MAX_VALUE);
        PublicTests.eq(guests.status(),1);PublicTests.eq(guests.rows().size(),5001);
        var full=logs(args->map("events",number(args,"endTime")==END?Collections.nCopies(8001,http("sample",WHEN)):List.of()));
        var stream=full.read(0,END,false,Long.MAX_VALUE);
        PublicTests.eq(stream.status(),1);PublicTests.eq(stream.rows().size(),8000);
    }
    static Map<String,Object> joined(List<?> entries,List<?> requests) {
        var widget=logs(args->{
            var events=str(args,"logGroupName").endsWith("/static")?entries:requests;
            if(events==null) throw new Aws.Failure("Unavailable",503);
            return map("events",events);
        });
        return obj(widget.reports(NOW,true));
    }
    static void joins() {
        var entries=List.of(guest("sample"));
        var hit=http("sample",WHEN);
        var report=joined(entries,List.of(hit));
        PublicTests.eq(report.get("incomplete"),false);
        PublicTests.eq(Json.stringify(report.get("rows")),"[["+WHEN+",2,1,1,303,null,null,7,null]]");
        PublicTests.eq(Json.stringify(report.get("traffic")),Json.stringify(List.of(HINTS)));
        PublicTests.absent(Json.stringify(report),"sample");
        for(var requests:List.of(List.of(hit,hit),List.of(http("sample",WHEN-30000)),List.of(http("other",WHEN)))) {
            report=joined(entries,requests);
            PublicTests.eq(report.get("incomplete"),true);
            PublicTests.eq(list(list(report.get("rows")).getFirst()).subList(4,9),Collections.nCopies(5,null));
        }
        PublicTests.eq(joined(entries,null).get("incomplete"),true);
        PublicTests.invalid(()->joined(null,List.of(hit)));
        var many=joined(Collections.nCopies(1001,guest("sample")),List.of(hit));
        PublicTests.eq(many.get("incomplete"),true);PublicTests.eq(list(many.get("rows")).size(),1000);
    }
    static void totals() {
        long day=NOW/86400;
        var aws=new Aws() {
            int reads;
            boolean stalled;
            @Override public Map<String,Object> call(String service,String op,Map<String,?> args) {
                PublicTests.eq(service,"dynamodb");PublicTests.eq(op,"BatchGetItem");
                reads++;
                var pending=map("daily",map("Keys",List.of(MemberAuth.encode(map("day",day)))));
                if(reads==1||stalled) return map("UnprocessedKeys",pending);
                PublicTests.eq(args.get("RequestItems"),pending);
                var counts=map("day",day,"expires",NOW+1,"gee_entry",2,"browser_edge",4,"browser_chrome",5);
                for(String k:List.of("ipv4","ipv6","area_bc","area_canada","area_other","language_en","language_fr",
                        "device_mobile","os_mac","os_ios")) counts.put(k,5);
                return map("Responses",map("daily",List.of(MemberAuth.encode(counts),
                    MemberAuth.encode(map("day",day+1,"expires",NOW+100,"gee_entry",20)),
                    MemberAuth.encode(map("day",day-1,"expires",NOW,"gee_entry",40)))));
            }
        };
        var widget=new TotalsWidget(aws,"daily","visitors",()->NOW);
        PublicTests.present((String)widget.handleRequest(map("describe",true)),"No visitor records");
        PublicTests.invalid(()->widget.handleRequest(map("report","unknown")));
        PublicTests.eq(aws.reads,0);
        String dashboard=(String)widget.handleRequest(map());
        PublicTests.eq(aws.reads,2);
        PublicTests.present(dashboard,"Last 30 days · 2 ","IPv4 5","IPv6 5","Chrome 5","macOS 5","iOS 5","English 5","French 5",
            "Phone or tablet 5","British Columbia 5","Elsewhere in Canada 5","Outside Canada 5");
        PublicTests.absent(dashboard,"Edge 4");
        aws.stalled=true;aws.reads=0;
        try {
            widget.handleRequest(map());
            throw new AssertionError("Published incomplete totals");
        } catch(IllegalStateException expected) {
            PublicTests.eq(expected.getMessage(),"Incomplete daily totals");
            PublicTests.eq(aws.reads,3);
        }
    }
    public static void main(String[] args) {
        projection();pagination();joins();totals();
        System.out.println("PASS WidgetReportTests");
    }
}
