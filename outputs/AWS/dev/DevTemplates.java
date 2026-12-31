import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Prepare synthetic DEV templates locally. No deployment credentials or SDK. */
final class DevTemplates {
    private static final List<String> WORKERS = List.of("Text", "Image", "Audio", "Video");
    private static final String DEV = "project-g-synthetic-dev-Records-";
    private static final String KEY = "build/[a-f0-9]{64}\\.zip";

    private static void require(boolean ok) {
        if (!ok) throw new IllegalArgumentException("Invalid DEV template or input");
    }

    @SuppressWarnings("unchecked")
    private static Map<String,Object> obj(Object value, String... path) {
        for (var key : path) value = ((Map<?,?>)value).get(key);
        require(value instanceof Map);
        return (Map<String,Object>)value;
    }

    private static String delivery() throws IOException {
        String source = Files.readString(Path.of("Delivery.json"));
        var resources = obj(Json.parse(source), "Resources");
        require("DISABLED".equals(obj(resources, "Changes", "Properties").get("State")));
        var stages = (List<?>)obj(resources, "Delivery", "Properties").get("Stages");
        var actions = (List<?>)obj(stages.getFirst()).get("Actions");
        var config = obj(actions.getFirst(), "Configuration");
        require("false".equals(config.get("PollForSourceChanges")) && "dev".equals(config.get("BranchName")));
        return source;
    }

    private static String stack(String key) throws IOException {
        require(key == null || key.matches(KEY));
        var template = obj(Json.parse(Files.readString(Path.of("FictionalDev.json"))));
        require(obj(template,"Parameters").keySet().equals(Set.of("WorkerArchiveKey")));
        template.remove("Parameters");
        var resources = obj(template, "Resources");
        for (var worker : WORKERS) {
            var properties = obj(resources, worker, "Properties");
            var code = obj(properties, "Code");
            require(("project-g-fixture-" + worker.toLowerCase(java.util.Locale.ROOT)).equals(properties.get("FunctionName")));
            require(Map.of("Ref","Bucket").equals(code.get("S3Bucket")) && Map.of("Ref","WorkerArchiveKey").equals(code.get("S3Key")));
            require("java21".equals(properties.get("Runtime")) && "Pipeline::handleRequest".equals(properties.get("Handler")));
            if (key == null) {
                for (String suffix : List.of("Log", "Role", "", "Source")) require(resources.remove(worker + suffix) != null);
            } else code.put("S3Key", key);
        }
        if (key == null) {
            for (String name : Set.of("TranscriptReady","AudioReady","NotifyAudio","NotifyVideo"))
                require(resources.remove(name) != null);
            require(resources.values().stream().noneMatch(r -> "AWS::Lambda::Function".equals(obj(r).get("Type"))));
        }
        return Json.stringify(template);
    }

    private static String operations(String table) throws IOException {
        require(table.matches(DEV + "[A-Za-z0-9-]{1,225}"));
        String source = Files.readString(Path.of("operations-template.json"));
        String marker = DEV + "DEVPLACEHOLDER";
        require(source.split(marker, -1).length == 4);
        String rendered = source.replace(marker, table);
        var resources = obj(Json.parse(rendered), "Resources");
        var targets = (List<?>)obj(resources, "Selection", "Properties", "BackupSelection").get("Resources");
        require(targets.size() == 1 && targets.getFirst().toString().endsWith(":table/" + table));
        return rendered;
    }

    public static void main(String[] args) throws IOException {
        require(args.length == 2 || args.length == 3);
        String body = switch (args[0]) {
            case "delivery" -> { require(args.length == 2); yield delivery(); }
            case "stack" -> stack(args.length == 3 ? args[1] : null);
            case "operations" -> { require(args.length == 3); yield operations(args[1]); }
            default -> throw new IllegalArgumentException("Unknown template");
        };
        Files.writeString(Path.of(args[args.length - 1]), body, StandardOpenOption.CREATE_NEW);
    }
}
