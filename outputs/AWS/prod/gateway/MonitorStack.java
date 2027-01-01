import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/** Package the isolated monitor for a NO_SOURCE build. No role or schedule updates run here. */
final class MonitorStack {
    private static String install(String source, String output) throws IOException {
        var compressed = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(compressed)) {
            gzip.write(Files.readAllBytes(Path.of(source)));
        }
        String encoded = Base64.getEncoder().encodeToString(compressed.toByteArray());
        return "printf '%s' '" + encoded + "' | base64 --decode | gzip -d > " + output;
    }

    private static String spec() throws IOException {
        List<String> commands = new ArrayList<>();
        commands.add("mkdir -p public-preview");
        commands.add(install("../../gee-com/ai/Json.java", "Json.java"));
        commands.add(install("GatewayMonitor.java", "GatewayMonitor.java"));
        commands.add(install("monitor.cjs", "monitor.cjs"));
        commands.add("javac -encoding UTF-8 -proc:none -Xlint:all -Werror --release 21 Json.java GatewayMonitor.java");
        for (String key : List.of("index.html", "style.css", "Project-G.svg")) {
            commands.add("aws s3api get-object --bucket \"$SITE_BUCKET\" --key " + key + " public-preview/" + key + " >/dev/null");
        }
        commands.add("CI=true java -cp . GatewayMonitor monitor.cjs public-preview");
        var install = Map.of("runtime-versions", Map.of("java", "corretto21", "nodejs", 24),
            "commands", List.of("npm install --no-save --ignore-scripts playwright@1.62.1",
                "npx playwright install --with-deps chromium"));
        var phases = Map.of("install", install, "build", Map.of("commands", commands));
        return Json.stringifySorted(Map.of("version", "0.2", "phases", phases));
    }

    static String template() throws IOException {
        return template(Files.readString(Path.of("monitor-template.json")));
    }

    static String template(String raw) throws IOException {
        String token = "\"@BUILD_SPEC@\"";
        if (!raw.contains(token) || raw.indexOf(token) != raw.lastIndexOf(token))
            throw new IllegalArgumentException("Expected a single monitor specification");
        return Json.stringify(Json.parse(raw.replace(token, Json.stringify(spec()))));
    }

    public static void main(String[] args) throws IOException {
        System.out.println(template());
    }
}
