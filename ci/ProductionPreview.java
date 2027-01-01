import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Retrieve the three fixed public preview assets, then exercise them with an isolated local browser. */
final class ProductionPreview {
    static final String HOST = "gabrielisntcrazy.com";
    static final Duration TIMEOUT = Duration.ofSeconds(25);
    record Asset(String route, String filename, String type, int limit) {}
    static final List<Asset> FILES = List.of(
        new Asset("/landing", "index.html", "text/html", 4 * 1024 * 1024),
        new Asset("/style.css", "style.css", "text/css", 1024 * 1024),
        new Asset("/Project-G.svg", "Project-G.svg", "image/svg+xml", 256 * 1024));
    static final Set<String> COUNTS = Set.of("Answers", "CorrectAnswer", "WrongAnswer", "UngradedAnswer",
        "Friction", "SlowAnswer", "UnexpectedRecovery", "HighConfidenceWrong", "LowConfidence", "GatewayFailure");

    record Response(int status, String type, long length, byte[] body) {}
    record Result(Map<String,Object> metrics, boolean passed) {}
    interface Fetcher { Response get(HttpRequest request, int limit) throws IOException, InterruptedException; }
    interface Monitor { Result measure(Path preview) throws IOException, InterruptedException; }
    interface Sender { CompletableFuture<HttpResponse<Void>> send(HttpRequest request, Body body); }

    private static void require(boolean ok) {
        if (!ok) throw new IllegalArgumentException("Unexpected preview data");
    }

    // Bound the response even when Content-Length is missing or incorrect.
    static final class Body implements java.util.function.Consumer<Optional<byte[]>> {
        private final ByteArrayOutputStream output = new ByteArrayOutputStream();
        private final int limit;
        Body(int limit) { this.limit = limit; }
        @Override public void accept(Optional<byte[]> bytes) {
            bytes.ifPresent(chunk -> {
                require(chunk.length <= limit - output.size());
                output.writeBytes(chunk);
            });
        }
        byte[] bytes() { return output.toByteArray(); }
    }

    static HttpClient client() {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).proxy(HttpClient.Builder.NO_PROXY)
            .connectTimeout(TIMEOUT).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    static Response download(Sender sender, HttpRequest request, int limit) throws IOException, InterruptedException {
        var body = new Body(limit);
        var task = sender.send(request, body);
        try {
            var response = task.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            var types = response.headers().allValues("Content-Type");
            require(types.size() == 1);
            return new Response(response.statusCode(), types.get(0),
                response.headers().firstValueAsLong("Content-Length").orElse(-1), body.bytes());
        } catch (ExecutionException | TimeoutException failure) {
            throw new IOException("Public asset unavailable", failure);
        } finally {
            if (!task.isDone()) task.cancel(true);
        }
    }

    static byte[] fetch(Asset file, Fetcher fetcher) throws IOException, InterruptedException {
        require(FILES.contains(file));
        var request = HttpRequest.newBuilder(URI.create("https://" + HOST + file.route()))
            .GET().timeout(TIMEOUT)
            .header("User-Agent", "ProjectGee-PublicPreview/1.0")
            .header("Accept", file.type()).header("Accept-Encoding", "identity")
            .header("Purpose", "prefetch").header("Sec-Purpose", "prefetch")
            .header("DNT", "1").header("Sec-GPC", "1").build();
        Response response = fetcher.get(request, file.limit());
        require(response.status() == 200 && response.type() != null
            && file.type().equalsIgnoreCase(response.type().split(";", 2)[0].strip()));
        byte[] bytes = response.body();
        require(bytes.length <= file.limit() && (response.length() == -1 || bytes.length == response.length()));
        String text = new String(bytes, UTF_8);
        require(!text.isBlank());
        if (file.route().equals("/landing")) require(text.contains("gee-launch") && !text.contains("/statistics/health"));
        return bytes;
    }

    static Map<String,Object> validate(Object data) {
        if (!(data instanceof Map<?,?> values)) throw new IllegalArgumentException("Invalid metrics");
        var required = new HashSet<>(COUNTS);
        required.addAll(List.of("Confidence", "ReplyLatency"));
        require(values.keySet().equals(required));
        var metrics = new TreeMap<String,Object>();
        for (String key : required) {
            Object value = values.get(key);
            if (COUNTS.contains(key)) require(value instanceof Integer n && n >= 0 && n <= 28);
            else require(value instanceof Number n && Double.isFinite(n.doubleValue()) && n.doubleValue() >= 0
                && n.doubleValue() <= (key.equals("Confidence") ? 100 : 60000));
            metrics.put(key, value);
        }
        require((int) metrics.get("Answers") == 28 && (int) metrics.get("CorrectAnswer")
            + (int) metrics.get("WrongAnswer") + (int) metrics.get("UngradedAnswer") == 28);
        return metrics;
    }

    static Result result(int exitCode, String stdout) {
        return evaluate(exitCode, validate(Json.parse(stdout)));
    }

    static Result evaluate(int exitCode, Map<String,Object> metrics) {
        boolean passed = exitCode == 0 && (int) metrics.get("GatewayFailure") == 0
            && (int) metrics.get("WrongAnswer") == 0 && (int) metrics.get("CorrectAnswer") == 26
            && (int) metrics.get("UngradedAnswer") == 2 && (int) metrics.get("UnexpectedRecovery") == 0;
        return new Result(metrics, passed);
    }

    // Never pass runner control paths, cloud settings or process credentials to the browser.
    static ProcessBuilder process(Path monitor, Path preview) {
        var child = new ProcessBuilder("bash", monitor.toString(), preview.toAbsolutePath().toString());
        var environment = child.environment();
        environment.keySet().retainAll(Set.of("PATH", "HOME", "NODE_PATH", "LANG"));
        environment.put("CI", "true");
        child.redirectError(ProcessBuilder.Redirect.DISCARD);
        return child;
    }

    static Result measure(Path monitor, Path preview) throws IOException, InterruptedException {
        return measure(process(monitor, preview).start(), 165);
    }

    static Result measure(Process child, long timeoutSeconds) throws IOException, InterruptedException {
        try (var reader = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var output = reader.submit(() -> child.getInputStream().readNBytes(8193));
            try {
                if (!child.waitFor(timeoutSeconds, TimeUnit.SECONDS)) throw new IOException("Preview timed out");
                byte[] bytes = output.get(1, TimeUnit.SECONDS);
                require(bytes.length <= 8192);
                return result(child.exitValue(), new String(bytes, UTF_8));
            } catch (ExecutionException | TimeoutException failure) {
                throw new IOException("Invalid monitor output", failure);
            } finally {
                if (child.isAlive()) {
                    child.descendants().forEach(ProcessHandle::destroyForcibly);
                    child.destroyForcibly();
                }
                child.getInputStream().close();
            }
        }
    }

    static int run(Path directory, Path summary, Fetcher source, Monitor monitor, PrintStream out) throws IOException {
        Result result;
        String stage = "Creating a temporary preview directory";
        try {
            Path preview = Files.createTempDirectory(directory, "gee-preview-");
            try {
                for (Asset file : FILES) {
                    stage = "Fetching " + file.route();
                    Files.write(preview.resolve(file.filename()), fetch(file, source), StandardOpenOption.CREATE_NEW);
                }
                stage = "Checking 14 fixed exchanges at 390 and 1280 pixels";
                result = monitor.measure(preview);
            } finally {
                try (var paths = Files.walk(preview)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
                }
            }
        } catch (IOException | InterruptedException | RuntimeException failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            out.printf("::error::%s failed (%s).%n", stage, failure.getClass().getSimpleName());
            result = new Result(Map.of("GatewayFailure", 1), false);
        }
        String payload = Json.stringifySorted(result.metrics());
        Files.writeString(directory.resolve("production-preview.json"), payload + "\n");
        out.println(payload);
        StringBuilder text = new StringBuilder("## Public preview ").append(result.passed() ? "passed" : "failed")
            .append("\n\n").append(stage).append("\n\n| Metric | Value |\n| --- | ---: |\n");
        new TreeMap<>(result.metrics()).forEach((key, value) -> text.append("| ").append(key).append(" | ").append(value).append(" |\n"));
        text.append("\nOnly the three public assets are retrieved. Questions run offline. Latency measures local browser replies.\n");
        Files.writeString(summary, text, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        return result.passed() ? 0 : 1;
    }

    static int execute(String[] args, Map<String,String> env, Sender sender, Monitor monitor, PrintStream out) throws IOException {
        if (args.length != 0) throw new IllegalArgumentException("No arguments expected");
        return run(Path.of(env.get("RUNNER_TEMP")), Path.of(env.get("GITHUB_STEP_SUMMARY")),
                (request, limit) -> download(sender, request, limit), monitor, out);
    }

    public static void main(String[] args) throws IOException {
        Path monitor = Path.of("outputs/AWS/prod/gateway/monitor.sh").toAbsolutePath();
        int exit;
        try (var client = client()) {
            exit = execute(args, System.getenv(),
                (request, body) -> client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArrayConsumer(body)),
                preview -> measure(monitor, preview), System.out);
        }
        System.exit(exit);
    }
}
