import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;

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
        for (var failed : List.of(good("CorrectAnswer", 25, "WrongAnswer", 1), good("CorrectAnswer", 28, "UngradedAnswer", 0),
                good("UnexpectedRecovery", 1), good("GatewayFailure", 1))) {
            eq(ProductionPreview.result(0, Json.stringify(failed)).passed(), false);
        }
        for (var invalid : List.of(good("Answers", 27), good("CorrectAnswer", true), good("ReplyLatency", Double.NaN),
                good("question", "must not be retained"), good("Confidence", 101), good("Friction", -1),
                good("ReplyLatency", 60001), good("WrongAnswer", 1), Map.of())) {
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
            int code = ProductionPreview.run(directory, summary, (request, limit) -> {
                routes.add(request.uri().getPath());
                return new ProductionPreview.Response(200, request.headers().firstValue("Accept").orElseThrow(),
                    -1, "gee-launch synthetic content".getBytes(UTF_8));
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
            try (var files = Files.list(directory)) { eq(files.count(), 3L); }
        } finally {
            try (var paths = Files.walk(directory)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        fetchControls();
        monitorContract();
        numericOnly();
        System.out.println("PASS preview download policy, isolated monitor and numeric reports (offline)");
    }
}
