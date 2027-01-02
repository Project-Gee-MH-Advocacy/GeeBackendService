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
        for (String invalid : List.of("no heading", "## missing", "## Bad\n\ntext", "## blank\n\n  ", "## id\n\na\n\n## id\n\nb")) {
            try {
                Prompts.sections(invalid);
                throw new AssertionError("Accepted invalid Markdown");
            } catch (IllegalStateException expectedFailure) {
                // Reject malformed sections before building any request.
            }
        }
        for (var entry : Map.of("answer", "{citation}", "question", "{intent} {topics}",
                "follow-up", "{field}", "fields#claim", "{field}", "fields#step", "{step}",
                "follow#anchor", "{anchor}").entrySet()) {
            String value = Prompts.text(entry.getKey());
            int slot = value.indexOf(entry.getValue());
            Stack.require(slot >= 0 && slot == value.lastIndexOf(entry.getValue()), "Invalid slot " + entry.getKey());
        }
    }

    @FunctionalInterface
    private interface Build { void run() throws IOException; }

    private static void reject(String reason, Build build) throws IOException {
        try {
            build.run();
            throw new AssertionError("Accepted invalid input: " + reason);
        } catch (IllegalStateException expected) {
            if (!expected.getMessage().startsWith(reason)) throw expected;
        }
    }

    private static void checkModelRules(String reviewed, List<?> samples) throws IOException {
        String text = (String) Stack.rules(reviewed, samples).get("contract");
        String last = "### 7.6 How Gee handles a follow-up";
        Stack.require(text.startsWith(reviewed.lines().findFirst().orElseThrow() + "\n\n**Scope.** "),
            "Unexpected model preamble");
        for (String rule : List.of("## 1. ", "## 2. ", "### 3.1 ", "### 3.3 ", "## 4. ", "### 4.2 ", "## 5. ",
                "## 6. ", "## 7. ", "### 7.2 ", "### 7.3 ", "### 7.4 ", last))
            Stack.require(text.contains("\n" + rule), "Lost operating rule " + rule);
        Stack.require(text.endsWith(reviewed.substring(reviewed.indexOf(last), reviewed.indexOf("\n## 8. ")).stripTrailing()),
            "Truncated final instructions");
        for (String excluded : List.of("https://", "### 4.1 ", "### 7.1 ", "### 7.5 ", "## 8. ", "**Internal evidence**"))
            Stack.require(!text.contains(excluded), "Unexpected reader content " + excluded);
        var constants = Prompts.text("probe").lines().filter(s -> s.contains(" constant: ")).toList();
        Stack.require(constants.size() == 2, "Missing urgent or privacy reply");
        String examples = reviewed.substring(reviewed.indexOf("\n## 8. "), reviewed.indexOf("\n## 9. "))
            .replaceAll("\\s+", " ");
        for (String line : constants) {
            String fixed = line.substring(line.indexOf(" constant: ") + " constant: ".length());
            Stack.require(examples.contains("<reply> " + fixed + " </reply>"), "Probe and contract replies differ");
            Stack.require(!text.replaceAll("\\s+", " ").contains(fixed), "Repeated probe reply in shared rules");
        }
        for (String heading : List.of("**Scope.** ", "### 4.1 ", "### 4.2 ", "### 7.1 ", "### 7.2 ",
                "### 7.5 ", "### 7.6 ", "## 8. ")) {
            reject("Missing operating", () -> Stack.rules(reviewed.replace("\n" + heading, "\n"), samples));
            reject("Missing operating", () -> Stack.rules(reviewed.replace("\n" + heading,
                "\n" + heading + "Duplicate\n" + heading), samples));
        }
        String swapped = reviewed.replace("### 7.1 ", "### TEMP ").replace("### 7.2 ", "### 7.1 ")
            .replace("### TEMP ", "### 7.2 ");
        reject("Missing operating", () -> Stack.rules(swapped, samples));
    }

    private static void invalidPackage(Path directory) throws IOException {
        try {
            Stack.main(new String[0]);
            throw new AssertionError("Missing destination");
        } catch (IllegalArgumentException expected) {
            Stack.require(expected.getMessage().startsWith("Usage:"), "Wrong usage error");
        }
        var parts = new LinkedHashMap<>(Map.of("key", "value"));
        Stack.require(Stack.resolve("a.md#key", "a.md#", parts).equals("value"), "Unresolved section");
        reject("Missing or duplicate", () -> Stack.resolve("a.md#key", "a.md#", parts));
        reject("Incomplete contract", () -> Stack.rules("", List.of()));
        String reviewed = Stack.reviewedContract(Files.readString(Path.of("../../../Gee-Operating-Contract.md")));
        String pending = reviewed.replace("# Gee Operating Contract v1.38\n", "# Gee Operating Contract v1.37\n")
            .replace("**End of Gee operating contract · v 1.38**", "**End of Gee operating contract · v 1.37**");
        Stack.require(reviewed.equals(Stack.reviewedContract(pending)), "Unnumbered contract changed the rules");
        Stack.require(reviewed.equals(Stack.reviewedContract(reviewed)), "Published contract changed the rules");
        reject("Changed pending operating contract", () -> Stack.reviewedContract(pending + " "));
        reject("Changed operating contract", () -> Stack.reviewedContract(reviewed + " "));
        var samples = java.util.Collections.nCopies(132, "sample");
        for (String version : List.of("x", "1.2"))
            reject("Inconsistent operating", () -> Stack.rules("# Gee Operating Contract v" + version
                + "\n\n## 8. Examples\n\n**End of Gee operating contract · v 1.3**", samples));
        String title = "# Gee Operating Contract v1.3\n\n";
        String scope = "**Scope.** Apply every rule.";
        String examples = "\n\n## 8. Examples\n\n";
        String end = "**End of Gee operating contract · v 1.3**";
        reject("Missing operating", () -> Stack.rules(title + examples + end, samples));
        reject("Missing operating", () -> Stack.rules(title + scope + end, samples));
        checkModelRules(reviewed, samples);
        reject("Answer catalogue too large", () -> Stack.manifest("demo", new byte[500_001]));
        reject("Unsafe inline", () -> Stack.manifest("<", new byte[1]));
        for (String template : List.of("{}", "@REVISION@".repeat(3)))
            reject("Expected a gateway", () -> Stack.template(template, "demo", "hash"));
        Path empty = Files.createTempDirectory(directory, "empty-");
        Path source = Files.createFile(empty.resolve("FindAnswerHandler.java"));
        try {
            reject("Empty worker source", () -> Stack.workerSources(empty));
        } finally {
            Files.delete(source);
            Files.delete(empty);
        }
    }

    // Mutate independent decoded copies. Production pins and packaged files stay intact.
    private static final class Edition {
        final Map<String,Object> catalogue, laws, guide, focus, provisions, reader;
        final List<Object> terms, goal, facts, topic, steps;

        Edition() throws IOException {
            catalogue = document("public");
            laws = document("sources");
            guide = document("guide");
            focus = document("focus");
            provisions = document("provisions");
            reader = document("reader-topics");
            terms = list(catalogue.get("terms"));
            goal = list(list(guide.get("goals")).getFirst());
            facts = list(goal.get(2));
            topic = list(list(provisions.get("topics")).getFirst());
            steps = list(topic.get(2));
        }

        private static Map<String,Object> document(String name) throws IOException {
            return Stack.map(Json.parse(Files.readString(Path.of(name + ".json"))));
        }

        List<Object> facts(String title) {
            for (Object item : list(guide.get("goals")))
                if (title.equals(list(item).getFirst())) return list(list(item).get(2));
            throw new AssertionError("No goal " + title);
        }

        void build() throws IOException {
            new Stack(catalogue, laws, guide, focus, provisions, reader);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object value) { return (List<Object>) value; }

    private static void invalid(String reason, java.util.function.Consumer<Edition> edit) throws IOException {
        var edition = new Edition();
        edit.accept(edition);
        reject(reason, edition::build);
    }

    private static void invalidCatalogue() throws IOException {
        new Edition().build();
        invalid("Unknown public source", e -> e.terms.add(List.of()));
        invalid("Unknown public source", e -> e.terms.add(List.of("test", List.of(), List.of("missing"))));
        invalid("Missing section", e -> e.terms.clear());
        invalid("Unmatched focus", e -> e.focus.put("extra", List.of()));
        invalid("Unmatched focus", e -> e.focus.put("review hearings", List.of("wrong", 1, "hint", "ask")));
        invalid("Duplicate source", e -> Stack.map(e.guide.get("sources")).put("A25", e.laws.get("A25")));
        invalid("Invalid source", e -> e.laws.put("extra", List.of()));
        invalid("Invalid source", e -> e.laws.put("extra", List.of("title", "http://invalid", "date", "text")));
        invalid("Invalid guided", e -> e.facts.clear());
        invalid("Invalid guided", e -> e.goal.set(2, java.util.Collections.nCopies(7, e.facts.getFirst())));
        for (String bad : List.of("No question", "x".repeat(194) + "?"))
            invalid("Invalid guided", e -> e.goal.set(3, bad));
        invalid("Missing reading", e -> e.facts.removeLast());
        invalid("Unverified excerpt", e -> list(e.facts.getFirst()).set(0, "No period"));
        for (String bad : List.of("", "missing excerpt"))
            invalid("Unverified excerpt", e -> list(e.facts.getFirst()).set(2, bad));
        invalid("Invalid procedure", e -> e.topic.set(0, ""));
        invalid("Invalid procedure", e -> e.topic.set(1, List.of()));
        invalid("Invalid procedure", e -> e.steps.clear());
        invalid("Invalid procedure", e -> e.topic.set(2, java.util.Collections.nCopies(7, e.steps.getFirst())));
        invalid("Invalid procedure", e -> e.topic.set(0, list(e.terms.getFirst()).getFirst()));
        for (String bad : List.of("", "x".repeat(721), "missing excerpt"))
            invalid("Unverified procedure", e -> list(e.steps.getFirst()).set(1, bad));
        invalid("Unverified procedure", e -> list(e.steps.getFirst()).set(2, ""));
        invalid("Procedure note count", e -> Stack.map(e.provisions.get("focus")).put((String)e.topic.getFirst(), List.of()));
        String copies = "copies of your records";
        invalid("Invalid reviewed focus", e -> e.facts(copies).set(1, e.facts(copies).getLast()));
        invalid("Invalid reviewed focus", e -> {
            String longText = "a".repeat(721);
            var law = list(e.laws.get("P5"));
            law.set(3, law.get(3) + longText);
            list(e.facts(copies).getFirst()).set(2, longText);
        });
        String recall = "authorization for recall from leave";
        invalid("Missing recall", e -> e.facts(recall).set(2, e.facts(recall).getFirst()));
        invalid("Missing recall", e -> list(e.facts(recall).getLast()).set(2, "A patient may not be recalled"));
        invalid("Incomplete recall", e -> list(e.reader.get(recall)).set(1, List.of()));
    }

    public static void main(String[] args) throws IOException {
        checkPrompts();
        if (args.length != 1) throw new IllegalArgumentException("Usage: TestStack OUTPUT_DIRECTORY");
        Path directory = Path.of(args[0]);
        invalidPackage(directory);
        invalidCatalogue();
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
            "310732ff291c024f34121480c2bf87a798e9be0473de0ebf4f7b8397009e33d7", "answer edition");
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
