import java.util.*;
import java.util.regex.Pattern;
import static java.nio.charset.StandardCharsets.UTF_8;

public final class PatientHandler {
    private volatile String cached;
    public Map<String,Object> handleRequest(Map<String,Object> event) {
        return new Request(event,new Aws(null,"ca-central-1",2),System.getenv()).handle();
    }
    class Request extends Page {
        static final Map<String,String> ROUTES=Map.of("/","entry","/landing","entry","/get-help","help","/my-story","story","/rights","guide",
            "/rights/data-sources","sources","/rights/privacy","privacy","/rights/why-gee","about","/rights/how-it-works","how");
        Request(Map<String,Object> event,Aws aws,Map<String,String> env) {
            super(event,true,aws,env);
            headers.put("referrer-policy","no-referrer");
            headers.put("permissions-policy","camera=(), microphone=(), geolocation=()");
            headers.put("content-security-policy","default-src 'none'; script-src 'nonce-"+nonce+"'; style-src 'nonce-"+nonce+
                "'; img-src 'self' data:; manifest-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'");
        }
        String content() {
            if(cached==null) {
                String key=env.get("PAGE");
                byte[] data=load(key);
                require(key.equals("gee-com/"+Aws.hash(data)+".html"));
                cached=new String(data,UTF_8);
            }
            return cached;
        }
        Map<String,Object> page() {
            if(path.equals("/statistics/restore")&&method.equals("POST")) {
                if(!header("origin").equals("https://"+host)||Boolean.TRUE.equals(event.get("isBase64Encoded"))) return reply(403,"");
                if(!Set.of("","story","guide","sources","privacy","about","how").contains(body)) return reply(400,"");
                return reply(200,count(body.isEmpty()?"entry":body,true));
            }
            if(!Set.of("GET","HEAD").contains(method)) return reply(405,"");
            if(path.equals("/manifest.webmanifest")) {
                group="asset";
                return mime("application/manifest+json",resource("manifest.webmanifest"));
            }
            if(path.equals("/app-icon.svg")) {
                group="asset";
                var shield=Pattern.compile("<img src=\"data:image/svg[+]xml;base64,([A-Za-z0-9+/=]+)\"").matcher(content());
                require(shield.find());
                return mime("image/svg+xml",first(new String(Base64.getDecoder().decode(shield.group(1)),UTF_8),"<svg ","<svg width=\"512\" height=\"512\" "));
            }
            if(!ROUTES.containsKey(path)) return reply(404,"Page not found. Visit https://projectgee.com/");
            String[] sections=content().split("<!--GEE_ESSAY-->",2);
            String html=sections[0],kind=ROUTES.get(path);
            if(kind.equals("story")) {
                if(sections.length!=2||sections[1].isEmpty()) return reply(404,"Page not found. Visit https://projectgee.com/");
                html=sections[1];
            } else if(html.contains("<!--GEE_PAGE-->")) {
                String[] parts=html.split("<!--GEE_PAGE-->",-1);
                require(parts.length==5);
                int index=kind.equals("guide")?2:kind.equals("sources")?3:1;
                if(index>1) parts[0]=parts[0].replace("Project Gee | Help for involuntary patients in B.C.",
                    (index==2?"Know your rights":"Data Sources (KB)")+" | Project Gee");
                if(index==2) parts[0]=parts[0].replace("href=\"/rights\"","href=\"/rights\" aria-current=\"page\"");
                html=parts[0]+parts[index]+parts[4];
            }
            html=html.replaceFirst("<link rel=\"icon\" href=\"[^\"]*\">",ICONS+"<link rel=\"manifest\" href=\"/manifest.webmanifest\">");
            String extra=real&&!Set.of("entry","help").contains(kind)?
                "addEventListener('pageshow',e=>{if(e.persisted)fetch('/statistics/restore',{method:'POST',mode:'same-origin',referrerPolicy:'origin',credentials:'omit',keepalive:true,body:'"+kind+"'}).catch(()=>{})});":"";
            String tag="<meta charset=\"utf-8\">";
            html=first(html,tag,tag+first(boot(),"\">","\">"+extra));
            return mime("text/html",html.replace("Technical logs keep request references, times, routes and results for 30 days.",resource("notice.txt"))
                .replace("GEE_NONCE",nonce).replace("VISITORS",count(kind,false)));
        }
    }
}
