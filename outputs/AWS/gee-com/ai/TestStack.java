import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.InflaterInputStream;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Offline migration checks against the reviewed edition used by the browser and answer service. */
public final class TestStack {
    private static Object arn(String id) {
        return Map.of("Fn::GetAtt", List.of(id, "Arn"));
    }

    private static Map<String, Object> properties(Map<String, Object> resources, String name, String type) {
        var resource = Stack.map(resources.get(name));
        Stack.require(type.equals(resource.get("Type")), "Unexpected resource type for " + name);
        return Stack.map(resource.get("Properties"));
    }

    private static void checkRoles(Map<String, Object> resources) {
        for (String role : List.of("Role", "FindAnswerRole", "FactCheckRole")) {
            var props = properties(resources, role, "AWS::IAM::Role");
            boolean gateway = role.equals("Role");
            var actions = new HashSet<>();
            for (Object policy : (List<?>) props.get("Policies")) {
                var document = Stack.map(Stack.map(policy).get("PolicyDocument"));
                for (Object row : (List<?>) document.get("Statement")) {
                    var grant = Stack.map(row);
                    var names = (List<?>) grant.get("Action");
                    var target = grant.get("Resource");
                    Stack.require("Allow".equals(grant.get("Effect")), "Unknown permission");
                    actions.addAll(names);
                    if (names.contains("lambda:InvokeFunction")) {
                        Stack.require(gateway && List.of(arn("FindAnswer"), arn("FactCheck")).equals(target),
                            "Unexpected worker invocation scope");
                    }
                    if (!gateway) Stack.require(!"*".equals(target), "Unrestricted worker access");
                }
            }
            Stack.require(gateway ? actions.contains("lambda:InvokeFunction") && !actions.contains("bedrock:InvokeModel")
                : actions.equals(Set.of("bedrock:InvokeModel", "logs:CreateLogStream", "logs:PutLogEvents")),
                "Unexpected permissions for " + role);
        }
        for (Object resource : resources.values()) {
            if ("AWS::Lambda::Permission".equals(Stack.map(resource).get("Type"))) {
                var permission = Stack.map(Stack.map(resource).get("Properties"));
                Stack.require(Map.of("Ref", "Answer").equals(permission.get("FunctionName")),
                    "Only the gateway accepts external triggers");
            }
        }
    }

    private static Object artifact(String prefix) {
        return Map.of("S3Bucket", Map.of("Ref", prefix + "Bucket"), "S3Key", Map.of("Ref", prefix + "Key"),
            "S3ObjectVersion", Map.of("Ref", prefix + "Version"));
    }

    private static void checkPrompts() throws IOException {
        // The deployment JAR and the site generator must use exactly the inputs hashed by Stack.
        var expected = new HashSet<String>();
        for (String name : Prompts.FILES) {
            String file = name + ".md";
            Stack.require(expected.add(file), "Duplicate prompt file " + file);
            try (var stream = Prompts.class.getResourceAsStream("/prompts/" + file)) {
                Stack.require(stream != null && java.util.Arrays.equals(stream.readAllBytes(),
                    Files.readAllBytes(Path.of("prompts", "runtime", file))), "Stale prompt " + file);
            }
        }
        try (var files = Files.list(Path.of("prompts", "runtime"))) {
            Stack.require(files.allMatch(file -> expected.remove(file.getFileName().toString())) && expected.isEmpty(),
                "Unexpected prompt file");
        }
        for (String invalid : List.of("no heading", "## blank\n\n  ", "## id\n\na\n\n## id\n\nb")) {
            try {
                Prompts.sections(invalid);
                throw new AssertionError("Accepted invalid Markdown");
            } catch (IllegalStateException expectedFailure) {
                // Reject malformed sections before building any request.
            }
        }
        for (var entry : Map.of("answer", "{citation}", "question", "{intent} {topics}",
                "follow-up", "{field}", "fields#claim", "{field}", "fields#step", "{step}",
                "fields#primary", "{goal}", "fields#alternative", "{goal}", "follow#anchor", "{anchor}").entrySet()) {
            String value = Prompts.text(entry.getKey());
            int slot = value.indexOf(entry.getValue());
            Stack.require(slot >= 0 && slot == value.lastIndexOf(entry.getValue()), "Invalid slot " + entry.getKey());
        }
    }

    public static void main(String[] args) throws IOException {
        checkPrompts();
        if (args.length != 1) throw new IllegalArgumentException("Usage: TestStack OUTPUT_DIRECTORY");
        Path directory = Path.of(args[0]);
        String bundle = Files.readString(directory.resolve("bundle.json"));
        String revision = Files.readString(directory.resolve("version.txt"));
        String workerHash = Files.readString(directory.resolve("worker.sha256"));
        byte[] workers = Stack.workerSources();
        Stack.verify(workers, workerHash, "worker source");
        Stack.require(revision.matches("[0-9a-f]{16}") && revision.equals(Stack.revision(bundle, workers)),
            "Stale answer revision");
        workers[0] ^= 1;
        Stack.require(!revision.equals(Stack.revision(bundle, workers)), "Worker edits must invalidate the revision");

        // Check every reading instruction, evidence seal and public field, excluding only the new revision.
        Stack.verify(bundle.getBytes(UTF_8),
            "d13283393c0003aeff96d5192be3f321c5c11ae194e7898370c5ba5b6000876c", "answer edition");
        var catalogue = Stack.map(Json.parse(Files.readString(directory.resolve("catalog.json"))));
        Stack.require(revision.equals(catalogue.put("VERSION", "")), "Stale answer catalogue");
        Stack.verify(Json.stringify(catalogue).getBytes(UTF_8),
            "342fcb7ac8e8d794d57a9387b41f2ad7bbbda98bc653802d51baad67c6cc8324", "answer catalogue");
        // Compression may vary by JDK. Pin the exact data the browser will see.
        var manifest = Stack.map(Json.parse(Files.readString(directory.resolve("bridge.json"))));
        Stack.require(revision.equals(manifest.get("version")) && manifest.size() == 2, "Stale browser edition");
        var packed = Base64.getDecoder().decode((String) manifest.get("packed"));
        try (var unpacked = new InflaterInputStream(new ByteArrayInputStream(packed))) {
            Stack.verify(unpacked.readNBytes(500_001),
                "761b0a598d747b4d24cda0a2db53c2605677b1919d6cfbb60c813d5d4ed55e05", "browser lookup tables");
        }

        String text = Files.readString(directory.resolve("template.json"));
        Stack.require(Files.size(Path.of("Answer.java")) < 108_000, "Gateway source too large");
        Stack.require(text.getBytes(UTF_8).length < 51_200 && !text.contains("@REVISION@"), "Invalid template");
        var template = Stack.map(Json.parse(text));
        Stack.require(Stack.map(template.get("Outputs")).get("Revision").equals(Map.of("Value", revision)),
            "Template revision disagrees with the browser");
        var params = Stack.map(template.get("Parameters"));
        Stack.require(params.keySet().equals(Set.of("Gateway", "KeyArn", "CodeBucket", "CodeKey", "CodeVersion",
            "WorkerBucket", "WorkerKey", "WorkerVersion")),
            "Unexpected stack parameters");
        for (String key : List.of("CodeVersion", "WorkerVersion")) {
            String allowed = (String) Stack.map(params.get(key)).get("AllowedPattern");
            Stack.require(!"null".matches(allowed) && !"".matches(allowed) && "version.1".matches(allowed),
                "An immutable S3 version is required");
        }

        var resources = Stack.map(template.get("Resources"));
        checkRoles(resources);
        var gateway = properties(resources, "Answer", "AWS::Lambda::Function");
        Stack.require("java21".equals(gateway.get("Runtime")) && "LambdaHandler::handleRequest".equals(gateway.get("Handler"))
            && arn("Role").equals(gateway.get("Role")) && artifact("Code").equals(gateway.get("Code")), "Invalid gateway");
        var workerResources = new LinkedHashMap<String, Object>();
        var names = Map.of("FindAnswer", "gee-find-answer", "FactCheck", "gee-fact-check");
        for (String worker : names.keySet()) {
            var props = properties(resources, worker, "AWS::Lambda::Function");
            Stack.require(names.get(worker).equals(props.get("FunctionName"))
                && (worker + "Handler::handleRequest").equals(props.get("Handler"))
                && "java21".equals(props.get("Runtime")) && arn(worker + "Role").equals(props.get("Role"))
                && artifact("Worker").equals(props.get("Code")), "Invalid worker: " + worker);
            workerResources.put(worker, resources.get(worker));
            workerResources.put(worker + "Role", resources.get(worker + "Role"));
        }
        Stack.require(Json.stringify(workerResources).getBytes(UTF_8).length < 7000, "Worker resources too large");
        for (String worker : names.keySet()) {
            var props = properties(resources, worker, "AWS::Lambda::Function");
            var env = Stack.map(Stack.map(props.get("Environment")).get("Variables"));
            Stack.require(env.equals(Map.of("GEE_REVISION", revision, "GEE_WORKERS_SHA256", workerHash)),
                "Stale worker code: " + worker);
            env.put("GEE_REVISION", "@REVISION@");
            env.put("GEE_WORKERS_SHA256", "@WORKERS_SHA256@");
        }
        // Pin the exact role restrictions, resource names, encryption, retention, probing and API routing.
        Stack.verify(Json.stringifySorted(resources).getBytes(UTF_8),
            "13a04bcafa628dbd6c42eda2c964845ae2b868e6259718da174969dd325f529b", "gateway and worker configuration");
        System.out.println("PASS Java 21 gateway, isolated model roles, catalogue and revision " + revision);
    }

}
