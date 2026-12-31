import java.net.InetAddress;
import java.time.Instant;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Per-request context. Public metrics are allowlisted and never contain paths, raw headers or bodies. */
abstract class Page extends Web {
    static final String ICONS="<link rel=\"icon\" type=\"image/x-icon\" sizes=\"32x32\" href=\"/favicon.ico\"><link rel=\"apple-touch-icon\" sizes=\"180x180\" href=\"/apple-touch-icon.png\">";
    static final Map<String,String> AREAS=new LinkedHashMap<>();
    static {
        AREAS.put("none","Prefer not to say"); AREAS.put("bc","British Columbia");
        AREAS.put("canada","Elsewhere in Canada"); AREAS.put("other","Outside Canada");
    }
    static final String PREF="__Host-gee-counts";
    static final String[] MARKERS={
        "headlesschrome/|headlesschromium/|phantomjs/|playwright/|puppeteer/",
        "googlebot|bingbot|duckduckbot|applebot|gptbot|oai-searchbot|bytespider|yandexbot|baiduspider|claudebot",
        "slackbot|discordbot|twitterbot|linkedinbot|facebookexternalhit|whatsapp/|telegrambot|chatgpt-user",
        "uptimerobot|pingdom|statuscake|amazon route 53 health check|cloudwatchsynthetics|healthchecker|site24x7|lighthouse",
        "curl/|wget/|python-requests/|python-urllib/|python-httpx/|go-http-client/|postmanruntime/|axios/|node-fetch/"};
    final Map<String,Object> event,stats=map(),headers=map("content-type","text/plain","cache-control","no-store",
        "strict-transport-security","max-age=31536000","x-frame-options","DENY","x-content-type-options","nosniff");
    final Map<String,String> env;
    final Aws aws;
    final String method,host,path,body,nonce=token(24),prefix,domain;
    final boolean patient,real;
    final long now=Instant.now().getEpochSecond();
    String group;
    Page(Map<String,Object> event,boolean patient,Aws aws,Map<String,String> env) {
        this.event=event; this.patient=patient; this.aws=aws; this.env=env;
        domain=patient?"projectgee.com":"gabrielisntcrazy.com";
        prefix=patient?"gee_":"com_";
        path=str(event,"rawPath"); body=str(event,"body");
        host=str(event,"requestContext","domainName").toLowerCase(Locale.ROOT);
        method=str(event,"requestContext","http","method");
        real=method.equals("GET")&&List.of("purpose","sec-purpose","x-purpose").stream()
            .noneMatch(k->header(k).toLowerCase(Locale.ROOT).contains("prefetch"));
        group=switch(path) {
            case "/visitor-count" -> "counter"; case "/statistics/restore" -> "restore";
            case "/statistics/health" -> "diagnostics"; case "/style.css","/Project-G.svg" -> "asset";
            default -> "other";
        };
    }
    String header(String name) { return str(event,"headers",name); }
    boolean blocked() {return header("dnt").equals("1")||header("sec-gpc").equals("1");}
    boolean origin(String type) {
        return header("origin").equals("https://"+host)&&header("content-type").split(";",2)[0].equals(type);
    }
    String choice() {
        if(blocked()) return "blocked";
        String value=cookie(event,PREF);
        return value.startsWith("v1-")&&AREAS.containsKey(value.substring(3))?value.substring(3):"off";
    }
    Map<String,Object> reply(int code,String text) {
        return map("statusCode",code,"headers",headers,"body",method.equals("HEAD")?"":text);
    }
    Map<String,Object> mime(String type,String data) {
        headers.put("content-type",type+"; charset=utf-8");
        return reply(200,data);
    }
    byte[] load(String key) {
        return aws.request("s3","GET","/"+env.get("BUCKET")+"/"+key,Map.of(),Map.of(),new byte[0]);
    }
    Map<String,Object> db(String op,Map<String,Object> args) {return aws.call("dynamodb",op,args);}
    String total(boolean increment) {
        if(!env.containsKey("VISITORS")) return "";
        try {
            var args=map("TableName",env.get("VISITORS"),"Key",Map.of("site",Map.of("S","gee")));
            args.putAll(increment?map("UpdateExpression","ADD visits :one","ExpressionAttributeValues",Map.of(":one",Map.of("N","1")),"ReturnValues","UPDATED_NEW")
                :map("ConsistentRead",true,"ProjectionExpression","visits"));
            var value=db(increment?"UpdateItem":"GetItem",args);
            return String.format(Locale.US,"%,d",number(value,increment?"Attributes":"Item","visits","N"));
        } catch(RuntimeException e) { stats.put("CounterFailures",1); return ""; }
    }
    static String family(String agent,String... options) {
        for(int i=0;i<options.length;i+=2) if(agent.contains(options[i])) return options[i+1];
        return "other";
    }
    void optional(List<String> keys) {
        String area=choice();
        if(!AREAS.containsKey(area)) return;
        String agent=agent();
        keys.add("shared");
        keys.add("browser_"+family(agent,"edg","edge","opr/","opera","firefox/","firefox","fxios/","firefox","chrome/","chrome","crios/","chrome","safari/","safari"));
        keys.add("os_"+family(agent,"android","android","iphone","ios","ipad","ios","windows","windows","macintosh","mac","linux","linux"));
        keys.add("device_"+(agent.matches(".*(mobile|iphone|ipad|android).*")?"mobile":"other"));
        String lang=header("accept-language").toLowerCase(Locale.ROOT).split("[,-]",2)[0];
        keys.add("language_"+(Set.of("en","fr").contains(lang)?lang:"other"));
        if(!area.equals("none")) keys.add("area_"+area);
        try {
            String ip=str(event,"requestContext","http","sourceIp");
            if(ip.matches("[0-9a-fA-F:.]{2,45}")&&(ip.contains(":")||ip.matches("[0-9]+([.][0-9]+){3}")))
                keys.add(InetAddress.getByName(ip).getAddress().length==16?"ipv6":"ipv4");
        } catch(java.net.UnknownHostException ignored) {}
    }
    String agent() {
        String ua=header("user-agent");
        return ua.substring(0,Math.min(512,ua.length())).toLowerCase(Locale.ROOT);
    }
    List<Integer> traffic() {
        if(blocked()||!validHost()) return List.of();
        int src=Map.of("none",1,"same-origin",2,"same-site",3,"cross-site",4).getOrDefault(header("sec-fetch-site"),0);
        String other=patient?"gabrielisntcrazy.com":"projectgee.com",ref=header("referer").toLowerCase(Locale.ROOT);
        if((src==0||src==4)&&(ref.startsWith("https://"+other+"/")||ref.startsWith("https://www."+other+"/"))) src=5;
        String ua=agent();
        int tool=0;
        for(int i=0;i<MARKERS.length;i++) if(Arrays.stream(MARKERS[i].split("[|]")).anyMatch(ua::contains)) {tool=i+1; break;}
        int active=bit(header("sec-fetch-user").equals("?1"));
        int protocol=Map.of("HTTP/1.0",1,"HTTP/1.1",2,"HTTP/2",3,"HTTP/2.0",3,"HTTP/3",4,"HTTP/3.0",4)
            .getOrDefault(str(event,"requestContext","http","protocol"),0);
        int mode=Map.of("navigate",1,"cors",2,"no-cors",3,"same-origin",4).getOrDefault(header("sec-fetch-mode"),0);
        int dest=Map.of("document",1,"iframe",2,"frame",2,"empty",3).getOrDefault(header("sec-fetch-dest"),0);
        return ua.isEmpty()&&src+active+protocol+mode+dest==0?List.of():List.of(src,tool,active,protocol,mode,dest,host.startsWith("www.")?2:1);
    }
    void add(List<String> keys) {
        if(keys.isEmpty()||!env.containsKey("COUNTS")) return;
        long day=now/86400;
        var fields=map("#ttl","expires");
        var deltas=new StringJoiner(", ");
        for(String key:keys) {
            String alias="#n"+fields.size();
            fields.put(alias,key); deltas.add(alias+" :one");
        }
        try {
            db("UpdateItem",map("TableName",env.get("COUNTS"),"Key",Map.of("day",Map.of("N",Long.toString(day))),
                "UpdateExpression","SET #ttl = :exp ADD "+deltas,"ExpressionAttributeNames",fields,
                "ExpressionAttributeValues",Map.of(":exp",Map.of("N",Long.toString((day+30)*86400)),":one",Map.of("N","1"))));
        } catch(RuntimeException e) {stats.put("DailyFailures",1);}
    }
    void daily(String kind,boolean restore) {
        boolean entry=Set.of("entry","help").contains(kind);
        var keys=new ArrayList<String>();
        keys.add(prefix+kind);
        if(entry&&env.containsKey("VISITORS")) keys.add("withFooter");
        if(restore) keys.add(prefix+"restores");
        else if(!kind.equals("entries")) {
            var hints=traffic();
            if(!hints.isEmpty()&&hints.stream().limit(6).anyMatch(n->n!=0)) {
                String pre=prefix+"traffic_";
                keys.add(pre+"src"+hints.get(0)); keys.add(pre+"tool"+hints.get(1));
                if(hints.get(2)==1) keys.add(pre+"activation");
                if(entry) {
                    keys.add(pre+"entrances");
                    if(hints.get(1)!=0) keys.add(pre+"marked_entrances");
                }
            }
            if(!patient) optional(keys);
        }
        add(keys);
    }
    String count(String kind,boolean restore) {
        if(!restore) group=real?kind:"preview";
        if(real||restore) { stats.put("PageLoads",1); daily(kind,restore); }
        return total((real||restore)&&Set.of("entry","help").contains(kind));
    }
    Map<String,Object> health() {
        if(!method.equals("POST")||!origin("text/plain")||!header("x-gee-health").equals("1")||blocked()
            ||!Set.of("","same-origin").contains(header("sec-fetch-site"))||!header("cookie").isEmpty()
            ||!list(event.get("cookies")).isEmpty()||!str(event,"rawQueryString").isEmpty()||Boolean.TRUE.equals(event.get("isBase64Encoded")))
            return reply(403,"");
        var resources=Map.of("r-css","StylesheetErrors","r-icon","IconErrors","r-logo","LogoErrors","r-image","ImageErrors");
        var faults=Map.of("script","ScriptErrors","resource","AssetErrors","promise","PromiseErrors");
        var keys=new ArrayList<String>();
        if(resources.containsKey(body)||faults.containsKey(body)) {
            String type=resources.containsKey(body)?"resource":body;
            stats.put(faults.get(type),1);
            if(resources.containsKey(body)) stats.put(resources.get(body),1);
            keys.add(type);
        } else {
            if(!body.matches("v[nrb][01x]{4}[cw]?")) return reply(400,"");
            boolean reload=body.charAt(1)=='r',history=body.charAt(1)=='b';
            stats.putAll(map("BrowserLoads",1,"Reloads",bit(reload),"HistoryNavigations",bit(history)));
            String band=body.endsWith("c")?"compact":"wide";
            keys.addAll(List.of("reports",band));
            if(reload) keys.add("reload");
            if(history) keys.add("history");
            for(int i=0;i<4;i++) {
                char c=body.charAt(i+2);
                if(c=='x') continue;
                stats.put(List.of("SlowFirstByte","SlowDOM","SlowLoad","SlowPaint").get(i),c=='1'?100:0);
                String label=List.of("first","dom","load","paint").get(i);
                keys.add(label);
                if(c=='1') keys.add(label+"slow");
                if(i==2) {keys.add(band+"known"); if(c=='1') keys.add(band+"slow");}
            }
            if(body.length()!=7) keys.clear();
        }
        add(keys.stream().map(k->prefix+"speed_"+k).toList());
        return reply(204,"");
    }
    void log(Map<String,Object> fields) {System.out.println(Json.stringify(fields));}
    void observe(long start,int status) {
        if(group.equals("counter")) stats.put("CounterReads",bit(status==200));
        if(group.equals("restore")) stats.put("Restores",bit(status==200||status==204));
        if(status==503) stats.put("Unavailable",1);
        stats.putAll(map("Requests",1,"HandlerMs",Math.round((System.nanoTime()-start)/1e4)/100.0,
            "ClientErrors",bit(status>=400&&status<500),"ServerErrors",bit(status>=500)));
        var metrics=stats.keySet().stream().map(k->Map.of("Name",k,"Unit",k.equals("HandlerMs")?"Milliseconds":k.startsWith("Slow")?"Percent":"Count")).toList();
        var directive=map("Namespace","ProjectGee/PublicWeb","Dimensions",List.of(List.of("Site")),"Metrics",metrics);
        var out=map("_aws",map("Timestamp",System.currentTimeMillis(),"CloudWatchMetrics",List.of(directive)),
            "Site",patient?"ProjectGee":"Founder","Operation",group,"Status",status);
        if(((stats.containsKey("PageLoads")&&!group.equals("restore"))||stats.containsKey("GuestEntries"))&&!traffic().isEmpty())
            out.put("Traffic",traffic());
        out.putAll(stats);
        log(out);
    }
    String boot() {
        String recovery=resource((patient?"patient":"founder")+"-recovery.js");
        return "<script nonce=\""+nonce+"\">"+recovery.substring(0,recovery.length()-5)+(real?resource("diagnostics.js"):"")+"})();</script>";
    }
    boolean validHost(){return host.equals(domain)||host.equals("www."+domain);}
    abstract Map<String,Object> page();
    Map<String,Object> serve() {
        if(!validHost()) return reply(404,"");
        if(group.equals("diagnostics")) return health();
        if(method.equals("GET")||method.equals("HEAD")) {
            if(path.equals("/visitor-count")&&(patient||method.equals("GET"))) {
                String n=total(false);
                return reply(n.isEmpty()?204:200,n);
            }
            if(Set.of("/favicon.ico","/apple-touch-icon.png","/apple-touch-icon-precomposed.png").contains(path)) {
                group="asset";
                boolean ico=path.endsWith(".ico");
                headers.put("content-type",ico?"image/x-icon":"image/png");
                headers.put("cache-control","public, max-age=86400");
                var out=reply(200,resource(ico?"favicon.b64":"touch_icon.b64"));
                if(method.equals("GET")) out.put("isBase64Encoded",true);
                return out;
            }
        }
        return page();
    }
    Map<String,Object> handle() {
        long start=System.nanoTime();
        Map<String,Object> response;
        try { response=serve(); }
        catch(RuntimeException ex) { response=reply(503,"Please try again shortly."); }
        observe(start,(int)response.get("statusCode"));
        return response;
    }
}
