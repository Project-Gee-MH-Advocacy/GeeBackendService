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
    private static final String CHANNEL =
        "Public rights channel. The browser has already screened the message locally. "
        + "Only approved general topics and reference excerpts are provided. The application owns turn labels, controls, "
        + "and citation display. Use only this request’s supplied evidence, never the worked examples. "
        + "Distinguish the purpose of a form from authority to file it. Preserve eligibility conditions. "
        + "Never infer a filing destination, timing, outcome or system capability. Use one complete plain line per field. "
        + "The answer_rights schema below controls this channel.";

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
        catalogue = map(read("public.json"));
        laws = map(pinned("sources.json", "b0b8faea45231f1e49e1c2c13a997dee71fa9c075b5d9c9578d0a333635e3fff"));
        guide = map(pinned("guide.json", "d107f6263e187a911f8d1a20a7835cca8bde9ec37bc1719e72086492264c1b4f"));
        focus = map(read("focus.json"));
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
        var provisions = map(pinned("provisions.json", "8f1f13e8f727c94ea2d0e648d6cdf6ffa24494b58bf2820fc4732f0327871911"));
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
        var readerTopics = map(read("reader-topics.json"));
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
                    ? "Director may issue a warrant within 60 days after leaving. Name all three exclusions: no release on leave, no transfer to an approved home, no discharge."
                    : "within 48 hours, patient may be apprehended for return even without a warrant. Use passive voice. No named actor or other detail");
            } else if (key.equals("A34.2") && quote.startsWith("(1)")) {
                hints.set(index, "write the exact legal references 20(1)(a)(ii), 22(1) and 28(5) for immediate written notice by director. Preserve alternatives and admission and detention");
            } else if (key.equals("Q4") && index == 0) {
                hints.set(index, "only for EXTERNAL complaints, explain referral with consent and directions. Start with For an external complaint");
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

    private static Map<String, Object> rules() throws IOException {
        String app = Files.readString(Path.of("../../../app.js"));
        String heading = "# Gee operating contract\n\nv 1.26";
        String closing = "**End of Gee operating contract · v 1.26**";
        int first = app.indexOf(heading), last = app.indexOf(closing);
        require(first >= 0 && first == app.lastIndexOf(heading) && last > first && last == app.lastIndexOf(closing),
            "Expected a single operating contract");
        String contract = app.substring(first, last + closing.length())
            .replace("&#96;", "`").replace("&lt;", "<").replace("&gt;", ">") + "\n";
        verify(contract.getBytes(UTF_8), "1ec211b2519aa6a4041545a74ff9202c7553ffc323faa7c562bf1307453f0f27", "operating contract");
        var fixtures = list(pinned("synthetic126.json", "c282c83d1d87bb82ca6840913bfc09cffb2c3eb108755e2fa0ddfbf516f97fad"));
        require(fixtures.size() == 132, "Incomplete contract fixtures");
        var rules = new LinkedHashMap<String, Object>();
        rules.put("contract", contract.substring(0, contract.indexOf("## 8. Examples")).stripTrailing());
        rules.put("public_channel", CHANNEL);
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
        byte[] bytes = Json.stringify(browser).getBytes(UTF_8);
        require(bytes.length <= 500_000, "Answer catalogue too large");
        var manifest = new LinkedHashMap<String, Object>();
        manifest.put("version", version);
        manifest.put("packed", deflate(bytes));
        String inline = Json.stringify(manifest);
        require(!inline.contains("<"), "Unsafe inline catalogue");
        return inline;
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
        String template = Files.readString(Path.of("answer-template.json"));
        require(template.split("@REVISION@", -1).length == 4 && template.split("@WORKERS_SHA256@", -1).length == 3,
            "Expected a gateway revision and two matching worker bindings");
        template = Json.stringify(Json.parse(template.replace("@REVISION@", version)
            .replace("@WORKERS_SHA256@", workerHash)));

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
        var output = new ByteArrayOutputStream();
        for (String source : List.of("FindAnswerHandler.java", "FactCheckHandler.java", "ModelWorker.java",
                "AwsClient.java", "Json.java")) {
            if (output.size() != 0) output.write(0);
            byte[] bytes = Files.readAllBytes(Path.of("workers", source));
            require(bytes.length > 0, "Empty worker source");
            output.write(bytes);
        }
        return output.toByteArray();
    }

    static String revision(String bundle, byte[] workers) throws IOException {
        MessageDigest hash = digest();
        hash.update(bundle.getBytes(UTF_8));
        for (String file : List.of("Answer.java", "AwsClient.java", "LambdaHandler.java", "Json.java",
                "Stack.java", "public.json", "sources.json")) {
            hash.update((byte) 0);
            hash.update(Files.readAllBytes(Path.of(file)));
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
        return Json.parse(new String(content, UTF_8));
    }

    private static Object read(String file) throws IOException {
        return Json.parse(Files.readString(Path.of(file)));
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
