import java.util.*;
import java.util.regex.Pattern;
import static java.nio.charset.StandardCharsets.UTF_8;

public final class FounderHandler {
    public Map<String,Object> handleRequest(Map<String,Object> event) {
        return new Request(event,new Aws(null,"ca-central-1",2),System.getenv()).handle();
    }
    static class Request extends Page {
        static final String GUEST="__Host-gee-guide",WAIVER="2026-12-30.1",CSP="content-security-policy";
        static final Map<String,String> ROUTES=Map.of("/landing","entry","/get-help","help","/get-help/","help","/my-story","story",
            "/reflection","reflection","/rights","guide","/rights/why-gee","about","/rights/operating-contract","contract",
            "/rights/data-sources","sources","/rights/privacy","privacy");
        static final Map<String,String> PANELS=Map.of("/rights/why-gee","geeStory","/rights/operating-contract","geeContract",
            "/rights/data-sources","geeSources","/rights/privacy","geePrivacy");
        final String sid,panel;
        Request(Map<String,Object> event,Aws aws,Map<String,String> env) {
            super(event,false,aws,env);
            headers.put("referrer-policy","same-origin");
            headers.put(CSP,"default-src 'none'; img-src 'self'; style-src 'self'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'");
            String id=cookie(event,GUEST);
            sid=id.matches("[A-Za-z0-9_-]{43}")?id:"";
            panel=PANELS.getOrDefault(path,"");
        }
        Map<String,Object> key(String token) { return map("pk",Map.of("S",Aws.hash(token.getBytes(UTF_8)))); }
        boolean signed() {
            if(sid.isEmpty()) return false;
            var row=db("GetItem",map("TableName",env.get("GUESTS"),"Key",key(sid),"ConsistentRead",true)).get("Item");
            return host.equals(str(row,"host","S"))&&WAIVER.equals(str(row,"waiver","S"))&&number(row,"expires","N")>now;
        }
        String setting(String name,String data) {
            return name+"="+data+"; Path=/; Max-Age="+(data.isEmpty()?0:3600)+"; Secure; HttpOnly; SameSite=Strict";
        }
        Map<String,Object> redirect(String path,String... cookies) {
            headers.put("location",path);
            var result=reply(cookies.length==0?302:303,"");
            if(cookies.length>0) result.put("cookies",List.of(cookies));
            return result;
        }
        Map<String,Object> preferences() {
            if(!origin("application/x-www-form-urlencoded")) return reply(403,"Request denied");
            try {
                var fields=form(event,256,4);
                if(path.equals("/statistics/restore")) {
                    String page=fields.get("page");
                    require(fields.size()==1&&page!=null&&ROUTES.containsValue(page));
                    String n=count(page,true);
                    return reply(n.isEmpty()?204:200,n);
                }
                String value="";
                if(!fields.equals(Map.of("mode","off"))) {
                    String area=fields.get("area");
                    require(!blocked()&&AREAS.containsKey(area)&&fields.equals(Map.of("mode","on","adult","yes","area",area)));
                    value="v1-"+area;
                }
                headers.put("location","/rights/privacy#statistics");
                var result=reply(303,"");
                result.put("cookies",List.of(setting(PREF,value)));
                return result;
            } catch(IllegalArgumentException bad) {return reply(400,"Settings unchanged. Go back and try again.");}
        }
        Map<String,Object> enter() {
            if(!origin("application/x-www-form-urlencoded")) return reply(403,"Request denied");
            boolean logout;
            try {
                var fields=form(event,2048,4);
                logout=fields.equals(Map.of("action","logout"));
                if(!logout) {
                    String nickname=fields.getOrDefault("nickname","").strip();
                    fields.remove("nickname");
                    require(!nickname.isEmpty()&&nickname.codePointCount(0,nickname.length())<=32&&
                        !Pattern.compile("[\\p{C}\\p{Zl}\\p{Zp}]").matcher(nickname).find()&&
                        fields.equals(Map.of("role","3","rights","yes","waiver",WAIVER)));
                }
            } catch(IllegalArgumentException bad) { return redirect("/landing?entry=retry",setting(GUEST,"")); }
            if(!sid.isEmpty()) db("DeleteItem",map("TableName",env.get("GUESTS"),"Key",key(sid)));
            if(logout) return redirect("/landing",setting(GUEST,""),setting(PREF,""));
            String id=token(32);
            var item=key(id);
            item.putAll(map("expires",Map.of("N",Long.toString(now+3600)),"waiver",Map.of("S",WAIVER),"host",Map.of("S",host)));
            db("PutItem",map("TableName",env.get("GUESTS"),"Item",item,"ConditionExpression","attribute_not_exists(pk)"));
            String ref=header("referer").split("[?#]",2)[0],base="https://"+host;
            int source=Set.of(base+"/",base+"/landing",base+"/landing/").contains(ref)?1:
                Set.of(base+"/get-help",base+"/get-help/").contains(ref)?2:0;
            var audit=map("action","guest-access","waiver",WAIVER,"request",str(event,"requestContext","requestId"),
                "site",host.startsWith("www.")?2:1,"page",source);
            if(!traffic().isEmpty()) audit.put("Traffic",traffic());
            log(audit);
            group="guest"; stats.put("GuestEntries",1); daily("entries",false);
            return redirect("/rights",setting(GUEST,id));
        }
        static String before(String text,String split) {
            int pos=text.indexOf(split);
            require(pos>=0);
            return text.substring(0,pos);
        }
        static String after(String text,String split) {
            int pos=text.indexOf(split);
            require(pos>=0);
            return text.substring(pos+split.length());
        }
        static String part(String text,String start,String end) {return start+before(after(text,start),end)+end;}
        String publicPanel(String guide) {
            String style=before(guide,"</style>")+"</style>",script="<script nonce="+after(guide,"<script nonce=");
            String nav=part(guide,"<nav class=\"gee-links\"","</nav>");
            String line=part(guide,"<div class=\"book-line\">","</select></label>")+"</div>";
            String content=panel.equals("geeStory")?part(guide,"<div id=\"geeStory\" hidden>","</article></div>"):
                part(guide,"<section hidden id=\""+panel+"\"","</section>");
            if(panel.equals("geeSources")) {
                StringBuilder extra=new StringBuilder();
                for(String piece:guide.split("(?=<details)|(?<=</details>)")) {
                    var links=Pattern.compile("(?s)<dt><a data-source=.*?</dd>|<a data-source=.*?</a>").matcher(piece);
                    StringBuilder refs=new StringBuilder();
                    while(links.find()) refs.append(links.group());
                    if(refs.isEmpty()) continue;
                    var summary=Pattern.compile("(?s)<summary>.*?</summary>").matcher(piece);
                    extra.append(summary.find()?"<details hidden>"+summary.group()+refs+"</details>":"<div hidden>"+refs+"</div>");
                }
                content+=extra;
            }
            require(!content.contains("class=\"rights-warning\"")&&!content.contains("class=\"law-example\""));
            return style+"<section class=\"advocacy guest-home book\">"+nav+line+content+"<button hidden id=\"bookToggle\"></button></section>"+script;
        }
        String privacy(String html) {
            String area=choice(),label=blocked()?"Your browser privacy signal has paused optional statistics.":
                AREAS.containsKey(area)?"Optional statistics are on. Region choice — "+AREAS.get(area)+".":"Optional statistics are off.";
            StringBuilder options=new StringBuilder();
            AREAS.forEach((k,v)->options.append("<option value=\"").append(k).append("\"").append(k.equals(area)?" selected":"").append(">").append(v).append("</option>"));
            String allow=blocked()?"":resource("allow.html").replace("{options}",options);
            String notice=resource("privacy.html").replace("{label}",label).replace("{allow}",allow);
            if(!area.equals("off")) notice=notice.replace("Keep optional statistics off","Turn off and clear my choice");
            String marker="<section hidden id=\"geePrivacy\"";
            int i=html.indexOf("</section>",html.indexOf(marker));
            require(i>=0);
            return first(html.substring(0,i)+notice+html.substring(i),"</style>",resource("privacy.css")+"</style>")
                .replace(marker,"<section id=\"geePrivacy\"");
        }
        String decorate(String html,String kind) {
            if(panel.equals("geePrivacy")) html=privacy(html);
            if(!html.contains("href=\"/rights/privacy\"")) html=html.replace("</small></span></footer>"," &middot; <a href=\"/rights/privacy\">Privacy choices</a></small></span></footer>");
            if(html.contains("</body>")) {
                String csp=str(headers,CSP);
                if(!csp.contains("script-src")) csp+="; script-src 'nonce-"+nonce+"'";
                headers.put(CSP,csp+"; connect-src 'self'");
                html=first(html.replace("ENTRY_NONCE",nonce),"<link rel=\"icon\" href=\"/Project-G.svg\">",ICONS);
                int i=html.indexOf("<link");
                if(i<0) i=Math.max(0,html.indexOf("</head>"));
                html=html.substring(0,i)+boot()+html.substring(i);
                html=html.replace("</body>","<script nonce=\""+nonce+"\">"+resource("refresh.js").replace("PAGE",kind)+"</script></body>");
            }
            String n=count(kind,false);
            String badge="<span "+(n.isEmpty()?"hidden":"class=\"visitor-total\" title=\"Landing and sign-in page loads, including reloads\"")+
                ">Visitor Count: <b id=\"visitorCount\">"+n+"</b></span>";
            return env.containsKey("VISITORS")?first(html,"Project Gee 2026","Project Gee 2026"+badge):html;
        }
        Map<String,Object> page() {
            if(path.equals("/")||path.equals("/landing/")) return redirect("/landing");
            if(method.equals("POST")&&Set.of("/rights/privacy","/statistics/restore").contains(path)) return preferences();
            if(path.equals("/rights")&&method.equals("POST")) return enter();
            if(!Set.of("GET","HEAD").contains(method)) return reply(405,"Method not allowed");
            if(path.equals("/style.css")) return mime("text/css",new String(load("style.css"),UTF_8));
            if(path.equals("/Project-G.svg")) return mime("image/svg+xml",new String(load("Project-G.svg"),UTF_8));
            if(!ROUTES.containsKey(path)) return reply(404,"Page unavailable");
            boolean signed=signed(),direct=path.startsWith("/get-help");
            if(direct&&signed) return redirect("/rights");
            boolean guest=path.equals("/rights")||!panel.isEmpty()||path.equals("/landing")&&signed;
            if(guest&&!signed&&panel.isEmpty()) return redirect("/landing",setting(GUEST,""));
            String html=new String(load("index.html"),UTF_8),story="",guide="";
            for(String id:List.of("storyPage","rightsGuide")) {
                String opening="<template id=\""+id+"\">";
                if(html.contains(opening)) {
                    String block=after(html,opening);
                    if(id.equals("storyPage")) story=before(block,"</template>");
                    else guide=before(block,"</template>");
                    html=before(html,opening)+after(block,"</template>");
                }
            }
            String kind=ROUTES.get(path);
            if(guest) {
                String start=before(html,"<!--entry-->"),end=after(html,"<!--end-entry-->");
                if(!panel.isEmpty()) guide=publicPanel(guide);
                else kind="guide";
                if(guide.isEmpty()) html=start+"<h1>Patient rights</h1>"+end;
                else {
                    headers.put(CSP,str(headers,CSP).replace("img-src 'self'; style-src 'self'",
                        "img-src 'self' data:; style-src 'self' 'nonce-"+nonce+"'; script-src 'nonce-"+nonce+"'"));
                    String head=before(start,"<main class=\"publicHome\">").replace("class=\"signedout\"","class=\"guest\"");
                    html=head+"<main>"+guide.replace("BOOK_NONCE",nonce)+"</main><footer>"+after(end,"<footer>");
                }
                html=html.replace(" without signing in (PDF)"," (PDF)").replace("<title>Project Gee</title>","<title>Patient Rights | Project Gee</title>");
            } else {
                String article="<article class=\"reflection\"";
                if(kind.equals("story")) {
                    if(story.isEmpty()) return reply(404,"Page unavailable");
                    headers.put(CSP,str(headers,CSP).replace("img-src 'self';","img-src 'self' data:;"));
                    html=before(html,"<!--entry-->")+story+"</section></main>"+after(html,"</main>");
                    html=html.replace("<title>Project Gee</title>","<title>My Story. My Mission. | Project Gee</title>");
                } else if(kind.equals("reflection")) {
                    if(!html.contains(article)) return reply(404,"Page unavailable");
                    html=before(html,"<!--entry-->")+article+after(html,article);
                    html=html.replace("<title>Project Gee</title>","<title>The Things We Remember | Project Gee</title>");
                } else if(html.contains(article)) html=before(html,article)+after(after(html,article),"</article>");
                if(direct) {
                    String form="<div class=\"advocacy\" id=\"advocacy\">";
                    html=before(html,"<!--entry-->")+"<h1>Patient sign-in</h1><form id=\"auth\" method=\"post\" action=\"/rights\" autocomplete=\"off\">"+
                        "<input type=\"hidden\" name=\"role\" value=\"3\">"+form+after(after(html,"<!--entry-->"),form);
                    html=html.replace("<title>Project Gee</title>","<title>Patient sign-in | Project Gee</title>");
                }
            }
            if(signed) html=html.replace("<nav id=nav></nav>","<nav id=nav><form method=\"post\" action=\"/rights\"><button id=logout name=action value=logout>Sign out</button></form></nav>");
            else if(str(event,"queryStringParameters","entry").equals("retry"))
                html=html.replace("<!--entry-->","<p role=\"alert\">Enter a nickname, select Yes and accept the waiver to continue.</p>");
            return mime("text/html",method.equals("GET")?decorate(html,kind):"");
        }
    }
}
