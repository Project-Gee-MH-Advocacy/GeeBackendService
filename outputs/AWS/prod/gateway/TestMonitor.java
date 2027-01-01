import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import static java.nio.charset.StandardCharsets.UTF_8;

/** No browser, AWS credentials or network needed for these checks. */
final class TestMonitor {
    private static final String PROD = "arn:aws:codebuild:ca-central-1:436001847949:build/project-gee-prod-gateway:fixture";

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Unexpected monitor result");
    }

    private static void reject(Object rows) {
        try {
            GatewayMonitor.summarize(rows);
            throw new AssertionError("Accepted malformed monitor output");
        } catch (IllegalArgumentException expected) {
            // Never retain malformed input.
        }
    }

    private static List<Map<String, Object>> rows() {
        int[] scores = {4, 4, 3, 4, 4, 3, 3, 3, 3, 3, 2, 2, 4, 4};
        var rows = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < 28; i++) {
            var row = new LinkedHashMap<String, Object>();
            row.put("checks", scores[i % 14]);
            row.put("ms", i == 0 ? 2000 : 100);
            row.put("result", i % 14 == 7 ? "ungraded" : "correct");
            row.put("unexpectedRecovery", i == 0 || i == 2);
            rows.add(row);
        }
        return rows;
    }

    private static void counters() {
        var rows = rows();
        var totals = GatewayMonitor.summarize(Json.parse(Json.stringify(rows)));
        check(totals.equals(Map.ofEntries(Map.entry("Answers", 28), Map.entry("CorrectAnswer", 26),
            Map.entry("WrongAnswer", 0), Map.entry("UngradedAnswer", 2), Map.entry("Friction", 2),
            Map.entry("SlowAnswer", 1), Map.entry("UnexpectedRecovery", 2), Map.entry("HighConfidenceWrong", 0),
            Map.entry("LowConfidence", 4), Map.entry("GatewayFailure", 0), Map.entry("Confidence", 82.143),
            Map.entry("ReplyLatency", 167.857))));
        check(GatewayMonitor.event(totals, "", 100).equals(totals));
        check(GatewayMonitor.event(totals, PROD.replace("-prod-", "-dev-"), 100).equals(totals));
        var event = GatewayMonitor.event(totals, PROD, 100);
        check(event.get("Suite").equals("PublicPreview") && event.get("Service").equals("GeeGateway"));
        String output = Json.stringify(event);
        check(output.contains("ProjectGee/PROD") && output.contains("Milliseconds") && output.contains("Percent")
            && output.contains("\"Timestamp\":100") && !output.contains("unexpectedRecovery"));
        check(GatewayMonitor.event(Map.of("GatewayFailure", 1), PROD, 100).size() == 4);
        reject(rows.subList(0, 27));
        reject("wrong shape");
        var missing = new ArrayList<Object>(rows);
        missing.set(1, false);
        reject(missing);
        var slow = rows();
        slow.get(1).put("ms", 2000);
        check(GatewayMonitor.summarize(slow).get("Friction").equals(3));
        for (String name : List.of("Answers", "Unexpected")) {
            try {
                GatewayMonitor.event(Map.of(name, 1), PROD, 100);
                throw new AssertionError("Accepted invalid metric set");
            } catch (IllegalArgumentException expected) {
                check(expected.getMessage().equals("Invalid synthetic report"));
            }
        }
        for (var change : List.of(Map.of("checks", 3), Map.of("checks", 4.0), Map.of("ms", -1),
                Map.of("ms", 60001), Map.of("unexpectedRecovery", 1), Map.of("result", "other"),
                Map.of("result", "ungraded"), Map.of("result", 1), Map.of("extra", "discard"))) {
            var invalid = rows();
            invalid.get(0).putAll(change);
            reject(invalid);
        }
        rows.get(0).put("result", "wrong");
        rows.get(1).put("checks", 1);
        var wrong = GatewayMonitor.summarize(rows);
        check(wrong.get("WrongAnswer").equals(1) && wrong.get("HighConfidenceWrong").equals(1));
    }

    private static void artifact(String command, String path) throws IOException {
        String encoded = command.split("'")[3];
        try (var input = new GZIPInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(encoded)))) {
            check(Arrays.equals(input.readAllBytes(), Files.readAllBytes(Path.of(path))));
        }
        check(command.endsWith(" > " + Path.of(path).getFileName()));
    }

    @SuppressWarnings("unchecked")
    private static void template() throws Exception {
        for (String invalid : List.of("{}", "[\"@BUILD_SPEC@\",\"@BUILD_SPEC@\"]")) {
            try {
                MonitorStack.template(invalid);
                throw new AssertionError("Accepted invalid monitor template");
            } catch (IllegalArgumentException expected) {
                check(expected.getMessage().contains("single monitor specification"));
            }
        }
        String raw = MonitorStack.template();
        check(raw.getBytes(UTF_8).length < 51_200 && raw.equals(MonitorStack.template()));
        var template = (Map<String, Object>) Json.parse(raw);
        var resources = (Map<?, ?>) template.get("Resources");
        var properties = (Map<?, ?>) ((Map<?, ?>) resources.get("Probe")).get("Properties");
        var source = (Map<String, Object>) properties.get("Source");
        String spec = (String) source.put("BuildSpec", "@BUILD_SPEC@");
        // Pin the original non-code resources including both IAM roles, object allowlist and disabled schedule.
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest(Json.stringifySorted(template).getBytes(UTF_8)));
        check(hash.equals("616773a87663d15a489dd7777fc020d872df5710f07fc730181058a375f683ce"));
        var phases = (Map<?, ?>) ((Map<?, ?>) Json.parse(spec)).get("phases");
        var install = (Map<?, ?>) phases.get("install");
        check(install.get("runtime-versions").equals(Map.of("nodejs", 24, "java", "corretto21")));
        var commands = (List<String>) ((Map<?, ?>) phases.get("build")).get("commands");
        check(commands.size() == 9);
        artifact(commands.get(1), "../../gee-com/ai/Json.java");
        artifact(commands.get(2), "GatewayMonitor.java");
        artifact(commands.get(3), "monitor.cjs");
        check(commands.get(4).startsWith("javac ") && commands.getLast().equals(
            "CI=true java -cp . GatewayMonitor monitor.cjs public-preview"));
        for (String key : List.of("index.html", "style.css", "Project-G.svg"))
            check(commands.contains("aws s3api get-object --bucket \"$SITE_BUCKET\" --key " + key
                + " public-preview/" + key + " >/dev/null"));
    }

    private static void probe(String[] args, int code, long timeout) {
        var bytes = new java.io.ByteArrayOutputStream();
        try (var out = new java.io.PrintStream(bytes, false, UTF_8)) {
            check(GatewayMonitor.run(args, timeout, out) == code);
        }
        var report = (Map<?, ?>) Json.parse(bytes.toString(UTF_8));
        check(report.get("GatewayFailure").equals(code == 2 ? 1 : 0));
        if (code != 2) check(report.get("WrongAnswer").equals(code));
        check(!bytes.toString(UTF_8).contains("private marker"));
    }

    private static void process() throws IOException {
        probe(new String[0], 2, 10);
        Path script = Files.createTempFile("synthetic-monitor-", ".cjs");
        String[] args = {script.toString(), "."};
        try {
            var fixture = rows();
            for (int code = 0; code <= 1; code++) {
                Files.writeString(script, "console.log(JSON.stringify(" + Json.stringify(fixture) + "))");
                probe(args, code, 10);
                fixture.get(0).put("result", "wrong");
            }
            for (String bad : List.of("process.exit(1)", "console.log('private marker')",
                    "console.log('x'.repeat(16385))")) {
                Files.writeString(script, bad);
                probe(args, 2, 10);
            }
            Files.writeString(script, "setTimeout(() => {}, 30000)");
            probe(args, 2, 0);
        } finally {
            Files.deleteIfExists(script);
        }
    }

    public static void main(String[] args) throws Exception {
        counters();
        template();
        process();
        System.out.println("PASS public monitor counters, isolation, deployment inputs and inactive schedule");
    }
}
