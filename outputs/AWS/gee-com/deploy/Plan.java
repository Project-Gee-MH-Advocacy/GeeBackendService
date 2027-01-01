import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Map;
import java.util.regex.Pattern;

/** Offline planner. Inputs are local snapshots. No AWS credentials or network calls. */
public final class Plan {
    private static final Pattern MARKER = Pattern.compile("const catalog=\\{\"version\":\"([0-9a-f]{16})\"");

    static String observed(String html) {
        var versions = MARKER.matcher(html);
        Slots.require(versions.find(), "No page version");
        String first = versions.group(1);
        Slots.require(versions.find() && first.equals(versions.group(1)) && !versions.find(),
                "Expected matching page and story versions");
        return first;
    }

    private static Map<String,Object> read(String path) throws IOException {
        return Slots.map(Json.parse(Files.readString(Path.of(path))));
    }

    private static String option(String[] args, String key) {
        for (int i = 4; i + 1 < args.length; i += 2) {
            if (key.equals(args[i])) return args[i + 1];
        }
        throw new IllegalArgumentException("Missing option " + key);
    }

    enum Operation { DRAIN, STAGE, ENABLE, ROUTER }

    static void verifyLive(Slots result, String observed, Slots.Color live) {
        Slots.require(result.serving(observed) == live, "Plan would disconnect the live page");
    }

    public static void main(String[] args) throws IOException {
        var arity = Map.of("drain", 4, "stage", 8, "enable", 6, "router", 12);
        Slots.require(args.length >= 4 && args.length == arity.getOrDefault(args[0], 0),
                "Expected drain|stage|enable|router DEPLOYED_JSON PAGE_HTML NEW_DIRECTORY and phase options");
        var operation = Operation.valueOf(args[0].toUpperCase(java.util.Locale.ROOT));
        var deployed = new Slots(read(args[1]));
        String page = Files.readString(Path.of(args[2]));
        String observed = observed(page);
        boolean router = operation == Operation.ROUTER;
        var live = router ? deployed.serving(observed) : deployed.active(observed);
        var dest = live.other();
        Map<String,Object> overrides = Map.of();
        Slots result = switch (operation) {
            case DRAIN -> deployed.drain(observed);
            case STAGE -> {
                var artifacts = read(option(args, "--artifacts"));
                if (dest == Slots.Color.BLUE) overrides = artifacts;
                yield deployed.stage(observed, new Slots(read(option(args, "--build"))), artifacts);
            }
            case ENABLE -> deployed.enable(observed, option(args, "--verified"));
            case ROUTER -> {
                Slots.require(page.equals(Files.readString(Path.of(option(args, "--baseline-page")))),
                        "Served page changed during migration");
                yield RouterMigration.plan(option(args, "--phase"), new Slots(read(option(args, "--baseline"))),
                        deployed, observed, read(option(args, "--artifacts")));
            }
        };
        verifyLive(result, observed, live);
        var parameters = new ArrayList<Map<String,Object>>();
        for (String key : Slots.map(deployed.template, "Parameters").keySet()) {
            parameters.add(overrides.containsKey(key)
                    ? Map.of("ParameterKey", key, "ParameterValue", overrides.get(key))
                    : Map.of("ParameterKey", key, "UsePreviousValue", true));
        }
        String template = Json.stringifySorted(result.template);
        var output = Files.createDirectory(Path.of(args[3]));
        Files.writeString(output.resolve("template.json"), template, StandardOpenOption.CREATE_NEW);
        Files.writeString(output.resolve("parameters.json"), Json.stringifySorted(parameters), StandardOpenOption.CREATE_NEW);
        System.out.println((router ? "Router phase: " + option(args, "--phase") : "Candidate logical ID: " + dest.answer())
                + "   Template changed: "
                + !deployed.template.equals(result.template));
    }
}
