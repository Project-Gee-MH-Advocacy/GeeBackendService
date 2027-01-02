import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Offline checks of the public endpoint, wire protocol, UTC periods, projection and failure states. */
final class PublicSummaryTests extends Web {
    static final String PATH="/statistics/summary";
    static final int DAY=86400;
    static void check(boolean valid) {if(!valid) throw new AssertionError("Unexpected public summary");}
    static Object period(String body,int index,String... path) {
        return at(list(at(Json.parse(body),"periods")).get(index),path);
    }
    static final class Fixture extends Aws {
        int metrics,reads;
        boolean partial,unprocessed,small,gaps,auditOnly,ratingsOnly,empty;
        @Override public Map<String,Object> call(String service,String operation,Map<String,?> args) {
            if(service.equals("cloudwatch")) {
                metrics++;
                check(operation.equals("GetMetricData"));
                long first=Instant.parse(str(args,"StartTime")).getEpochSecond();
                long now=Instant.parse(str(args,"EndTime")).getEpochSecond();
                check(first==(now/DAY-29)*DAY);
                var series=new ArrayList<Object>();
                var names=new HashSet<String>();
                for(Object q:list(args.get("MetricDataQueries"))) {
                    Object metric=at(q,"MetricStat","Metric");
                    String name=str(metric,"MetricName");
                    check(names.add(name)&&str(metric,"Namespace").equals("ProjectGee/PROD"));
                    check(at(metric,"Dimensions").equals(List.of(map("Name","Service","Value","GeeGateway"),
                        map("Name","Suite","Value","LiveAnswers"))));
                    check(number(q,"MetricStat","Period")==DAY&&str(q,"MetricStat","Stat").equals("Sum"));
                    var times=new ArrayList<String>();
                    var values=new ArrayList<String>();
                    for(int day:List.of(0,6,7,29)) {
                        long time=(now/DAY-day)*DAY;
                        if(time>=now||name.startsWith("Bug")) continue;
                        if(gaps && day==6 && Set.of("AutoWrongAnswer","ClaimsContradicted","CorrectAnswer").contains(name)) continue;
                        if(day==7 && (name.startsWith("Claim")||name.equals("NoFactualClaim"))) continue;
                        if(gaps && day==29 && name.equals("Answers")) continue;
                        if(auditOnly && day==6 && !name.equals("ClaimAudits")) continue;
                        if(ratingsOnly && day==6 && !Set.of("RatedAnswer","CorrectAnswer","WrongAnswer").contains(name)) continue;
                        times.add(stamp(time));
                        long n=switch(name) {
                            case "Answers" -> small?1:8;
                            case "Confidence" -> small?75:600;
                            case "NoMatch","SlowAnswer","Friction" -> 1;
                            default -> 0;
                        };
                        values.add(n+".0");
                    }
                    series.add(map("Id",str(q,"Id"),
                        "Label","secret-label","StatusCode",partial?"PartialData":"Complete",
                        "Values",values,"Timestamps",times));
                }
                var expected=new HashSet<String>();
                for(String code:List.of("a40017111","r1","b0")) expected.addAll(AnswerMetrics.counts(code).keySet());
                check(names.equals(expected)&&names.size()==35);
                Collections.reverse(series);
                return map("MetricDataResults",series);
            }
            check(service.equals("dynamodb")&&operation.equals("BatchGetItem"));
            reads++;
            var request=obj(at(args,"RequestItems","daily"));
            var keys=list(request.get("Keys"));
            check(keys.size()==30);
            var projected=obj(request.get("ExpressionAttributeNames"));
            check(str(request,"ProjectionExpression").equals(String.join(",",projected.keySet())));
            check(projected.size()==46&&projected.values().stream().allMatch(k->k.toString().startsWith("gee_")||Set.of("day","expires").contains(k)));
            var items=new ArrayList<Object>();
            for(int age:List.of(0,1,6,7,29)) {
                long day=number(keys.get(age),"day","N");
                var item=map("day",map("N",""+day),"expires",map("N",age==1?"1":""+((day+30)*DAY)),
                    "gee_entry",map("N","11"),"gee_speed_reports",map("N","9"),"gee_traffic_src1",map("N","3"),
                    "gee_sensitive",map("S","private"),"com_guide",map("N","987654"),
                    "browser_edge",map("N","123456"),"events",List.of("private"));
                items.add(item);
            }
            for(int age:List.of(2,3)) {
                long day=number(keys.get(age),"day","N");
                items.add(map("day",map("N",""+day),"expires",map("N",""+((day+30)*DAY)),
                    "gee_help",map("N",""+age)));
            }
            return map("Responses",map("daily",empty?List.of():items),"UnprocessedKeys",unprocessed?map("daily",request):map());
        }
    }
    static void run() throws Exception {
        var c=new Fixture();
        var endpoint=new PublicSummary(c,"daily","api");
        var context=map("domainName",PublicTests.PATIENT,"apiId","api","stage","$default","http",map("method","GET"));
        var request=map("rawPath",PATH,"routeKey","GET "+PATH,"requestContext",context);
        for(String path:List.of("/site-logs","/live-answers","/site-totals","/statistics/events","/statistics/logs",PATH+"/")) {
            var bad=new HashMap<>(request);
            bad.put("rawPath",path);
            check(number(endpoint.handleRequest(bad),"statusCode")==404);
        }
        for(var field:Map.of("domainName",PublicTests.FOUNDER,"apiId","other","stage","dev").entrySet()) {
            var bad=new HashMap<>(context);
            bad.put(field.getKey(),field.getValue());
            check(number(endpoint.handleRequest(map("rawPath",PATH,"requestContext",bad)),"statusCode")==404);
        }
        for(String method:List.of("HEAD","POST","PUT","DELETE")) {
            var bad=new HashMap<>(context);
            bad.put("http",map("method",method));
            check(number(endpoint.handleRequest(map("rawPath",PATH,"requestContext",bad)),"statusCode")==405);
        }
        for(var field:map("body","advocacy-web-v1","rawQueryString","report=advocacy-guests-v1","routeKey","$default",
            "queryStringParameters",map("report","advocacy-web-v1"),"isBase64Encoded",true).entrySet()) {
            var bad=new HashMap<>(request);
            bad.put(field.getKey(),field.getValue());
            check(number(endpoint.handleRequest(bad),"statusCode")==400);
        }
        check(c.metrics==0&&c.reads==0);
        var reply=endpoint.handleRequest(request);
        check(number(reply,"statusCode")==200);
        context.put("domainName","www."+PublicTests.PATIENT);
        check(number(endpoint.handleRequest(request),"statusCode")==200);
        String body=str(reply,"body");
        check(str(reply,"headers","content-type").startsWith("application/json"));
        check(str(reply,"headers","cache-control").equals("no-store"));
        var payload=obj(Json.parse(body));
        check(payload.keySet().equals(Set.of("version","at","periods","pageViews3d"))&&number(payload,"version")==1);
        check(obj(payload.get("pageViews3d")).equals(map("entry",11,"help",2,"guide",0,"story",0,
            "about",0,"sources",0,"privacy",0,"how",0)));
        check(period(body,0,"web","help").equals(0)&&period(body,1,"web","help").equals(5));
        check(list(payload.get("periods")).size()==3&&number(payload,"at")>0);
        check(c.metrics==1&&c.reads==1);
        PublicTests.absent(body,"private","secret","logs","events","987654","123456","Timestamps","gee_","com_","browser","streams");
        check(period(body,0,"web","entry").equals(11)&&period(body,1,"web","entry").equals(22));
        check(period(body,2,"web","entry").equals(44)&&period(body,2,"web","guide").equals(0));
        check(period(body,1,"web","traffic_src1").equals(6)&&period(body,2,"web","speed_reports").equals(36));

        long now=Instant.parse("2027-01-01T23:48:00Z").getEpochSecond();
        var summary=new PublicSummary(c,"daily","api");
        String json=summary.snapshot(now);
        for(int i=0;i<3;i++) {
            var p=obj(period(json,i));
            check(p.keySet().equals(Set.of("days","chat","web"))&&p.get("days").equals(List.of(1,7,30).get(i)));
            check(obj(p.get("web")).size()==44&&obj(p.get("chat")).size()==35);
            int n=1<<i;
            check(period(json,i,"chat","Answers").equals(8*n)&&period(json,i,"chat","Friction").equals(n));
            check(period(json,i,"chat","Confidence").equals(600*n));
            check(period(json,i,"chat","BugReports")==null&&period(json,i,"chat","AutoCheckError").equals(0));
        }
        check(summary.snapshot(now+299).equals(json)&&c.reads==2&&c.metrics==2);
        // Missing samples on a single day must not turn into a full-window zero.
        var sparse=new Fixture();
        sparse.gaps=true;
        String windows=new PublicSummary(sparse,"daily","api").snapshot(now);
        for(String key:List.of("AutoWrongAnswer","ClaimsContradicted","CorrectAnswer")) {
            check(period(windows,0,"chat",key).equals(0));
            check(period(windows,1,"chat",key)==null);
        }
        check(period(windows,1,"chat","Answers").equals(16));
        check(period(windows,1,"chat","AutoPass").equals(0));
        check(period(windows,2,"chat")==null && period(windows,2,"web","entry").equals(44));
        // Whole days with no claim audits must not invalidate unrelated readings.
        sparse.gaps=false;
        String complete=new PublicSummary(sparse,"daily","api").snapshot(now);
        check(period(complete,2,"chat","ClaimsContradicted").equals(0));
        sparse.auditOnly=true;
        String orphan=new PublicSummary(sparse,"daily","api").snapshot(now);
        check(period(orphan,0,"chat","Answers").equals(8)&&period(orphan,1,"chat")==null);
        sparse.auditOnly=false;
        sparse.ratingsOnly=true;
        String feedback=new PublicSummary(sparse,"daily","api").snapshot(now);
        check(period(feedback,1,"chat","Answers").equals(8)&&period(feedback,1,"chat","AutoPass").equals(0));
        c.small=true;
        json=summary.snapshot(now+300);
        check(period(json,2,"chat")==null&&period(json,2,"web")!=null&&c.metrics==3);
        c.small=false;c.partial=true;
        json=summary.snapshot(now+600);
        check(period(json,2,"chat")==null&&period(json,2,"web")!=null);
        check(at(Json.parse(json),"pageViews3d","entry").equals(11));
        c.partial=false;c.unprocessed=true;
        json=summary.snapshot(now+721);
        check(period(json,2,"web")==null&&period(json,2,"chat")!=null&&c.metrics==5);
        check(at(Json.parse(json),"pageViews3d")==null);
        var empty=new Fixture();
        empty.empty=true;
        var noLoads=Json.parse(new PublicSummary(empty,"daily","api").snapshot(now));
        check(obj(at(noLoads,"pageViews3d")).values().stream().allMatch(n->n.equals(0)));

        String template=Files.readString(Path.of("outputs/AWS/gee-com/PublicStats.yml"));
        PublicTests.absent(template,"logs:","s3:","lambda:InvokeFunctionUrl","dynamodb:Update","cloudwatch:Put","AWS::ApiGatewayV2::Stage");
        PublicTests.present(template,"cloudwatch:GetMetricData","dynamodb:BatchGetItem","SPECIFIC_ATTRIBUTES","aws:RequestedRegion",
            "kms:EncryptionContext:aws:dynamodb:tableName: !Ref Daily","Handler: PublicSummary::handleRequest",
            "S3ObjectVersion: !Ref RuntimeVersion","RouteKey: 'GET /statistics/summary'",
            "${ApiId}/$default/GET/statistics/summary'","ApiId: !Ref ApiId","SourceAccount: !Ref AWS::AccountId");
        check(PublicTests.matches(template,"Type: AWS::ApiGatewayV2::Route")==1);
        check(PublicTests.matches(template,"Action: ")==5);
        String names=template.split("ForAllValues:StringEquals:")[1].split("\\[",2)[1].split("\\]",2)[0];
        var expected=new HashSet<>(List.of("day","expires"));
        for(String key:PublicSummary.WEB) expected.add("gee_"+key);
        for(String key:TotalsWidget.TRAFFIC) check(expected.contains("gee_traffic_"+key));
        for(String key:TotalsWidget.SPEED) check(expected.contains("gee_speed_"+key));
        check(Set.of(names.split(",\\s*")).equals(expected));
        xml();
    }
    // Exercise the existing AWS Query XML adapter, including empty result series.
    private static void xml() {
        var local=new Aws() {
            @Override public byte[] request(String service,String method,String path,Map<String,String> query,Map<String,String> headers,byte[] bytes) {
                if(service.equals("dynamodb")) throw new IllegalStateException("not available");
                check(service.equals("cloudwatch")&&method.equals("POST"));
                PublicTests.present(new String(bytes,UTF_8),"Action=GetMetricData","MetricDataQueries.member.1.MetricStat.Metric.MetricName=Answers");
                var xml=new StringBuilder("<GetMetricDataResponse><GetMetricDataResult><MetricDataResults>");
                for(int i=0;i<PublicSummary.CHAT.size();i++) {
                    xml.append("<member><Id>m").append(i).append("</Id><StatusCode>Complete</StatusCode>");
                    if(i==0) xml.append("<Timestamps><member>2027-01-01T00:00:00Z</member></Timestamps><Values><member>12.0</member></Values>");
                    else xml.append("<Timestamps/><Values/>");
                    xml.append("</member>");
                }
                return xml.append("</MetricDataResults></GetMetricDataResult></GetMetricDataResponse>").toString().getBytes(UTF_8);
            }
        };
        String json=new PublicSummary(local,"daily","api").snapshot(Instant.parse("2027-01-01T12:00:00Z").getEpochSecond());
        check(period(json,0,"chat","Answers").equals(12)&&period(json,0,"web")==null);
    }
}
