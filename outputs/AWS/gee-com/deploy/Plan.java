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

    public static void main(String[] args) throws IOException {
        Slots.require(args.length >= 4 && args.length == switch (args[0]) {
            case "drain" -> 4;
            case "stage" -> 8;
            case "enable" -> 6;
            default -> 0;
        }, "Expected drain|stage|enable DEPLOYED_JSON PAGE_HTML NEW_DIRECTORY [--build FILE --artifacts FILE | --verified REVISION]");
        var deployed = new Slots(read(args[1]));
        String observed = observed(Files.readString(Path.of(args[2])));
        var live = deployed.active(observed);
        var dest = live.other();
        Map<String,Object> overrides = Map.of();
        Slots result;
        switch (args[0]) {
            case "drain" -> result = deployed.drain(observed);
            case "stage" -> {
                var artifacts = read(option(args, "--artifacts"));
                result = deployed.stage(observed, new Slots(read(option(args, "--build"))), artifacts);
                if (dest == Slots.Color.BLUE) overrides = artifacts;
            }
            case "enable" -> result = deployed.enable(observed, option(args, "--verified"));
            default -> throw new IllegalArgumentException("Unknown phase");
        }
        Slots.require(result.active(observed) == live, "Plan would disconnect the live page");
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
        System.out.println("Candidate logical ID: " + dest.answer() + "   Template changed: "
                + !deployed.template.equals(result.template));
    }
}
