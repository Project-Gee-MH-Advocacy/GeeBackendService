import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.SSLSession;

/** Network-free controls for the scheduled public preview. */
final class TestProductionPreview {
    private static void eq(Object actual, Object expected) {
        if (!Objects.equals(actual, expected)) throw new AssertionError("Unexpected preview result");
    }

    interface Action { void run() throws Exception; }
    private static void reject(Action action) throws Exception {
        try { action.run(); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Invalid preview input accepted");
    }

    private static ProductionPreview.Response reply(int status, String body) {
        return new ProductionPreview.Response(status, "text/html; charset=utf-8", -1, body.getBytes(UTF_8));
    }

    private record Reply(HttpRequest request, HttpHeaders headers) implements HttpResponse<Void> {
        public int statusCode() { return 200; }
        public Void body() { return null; }
        public URI uri() { return request.uri(); }
        public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
        public Optional<SSLSession> sslSession() { return Optional.empty(); }
        public Optional<HttpResponse<Void>> previousResponse() { return Optional.empty(); }
    }

    private static void downloadFailures() throws Exception {
        var request = HttpRequest.newBuilder(URI.create("https://example.invalid/")).build();
        var ambiguous = HttpHeaders.of(Map.of("Content-Type", List.of("text/html", "text/css")), (k,v) -> true);
        reject(() -> ProductionPreview.download((r,b) -> CompletableFuture.completedFuture(new Reply(r, ambiguous)), request, 10));
        var pending = new CompletableFuture<HttpResponse<Void>>() {
            @Override public HttpResponse<Void> get(long n, TimeUnit unit) throws TimeoutException {
                eq(unit.toSeconds(n), 25L);
                throw new TimeoutException();
            }
        };
        for (var future : List.of(pending, CompletableFuture.<HttpResponse<Void>>failedFuture(new IOException()))) {
            try {
                ProductionPreview.download((r,b) -> future, request, 10);
                throw new AssertionError("Download failure ignored");
            } catch (IOException e) { eq(e.getMessage(), "Public asset unavailable"); }
        }
        eq(pending.isCancelled(), true);
    }

    private static void fetchControls() throws Exception {
        try (HttpClient client = ProductionPreview.client()) {
            eq(client.connectTimeout().orElseThrow(), Duration.ofSeconds(25));
            eq(client.followRedirects(), HttpClient.Redirect.NEVER);
            eq(client.cookieHandler(), Optional.empty());
            eq(client.authenticator(), Optional.empty());
        }
        var landing = ProductionPreview.FILES.getFirst();
        byte[] body = ProductionPreview.fetch(landing, (request, limit) -> {
            eq(request.uri().toString(), "https://gabrielisntcrazy.com/landing");
            eq(request.method(), "GET");
            eq(request.timeout().orElseThrow(), Duration.ofSeconds(25));
            eq(limit, 4 * 1024 * 1024);
            var headers = request.headers();
            for (String key : List.of("Purpose", "Sec-Purpose")) eq(headers.firstValue(key).orElseThrow(), "prefetch");
            for (String key : List.of("DNT", "Sec-GPC")) eq(headers.firstValue(key).orElseThrow(), "1");
            for (String key : List.of("Cookie", "Authorization")) eq(headers.firstValue(key), Optional.empty());
            eq(headers.firstValue("Accept").orElseThrow(), "text/html");
            eq(headers.firstValue("Accept-Encoding").orElseThrow(), "identity");
            return reply(200, "gee-launch");
        });
        eq(new String(body, UTF_8), "gee-launch");
        for (var invalid : List.of(reply(302, "gee-launch"), reply(200, "gee-launch /statistics/health"),
                reply(200, ""), reply(200, "unavailable"), reply(200, "gee-launch".repeat(420000)),
                new ProductionPreview.Response(200, null, -1, body),
                new ProductionPreview.Response(200, "text/html", 1234, body))) {
            reject(() -> ProductionPreview.fetch(landing, (r, limit) -> invalid));
        }
        reject(() -> ProductionPreview.fetch(ProductionPreview.FILES.getLast(), (r, limit) -> reply(200, "gee-launch")));
        reject(() -> ProductionPreview.fetch(new ProductionPreview.Asset("/other", "other", "text/html", 100),
            (r, limit) -> { throw new AssertionError("Unexpected fetch"); }));
        var sink = new ProductionPreview.Body(10);
        sink.accept(Optional.of("gee-".getBytes(UTF_8)));
        sink.accept(Optional.of("launch".getBytes(UTF_8)));
        eq(new String(sink.bytes(), UTF_8), "gee-launch");
        reject(() -> sink.accept(Optional.of(new byte[1])));
    }

    private static Map<String,Object> good(Object... changes) {
        var metrics = new TreeMap<String,Object>();
        for (String key : ProductionPreview.COUNTS) metrics.put(key, 0);
        metrics.put("Answers", 28);
        metrics.put("CorrectAnswer", 26);
        metrics.put("UngradedAnswer", 2);
        metrics.put("Confidence", 82.14);
        metrics.put("ReplyLatency", 31.04);
        for (int i = 0; i < changes.length; i += 2) metrics.put((String)changes[i], changes[i+1]);
        return metrics;
    }

    private static void monitorContract() throws Exception {
        String valid = Json.stringify(good());
        eq(ProductionPreview.result(0, valid).passed(), true);
        eq(ProductionPreview.result(1, valid).passed(), false);
        var incomplete = good("UngradedAnswer", 1);
        reject(() -> ProductionPreview.validate(incomplete));
        eq(ProductionPreview.evaluate(0, incomplete).passed(), false);
        reject(() -> ProductionPreview.validate(List.of()));
        for (var failed : List.of(good("CorrectAnswer", 25, "WrongAnswer", 1), good("CorrectAnswer", 28, "UngradedAnswer", 0),
                good("UnexpectedRecovery", 1), good("GatewayFailure", 1))) {
            eq(ProductionPreview.result(0, Json.stringify(failed)).passed(), false);
        }
        for (var invalid : List.of(good("Answers", 27), good("CorrectAnswer", true), good("ReplyLatency", Double.NaN),
                good("question", "must not be retained"), good("Confidence", 101), good("Friction", -1),
                good("ReplyLatency", 60001), good("Confidence", "100"), good("ReplyLatency", -1),
                good("Answers", 29), good("WrongAnswer", 1), Map.of())) {
            reject(() -> ProductionPreview.validate(invalid));
        }
        reject(() -> ProductionPreview.result(0, valid + " invalid trailing output"));
    }

    private static void numericOnly() throws Exception {
        Path directory = Files.createTempDirectory("gee-preview-test-");
        try {
            Path summary = directory.resolve("summary");
            Path report = directory.resolve("production-preview.json");
            Path script = directory.resolve("offline monitor.sh");
            Files.writeString(script, """
                set -eu
                test "$CI" = true
                test -f "$1/index.html"
                test -f "$1/style.css"
                test -f "$1/Project-G.svg"
                printf '%%s' '%s'
                """.formatted(Json.stringify(good())));
            var env = ProductionPreview.process(script, directory).environment();
            eq(Set.of("PATH", "HOME", "NODE_PATH", "LANG", "CI").containsAll(env.keySet()), true);
            eq(env.get("CI"), "true");
            var routes = new ArrayList<String>();
            var previews = new ArrayList<Path>();
            var log = new ByteArrayOutputStream();
            var output = new PrintStream(log, true, UTF_8);
            var runner = Map.of("RUNNER_TEMP",directory.toString(),"GITHUB_STEP_SUMMARY",summary.toString());
            reject(() -> ProductionPreview.execute(new String[]{"extra"},runner,null,null,output));
            int code = ProductionPreview.execute(new String[0], runner, (request, body) -> {
                routes.add(request.uri().getPath());
                byte[] content = "gee-launch synthetic content".getBytes(UTF_8);
                body.accept(Optional.of(content));
                body.accept(Optional.empty());
                var headers = HttpHeaders.of(Map.of("Content-Type", request.headers().allValues("Accept"),
                        "Content-Length", List.of(Integer.toString(content.length))), (k,v) -> true);
                return CompletableFuture.completedFuture(new Reply(request, headers));
            }, preview -> {
                previews.add(preview);
                return ProductionPreview.measure(script, preview);
            }, output);
            eq(code, 0);
            eq(routes, List.of("/landing", "/style.css", "/Project-G.svg"));
            eq(Files.exists(previews.getFirst()), false);
            eq(Json.parse(Files.readString(report)), good());
            eq(Files.readString(summary).contains("## Public preview passed"), true);
            code = ProductionPreview.run(directory, summary, (r, limit) -> { throw new IOException("synthetic secret"); },
                preview -> { throw new AssertionError("Monitor ran after download failed"); }, output);
            eq(code, 1);
            eq(Json.parse(Files.readString(report)), Map.of("GatewayFailure", 1));
            eq(Files.readString(summary).contains("## Public preview failed"), true);
            eq(log.toString(UTF_8).contains("synthetic"), false);
            eq(ProductionPreview.run(directory, summary, (r, n) -> { throw new InterruptedException(); },
                    preview -> { throw new AssertionError(); }, output), 1);
            eq(Thread.interrupted(), true);
            Files.writeString(script, "printf '%8193s' ''");
            reject(() -> ProductionPreview.measure(script, directory));
            Files.writeString(script, "read -r line");
            var blocked = ProductionPreview.process(script, directory).start();
            try {
                ProductionPreview.measure(blocked, 0);
                throw new AssertionError("Blocked monitor accepted");
            } catch (IOException expected) { eq(expected.getMessage(), "Preview timed out"); }
            eq(blocked.waitFor(5, TimeUnit.SECONDS), true);
            try (var files = Files.list(directory)) { eq(files.count(), 3L); }
        } finally {
            try (var paths = Files.walk(directory)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        fetchControls();
        downloadFailures();
        monitorContract();
        numericOnly();
        System.out.println("PASS preview download policy, isolated monitor and numeric reports (offline)");
    }
}
