import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipInputStream;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Offline replay of both deployable handlers against the actual built documents. */
final class PublicTests extends Web {
    static final String FOUNDER="gabrielisntcrazy.com",PATIENT="projectgee.com";
    static final List<String> ICONS=List.of("/favicon.ico","/apple-touch-icon.png","/apple-touch-icon-precomposed.png");
    static final String SIGN="nickname=private&role=3&waiver=2026-12-30.1&rights=yes";
    static void check(boolean ok) {if(!ok) throw new AssertionError("Public service check failed");}
    static void eq(Object a,Object b) {if(!Objects.equals(a,b)) throw new AssertionError("Unexpected public service response");}
    static void present(String text,String... values) {
        for(String k:values) if(!text.contains(k)) throw new AssertionError("Missing "+k);
    }
    static void absent(String text,String... values) {
        for(String k:values) if(text.contains(k)) throw new AssertionError("Unexpected "+k);
    }
    static long matches(String text,String pattern) {return Pattern.compile(pattern).matcher(text).results().count();}
    static void invalid(Runnable action) {
        try {action.run();} catch(IllegalArgumentException e) {return;}
        throw new AssertionError("Invalid input accepted");
    }
    static class Cloud extends Aws {
        final Map<String,byte[]> files=new HashMap<>();
        final List<Map<String,Object>> logs=new ArrayList<>(),updates=new ArrayList<>();
        final Map<String,Object> guests=map();
        Map<String,?> metrics;
        boolean fail;
        int reads;
        final Map<String,String> env=new HashMap<>(Map.of("BUCKET","test","COUNTS","daily","VISITORS","visits","GUESTS","guests"));
        final PatientHandler site=new PatientHandler();
        void patient(byte[] raw) {
            String name="gee-com/"+hash(raw)+".html";
            env.put("PAGE",name); files.put(name,raw);
        }
        @Override public byte[] request(String svc,String method,String path,Map<String,String> q,Map<String,String> h,byte[] bytes) {
            eq(svc,"s3"); eq(method,"GET"); check(path.startsWith("/test/")); reads++;
            return Objects.requireNonNull(files.get(path.substring(6)));
        }
        @Override public Map<String,Object> call(String svc,String op,Map<String,?> req) {
            if(fail) throw new IllegalStateException("private failure");
            if(svc.equals("cloudwatch")) {
                eq(op,"PutMetricData"); metrics=req;
                return Map.of();
            }
            eq(svc,"dynamodb");
            String table=str(req,"TableName");
            if(table.equals("guests")) {
                String key=str(req,"Key","pk","S");
                switch(op) {
                    case "PutItem" -> {
                        eq(obj(req.get("Item")).keySet(),Set.of("pk","expires","waiver","host"));
                        eq(req.get("ConditionExpression"),"attribute_not_exists(pk)");
                        guests.put(str(req,"Item","pk","S"),req.get("Item"));
                    }
                    case "DeleteItem" -> guests.remove(key);
                    case "GetItem" -> {return map("Item",guests.get(key));}
                    default -> throw new AssertionError();
                }
                return map();
            }
            if(op.equals("GetItem")) {
                eq(table,"visits");eq(req.get("ConsistentRead"),true);
                return map("Item",map("visits",map("N","999")));
            }
            eq(op,"UpdateItem"); updates.add(new LinkedHashMap<>(req));
            if(table.equals("visits")) {
                eq(str(req,"Key","site","S"),"gee");eq(req.get("ReturnValues"),"UPDATED_NEW");
                return map("Attributes",map("visits",map("N","1000")));
            }
            eq(table,"daily"); eq(obj(req.get("Key")).keySet(),Set.of("day"));
            eq(number(req,"ExpressionAttributeValues",":exp","N"),(number(req,"Key","day","N")+30)*86400);
            return map();
        }
        Set<Object> fields() {
            var row=updates.stream().filter(r->"daily".equals(r.get("TableName"))).toList().getLast();
            var keys=new HashSet<>(obj(row.get("ExpressionAttributeNames")).values());
            keys.remove("expires");return keys;
        }
        Map<String,Object> send(String host,String method,String path,Map<String,Object> headers,String body,List<?> cookies,int code) {
            var event=map("rawPath",path,"headers",headers,"body",body,"cookies",cookies,
                "requestContext",map("domainName",host,"requestId","fixture","http",map("method",method,"sourceIp","2001:db8::8","protocol","HTTP/2")));
            return execute(host.endsWith(PATIENT),event,code);
        }
        Map<String,Object> execute(boolean patient,Map<String,Object> event,int code) {
            Page page=patient?site.new Request(event,this,env) {
                @Override void log(Map<String,Object> fields){logs.add(fields);}
            }:new FounderHandler.Request(event,this,env) {
                @Override void log(Map<String,Object> fields){logs.add(fields);}
            };
            var r=page.handle();
            if(number(r,"statusCode")!=code) throw new AssertionError(str(event,"rawPath")+" expected "+code+" got "+r.get("statusCode"));
            var entry=logs.getLast();
            eq(entry.get("Status"),code);eq(entry.get("Requests"),1);
            eq(str(list(at(entry,"_aws","CloudWatchMetrics")).getFirst(),"Namespace"),"ProjectGee/PublicWeb");
            absent(Json.stringify(entry),"private","nickname","2001:","HeadlessChrome","https://","/rights","@");
            return r;
        }
        Map<String,Object> get(String host,String path,int code) { return send(host,"GET",path,map(),"",List.of(),code); }
        Map<String,Object> post(String host,String path,String body,String id,int code) {
            return send(host,"POST",path,map("origin","https://"+host,"content-type","application/x-www-form-urlencoded"),
                body,List.of(id),code);
        }
    }
    static void icons(Cloud c,String host) {
        int before=c.reads,n=c.updates.size();
        for(String path:ICONS) {
            var head=c.send(host,"HEAD",path,map(),"",List.of(),200);
            var r=c.get(host,path,200);
            eq(head.get("body"),"");for(String k:List.of("content-type","cache-control","x-content-type-options","strict-transport-security")) eq(str(head,"headers",k),str(r,"headers",k));
            eq(str(r,"headers","cache-control"),"public, max-age=86400");eq(r.get("isBase64Encoded"),true);
            byte[] data=Base64.getDecoder().decode(str(r,"body"));
            int size=path.endsWith(".ico")?32:180;
            var b=ByteBuffer.wrap(data);
            if(size==32) {
                b.order(ByteOrder.LITTLE_ENDIAN);
                check(b.getShort()==0&&b.getShort()==1&&b.getShort()==1&&b.get()==32&&b.get()==32);
                eq(b.getInt(14),data.length-22);eq(b.getInt(18),22);
                b.position(22);b.order(ByteOrder.BIG_ENDIAN);
            }
            check(b.getLong()==0x89504e470d0a1a0aL); b.position(b.position()+8);
            eq(b.getInt(),size);eq(b.getInt(),size);eq(c.logs.getLast().get("Operation"),"asset");
        }
        eq(c.reads,before);eq(c.updates.size(),n);
    }
    static void site(Cloud c) {
        for(String host:List.of(PATIENT,"www."+PATIENT)) {
            c.updates.clear();
            String contact="icareaboutyou@projectgee.com";
            var home=c.get(host,"/",200);
            String page=str(home,"body");
            present(page,"id=\"visitorCount\">1,000<","href=\"/rights\">Explore Your Rights</a>","mailto:"+contact,
                "apple-mobile-web-app-capable","href=\"/manifest.webmanifest\"","class=\"story-action\" href=\"/my-story\">Gabriel’s Personal Journey");
            eq(c.updates.size(),2);check(c.fields().contains("gee_entry"));
            check(!home.containsKey("cookies")&&page.indexOf("let failure='resource'")<page.indexOf("<link rel=\"icon\""));
            var tokens=Pattern.compile("nonce=\"([^\"]+)\"").matcher(page).results().map(r->r.group(1)).toList();
            eq(tokens.size(),3);eq(new HashSet<>(tokens).size(),1);
            present(str(home,"headers","content-security-policy"),tokens.getFirst(),"manifest-src 'self'");
            var manifest=obj(Json.parse(str(c.get(host,"/manifest.webmanifest",200),"body")));
            eq(manifest.get("display"),"fullscreen"); eq(str(list(manifest.get("shortcuts")).getFirst(),"url"),"/#gee");
            for(String k:List.of("id","start_url","scope")) eq(manifest.get(k),"/");
            present(str(c.get(host,"/app-icon.svg",200),"body"),"<svg width=\"512\" height=\"512\"");
            for(String asset:List.of("/manifest.webmanifest","/app-icon.svg","/apple-touch-icon.png")) {
                eq(c.send(host,"HEAD",asset,map(),"",List.of(),200).get("body"),"");
                c.post(host,asset,"","",405);
            }
            String preview=str(c.send(host,"GET","/",map("sec-purpose","prefetch"),"",List.of(),200),"body");
            present(preview,"let retried=false");absent(preview,"/statistics/health");eq(c.updates.size(),2);
            String guide=str(c.get(host,"/rights",200),"body"),kb=str(c.get(host,"/rights/data-sources",200),"body");
            present(guide,"<title>Know your rights | Project Gee</title>","class=\"reader guide\"");absent(guide,tokens.getFirst(),"class=\"hero\"");
            present(kb,"<title>Data Sources (KB) | Project Gee</title>","id=\"results\"");
            for(String doc:List.of(page,guide,kb)) {
                eq(matches(doc,"<h1"),1L);absent(doc,"<!--GEE_PAGE-->","<!--GEE_ESSAY-->","class=\"story-source\"","class=\"gee-story\"");
            }
            String story=str(c.get(host,"/my-story",200),"body");
            present(story,"I began this story with five words.","Help us spread the word.","id=\"visitorCount\">999<","class=\"story-contact\"",
                "If I can’t trust the police, the doctors, or even the nurses, who can I turn to?",
                "setInterval(()=>sync(),5000)","id=\"the-night-i-left-home\"","class=\"source-link\" href=\"#original-email\"",
                "class=\"source-link\" href=\"#original-messages\"","RE: Seperation and next steps");
            present(story,"<h1>My story. <em>My mission.</em></h1>","class=\"essay-cover\"");
            present(story,"Let me say theirs.","If you ever end up reading this, thank you. I will never forget you.");
            absent(story,"localStorage","<form","essay-water","/story-cover.jpg","/story-care-team.jpg");
            eq(matches(story,"src=\"data:image/jpeg;base64,"),8L);
            String[] text=story.split("<section class=\"story-source\"",2);
            absent(story.toLowerCase(Locale.ROOT),"least of your concerns","least of her concerns","16 messages");
            absent(text[0].toLowerCase(Locale.ROOT),"<span>lol</span>","my answer was three letters long.");
            eq(matches(story,"class=\"story-source\""),2L);eq(matches(text[1],"class=\"source-back\""),4L);
            String[] records=text[1].split("<section class=\"story-source\" id=\"original-email\"",2);
            absent(text[0],"3 messages in between");
            present(text[0],"Read 15 messages","<p>On u</p>","<p class=\"essay-opening\">I wanted to call her. I was scared. I wanted my wife.</p>",
                "<em>I wanted to call her.</em>","<b>My wife</b>","<figcaption>To my wife<time");
            present(records[0],"id=\"original-messages\" data-nosnippet","File [number withheld]","15 messages between Gabriel and his wife");
            eq(matches(records[0],"<span>"),15L);
            eq(matches(records[0],"<b>My wife</b>"),4L);
            eq(matches(records[0],"[\\w.+-]+@[\\w.-]+|\\b[0-9]{6,}\\b"),0L);
            String email=records[1].split("</section>",2)[0];
            present(email,"data-nosnippet","class=\"mail-fields\"","2026-12-24T19:27","Regards,<br>Gabriel");
            absent(email,"mailto:","[number withheld]");eq(matches(email,"<strong>"),2L);
            present(email,"<b>From</b><span>Gabriel</span>","<b>To</b><span>Name withheld</span>","Dear [name withheld],");
            String licence="Commercial Pilot License Cert #CA[0-9]{6}\\b";
            eq(matches(email,licence),1L);
            eq(matches(email.replaceAll(licence,""),"@|\\b[0-9]{6,}\\b"),0L);
            eq(c.updates.size(),5);
            eq(c.get(host,"/visitor-count",200).get("body"),"999");
            c.send(host,"HEAD","/rights/how-it-works",map(),"",List.of(),200);
            c.send(host,"POST","/statistics/restore",map("origin","https://example.org"),"",List.of(),403);
            c.post(host,"/","", "",405);
            c.execute(true,map("rawPath","/","requestContext",map("domainName","not-allowed.test")),404);
            for(String p:List.of("/login","/admin","/rights/unknown")) c.get(host,p,404);
            eq(c.updates.size(),5);eq(c.post(host,"/statistics/restore","","",200).get("body"),"1,000");
            eq(c.updates.size(),7);check(c.fields().contains("gee_restores"));
            c.fail=true;c.get(host,"/visitor-count",204);eq(c.logs.getLast().get("CounterFailures"),1);
            c.get(host,"/",200);c.fail=false;
        }
        var bad=new Cloud();bad.patient("one".getBytes(UTF_8));bad.files.put(bad.env.get("PAGE"),"two".getBytes(UTF_8));
        bad.get(PATIENT,"/",503);
    }
    static void founder(Cloud c) {
        for(String host:List.of(FOUNDER,"www."+FOUNDER)) {
            c.updates.clear();
            for(String path:List.of("/","/landing/")) eq(str(c.get(host,path,302),"headers","location"),"/landing");
            for(String path:List.of("/login","/admin","/missing")) c.get(host,path,404);
            c.get(host,"/rights",303); c.get(host,"/style.css",200); c.get(host,"/Project-G.svg",200);
            c.send(host,"HEAD","/landing",map(),"",List.of(),200);
            c.send(host,"GET","/landing",map("purpose","prefetch"),"",List.of(),200);
            eq(c.updates.size(),0);
            for(var entry:FounderHandler.Request.ROUTES.entrySet()) {
                String path=entry.getKey(),kind=entry.getValue();
                if(kind.equals("guide")) continue;
                String data=str(c.get(host,path,200),"body");
                check(c.fields().contains("com_"+kind));
                present(data,"e.persisted","credentials:'omit'","id=\"visitorCount\"","setInterval(()=>sync(),5000)");
                absent(data,"navigator.geolocation","/admin/activity","class=\"law-example\"","class=\"rights-warning\"");
                if(kind.equals("privacy")) present(data,"Optional statistics are off.","id=\"statistics\"");
                if(kind.equals("help")) {
                    present(data,"Patient sign-in","action=\"/rights\"","name=\"role\" value=\"3\"","name=\"nickname\"","name=\"rights\"","name=\"waiver\"");
                    absent(data,"Choose your role","privateRoles");
                }
                if(Set.of("story","reflection","entry","help").contains(kind)) {
                    eq(matches(data,"class=\"crisis-help\""),1L);
                    present(data,"9-8-8 Suicide Crisis Helpline","tel:988","sms:988");
                    eq(data.contains("The Things We Remember"),kind.equals("reflection"));
                    eq(data.contains("My First Night Home"),kind.equals("story"));
                }
            }
            String priv="/rights/privacy",yes="mode=on&area=bc&adult=yes";
            for(String bad:List.of("mode=on&area=bc","mode=on&area=12.2&adult=yes",yes+"&area=other",yes+"&a=x",yes.repeat(20))) c.post(host,priv,bad,"",400);
            String pref=AuthTests.cookieAt(c.post(host,priv,yes,"",303),0);
            eq(pref,"__Host-gee-counts=v1-bc");
            c.send(host,"GET","/landing",map("user-agent","Chrome/998 Android","accept-language","fr-CA"),"",List.of(pref),200);
            check(c.fields().containsAll(List.of("shared","area_bc","browser_chrome","os_android","device_mobile","language_fr","ipv6")));
            for(String h:List.of("dnt","sec-gpc")) {
                c.send(host,"GET","/landing",map(h,"1"),"",List.of(pref),200);
                eq(c.fields(),Set.of("com_entry","withFooter"));
                c.send(host,"POST",priv,map(h,"1","origin","https://"+host,"content-type","application/x-www-form-urlencoded"),yes,List.of(),400);
            }
            present(c.post(host,priv,"mode=off","",303).toString(),"Max-Age=0");
            c.send(host,"POST","/rights",map("origin","https://example.org","content-type","application/x-www-form-urlencoded"),SIGN,List.of(),403);
            eq(str(c.post(host,"/rights",SIGN+"&role=3","",303),"headers","location"),"/landing?entry=retry");
            var accept=c.post(host,"/rights",SIGN,"",303);
            String token=AuthTests.cookieAt(accept,0);
            eq(str(accept,"headers","location"),"/rights");present(accept.toString(),"Secure; HttpOnly; SameSite=Strict");
            absent(c.guests.toString(),token.split("=")[1],"nickname","private");eq(c.fields(),Set.of("com_entries"));
            var guide=c.send(host,"GET","/rights",map(),"",List.of(token),200);
            present(str(guide,"body"),"Patient Rights | Project Gee","id=logout","class=\"rights-warning\"");
            c.send(host,"GET","/get-help",map(),"",List.of(token),302);
            var logout=c.post(host,"/rights","action=logout",token,303);
            eq(matches(logout.toString(),"Max-Age=0"),2L);check(c.guests.isEmpty());
            c.send(host,"GET","/rights",map(),"",List.of(token),303);
            c.post(host,"/statistics/restore","page=story","",200);eq(c.fields(),Set.of("com_story","com_restores"));
            c.post(host,"/statistics/restore","page=unknown","",400);
            c.post(host,"/statistics/restore","page=story&name=extra","",400);
            c.fail=true;c.get(host,"/landing",200);eq(c.logs.getLast().get("DailyFailures"),1);c.fail=false;
        }
    }
    static void metrics() {
        Cloud c=new Cloud();var api=new AnswerMetrics(c);
        var h=map("origin","https://"+FOUNDER,"content-type","text/plain;charset=UTF-8","x-gee-metrics","1");
        var e=map("rawPath","/answer-metrics","headers",h,"requestContext",map("domainName",FOUNDER,"http",map("method","POST")));
        for(String b:List.of("","r2","a510","a420","a422","r1\n","a400x","a400\n","a4٠0","private","a4006","a40000","b4","b0\n",
            "b0text","b0?","r02","a4001 comment","a40017","a4001712","a400371","a4004721","a40047abc","a40007topic","a400171111111111111")) {
            e.put("body",b);eq(api.handleRequest(e).get("statusCode"),400);
        }
        e.put("body","a400");
        for(String k:List.of("authorization","cookie","sec-fetch-site")) {
            h.put(k,"private");eq(api.handleRequest(e).get("statusCode"),403);h.remove(k);
        }
        e.put("rawQueryString","x=1");eq(api.handleRequest(e).get("statusCode"),400);e.remove("rawQueryString");
        check(c.metrics==null);
        for(String mode:List.of("1","check")) for(String b:List.of("a400","a2100","a3011","a2112","a4003","a4004","a4005","r1","r0","b0","b1","b2","b3","a40017111","a300471123456","a300578")) {
            h.put("x-gee-metrics",mode);e.put("body",b);eq(api.handleRequest(e).get("statusCode"),204);
            eq(c.metrics.get("Namespace"),"ProjectGee/PROD");absent(c.metrics.toString(),FOUNDER,"private");
            var values=map();
            for(Object row:list(c.metrics.get("MetricData"))) {
                eq(at(row,"StorageResolution"),1);eq(java.time.Instant.parse(str(row,"Timestamp")).getEpochSecond()%10,0L);
                eq(str(list(at(row,"Dimensions")).getLast(),"Value"),mode.equals("1")?"LiveAnswers":"LiveValidation");
                values.put(str(row,"MetricName"),at(row,"Value"));
            }
            if(b.startsWith("a")) {
                eq(values.get("Confidence"),25*(b.charAt(1)-'0'));
                eq(values.get("Friction"),bit(b.substring(2,4).contains("1")));
                int validation=b.length()<5?0:b.charAt(4)-'0';
                eq(values.get("AutoWrongAnswer"),bit(validation>=2&&validation<=4));
                eq(values.get("AutoPass"),bit(validation==1));
                if(b.length()>5) {
                    eq(values.get("ClaimAudits"),1);eq(values.get("ClaimAuditIncomplete"),bit(b.endsWith("8")));
                    eq(values.get("ClaimsPresented"),b.equals("a40017111")?3:0);
                    eq(values.get("ClaimsSupported"),b.equals("a40017111")?3:b.equals("a300578")?0:2);
                }
            } else if(b.startsWith("r")) eq(values.get("CorrectAnswer"),b.charAt(1)-'0');
            else eq(values.get(List.of("BugAnswer","BugSource","BugInterface","BugOther").get(b.charAt(1)-'0')),1);
        }
        c.fail=true;eq(api.handleRequest(e).get("statusCode"),503);
    }
    static void telemetry() throws Exception {
        for(String host:List.of(FOUNDER,PATIENT)) {
            String src=Files.readString(Path.of("outputs/AWS",host.equals(PATIENT)?"gee-com/Site.yml":"prod/Regional.yml"));
            String format=src.split("AccessLogSettings:",2)[1].split("Format: ",2)[1].split("\n",2)[0];
            present(format,"responseLength","integrationLatency","responseLatency","routeKey","integrationStatus");
            absent(format.toLowerCase(Locale.ROOT),"sourceip","queryst","useragent","context.path","cookie","referer","headers","rawpath");
            present(src,"RetentionInDays: 30","Runtime: java21","S3ObjectVersion: !Ref RuntimeVersion");
            absent(src,"ZipFile:");
            if(host.equals(PATIENT)) present(src,"RouteKey: $default","StageName: $default",":${Api}/$default/$default");
            else present(src,"DependsOn: [AnswerRoute, BrowserHealth]");
            var c=new Cloud();icons(c,host);
            var h=map("origin","https://"+host,"x-gee-health","1","content-type","text/plain","sec-fetch-site","same-origin");
            String path="/statistics/health";
            for(String code:List.of("vr001x","vb1111","script","resource","promise","r-logo","r-icon","r-css","r-image","vr101xc","vb0xx1w")) {
                c.send(host,"POST",path,h,code,List.of(),204);
                var entry=c.logs.getLast();
                if(code.equals("vr001x")) {eq(entry.get("Reloads"),1);eq(entry.get("SlowLoad"),100);eq(entry.get("SlowDOM"),0);check(!entry.containsKey("SlowPaint"));}
                if(code.startsWith("r-")) eq(entry.get("AssetErrors"),1);
                if(code.equals("vb0xx1w")||code.equals("vr101xc")) {
                    var expected=new HashSet<String>();
                    String keys=code.startsWith("vb")?"reports wide history first paint paintslow":"reports reload compact compactknown compactslow first firstslow dom load loadslow";
                    for(String k:keys.split(" ")) expected.add((host.equals(PATIENT)?"gee_":"com_")+"speed_"+k);
                    eq(c.fields(),expected);
                }
            }
            int n=c.updates.size();
            for(String bad:List.of("","private-text","email@","vn0000\n","vaxx10","vn0000a","script ","🔥","r-other","vr1111d","vn1111cc","vn10x1/"))
                c.send(host,"POST",path,h,bad,List.of(),400);
            for(String name:List.of("origin","dnt","sec-gpc","cookie","x-gee-health","content-type","sec-fetch-site")) {
                var extra=new HashMap<>(h);
                extra.put(name,Set.of("dnt","sec-gpc").contains(name)?"1":"private");
                c.send(host,"POST",path,extra,"vn1111",List.of(),403);
            }
            c.send(host,"POST",path,h,"vn1111",List.of("private"),403);
            eq(n,c.updates.size());
            c.fail=true;c.send(host,"POST",path,h,"vn1111w",List.of(),204);
            eq(c.logs.getLast().get("DailyFailures"),1);
            String script=resource("diagnostics.js");
            present(script,"navigator.globalPrivacyControl","report(code==='resource'?failure:code)","760px");
            absent(script,"location.","userAgent","clipboard","cookie","localStorage","geolocation","e.message","e.reason","sessionStorage");
        }
        metrics();
    }
    static void traffic() {
        for(String host:List.of(PATIENT,FOUNDER)) {
            var h=map("user-agent","private HeadlessChrome/999","sec-fetch-mode","navigate","sec-fetch-user","?1",
                "sec-fetch-dest","document","sec-fetch-site","cross-site","referer","https://private.org/private");
            var event=map("headers",h,"requestContext",map("domainName",host,"http",map("method","GET","protocol","HTTP/2")));
            var c=new Cloud();
            Page p=host.equals(PATIENT)?c.site.new Request(event,c,c.env):new FounderHandler.Request(event,c,c.env);
            eq(p.traffic(),List.of(4,1,1,3,1,1,1));
            for(String key:List.of("dnt","sec-gpc")) {h.put(key,"1");check(p.traffic().isEmpty());h.remove(key);}
            for(var pair:Map.of("Googlebot/1",2,"Discordbot",3,"UptimeRobot",4,"curl/8",5,"Browser/1",0).entrySet()) {
                h.put("user-agent",pair.getKey());eq(p.traffic().get(1),pair.getValue());
            }
            String other=host.equals(PATIENT)?FOUNDER:PATIENT;
            h.put("referer","https://www."+other+"/private");eq(p.traffic().getFirst(),5);
            for(String suffix:List.of(".fake/","@fake/")) {h.put("referer","https://"+other+suffix);eq(p.traffic().getFirst(),4);}
            p.daily("entry",false);absent(c.updates.toString(),"private","https://",other,"Browser/1");
            check(c.fields().containsAll(List.of(p.prefix+"traffic_entrances",p.prefix+"traffic_activation")));
        }
        for(Object bad:List.of(List.of("private",1,1,1,1,1,1),Collections.nCopies(6,1),Collections.nCopies(8,1),
            Collections.nCopies(7,0),Collections.nCopies(7,7),"private")) invalid(()->TotalsWidget.hints(map("Traffic",bad)));
    }
    static void reports() {
        long now=1850000000L,day=now/86400;
        var aws=new Aws() {
            Map<String,Object> row(int age,int count) {
                var d=map("day",day-age,"expires",(day-age+30)*86400,"com_traffic_src1",count);
                if(age==0) d.putAll(map("gee_how",4,"gee_speed_load",6,"area_bc",4,"ipv6",5,"com_guide",8));
                return MemberAuth.encode(d);
            }
            @Override public Map<String,Object> call(String svc,String op,Map<String,?> args) {
                if(op.equals("GetItem")) return map("Item",map("visits",map("N","99")));
                if(op.equals("BatchGetItem")) {
                    eq(list(at(args,"RequestItems","daily","Keys")).size(),30);
                    return map("Responses",map("daily",List.of(row(0,7),row(2,12),row(16,2),row(31,99))));
                }
                eq(op,"FilterLogEvents");
                String group=str(args,"logGroupName"),pattern=str(args,"filterPattern");
                if(!args.containsKey("nextToken")) return map("events",List.of(),"nextToken","2");
                long time=now*1000;
                if(number(args,"endTime")!=time) return map("events",List.of());
                var request=map("id","sensitive","route","POST /rights","time",now-6,"status","303","latency","33","bytes","0","backendMs","25","backendStatus","200");
                if(pattern.contains("guest-access")) {
                    var entry=map("request","sensitive","action","guest-access","waiver","2026-12-30.1","site",2,"page",1,"nickname","private");
                    return map("events",List.of(event(entry),event(map("request","unknown","action","guest-access","waiver","2026-12-30.1")),event(map("page","private"))));
                }
                if(pattern.contains("POST /rights")) return map("events",List.of(event(request)));
                request.put("time",group.endsWith("/http")?now-1:time-22);request.put("route","GET /private");
                if(!group.endsWith("http")) request.putAll(map("_aws",map("Timestamp",time-33,"CloudWatchMetrics",List.of(map("Namespace","ProjectGee/PublicWeb"))),
                    "Operation","diagnostics","Site",group.endsWith("static")?"Founder":"ProjectGee","Status",204,"HandlerMs",0.12,
                    "Requests",1,"BrowserLoads",1,"SlowPaint",100,"SlowDOM",0));
                return map("events",List.of(event(request),event(map("Status",700,"status","invalid"))));
            }
            Object event(Object fields) {return map("timestamp",now*1000-5200,"message",Json.stringify(fields));}
        };
        var widget=new TotalsWidget(aws,"daily","visits",()->now);
        for(String mode:List.of("advocacy-web-v1","advocacy-guests-v1","advocacy-v1"))
            invalid(()->widget.handleRequest(map("report",mode,"query","sensitive")));
        var guests=obj(widget.handleRequest(map("report","advocacy-guests-v1")));
        eq(guests.get("incomplete"),true);
        eq(Json.stringify(guests.get("rows")),"[[1849999994800,2,1,1,303,33,0,25,200],[1849999994800,0,0,1,null,null,null,null,null]]");
        var web=obj(widget.handleRequest(map("report","advocacy-web-v1")));
        absent(Json.stringify(web)+Json.stringify(guests),"private","sensitive","unknown");
        eq(list(web.get("streams")).size(),4);
        present(Json.stringify(web),"[1849999999978,8,303,33,0,25,200]","[1849999999000,8,303,33,0,25,200]",
            "[1849999999967,13,204,0.12,16,null,1,0,null]");
        var totals=obj(widget.handleRequest(map("report","advocacy-v1")));
        eq(number(totals,"visitors"),99L);eq(totals.get("how"),List.of(4L,4L,4L));
        var trends=list(totals.get("trends"));
        eq(trends.stream().map(t->list(list(t).getFirst()).get(1)).toList(),List.of(7L,19L,21L));
        var sample=list(list(trends.getFirst()).getLast());
        eq(sample.size(),35);eq(sample.get(28),6L);
        check(list(list(totals.get("groups")).getLast()).getFirst()==null);
        String html=(String)widget.handleRequest(map());absent(html,"British Columbia");present(html,"IPv6 5",">8<");
    }
    static void resources(Path tmp,Cloud c) throws Exception {
        for(String host:List.of(FOUNDER,PATIENT)) {
            boolean patient=host.equals(PATIENT);
            var responses=map();
            String start=patient?"/":"/landing";
            var paths=new ArrayList<>(List.of(start,"/my-story","/rights/why-gee","/rights/data-sources","/rights/privacy"));
            paths.addAll(patient?List.of("/rights","/rights/how-it-works","/get-help"):List.of("/style.css","/Project-G.svg"));
            paths.addAll(ICONS);
            for(String path:paths) {
                int before=c.updates.size();
                var reply=c.send(host,"GET",path,map("sec-purpose","prefetch"),"",List.of(),200);
                eq(c.updates.size(),before);
                absent(str(reply,"body"),"/statistics/health");
                responses.put(path,reply);
            }
            var normal=c.get(host,start,200);present(str(normal,"body"),"/statistics/health");
            responses.put("normal",normal);c.get(host,"/missing-offline-only",404);
            Files.writeString(tmp.resolve(host+".json"),Json.stringify(responses));
        }
        run("node","outputs/tests/public_resources.cjs","--fixtures",tmp.toString());
    }
    static void run(String... cmd) throws Exception {
        var child=new ProcessBuilder(cmd).inheritIO().start();
        try {check(child.waitFor(180,TimeUnit.SECONDS)&&child.exitValue()==0);}
        finally {child.destroyForcibly();}
    }
    static void pages(String[] args) throws Exception {
        var tmp=Files.createTempDirectory("gee-page-check-");
        try {
            var c=new Cloud();
            if(args[0].equals("public_resources")) {
                check(args.length==3);
                for(String file:List.of("index.html","style.css","Project-G.svg")) c.files.put(file,Files.readAllBytes(Path.of(args[1],file)));
                c.patient(Files.readAllBytes(Path.of(args[2])));
                resources(tmp,c);
                return;
            }
            Path dir=tmp.resolve("sites");
            run("bash","outputs/AWS/gee-com/build.sh","sites",dir.toString());
            c.patient(Files.readAllBytes(dir.resolve("gee-com.html")));
            try(var zip=new ZipInputStream(Files.newInputStream(dir.resolve("public.zip")))) {
                for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry()) c.files.put(entry.getName(),zip.readAllBytes());
            }
            if(!args[0].equals("public_routes")) site(c);
            if(!args[0].equals("site")) founder(c);
        } finally {
            try(var tree=Files.walk(tmp)) {for(Path f:tree.sorted(Comparator.reverseOrder()).toList()) Files.delete(f);}
        }
    }
    public static void main(String[] args) throws Exception {
        if(Set.of("site","web","public_telemetry").contains(args[0])) PublicSummaryTests.run();
        switch(args[0]) {
            case "public_resources","site" -> pages(args);
            case "public_routes" -> {pages(args); metrics();}
            case "public_telemetry" -> telemetry();
            case "advocacy_web","advocacy_guests","advocacy_trends" -> reports();
            case "advocacy_traffic" -> traffic();
            case "web" -> {pages(args); telemetry(); traffic(); reports();}
            default -> throw new IllegalArgumentException();
        }
        System.out.println("PASS "+args[0]);
    }
}
