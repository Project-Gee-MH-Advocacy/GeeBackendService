import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Small page fixtures let the handlers exercise both complete and damaged documents offline. */
final class PageRequestTests extends Web {
    static final String F=PublicTests.FOUNDER,P=PublicTests.PATIENT;
    static final String RESTORE="/statistics/restore",PRIVACY="/rights/privacy",HEALTH="/statistics/health";
    static final String GUIDE="""
        <style>guide</style><nav class="gee-links"></nav><div class="book-line"></select></label></div>
        <div id="geeStory" hidden><article>about us</article></div>
        <section hidden id="geeSources">sources</section>
        <section hidden id="geePrivacy">privacy</section>
        <details><summary>details</summary><a data-source="one">one</a></details>
        <a data-source="two">two</a><div class="rights-warning">restricted</div>
        <script nonce="BOOK_NONCE"></script>
        """;
    static final String INDEX="""
        <head><title>Project Gee</title><link rel="icon" href="/Project-G.svg"></head>
        <body><nav id=nav></nav><main class="publicHome"><section><!--entry-->
        <div class="advocacy" id="advocacy">welcome</div><!--end-entry-->
        <article class="reflection">memories</article></section></main>
        <footer><span><small>Project Gee 2026</small></span></footer>
        <template id="storyPage">story content</template>
        <template id="rightsGuide">%s</template></body>
        """.formatted(GUIDE);

    static Map<String,Object> event(String host,String method,String path) {
        return map("requestContext",map("domainName",host,"http",map("method",method)),"rawPath",path,"headers",map());
    }
    static Map<String,Object> formHeaders(String host) {
        return map("origin","https://"+host,"content-type","application/x-www-form-urlencoded");
    }
    static void patient() {
        var c=new PublicTests.Cloud();
        String svg=Base64.getEncoder().encodeToString("<svg viewBox=\"0 0 1 1\"/>".getBytes(UTF_8));
        String top="<meta charset=\"utf-8\"><title>Project Gee | Help for involuntary patients in B.C.</title>"+
            "<a href=\"/rights\">guide</a><img src=\"data:image/svg+xml;base64,"+svg+"\">";
        c.patient((String.join("<!--GEE_PAGE-->",top,"welcome VISITORS","rights text","sources text","footer")+
            "<!--GEE_ESSAY-->essay").getBytes(UTF_8));
        PublicTests.present(str(c.get(P,"/",200),"body"),"welcome 1,000","footer");
        PublicTests.present(str(c.get("www."+P,"/rights",200),"body"),"Know your rights","aria-current","rights text");
        PublicTests.present(str(c.get(P,"/rights/data-sources",200),"body"),"Data Sources (KB)","sources text");
        PublicTests.eq(str(c.get(P,"/my-story",200),"body"),"essay");
        PublicTests.present(str(c.get(P,"/app-icon.svg",200),"body"),"width=\"512\" height=\"512\"");
        PublicTests.present(str(c.get(P,"/manifest.webmanifest",200),"headers","content-type"),"application/manifest+json");
        PublicTests.eq(c.reads,1);
        c.send(P,"HEAD","/",map(),"",List.of(),200);
        c.get(P,"/not-found",404);c.send(P,"PUT","/",map(),"",List.of(),405);
        c.get(P,RESTORE,404);
        c.post(P,RESTORE,"story","",200);PublicTests.eq(c.fields(),Set.of("gee_story","gee_restores"));
        c.post(P,RESTORE,"","",200);require(c.fields().contains("gee_entry"));
        c.post(P,RESTORE,"unknown","",400);
        c.send(P,"POST",RESTORE,map(),"",List.of(),403);
        var encoded=event(P,"POST",RESTORE);
        encoded.putAll(map("headers",formHeaders(P),"isBase64Encoded",true));
        c.execute(true,encoded,403);
        for(String html:List.of("plain","plain<!--GEE_ESSAY-->")) {
            var plain=new PublicTests.Cloud();
            plain.patient(html.getBytes(UTF_8));
            plain.get(P,"/my-story",404);
            PublicTests.eq(str(plain.get(P,"/",200),"body"),"plain");
            plain.get(P,"/app-icon.svg",503);
        }
        var broken=new PublicTests.Cloud();
        broken.patient("a<!--GEE_PAGE-->b".getBytes(UTF_8));
        broken.get(P,"/",503);
        var corrupt=new PublicTests.Cloud();
        corrupt.patient("valid".getBytes(UTF_8));
        corrupt.files.put(corrupt.env.get("PAGE"),"corrupt".getBytes(UTF_8));
        corrupt.get(P,"/",503);
        corrupt.patient("valid".getBytes(UTF_8));
        PublicTests.eq(str(corrupt.get(P,"/",200),"body"),"valid");
        PublicTests.eq(corrupt.reads,2);
    }
    static PublicTests.Cloud founderSite() {
        var c=new PublicTests.Cloud();
        c.files.put("index.html",INDEX.getBytes(UTF_8));
        c.files.put("style.css","body{}".getBytes(UTF_8));
        c.files.put("Project-G.svg","<svg/>".getBytes(UTF_8));
        return c;
    }
    static void founder() {
        var c=founderSite();
        for(String path:List.of("/","/landing/"))
            PublicTests.eq(str(c.get(F,path,302),"headers","location"),"/landing");
        c.get(F,"/missing",404);c.post(F,"/landing","","",405);
        PublicTests.eq(str(c.get(F,"/style.css",200),"body"),"body{}");
        PublicTests.eq(str(c.get(F,"/Project-G.svg",200),"body"),"<svg/>");
        var home=str(c.get(F,"/landing",200),"body");
        PublicTests.present(home,"welcome","Privacy choices","1,000");
        PublicTests.absent(home,"memories","restricted","story content");
        PublicTests.present(str(c.get(F,"/get-help",200),"body"),"Patient sign-in");
        PublicTests.present(str(c.get(F,"/my-story",200),"body"),"story content");
        PublicTests.present(str(c.get(F,"/reflection",200),"body"),"memories");
        PublicTests.eq(str(c.send(F,"HEAD","/landing",map(),"",List.of(),200),"body"),"");
        var preview=c.send(F,"GET","/landing",map("purpose","prefetch"),"",List.of(),200);
        PublicTests.absent(str(preview,"body"),HEALTH);
        PublicTests.eq(c.logs.getLast().get("Operation"),"preview");
        var retry=event(F,"GET","/landing");
        retry.put("queryStringParameters",map("entry","retry"));
        PublicTests.present(str(c.execute(false,retry,200),"body"),"role=\"alert\"");
        PublicTests.present(str(c.get(F,"/rights/why-gee",200),"body"),"about us");
        String sources=str(c.get(F,"/rights/data-sources",200),"body");
        PublicTests.present(sources,"<details hidden>","<div hidden>","sources");
        PublicTests.absent(sources,"restricted","about us");
        var request=new FounderHandler.Request(event(F,"GET","/rights/data-sources"),c,c.env);
        for(String marker:List.of("rights-warning","law-example"))
            PublicTests.invalid(()->request.publicPanel(GUIDE.replace(">sources<","><p class=\""+marker+"\">private</p><")));
        PublicTests.invalid(()->FounderHandler.Request.before("text","missing"));
        PublicTests.invalid(()->FounderHandler.Request.after("text","missing"));
        PublicTests.invalid(()->request.privacy("incomplete"));
        c.files.put("index.html","<!--entry-->welcome<!--end-entry-->".getBytes(UTF_8));
        c.get(F,"/my-story",404);c.get(F,"/reflection",404);
        PublicTests.eq(str(c.get(F,"/landing",200),"body"),"<!--entry-->welcome<!--end-entry-->");
        c.files.put("index.html","<head></head><body><a href=\"/rights/privacy\">info</a>Project Gee 2026</body>".getBytes(UTF_8));
        c.fail=true;
        PublicTests.present(str(c.get(F,"/landing",200),"body"),"<head><script","<span hidden>");
        PublicTests.eq(c.logs.getLast().get("CounterFailures"),1);
        c.fail=false;c.env.remove("VISITORS");
        PublicTests.absent(str(c.get(F,"/landing",200),"body"),"<b id=\"visitorCount\">");
        require(!c.fields().contains("withFooter"));
    }
    static void guests() {
        var c=founderSite();
        c.get(F,"/rights",303);
        c.send(F,"POST","/rights",map(),PublicTests.SIGN,List.of(),403);
        for(String bad:List.of("", "a".repeat(33), "a%0Ab", "a&extra=1")) {
            var response=c.post(F,"/rights",PublicTests.SIGN.replace("private",bad),"",303);
            PublicTests.eq(str(response,"headers","location"),"/landing?entry=retry");
        }
        c.post(F,"/rights",PublicTests.SIGN.replace("role=3","role=2"),"",303);
        require(c.guests.isEmpty());
        for(String path:List.of("/landing","/get-help/","/unknown")) {
            String host="www."+F;
            var h=formHeaders(host);
            h.put("referer","https://"+host+path+"?q=redacted");
            c.send(host,"POST","/rights",h,PublicTests.SIGN,List.of(),303);
            var audit=c.logs.get(c.logs.size()-2);
            PublicTests.eq(audit.get("site"),2);
            PublicTests.eq(audit.get("page"),path.equals("/landing")?1:path.equals("/get-help/")?2:0);
            require(audit.containsKey("Traffic"));
            PublicTests.absent(audit.toString(),"redacted","private");
        }
        var h=formHeaders(F);h.put("sec-gpc","1");
        String cookie=AuthTests.cookieAt(c.send(F,"POST","/rights",h,PublicTests.SIGN,List.of(),303),0);
        require(!c.logs.get(c.logs.size()-2).containsKey("Traffic")&&!c.logs.getLast().containsKey("Traffic"));
        for(String path:List.of("/rights","/landing")) {
            var page=c.send(F,"GET",path,map(),"",List.of(cookie),200);
            PublicTests.present(str(page,"body"),"restricted","id=logout","Patient Rights | Project Gee");
        }
        c.send(F,"GET","/get-help",map(),"",List.of(cookie),302);
        c.send("www."+F,"GET","/rights",map(),"",List.of(cookie),303);
        c.files.put("index.html","<!--entry--><!--end-entry-->".getBytes(UTF_8));
        PublicTests.present(str(c.send(F,"GET","/rights",map(),"",List.of(cookie),200),"body"),"<h1>Patient rights</h1>");
        String key=Aws.hash(cookie.split("=")[1].getBytes(UTF_8));
        var guest=obj(c.guests.get(key));
        guest.put("waiver",map("S","obsolete"));
        c.send(F,"GET","/rights",map(),"",List.of(cookie),303);
        guest.put("waiver",map("S",FounderHandler.Request.WAIVER));
        guest.put("expires",map("N","1"));
        c.send(F,"GET","/rights",map(),"",List.of(cookie),303);
        var logout=c.post(F,"/rights","action=logout",cookie,303);
        require(!c.guests.containsKey(key));
        PublicTests.eq(PublicTests.matches(logout.toString(),"Max-Age=0"),2L);
    }
    static void preferences() {
        var c=founderSite();
        c.send(F,"POST",PRIVACY,map(),"mode=off",List.of(),403);
        var h=formHeaders(F);h.put("dnt","1");
        String consent="mode=on&area=bc&adult=yes";
        c.send(F,"POST",PRIVACY,h,consent,List.of(),400);
        for(String body:List.of("mode=on&area=unknown&adult=yes","mode=on&area=bc"))
            c.post(F,PRIVACY,body,"",400);
        String selected=AuthTests.cookieAt(c.post(F,PRIVACY,consent,"",303),0);
        PublicTests.eq(selected,Page.PREF+"=v1-bc");
        PublicTests.present(str(c.send(F,"GET",PRIVACY,map(),"",List.of(selected),200),"body"),
            "Region choice — British Columbia","value=\"bc\" selected","Turn off and clear");
        PublicTests.present(str(c.send(F,"GET",PRIVACY,h,"",List.of(selected),200),"body"),"privacy signal has paused");
        PublicTests.present(str(c.send(F,"GET",PRIVACY,map(),"",List.of(Page.PREF+"=v1-unknown"),200),"body"),
            "Optional statistics are off.");
        PublicTests.present(c.post(F,PRIVACY,"mode=off",selected,303).toString(),"Max-Age=0");
        for(String body:List.of("page=bad","other=story","page=story&extra=y")) c.post(F,RESTORE,body,"",400);
        c.post(F,RESTORE,"page=story","",200);PublicTests.eq(c.fields(),Set.of("com_story","com_restores"));
        c.env.remove("VISITORS");
        c.post(F,RESTORE,"page=entry","",204);
        PublicTests.eq(c.logs.getLast().get("Restores"),1);
        for(String ip:List.of("192.0.2.1","2001:db8::8","unavailable","abc")) {
            var e=event(F,"GET","/landing");
            obj(at(e,"requestContext","http")).put("sourceIp",ip);
            boolean mobile=ip.contains(":");
            e.put("cookies",List.of(mobile?selected:Page.PREF+"=v1-none"));
            e.put("headers",map("user-agent",mobile?"Android Mobile Firefox/1":"unknown","accept-language",mobile?"fr-CA":"de"));
            c.execute(false,e,200);
            var keys=c.fields();
            PublicTests.eq(keys.contains("ipv6"),mobile);
            PublicTests.eq(keys.contains("ipv4"),ip.contains("."));
            PublicTests.eq(keys.contains("area_bc"),mobile);
            require(keys.containsAll(mobile?List.of("device_mobile","browser_firefox","os_android","language_fr"):
                List.of("device_other","browser_other","os_other","language_other")));
        }
    }
    static void counters() {
        var c=founderSite();
        for(String host:List.of(F,P)) {
            PublicTests.eq(str(c.get(host,"/visitor-count",200),"body"),"999");
            c.send(host,"HEAD","/visitor-count",map(),"",List.of(),host.equals(F)?404:200);
            c.get(host,HEALTH,403);
            var e=event(host,"POST",HEALTH);
            e.putAll(map("headers",map("origin","https://"+host,"content-type","text/plain","x-gee-health","1"),"body","vn0000w"));
            e.put("rawQueryString","x=y");c.execute(host.equals(P),e,403);
            e.remove("rawQueryString");e.put("isBase64Encoded",true);c.execute(host.equals(P),e,403);
            e.remove("isBase64Encoded");c.execute(host.equals(P),e,204);
            require(c.fields().contains((host.equals(P)?"gee":"com")+"_speed_wideknown"));
        }
        c.fail=true;c.get(F,"/visitor-count",204);c.fail=false;
        var e=event(F,"GET","/landing");
        c.execute(false,e,200);require(!c.logs.getLast().containsKey("Traffic"));
        var h=obj(e.get("headers"));
        h.put("referer","https://"+P+"/");
        c.execute(false,e,200);require(c.fields().contains("com_traffic_src5"));
        h.putAll(map("sec-fetch-site","same-origin","user-agent","Googlebot"));
        c.execute(false,e,200);require(c.fields().containsAll(List.of("com_traffic_src2","com_traffic_marked_entrances")));
        c.env.remove("COUNTS");c.env.remove("VISITORS");
        int writes=c.updates.size();
        c.execute(false,e,200);PublicTests.eq(c.updates.size(),writes);
        require(new FounderHandler.Request(event("invalid","GET","/"),c,c.env).traffic().isEmpty());
        // Missing host must be refused at the Lambda boundary before any service call.
        PublicTests.eq(new FounderHandler().handleRequest(map()).get("statusCode"),404);
        PublicTests.eq(new PatientHandler().handleRequest(map()).get("statusCode"),404);
    }
    public static void main(String[] args) {
        patient();founder();guests();preferences();counters();
        System.out.println("PASS PageRequestTests");
    }
}
