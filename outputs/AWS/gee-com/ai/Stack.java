import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Build the browser catalogue, Java answer resources and matching CloudFormation template offline. */
public final class Stack {
    private final Map<String, Object> catalogue;
    private final Map<String, Object> laws;
    private final Map<String, Object> guide;
    private final Map<String, Object> config;
    private final Map<String, Object> focus;
    private final Map<String, Object> plans = new LinkedHashMap<>();
    private final Map<String, Object> points = new LinkedHashMap<>();
    private final List<Object> terms = new ArrayList<>();
    private final List<Object> verified = new ArrayList<>();
    private final int start;
    private final int procedure;
    private int core = -1;

    private Stack() throws IOException {
        this(map(read("public.json")),
            map(pinned("sources.json", "b0b8faea45231f1e49e1c2c13a997dee71fa9c075b5d9c9578d0a333635e3fff")),
            map(pinned("guide.json", "25aa15f9bec11565bc044e987ef738943b29f552d29da4de6d31bfffa4d21275")),
            map(read("focus.json")),
            map(pinned("provisions.json", "cad679e5c0d38e0e337616f700fa36bdedaf2387ebfbbb8aaff62cf4d0b5c07d")),
            map(read("reader-topics.json")));
    }

    // Validate the decoded documents separately from loading and pinning the edition.
    Stack(Map<String, Object> catalogue, Map<String, Object> laws, Map<String, Object> guide,
          Map<String, Object> focus, Map<String, Object> provisions, Map<String, Object> readerTopics) throws IOException {
        this.catalogue = catalogue;
        this.laws = laws;
        this.guide = guide;
        this.focus = focus;
        config = new LinkedHashMap<>(catalogue);
        config.put("terms", terms);
        config.put("focus", focus);
        config.put("plans", plans);
        config.put("points", points);

        for (Object item : list(catalogue.get("terms"))) {
            List<Object> row = list(item);
            require(row.size() == 3 && laws.keySet().containsAll(list(row.get(2))), "Unknown public source");
            if (core < 0 && string(row.getFirst()).startsWith("Mental Health Act section ")) core = terms.size();
            terms.add(List.of(row.getFirst(), row.get(2)));
        }
        require(core >= 0, "Missing section index");
        start = terms.size();
        for (var entry : focus.entrySet()) {
            List<Object> rule = list(entry.getValue());
            require(rule.size() == 4 && terms.stream().map(Stack::list).anyMatch(term ->
                term.getFirst().equals(entry.getKey()) && list(term.get(1)).contains(rule.getFirst())),
                "Unmatched focus rule: " + entry.getKey());
        }

        map(guide.get("sources")).forEach((id, source) ->
            require(laws.putIfAbsent(id, source) == null, "Duplicate source: " + id));
        laws.forEach((id, source) -> require(list(source).size() == 4
            && string(list(source).get(1)).startsWith("https://"), "Invalid source: " + id));
        for (Object goal : list(guide.get("goals"))) addGoal(list(goal));

        // Preserve existing IDs for older tabs. Specific procedural patterns have priority in the browser.
        procedure = verified.size();
        var procedures = new LinkedHashMap<String, Object>();
        for (Object topic : list(provisions.get("topics")))
            addProcedure(list(topic), map(provisions.get("focus")), procedures);
        config.put("procedures", procedures);

        Map<String, Object> reviewed = new LinkedHashMap<>();
        reviewed.put("access to medical records", reviewed("access to medical records", "copies of your records"));
        reviewed.put("rights advice", reviewed("rights advice", "the role of an independent rights advisor"));
        reviewed.put("representation and legal help",
            reviewed("representation and legal help", "legal representation for review hearings"));
        config.put("reviewed_focus", reviewed);
        config.put("reader_topics", readerTopics);
        // Three requirements share the same complete passage. Its evidence seal uses unique pairs.
        String label = "authorization for recall from leave";
        String recall = plans.keySet().stream()
            .filter(id -> label.equals(list(terms.get(Integer.parseInt(id))).getFirst())).findFirst().orElseThrow();
        var plan = list(plans.get(recall));
        var last = list(plan.getLast());
        require(last.getFirst().equals("R9") && string(last.get(1)).startsWith("(5)"), "Missing recall conditions");
        plan.addAll(List.of(last, last));
        var steps = list(list(readerTopics.get(label)).get(1));
        require(plan.size() == steps.size(), "Incomplete recall instructions");
        points.put(recall, steps);
        config.put("notes", read("notes.json"));
    }

    private void addGoal(List<Object> goal) {
        String label = string(goal.getFirst());
        List<Object> facts = list(goal.get(2));
        String question = string(goal.get(3));
        require(!facts.isEmpty() && facts.size() <= 6 && question.endsWith("?") && question.length() < 195,
            "Invalid guided question: " + label);
        List<Object> hints = new ArrayList<>(list(map(guide.get("focus")).get(label)));
        require(hints.size() == facts.size(), "Missing reading direction: " + label);
        List<List<String>> plan = new ArrayList<>();
        for (Object item : facts) {
            List<Object> fact = list(item);
            String key = string(fact.get(1));
            String quote = string(fact.get(2));
            require(string(fact.getFirst()).endsWith(".") && !quote.isEmpty()
                && string(list(laws.get(key)).get(3)).contains(quote), "Unverified excerpt: " + label);
            int index = plan.size();
            // Retain the relevant actor, statutory scope and trigger in the draft.
            if (key.equals("A41")) {
                hints.set(index, index == 0
                    ? Prompts.text("edits#warrant")
                    : Prompts.text("edits#apprehension"));
            } else if (key.equals("A34.2") && quote.startsWith("(1)")) {
                hints.set(index, Prompts.text("edits#notice"));
            } else if (key.equals("Q4") && index == 0) {
                hints.set(index, Prompts.text("edits#external"));
            }
            plan.add(List.of(key, quote));
        }
        addPlan(label, goal.get(1), plan, hints);
    }

    private void addProcedure(List<Object> topic, Map<String, Object> focusNotes, Map<String, Object> procedures) {
        String label = string(topic.getFirst());
        var steps = list(topic.get(2));
        require(!label.isEmpty() && !list(topic.get(1)).isEmpty() && !steps.isEmpty() && steps.size() <= 6
            && terms.stream().noneMatch(term -> label.equals(list(term).getFirst())), "Invalid procedure: " + label);
        List<List<String>> plan = new ArrayList<>();
        List<Object> hints = new ArrayList<>();
        for (Object item : steps) {
            var step = list(item);
            String key = string(step.getFirst()), quote = string(step.get(1)), hint = string(step.get(2));
            require(!quote.isEmpty() && quote.length() <= 720 && !hint.isEmpty()
                && string(list(laws.get(key)).get(3)).contains(quote), "Unverified procedure: " + label);
            plan.add(List.of(key, quote));
            hints.add(hint);
        }
        addPlan(label, topic.get(1), plan, hints);
        var notes = list(focusNotes.getOrDefault(label, Collections.nCopies(steps.size(), null)));
        require(notes.size() == steps.size(), "Procedure note count: " + label);
        procedures.put(label, notes);
    }

    private void addPlan(String label, Object signals, List<List<String>> plan, List<Object> hints) {
        String id = Integer.toString(terms.size());
        var citations = new LinkedHashSet<String>();
        for (var row : plan) citations.add(row.getFirst());
        List<String> refs = List.copyOf(citations);
        plans.put(id, plan);
        points.put(id, hints);
        terms.add(List.of(label, refs));
        list(catalogue.get("terms")).add(List.of(label, List.of(), refs));
        // The browser hashes ordered, unique reference/quotation pairs, even when a plan repeats a source.
        String evidence = Json.stringify(List.of(refs, plan.stream().distinct().toList()));
        String seal = Base64.getEncoder().encodeToString(digest().digest(evidence.getBytes(UTF_8)));
        verified.add(List.of(signals, seal));
    }

    private List<Object> reviewed(String term, String title) {
        Object source = list(focus.get(term)).getFirst();
        List<Object> result = new ArrayList<>();
        for (Object goal : list(guide.get("goals"))) {
            if (!title.equals(list(goal).getFirst())) continue;
            for (Object fact : list(list(goal).get(2))) {
                if (source.equals(list(fact).get(1))) result.add(List.of(source, list(fact).get(2)));
            }
        }
        require(result.size() == 2 && result.stream().allMatch(f -> string(list(f).get(1)).length() <= 720),
            "Invalid reviewed focus: " + term);
        return result;
    }

    // Merge tests run before the publisher updates the two version labels on main.
    // Pin both inputs and build only the reviewed, numbered edition in either case.
    static String reviewedContract(String contract) {
        if (contract.startsWith("# Gee Operating Contract v1.34\n")) {
            verify(contract.getBytes(UTF_8), "f3dc6fbf9703f01b31a60116495753b173559014aad6b4355e71422f851d8293", "pending operating contract");
            contract = contract.replace("# Gee Operating Contract v1.34\n", "# Gee Operating Contract v1.35\n")
                .replace("**End of Gee operating contract · v 1.34**", "**End of Gee operating contract · v 1.35**");
        }
        verify(contract.getBytes(UTF_8), "bca3656469e4b55f73c61a75476bd1baa3144140d3bc115a9694fe9138a40965", "operating contract");
        return contract;
    }

    private static Map<String, Object> rules() throws IOException {
        String contract = reviewedContract(Files.readString(Path.of("../../../Gee-Operating-Contract.md")));
        var fixtures = list(pinned("synthetic126.json", "cae146d896938f1c603c0e12c72dc7c97950493fa759f6a3d49e755a0e64aa7c"));
        return rules(contract, fixtures);
    }

    // Each pair bounds text for the model. Leave the controls, source directory and worked case in the reader.
    private static String modelRules(String contract, int afterTitle) {
        var text = new StringBuilder(contract.substring(0, afterTitle));
        int cursor = afterTitle;
        for (var section : List.of(Map.entry("**Scope.** ", "### 4.1 "), Map.entry("### 4.2 ", "### 7.1 "),
                Map.entry("### 7.2 ", "### 7.5 "), Map.entry("### 7.6 ", "## 8. "))) {
            String start = "\n" + section.getKey();
            String end = "\n" + section.getValue();
            int from = contract.indexOf(start);
            int to = contract.indexOf(end);
            require(from >= cursor && to > from && from == contract.lastIndexOf(start) && to == contract.lastIndexOf(end),
                "Missing operating contract section, duplicate or out of order: " + section);
            text.append(contract, from, to);
            cursor = to + end.length();
        }
        return text.toString().stripTrailing();
    }

    static Map<String, Object> rules(String contract, List<?> fixtures) {
        require(fixtures.size() == 132, "Incomplete contract fixtures");
        var rules = new LinkedHashMap<String, Object>();
        var title = java.util.regex.Pattern.compile("^# Gee Operating Contract v([0-9]+[.][0-9]+)\n").matcher(contract);
        require(title.find() &&
            contract.stripTrailing().endsWith("**End of Gee operating contract · v " + title.group(1) + "**"),
            "Inconsistent operating contract version");
        rules.put("release", title.group(1));
        rules.put("contract", modelRules(contract, title.end()));
        rules.put("public_channel", Prompts.text("channel"));
        rules.put("fixtures", fixtures);
        return rules;
    }

    static String deflate(byte[] bytes) throws IOException {
        var packed = new ByteArrayOutputStream();
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION);
        try (var stream = new DeflaterOutputStream(packed, deflater)) {
            stream.write(bytes);
        } finally {
            deflater.end();
        }
        byte[] compressed = packed.toByteArray();
        try (var stream = new InflaterInputStream(new ByteArrayInputStream(compressed))) {
            require(Arrays.equals(stream.readAllBytes(), bytes), "Catalogue compression mismatch");
        }
        return Base64.getEncoder().encodeToString(compressed);
    }

    private String bridge(String version) throws IOException {
        var browser = new LinkedHashMap<>(catalogue);
        List<Object> entries = new ArrayList<>(list(catalogue.get("terms")).subList(0, start));
        for (int i = start; i < terms.size(); i++) entries.add(List.of(list(terms.get(i)).getFirst(), List.of()));
        Map<String, Object> sources = new LinkedHashMap<>();
        laws.forEach((id, source) -> sources.put(id, list(source).subList(0, 3)));
        browser.put("terms", entries);
        browser.put("core", core);
        browser.put("verified", verified);
        browser.put("start", start);
        browser.put("sources", sources);
        browser.put("procedure", procedure);
        return manifest(version, Json.stringify(browser).getBytes(UTF_8));
    }

    static String manifest(String version, byte[] bytes) throws IOException {
        require(bytes.length <= 500_000, "Answer catalogue too large");
        var manifest = new LinkedHashMap<String, Object>();
        manifest.put("version", version);
        manifest.put("packed", deflate(bytes));
        String inline = Json.stringify(manifest);
        require(!inline.contains("<"), "Unsafe inline catalogue");
        return inline;
    }

    static String template(String template, String version, String workerHash) {
        require(template.split("@REVISION@", -1).length == 4 && template.split("@WORKERS_SHA256@", -1).length == 3,
            "Expected a gateway revision and two matching worker bindings");
        return Json.stringify(Json.parse(template.replace("@REVISION@", version)
            .replace("@WORKERS_SHA256@", workerHash)));
    }

    private void write(Path directory) throws IOException {
        var index = new LinkedHashMap<String, Object>();
        laws.forEach((id, source) -> index.put(id, List.of(list(source).getFirst(), list(source).get(3))));
        String bundle = Json.stringify(List.of(config, index, rules()));
        byte[] workers = workerSources();
        String workerHash = HexFormat.of().formatHex(digest().digest(workers));
        String version = revision(bundle, workers);
        String browser = bridge(version);
        var data = new LinkedHashMap<String, Object>();
        data.put("PUBLIC", catalogue);
        data.put("VERIFIED", verified);
        data.put("START", start);
        data.put("LAWS", laws);
        data.put("PROCEDURE", procedure);
        data.put("VERSION", version);
        String template = template(Files.readString(Path.of("answer-template.json")), version, workerHash);

        Files.createDirectories(directory);
        Files.writeString(directory.resolve("bundle.json"), bundle);
        Files.writeString(directory.resolve("version.txt"), version);
        Files.writeString(directory.resolve("worker.sha256"), workerHash);
        Files.writeString(directory.resolve("catalog.json"), Json.stringify(data));
        Files.writeString(directory.resolve("bridge.json"), browser);
        Files.writeString(directory.resolve("template.json"), template);
    }

    // The worker build independently fingerprints these exact source bytes in the same order.
    static byte[] workerSources() throws IOException {
        return workerSources(Path.of("workers"));
    }

    static byte[] workerSources(Path directory) throws IOException {
        var output = new ByteArrayOutputStream();
        for (String source : List.of("FindAnswerHandler.java", "FactCheckHandler.java", "ModelWorker.java",
                "AwsClient.java", "Json.java")) {
            if (output.size() != 0) output.write(0);
            byte[] bytes = Files.readAllBytes(directory.resolve(source));
            require(bytes.length > 0, "Empty worker source");
            output.write(bytes);
        }
        return output.toByteArray();
    }

    static String revision(String bundle, byte[] workers) throws IOException {
        MessageDigest hash = digest();
        hash.update(bundle.getBytes(UTF_8));
        for (String file : List.of("Answer.java", "AwsClient.java", "LambdaHandler.java", "Router.java", "Json.java",
                "Stack.java", "Prompts.java", "public.json", "sources.json")) {
            hash.update((byte) 0);
            hash.update(Files.readAllBytes(Path.of(file)));
        }
        for (String name : Prompts.FILES) {
            hash.update((byte) 0);
            hash.update(Files.readAllBytes(Path.of("prompts", "runtime", name + ".md")));
        }
        hash.update((byte) 0);
        hash.update(workers);
        return HexFormat.of().formatHex(hash.digest(), 0, 8);
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static void verify(byte[] content, String expected, String name) {
        String actual = HexFormat.of().formatHex(digest().digest(content));
        require(actual.equals(expected), "Changed " + name + " checksum: " + actual);
    }

    private static Object pinned(String file, String checksum) throws IOException {
        byte[] content = Files.readAllBytes(Path.of(file));
        verify(content, checksum, file);
        return expand(file, Json.parse(new String(content, UTF_8)));
    }

    private static Object read(String file) throws IOException {
        return expand(file, Json.parse(Files.readString(Path.of(file))));
    }

    // Each prompt reference is local to the matching Markdown document. Resolve once at build time.
    private static Object expand(String file, Object data) throws IOException {
        if (file.equals("sources.json") || file.equals("notes.json")) return data;
        String document = file.replace(".json", ".md");
        var parts = Prompts.sections(Files.readString(Path.of("prompts", "catalogue", document)));
        resolve(data, document + "#", parts);
        require(parts.isEmpty(), "Unreferenced prompt in " + document);
        return data;
    }

    static Object resolve(Object item, String prefix, Map<String, String> parts) {
        if (item instanceof String ref && ref.contains(".md#")) {
            require(ref.startsWith(prefix), "Unexpected prompt document");
            String value = parts.remove(ref.substring(prefix.length()));
            require(value != null, "Missing or duplicate prompt reference " + ref);
            return value;
        }
        if (item instanceof List<?>) list(item).replaceAll(value -> resolve(value, prefix, parts));
        if (item instanceof Map<?, ?>) map(item).replaceAll((key, value) -> resolve(value, prefix, parts));
        return item;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object value) {
        return (List<Object>) value;
    }

    private static String string(Object value) {
        return (String) value;
    }

    static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 1) throw new IllegalArgumentException("Usage: Stack OUTPUT_DIRECTORY");
        new Stack().write(Path.of(args[0]));
    }
}
