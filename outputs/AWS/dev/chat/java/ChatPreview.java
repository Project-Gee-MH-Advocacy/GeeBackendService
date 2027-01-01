import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Loopback only, one single-use ticket, eight-hour ceiling and no stored conversation. */
final class ChatPreview extends Dev implements AutoCloseable {
    record Assets(String page, String script, String css, String capture) {
        static Assets load(ChatModel model, boolean advocacy) {
            return new Assets(ChatAssets.page(advocacy), ChatAssets.script(model.status),
                    ChatAssets.css(), ChatAssets.local("capture.js"));
        }
    }
    final String origin, host, name = "gee_" + token(6), secret = token(32);
    private final HttpServer server;
    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
    private final ChatModel model;
    private final Function<String,Map<String,Object>> fiction;
    private final Consumer<String> log;
    private final Assets assets;
    private String ticket = token(32);
    volatile long expires = System.nanoTime() + Duration.ofHours(8).toNanos();
    private final Deque<Long> calls = new ArrayDeque<>();
    private final Map<String,Integer> counts = new ConcurrentHashMap<>();
    private static final String CSP = "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; " +
            "connect-src 'self'; frame-ancestors 'none'; worker-src 'self'; base-uri 'none'; form-action 'none'";
    private static final Map<String,String> ACTIONS = Map.of("/enter","access","/voice","voice",
            "/fiction","fictional-chat","/suggest","suggestion");

    ChatPreview(int port, ChatModel model, Function<String,Map<String,Object>> fiction, Assets assets,
                Consumer<String> log) throws IOException {
        this(port,model,fiction,assets,log,ChatPreview::open);
    }
    interface Listener { HttpServer create(int port) throws IOException; }
    private static HttpServer open(int port) throws IOException {
        System.setProperty("sun.net.httpserver.maxReqTime", "7");
        System.setProperty("sun.net.httpserver.maxReqHeaders", "48");
        return HttpServer.create(new InetSocketAddress("127.0.0.1",port),32);
    }
    private ChatPreview(int port, ChatModel model, Function<String,Map<String,Object>> fiction, Assets assets,
                Consumer<String> log,Listener listener) throws IOException {
        this.model = model;
        this.fiction = fiction;
        this.assets = assets;
        this.log = log;
        if (port == -1) {
            server = null;
            host = "127.0.0.1:1";
            origin = "http://" + host;
            return;
        }
        server = listener.create(port);
        host = "127.0.0.1:" + server.getAddress().getPort();
        origin = "http://" + host;
        server.setExecutor(pool);
        server.createContext("/",this::dispatch);
        server.start();
    }
    public void close() { if (server != null) server.stop(0); pool.shutdownNow(); }
    boolean listening() { return server != null; }
    synchronized String link() { require(ticket != null); return origin + "/#" + ticket; }

    private static String header(HttpExchange request,String key) {
        var values = request.getRequestHeaders().get(key);
        return values != null && values.size() == 1 ? values.getFirst() : "";
    }
    private static boolean same(String expected,String received) {
        return expected != null && MessageDigest.isEqual(expected.getBytes(UTF_8),received.getBytes(UTF_8));
    }
    private boolean loggedIn(HttpExchange request) {
        return Arrays.stream(header(request,"Cookie").split(";"))
                .anyMatch(pair -> same(name + "=" + secret, pair.strip()));
    }
    private synchronized void enter(HttpExchange request) {
        require(same(ticket,header(request,"X-Gee")));
        ticket = null;
        request.getResponseHeaders().set("Set-Cookie",name + "=" + secret + "; Path=/; HttpOnly; SameSite=Strict");
    }
    private synchronized void limit() { limit(System.nanoTime()); }
    synchronized void limit(long now) {
        while (!calls.isEmpty() && now - calls.getFirst() > 60_000_000_000L) calls.removeFirst();
        require(calls.size() < 24);
        calls.addLast(now);
    }
    private static int reply(HttpExchange request,int code, String body,String mime) throws IOException {
        var headers = request.getResponseHeaders();
        headers.set("Content-Type",mime + "; charset=utf-8");
        headers.set("Cache-Control","no-store");
        headers.set("X-Content-Type-Options","nosniff");
        headers.set("Referrer-Policy","no-referrer");
        headers.set("Permissions-Policy","camera=(), geolocation=(), microphone=(self)");
        headers.set("Content-Security-Policy",CSP);
        var bytes = body.getBytes(UTF_8);
        request.sendResponseHeaders(code,bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) request.getResponseBody().write(bytes);
        return code;
    }
    private static int empty(HttpExchange request,int status) throws IOException {
        return reply(request,status,"","text/plain");
    }
    private int get(HttpExchange request, String path) throws IOException {
        if (path.equals("/enter.js")) return reply(request,200,ChatAssets.ENTER,"application/javascript");
        if (path.equals("/")) return reply(request,200,loggedIn(request) ? assets.page : ChatAssets.BOOT,"text/html");
        require(loggedIn(request));
        long remaining = Math.max(1,(expires - System.nanoTime()) / 1_000_000L);
        return switch (path) {
            case "/chat.js" -> reply(request,200,assets.script.replace("\"remaining\":28800000",
                    "\"remaining\":" + remaining),"application/javascript");
            case "/chat.css" -> reply(request,200,assets.css,"text/css");
            case "/capture.js" -> reply(request,200,assets.capture,"application/javascript");
            default -> empty(request,404);
        };
    }
    private int serve(HttpExchange request, String path) throws IOException {
        require(host.equals(header(request,"Host")) && System.nanoTime() < expires);
        if ("GET".equals(request.getRequestMethod())) return get(request,path);
        require("POST".equals(request.getRequestMethod()) && origin.equals(header(request,"Origin"))
                && !request.getRequestHeaders().containsKey("Transfer-Encoding"));
        if (path.equals("/enter")) {
            enter(request);
            return empty(request,204);
        }
        require(loggedIn(request) && "dev".equals(header(request,"X-Gee")) && ACTIONS.containsKey(path));
        int length = Integer.parseInt(header(request,"Content-Length"));
        limit();
        boolean voice = path.equals("/voice");
        String type = header(request,"Content-Type");
        require(voice ? type.equals("application/octet-stream") && length >= 6400 && length <= 192000 && length % 2 == 0
                : type.equals("text/plain") && length > 0 && length <= 12);
        byte[] body = request.getRequestBody().readNBytes(length);
        require(body.length == length);
        Map<String,Object> result;
        if (voice) {
            try { result = map("topic", ChatVoice.recognize(body)); }
            finally { Arrays.fill(body,(byte)0); }
        } else {
            String key = new String(body,UTF_8);
            if (path.equals("/fiction")) {
                require(key.equals("status") || FictionalChat.TOPICS.containsKey(key));
                if (fiction == null) return empty(request,503);
                result = fiction.apply(key);
            } else {
                require(ChatSources.TOPICS.containsKey(key));
                if (!model.connected()) return empty(request,503);
                result = map("choice",model.suggest(key));
            }
        }
        return reply(request,200,Json.stringify(result),"application/json");
    }
    void dispatch(HttpExchange request) throws IOException {
        long before = System.nanoTime();
        String path = request.getRequestURI().toString();
        int outcome = 403;
        try (request) {
            try { outcome = serve(request,path); }
            catch (RuntimeException denied) { empty(request,403); }
        } finally {
            if ("POST".equals(request.getRequestMethod())) {
                String action = ACTIONS.getOrDefault(path,"unknown");
                counts.merge(action + "/" + outcome,1,Integer::sum);
                log.accept(Json.stringify(map("event",token(8),"time",epoch(),"action",action,
                        "status",outcome,"ms",(System.nanoTime()-before)/1_000_000L)));
            }
        }
    }
    static ChatPreview preview(boolean advocacy, boolean fixture, boolean mock,Listener listener) throws IOException {
        var model = new ChatModel();
        model.status = mock ? "Simulated AI" : "Prepared replies · Sonnet is separate";
        Function<String,Map<String,Object>> service = advocacy ? null : ChatModel::fictional;
        if (fixture) service = key -> !mock ? map("state","pending") : key.equals("status") ? map("state","ready") :
                map("state","answered","reply",Map.of("map","May I have a map?","quiet","Is there a quiet seat?",
                        "book","The singing sea.").get(key));
        return new ChatPreview(advocacy ? 46932 : 0,model,service,Assets.load(model,advocacy),System.out::println,listener);
    }
    static void run(boolean advocacy, boolean fixture, boolean mock) throws Exception {
        try (var server = preview(advocacy,fixture,mock,ChatPreview::open)) {
            System.out.println(server.link());
            Thread.sleep(Duration.ofHours(8));
        }
    }
}
