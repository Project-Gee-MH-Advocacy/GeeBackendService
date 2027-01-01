import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Public preview checks at two viewport widths. Only aggregate counters can leave the harness. */
final class GatewayMonitor {
    private static final String BUILD = "arn:aws:codebuild:ca-central-1:436001847949:build/project-gee-prod-gateway:";
    private static final List<String> COUNTERS = List.of("Answers", "CorrectAnswer", "WrongAnswer", "UngradedAnswer",
        "Friction", "SlowAnswer", "UnexpectedRecovery", "HighConfidenceWrong", "LowConfidence", "GatewayFailure");
    private static final List<Integer> EXPECTED = List.of(4, 4, 3, 4, 4, 3, 3, 3, 3, 3, 2, 2, 4, 4);
    private static final Set<String> FIELDS = Set.of("checks", "ms", "result", "unexpectedRecovery");
    private static final Map<String, Object> FAILURE = Map.of("GatewayFailure", 1);

    private static void require(boolean ok) {
        if (!ok) throw new IllegalArgumentException("Invalid synthetic report");
    }

    private static int integer(Object value, int limit) {
        require(value instanceof Integer n && n >= 0 && n <= limit);
        return (Integer) value;
    }

    private static void count(Map<String, Object> totals, String metric, boolean condition) {
        if (condition) totals.put(metric, (int) totals.get(metric) + 1);
    }

    private static double average(int total, int size) {
        return BigDecimal.valueOf(total).divide(BigDecimal.valueOf(size), 3, RoundingMode.HALF_EVEN).doubleValue();
    }

    static Map<String, Object> summarize(Object data) {
        require(data instanceof List<?> rows && rows.size() == 2 * EXPECTED.size());
        List<?> rows = (List<?>) data;
        Map<String, Object> totals = new LinkedHashMap<>();
        COUNTERS.forEach(name -> totals.put(name, 0));
        int score = 0, elapsed = 0;
        boolean drift = false;
        for (int i = 0; i < rows.size(); i++) {
            require(rows.get(i) instanceof Map<?, ?>);
            var row = (Map<?, ?>) rows.get(i);
            require(row.keySet().equals(FIELDS) && row.get("unexpectedRecovery") instanceof Boolean
                && row.get("result") instanceof String);
            int checks = integer(row.get("checks"), 4), ms = integer(row.get("ms"), 60_000);
            boolean recovery = (boolean) row.get("unexpectedRecovery");
            String outcome = switch ((String) row.get("result")) {
                case "correct" -> "CorrectAnswer";
                case "wrong" -> "WrongAnswer";
                case "ungraded" -> "UngradedAnswer";
                default -> throw new IllegalArgumentException("Unexpected outcome");
            };
            count(totals, "Answers", true);
            count(totals, outcome, true);
            count(totals, "HighConfidenceWrong", checks == 4 && outcome.equals("WrongAnswer"));
            count(totals, "LowConfidence", checks <= 2);
            count(totals, "UnexpectedRecovery", recovery);
            count(totals, "SlowAnswer", ms >= 2000);
            count(totals, "Friction", recovery || ms >= 2000);
            score += checks;
            elapsed += ms;
            drift |= checks != EXPECTED.get(i % EXPECTED.size());
        }
        // Keep independently wrong answers visible. Otherwise a score change is a monitoring failure.
        if (totals.get("WrongAnswer").equals(0)) require(!drift && totals.get("UngradedAnswer").equals(2));
        totals.put("Confidence", average(25 * score, rows.size()));
        totals.put("ReplyLatency", average(elapsed, rows.size()));
        return totals;
    }

    static Map<String, Object> event(Map<String, Object> totals, String build, long timestamp) {
        if (!build.startsWith(BUILD)) return totals;
        var definitions = new ArrayList<Map<String, String>>();
        for (String name : totals.keySet()) {
            String unit = switch (name) {
                case "Confidence" -> "Percent";
                case "ReplyLatency" -> "Milliseconds";
                default -> {
                    require(COUNTERS.contains(name));
                    yield "Count";
                }
            };
            definitions.add(Map.of("Name", name, "Unit", unit));
        }
        require(FAILURE.equals(totals) || definitions.size() == COUNTERS.size() + 2);
        var directive = Map.of("Namespace", "ProjectGee/PROD",
            "Dimensions", List.of(List.of("Service", "Suite")), "Metrics", definitions);
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("_aws", Map.of("Timestamp", timestamp, "CloudWatchMetrics", List.of(directive)));
        event.put("Service", "GeeGateway");
        event.put("Suite", "PublicPreview");
        event.putAll(totals);
        return event;
    }

    private static Map<String, Object> measure(String script, String directory, long seconds)
            throws IOException, InterruptedException {
        var command = new ProcessBuilder("node", script, directory);
        command.environment().keySet().retainAll(Set.of("PATH", "HOME", "NODE_PATH", "LANG",
            "CI", "PLAYWRIGHT_BROWSERS_PATH", "TMPDIR"));
        Path report = Files.createTempFile("gee-preview-", ".json");
        try {
            Process process = command.redirectOutput(report.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            try {
                require(process.waitFor(seconds, TimeUnit.SECONDS) && process.exitValue() == 0);
                require(Files.size(report) <= 16_384);
                return summarize(Json.parse(Files.readString(report)));
            } finally {
                if (process.isAlive()) {
                    process.descendants().forEach(ProcessHandle::destroyForcibly);
                    process.destroyForcibly();
                }
            }
        } finally {
            Files.deleteIfExists(report);
        }
    }

    public static void main(String[] args) {
        System.exit(run(args, 150, System.out));
    }

    static int run(String[] args, long seconds, java.io.PrintStream output) {
        Map<String, Object> totals = FAILURE;
        int code = 2;
        try {
            require(args.length == 2);
            totals = measure(args[0], args[1], seconds);
            code = totals.get("WrongAnswer").equals(0) ? 0 : 1;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException | IllegalArgumentException ignored) {
            // Do not print browser output, paths or malformed records.
        }
        output.println(Json.stringify(event(totals, System.getenv().getOrDefault("CODEBUILD_BUILD_ARN", ""),
            System.currentTimeMillis())));
        return code;
    }
}
