import java.util.*;
import java.time.*;
import java.util.concurrent.*;
import java.util.function.LongSupplier;

/** Fixed report schemas. Request references are discarded after joining the guest records in memory. */
public final class TotalsWidget extends Web {
    static final List<String> PAGES=List.of("entry","help","guide","story","reflection","about","contract","sources","privacy");
    static final List<String> LABELS=List.of("Landing","Patient sign-in","Rights guide","Founder’s story","Reflection","Why Gee","AI contract","Data Sources (KB)","Privacy");
    static final String[] GROUPS={"browser_edge browser_firefox browser_chrome browser_safari browser_opera browser_other",
        "os_mac os_ios os_android os_windows os_linux os_other","device_mobile device_other","language_en language_fr language_other",
        "ipv4 ipv6","area_bc area_canada area_other"};
    static final String[] NAMES={"Browser","Operating system","Device","Language","Network","Shared region"};
    static final String[] TRAFFIC="src0 src1 src2 src3 src4 src5 tool0 tool1 tool2 tool3 tool4 tool5 activation entrances marked_entrances".split(" ");
    static final String[] SPEED="reports compact compactknown compactslow wide wideknown wideslow reload history first firstslow dom domslow load loadslow paint paintslow script resource promise".split(" ");
    static final List<String> KINDS=List.of("other entry help guide story reflection about contract sources privacy guest restore counter diagnostics asset preview how".split(" "));
    static final String[] FLAGS="PageLoads GuestEntries Restores CounterReads BrowserLoads Reloads HistoryNavigations DailyFailures CounterFailures Unavailable ScriptErrors AssetErrors PromiseErrors".split(" ");
    static final String[] LOGS={"gee-com-http","http","gee-com-web","static"};
    static final List<Integer> WINDOWS=List.of(1,7,30);
    final Aws aws;
    final String counts,visitors;
    final LongSupplier clock;
    public TotalsWidget() { this(new Aws(null,"ca-central-1",3),System.getenv("COUNTS"),System.getenv("VISITORS"),()->Instant.now().getEpochSecond()); }
    TotalsWidget(Aws aws,String counts,String visitors,LongSupplier clock) {
        this.aws=aws; this.counts=counts; this.visitors=visitors; this.clock=clock;
    }
    static long bounded(Object x,long min,long max) {
        require(x instanceof Integer||x instanceof Long||x instanceof String s&&s.matches("[0-9]{1,15}"));
        long n=Long.parseLong(x.toString());
        require(n>=min&&n<=max);
        return n;
    }
    static Object optional(Map<String,Object> m,String key,int max) {
        Object v=m.get(key);
        return v==null||v.equals("")||v.equals("-")?null:bounded(v,0,max);
    }
    static List<Long> hints(Map<String,Object> m) {
        if(!m.containsKey("Traffic")) return null;
        var fields=list(m.get("Traffic"));
        require(fields.size()==7);
        int[] hi={5,5,1,4,4,3,2};
        var values=new ArrayList<Long>();
        for(int i=0;i<7;i++) values.add(bounded(fields.get(i),i==6?1:0,hi[i]));
        return values;
    }
    record Row(List<Object> data,List<Long> traffic) {
        long stamp(){return (long)data.getFirst();}
    }
    static int route(String key) {
        return switch(key) {
            case "$default","GET /{proxy+}","HEAD /{proxy+}" -> 0;
            case "POST /answer-metrics" -> 1;
            case "POST /rights" -> 2;
            case "POST /rights/privacy" -> 3;
            case "POST /statistics/restore" -> 4;
            case "POST /statistics/health" -> 5;
            case "GET /","HEAD /","GET /landing","HEAD /landing" -> 6;
            case "GET /Project-G.svg","HEAD /Project-G.svg","GET /style.css","HEAD /style.css" -> 7;
            default -> 8;
        };
    }
    static Row project(Map<String,Object> m,int idx,long from,long to) {
        if(idx<2) {
            long time=bounded(m.get("time"),0,100000000000000L);
            if(time<100000000000L) time*=1000;
            require(m.get("route") instanceof String);
            return new Row(Arrays.asList(bounded(time,from,to-1),route(str(m,"route")),bounded(m.get("status"),100,599),
                optional(m,"latency",120000),optional(m,"bytes",100000000),optional(m,"backendMs",120000),optional(m,"backendStatus",599)),null);
        }
        require(str(m,"Site").equals(idx==2?"ProjectGee":"Founder")&&number(m,"Requests")==1);
        require(str(list(at(m,"_aws","CloudWatchMetrics")).getFirst(),"Namespace").equals("ProjectGee/PublicWeb"));
        double ms=((Number)m.get("HandlerMs")).doubleValue();
        int kind=KINDS.indexOf(str(m,"Operation"));
        require(ms>=0&&ms<=120000&&kind>=0);
        long mask=0;
        for(int i=0;i<FLAGS.length;i++) mask|=bounded(m.getOrDefault(FLAGS[i],0),0,1)<<i;
        var data=new ArrayList<Object>(List.of(bounded(at(m,"_aws","Timestamp"),from,to-1),kind,bounded(m.get("Status"),100,599),Math.round(ms*100)/100.0,mask));
        for(String k:List.of("SlowFirstByte","SlowPaint","SlowDOM","SlowLoad")) {
            if(!m.containsKey(k)) data.add(null);
            else {long v=bounded(m.get(k),0,100); require(v%100==0); data.add(v/100);}
        }
        return new Row(data,hints(m));
    }
    record Batch(int status,List<Row> rows,List<String> ids) {}
    Batch read(int index,long end,boolean guest,long deadline) {
        var rows=new ArrayList<Row>();
        var ids=new ArrayList<String>();
        int budget=guest?100:24;
        long start=guest?Math.max(1798700879685L,(end/86400000-29)*86400000):end-3600000;
        String group=guest?(index==0?"static":"http"):LOGS[index];
        String pattern=guest?(index==0?"{ $.action = \"guest-access\" }":"{ $.route = \"POST /rights\" }"):index<2?"{ $.status = * }":"{ $.Site = * }";
        boolean partial=false;
        try {
            outer: for(int section=0;section<(guest?1:2);section++) {
                var args=map("logGroupName","/project-g/public/"+group,"startTime",guest||section==1?start:end-300000,
                    "endTime",section==0?end:end-300000,"filterPattern",pattern);
                var seen=new HashSet<String>();
                while(true) {
                    if(budget--<=0||System.nanoTime()>deadline) {partial=true;break outer;}
                    var page=aws.call("logs","FilterLogEvents",args);
                    require(page.get("events") instanceof List<?>);
                    for(Object item:list(page.get("events"))) {
                        try {
                            String raw=str(item,"message");
                            require(raw.length()<=(guest?4096:8192));
                            var m=obj(Json.parse(raw));
                            if(!guest) {rows.add(project(m,index,start,end));continue;}
                            long time=bounded(at(item,"timestamp"),start,end-1);
                            String id=str(m,index==0?"request":"id");
                            require(!id.isEmpty()&&id.length()<=128);
                            if(index==0) {
                                require("guest-access".equals(m.get("action")));
                                rows.add(new Row(List.of(time,bounded(m.getOrDefault("site",0),0,2),bounded(m.getOrDefault("page",0),0,2),
                                    bit(FounderHandler.Request.WAIVER.equals(m.get("waiver")))),hints(m)));
                            } else {
                                require("POST /rights".equals(m.get("route")));
                                var row=new ArrayList<Object>(List.of(time));
                                row.addAll(project(m,1,start-1000,end).data.subList(2,7));
                                rows.add(new Row(row,null));
                            }
                            ids.add(id);
                        } catch(RuntimeException invalid) {partial=true;}
                    }
                    String next=str(page,"nextToken");
                    if(next.isEmpty()) break;
                    if(!seen.add(next)||rows.size()>(guest?5000:8000)) {partial=true; break outer;}
                    args.put("nextToken",next);
                }
            }
        } catch(RuntimeException unavailable) {
            if(rows.isEmpty()) return new Batch(2,rows,ids);
            partial=true;
        }
        if(!guest) rows.sort(Comparator.comparingLong(Row::stamp).reversed());
        return new Batch(bit(partial||!guest&&rows.size()>8000),rows.subList(0,guest?rows.size():Math.min(8000,rows.size())),ids);
    }
    Object reports(long now,boolean guest) {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
        var groups=new ArrayList<Batch>();
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var jobs=new ArrayList<CompletableFuture<Batch>>();
            for(int index=0;index<(guest?2:4);index++) {
                int i=index;
                jobs.add(CompletableFuture.supplyAsync(()->read(i,now*1000,guest,deadline),pool));
            }
            jobs.forEach(f->groups.add(f.join()));
        }
        if(!guest) return map("version",2,"at",now,"streams",groups.stream().map(g->List.of(g.status,g.rows.stream().map(Row::data).toList())).toList(),
            "traffic",groups.stream().skip(2).map(g->g.rows.stream().map(Row::traffic).toList()).toList());
        var entries=groups.get(0); var http=groups.get(1);
        require(entries.status!=2);
        boolean incomplete=entries.status!=0||http.status!=0||entries.rows.size()>1000;
        var joins=new HashMap<String,Row>();
        for(int i=0;i<http.ids.size();i++) {
            String id=http.ids.get(i);
            joins.put(id,joins.containsKey(id)?null:http.rows.get(i));
        }
        var rows=new ArrayList<Row>();
        for(int i=0;i<entries.ids.size();i++) {
            Row e=entries.rows.get(i),hit=joins.get(entries.ids.get(i));
            var combined=new ArrayList<>(e.data);
            if(hit!=null&&Math.abs(hit.stamp()-e.stamp())<30000) combined.addAll(hit.data.subList(1,6));
            else {combined.addAll(Collections.nCopies(5,null));incomplete=true;}
            rows.add(new Row(combined,e.traffic));
        }
        var limited=rows.stream().sorted(Comparator.comparingLong(Row::stamp).reversed()).limit(1000).toList();
        return map("version",3,"at",now,"incomplete",incomplete,"rows",limited.stream().map(Row::data).toList(),"traffic",limited.stream().map(Row::traffic).toList());
    }
    static final class Days {
        final Map<Long,Object> data=new HashMap<>();
        long value(String k,int days) {
            long sum=0;
            for(var e:data.entrySet()) if(e.getKey()<days) sum+=number(e.getValue(),k,"N");
            return sum;
        }
        long total(String k,int days) {return value("com_"+k,days)+value("gee_"+k,days);}
        long views(int days){return PAGES.stream().mapToLong(p->total(p,days)).sum();}
        List<Long> signals(String prefix,int days) {
            var signals=new ArrayList<Long>();
            for(String k:TRAFFIC) signals.add(value(prefix+"traffic_"+k,days));
            for(String k:SPEED) signals.add(value(prefix+"speed_"+k,days));
            return signals;
        }
        Map<String,Object> summary(int days) {
            return map("loads",views(days),"guests",total("entries",days),"restores",total("restores",days),
                "pages",PAGES.stream().map(k->List.of(value("com_"+k,days),value("gee_"+k,days))).toList());
        }
        static String label(String k) {
            return switch(k) {
                case "ipv6" -> "IPv6"; case "ipv4" -> "IPv4"; case "area_bc" -> "British Columbia";
                case "area_canada" -> "Elsewhere in Canada"; case "area_other" -> "Outside Canada";
                case "language_en" -> "English"; case "language_fr" -> "French"; case "device_mobile" -> "Phone or tablet";
                case "os_mac" -> "macOS"; case "os_ios" -> "iOS";
                default -> {String name=k.substring(k.indexOf("_")+1); yield Character.toUpperCase(name.charAt(0))+name.substring(1);}
            };
        }
        String dashboard(long now) {
            var s=new StringBuilder("<div><h2>Advocacy · Public activity</h2><p>").append(stamp(now))
                .append(" · Page loads include reloads, automated requests and browser-reported restores. Counts do not measure unique readers.</p>");
            s.append("<p>Today · ").append(views(1)).append(" &nbsp; Last 7 days · ").append(views(7))
                .append(" &nbsp; Last 30 days · ").append(views(30)).append(" &nbsp; Guest entries · 30 days · ").append(total("entries",30))
                .append("</p><h3>Page loads by site</h3><table><tr><th>Page</th><th>Today</th><th>7 days</th><th>Founder · 30 days</th><th>Project Gee · 30 days</th><th>All · 30 days</th></tr>");
            for(String k:PAGES) {
                s.append("<tr><td>").append(LABELS.get(PAGES.indexOf(k))).append("</td>");
                for(long n:new long[]{total(k,1),total(k,7),value("com_"+k,30),value("gee_"+k,30),total(k,30)})
                    s.append(String.format(Locale.US,"<td style=\"text-align:right\">%,d</td>",n));
                s.append("</tr>");
            }
            s.append("</table><p>Includes ").append(total("restores",30)).append(" reported history restores in 30 days.</p><h3>Optional statistics · Last 30 days</h3><p>Values below five are hidden.</p>");
            for(int i=0;i<GROUPS.length;i++) {
                var opts=new ArrayList<String>();
                for(String k:GROUPS[i].split(" ")) if(value(k,30)>=5) opts.add(label(k)+" "+value(k,30));
                s.append("<p><b>").append(NAMES[i]).append("</b> ").append(opts.isEmpty()?"No reportable counts yet":String.join(" · ",opts)).append("</p>");
            }
            return s.append("</div>").toString();
        }
    }
    public Object handleRequest(Map<String,Object> event) {
        if(event.containsKey("describe")) return "Project Gee public page counts. All dates are UTC. No visitor records.";
        long now=clock.getAsLong(),day=now/86400;
        String report=str(event,"report");
        if(event.containsKey("report")) require(event.size()==1&&Set.of("advocacy-web-v1","advocacy-guests-v1","advocacy-v1").contains(report));
        if(report.equals("advocacy-web-v1")||report.equals("advocacy-guests-v1")) return reports(now,report.equals("advocacy-guests-v1"));
        var keys=new ArrayList<Object>();
        for(long i=0;i<30;i++) keys.add(Map.of("day",Map.of("N",Long.toString(day-i))));
        Map<String,Object> request=map(counts,map("Keys",keys,"ConsistentRead",true));
        var d=new Days();
        for(int n=0;n<3&&!request.isEmpty();n++) {
            if(n>0) java.util.concurrent.locks.LockSupport.parkNanos(n*80000000L);
            var result=aws.call("dynamodb","BatchGetItem",Map.of("RequestItems",request));
            for(Object row:list(at(result,"Responses",counts))) {
                long age=day-number(row,"day","N");
                if(age>=0&&age<30&&number(row,"expires","N")>now) d.data.put(age,row);
            }
            request=obj(result.get("UnprocessedKeys"));
        }
        if(!request.isEmpty()) throw new IllegalStateException("Incomplete daily totals");
        if(report.isEmpty()) return d.dashboard(now);
        var counter=aws.call("dynamodb","GetItem",map("TableName",visitors,"Key",Map.of("site",Map.of("S","gee")),
            "ConsistentRead",true,"ProjectionExpression","visits"));
        return map("version",1,"at",now,"visitors",number(counter,"Item","visits","N"),
            "trends",WINDOWS.stream().map(n->List.of(d.signals("com_",n),d.signals("gee_",n))).toList(),
            "how",WINDOWS.stream().map(n->d.value("gee_how",n)).toList(),"periods",WINDOWS.stream().map(d::summary).toList(),
            "groups",Arrays.stream(GROUPS).map(g->Arrays.stream(g.split(" ")).map(k->d.value(k,30)>=5?d.value(k,30):null).toList()).toList());
    }
}
