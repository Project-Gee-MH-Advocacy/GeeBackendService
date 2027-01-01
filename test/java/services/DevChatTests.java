import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Executor;
import static java.nio.charset.StandardCharsets.UTF_8;

/** In-memory HTTP dispatch, synthetic evidence and a minimal upstream chat patch contract. */
public final class DevChatTests extends DevOfflineTests {
    static final String POLICY="## 9. Implementation and release checks\nKeep automatic model calls disabled\nValidate source IDs\n## 10.";
    static final String SCRIPT="""
            Local preview · Preset replies
            <div class="gc-entry">
             const normal=
              if(known.has(t))
             function add(text,user=false,sources=[]){
              if(sources.length){
              if(!user)readControl
              const approved=!['private','unknown','urgent'].includes(key)
              const message=suggestion?topics[key][0]:approved?input.value.trim():''
            const response=add(text,false,sources)
             function reset(){
              const key=suggestion||resolve(input.value)
              let text=reply
              reset()
              dialog.classList.add('gc-start')
               const following=
               ready(next)
              try{localStorage.setItem(setting,button.dataset.size)}catch{}
              try{localStorage.setItem('gee.readVoice',preferred)}catch{}
             try{preferred=localStorage.getItem('gee.readVoice')||''}catch{}
             try{preference=localStorage.getItem(setting)}catch{}
             function open(){begin();
              if(busy||(!suggestion&&!input.value.trim()))return
               utterance.rate=.90
              for(const key of [...new Set(keys)].slice(0,3)){
              busy=true;update();choices.replaceChildren()
            """;
    static void evidence() throws Exception {
        var library=Files.createDirectories(ChatSources.LIBRARY);
        var parts=library.resolve("Parts.json");
        var sources=library.resolve("Sources.json");
        var pins=map("contract",digest(POLICY.getBytes(UTF_8)));
        var documents=new ArrayList<Map<String,Object>>();
        for (var entry:ChatSources.PINS.entrySet()) {
            var pin=entry.getValue();
            String name=entry.getKey()+".txt";
            var sample=("Example "+entry.getKey()+"\n").repeat(pin.end()).getBytes(UTF_8);
            Files.write(library.resolve(name),sample);
            var part=map("part_id",pin.part(),"file",name,"sha256",digest(sample),"url","https://example.invalid/"+name,
                    "asset_id","ABCDEF01","key",entry.getKey(),"seq",1,"locator","Sample");
            pins.put(pin.part(),part);
            documents.add(part);
        }
        Files.createDirectories(ChatSources.CONTRACT.getParent());
        Files.writeString(ChatSources.CONTRACT,POLICY);
        Files.write(ChatSources.PINS_FILE,bytes(pins));
        Files.write(parts,bytes(documents));
        Files.write(sources,bytes(documents));
        var refs=ChatSources.evidence();
        eq(refs.keySet(),ChatSources.PINS.keySet());
        eq(refs.get("board").get("directory"),true);
        check(str(refs.get("hearing"),"excerpt").contains("Example hearing"));
        var fingerprints=new TreeMap<String,String>();
        refs.forEach((key,ref)->fingerprints.put(key,ChatSources.fingerprint(key,ref,ChatSources.FACTS)));
        var exits=new ArrayList<Integer>();
        ChatSources.review(new String[0],fingerprints,()->ChatSources.CHECKED,exits::add);
        eq(exits,List.of());
        ChatSources.review(new String[0],fingerprints,()->ChatSources.CHECKED.plusDays(91),exits::add);
        eq(exits,List.of(1));
        Files.write(parts,bytes(List.of())); denied(ChatSources::evidence);
        ChatSources.review(new String[0],fingerprints,()->ChatSources.CHECKED,exits::add);
        eq(exits,List.of(1,1));
        Files.write(parts,bytes(documents));
        Files.write(ChatSources.PINS_FILE,bytes(map())); denied(ChatSources::evidence);
        Files.write(ChatSources.PINS_FILE,bytes(pins));
        Files.write(sources,bytes(List.of())); denied(ChatSources::evidence);
        var copy=rows(Json.parse(Json.stringify(documents)));
        var source=copy.getFirst();
        source.remove("locator"); Files.write(sources,bytes(copy)); denied(ChatSources::evidence);
        source.put("locator","different"); Files.write(sources,bytes(copy)); denied(ChatSources::evidence);
        Files.write(sources,bytes(documents));
        var part=documents.getFirst();
        part.put("url","http://example.invalid");
        Files.write(parts,bytes(documents)); Files.write(ChatSources.PINS_FILE,bytes(pins));
        denied(ChatSources::evidence);
        String file=str(part,"file");
        part.put("file",ChatSources.PINS_FILE.toString());
        Files.write(parts,bytes(documents)); Files.write(ChatSources.PINS_FILE,bytes(pins));
        denied(ChatSources::evidence);
        part.put("file",file); part.put("url","https://example.invalid/"+file);
        Files.write(parts,bytes(documents)); Files.write(ChatSources.PINS_FILE,bytes(pins));
        eq(ChatSources.evidence().size(),6);
        for (String text:List.of("missing",POLICY.replace("## 10.",""),POLICY.replace("Keep automatic model calls disabled","")))
            denied(()->ChatSources.contract(text,digest(text.getBytes(UTF_8))));
        byte[] blank=" \n".getBytes(UTF_8);
        for (var pin:List.of(new ChatSources.Pin("x","x",-1,1),new ChatSources.Pin("x","x",1,1),new ChatSources.Pin("x","x",0,1)))
            denied(()->ChatSources.excerpt(blank,digest(blank),pin));
        denied(()->ChatSources.main(new String[]{"unexpected"}));
    }

    static void assets(Path work) throws Exception {
        check(ROOT.equals(work.resolve("outputs/AWS/dev")) && ChatSources.WORKSPACE.equals(work));
        check(ChatSources.PINS_FILE.equals(work.resolve("pins.json")));
        var base=Files.createDirectories(ChatSources.BASE);
        var out=work.resolve("outputs");
        Files.createDirectory(ChatSources.CHAT);
        Files.writeString(out.resolve("index.html"),"<header><img src=\"/Project-G.svg\"><a href=\"/help\">Help</a></header>"+
                "<footer><nav id=\"adminTools\">Secret</nav><a id=adminlogin>Login</a></footer>");
        Files.writeString(out.resolve("Project-G.svg"),"<svg viewBox=\"0 0 1 1\"></svg>");
        var style=out.resolve("style.css");
        for (String unsafe:List.of("url(http://example.invalid)","</style>","@import")) {
            Files.writeString(style,unsafe); denied(ChatAssets::parts);
        }
        Files.writeString(style,":root{color:red}body{margin:0}");
        var layout=ChatAssets.parts();
        check(str(layout,"top").contains("referrerpolicy=\"no-referrer\"") && str(layout,"top").contains("pg-shield"));
        check(!str(layout,"bottom").contains("Secret") && !str(layout,"bottom").contains("Login"));
        check(ChatAssets.page(true).contains("data-advocacy") && !ChatAssets.page(false).contains("data-advocacy"));
        expect(IllegalStateException.class,()->ChatAssets.patch("ab","x","z"));
        expect(IllegalStateException.class,()->ChatAssets.patch("aa","a","z"));
        denied(()->ChatAssets.splice("ab","x","b","c"));
        denied(()->ChatAssets.splice("ab","a","x","c"));
        Files.writeString(base.resolve("chat.css"),"body{}");
        for (String file:List.of("features.js","guidance.js","advocacy.js","features.css","advocacy.css","capture.js"))
            Files.writeString(ChatSources.CHAT.resolve(file),"/* local "+file+" */");
        var script=base.resolve("chat.js");
        Files.writeString(script,SCRIPT);
        String disabled=ChatAssets.script("unused");
        check(disabled.contains("Contract changed") && disabled.contains("\"refs\":{}") && !disabled.contains("localStorage"));
        evidence();
        Files.writeString(script,SCRIPT+"\n   if(key==='bug'){unwanted()}\n   if(blocked)response.classList.add('blocked')");
        String patched=ChatAssets.script("Example status");
        check(patched.contains("Example status") && patched.contains("Example hearing") && !patched.contains("unwanted()"));
        check(patched.contains("\"enabled\":false") && patched.contains("id=\"voice\""));
        var console=System.out;
        var output=new ByteArrayOutputStream();
        try (var capture=new PrintStream(output,true,UTF_8)) {
            System.setOut(capture);
            ChatAssets.main(new String[0]);
            eq(obj(Json.parse(output.toString(UTF_8))),layout);
            output.reset();
            ChatAssets.main(new String[]{"--script"});
            check(output.toString(UTF_8).contains("AI off · Prepared replies"));
        } finally { System.setOut(console); }
        invalid(()->ChatAssets.main(new String[]{"other"}));
    }

    static final class Listener extends HttpServer {
        final int port;
        HttpHandler handler;
        boolean started,stopped;
        Executor pool;
        Listener(int port) { this.port=port; }
        @Override public void bind(InetSocketAddress addr,int backlog) { throw new AssertionError(); }
        @Override public void start() { check(handler!=null && pool!=null); started=true; }
        @Override public void setExecutor(Executor executor) { pool=executor; }
        @Override public Executor getExecutor() { return pool; }
        @Override public void stop(int delay) { eq(delay,0); stopped=true; }
        @Override public HttpContext createContext(String path,HttpHandler handler) {
            eq(path,"/"); this.handler=handler; return null;
        }
        @Override public HttpContext createContext(String path) { throw new AssertionError(); }
        @Override public void removeContext(String path) { throw new AssertionError(); }
        @Override public void removeContext(HttpContext context) { throw new AssertionError(); }
        @Override public InetSocketAddress getAddress() { return InetSocketAddress.createUnresolved("127.0.0.1",port); }
    }
    static ChatTests.LocalExchange request(ChatPreview server,String path,String body) {
        var request=new ChatTests.LocalExchange(path,body,Map.of("Host",server.host,"Origin",server.origin,
                "Cookie","other=test; "+server.name+"="+server.secret,"Content-Type","text/plain","X-Gee","dev"));
        if (body!=null) request.request.set("Content-Length",Integer.toString(body.getBytes(UTF_8).length));
        return request;
    }
    static String send(ChatPreview server,ChatTests.LocalExchange request,int status) throws Exception {
        server.dispatch(request); eq(request.status,status);
        eq(request.response.getFirst("Cache-Control"),"no-store");
        return request.output.toString(UTF_8);
    }
    static void listener() throws Exception {
        for (boolean advocacy:List.of(true,false)) for (boolean mock:List.of(true,false)) {
            var scripted=new Listener(advocacy?46932:12345);
            try (var server=ChatPreview.preview(advocacy,!advocacy,mock,port->{
                eq(port,advocacy?46932:0); return scripted;
            })) {
                check(server.listening() && scripted.started);
                var js=request(server,"/chat.js",null);
                scripted.handler.handle(js); eq(js.status,200);
                check(js.output.toString(UTF_8).contains(mock?"Simulated AI":"Sonnet is separate"));
                if (advocacy) send(server,request(server,"/fiction","map"),503);
                else for (String key:List.of("map","status")) {
                    var value=obj(Json.parse(send(server,request(server,"/fiction",key),200)));
                    eq(value.get("state"),!mock?"pending":key.equals("map")?"answered":"ready");
                }
            }
            check(scripted.stopped);
        }
    }
    static void dispatch() throws Exception {
        var wrong=new ChatTests.Stub() {
            @Override public Map<String,Object> call(String service,String op,Map<String,?> args) {
                return map("Account","wrong");
            }
        };
        denied(()->wrong.model.connect(wrong));
        var stub=new ChatTests.Stub();
        denied(()->stub.model.suggest("form"));
        denied(()->stub.model.budget(0));
        stub.model.budget(Sonnet.LIMIT,0);
        denied(()->stub.model.budget(1,59_999_999_999L));
        stub.model.budget(1,60_000_000_000L);
        stub.connect(true);
        stub.quota=0; denied(()->stub.model.suggest("rights"));
        stub.quota=Sonnet.LIMIT;
        var logs=new ArrayList<String>();
        var content=new ChatPreview.Assets("signed in","script","style","capture");
        try (var s=new ChatPreview(-1,stub.model,null,content,logs::add)) {
            s.limit(System.nanoTime()-61_000_000_000L);
            eq(send(s,request(s,"/",null),200),"signed in");
            var visitor=request(s,"/",null); visitor.request.remove("Cookie");
            eq(send(s,visitor,200),ChatAssets.BOOT);
            eq(send(s,request(s,"/enter.js",null),200),ChatAssets.ENTER);
            eq(send(s,request(s,"/chat.css",null),200),"style");
            eq(send(s,request(s,"/capture.js",null),200),"capture");
            var duplicate=request(s,"/","x"); duplicate.request.add("Host","other");
            send(s,duplicate,403);
            var put=new ChatTests.LocalExchange("/suggest","rights",Map.of("Host",s.host)) {
                @Override public String getRequestMethod() { return "PUT"; }
            };
            send(s,put,403);
            var chunked=request(s,"/suggest","rights"); chunked.request.set("Transfer-Encoding","chunked");
            send(s,chunked,403);
            send(s,request(s,"/unknown","x"),403);
            var typed=request(s,"/suggest","rights"); typed.request.set("Content-Type","application/json");
            send(s,typed,403);
            send(s,request(s,"/suggest","a".repeat(13)),403);
            var shortBody=request(s,"/suggest","form"); shortBody.request.set("Content-Length","5");
            send(s,shortBody,403);
            for (int length:List.of(6398,6401,192002,6400)) {
                var voice=request(s,"/voice","\0".repeat(length));
                voice.request.set("Content-Type","application/octet-stream");
                var reply=send(s,voice,length==6400?200:403);
                if (length==6400) eq(reply,"{\"topic\":null}");
            }
            eq(send(s,request(s,"/suggest","form"),200),"{\"choice\":0}");
            eq(stub.calls,1);
            var enter=request(s,"/enter",""); enter.request.set("X-Gee",s.link().split("#")[1]);
            send(s,enter,204); denied(s::link);
            check(!logs.toString().contains(s.secret) && !logs.toString().contains("rights"));
        }
    }
    public static void main(String[] args) throws Exception {
        if (args.length==0) {
            dispatch(); isolated(DevChatTests.class,"chat",true);
            System.out.println("PASS DEV in-memory requests, sources, assets and preview lifecycle");
        } else {
            assets(Path.of(args[1]));
            listener();
        }
    }
}
