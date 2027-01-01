import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Reviewed DEV material lives outside the web root. Only exact pinned parts are served. */
final class ChatSources extends Dev {
    static final Path CHAT = ROOT.resolve("chat");
    static final Path WORKSPACE = Path.of(System.getenv().getOrDefault("GEE_CHAT_WORKSPACE",
            ROOT.resolve("../../../..").normalize().toString())).toAbsolutePath();
    static final Path BASE = WORKSPACE.resolve("che/work/chat");
    static final Path LIBRARY = WORKSPACE.resolve("che/outputs/Project-G-Reference");
    static final Path CONTRACT = WORKSPACE.resolve("ref/outputs/Gee-Operating-Contract.md");
    static final Path PINS_FILE = Path.of(System.getenv().getOrDefault("GEE_CHAT_PINS", CHAT.resolve("pins.json").toString()));
    static final LocalDate CHECKED = LocalDate.parse("2026-12-31");
    static final int MAX_AGE_DAYS = 90;
    static final Map<String,String> APPROVED = Map.of(
            "notice", "3096a4ef34207e158bcad328a9ef2b0da95d784e2f08dc9f7973f9e668bb8f5d",
            "advisor", "388452791e2912e238ad57368e82e52a5a729fc408a53723b4a6903b0958a596",
            "hearing", "829d6c3624a0c022b153e9234c8eaddcfb7969f93133661934c9e32ef544c031",
            "form", "46cee8997e94b9058108b890d4b89c8be6293adaa7171e4e20463f6ba0c3cef3",
            "board", "a6f2457562e4ee2771491ae08ff9d964d263ac427c8486223ce08056c0b6324a",
            "fraser", "34670489801a562584d29770e9b93132787ceddd86e4bb03530caf1149724377");
    record Pin(String part, String title, int start, int end) {}
    static final Map<String,Pin> PINS = Map.of(
            "notice", new Pin("818D1C5F","Mental Health Act · s. 34(1)–(2)",6,11),
            "advisor", new Pin("A36030D4","Mental Health Act · s. 34.3(1)–(3)",6,12),
            "hearing", new Pin("FD607600","Mental Health Act · s. 25(1)–(2)",6,12),
            "form", new Pin("46FCB668","Form 7 · Regulation, printed page 16",11,16),
            "board", new Pin("255F8020","Review Board · Form 7 instructions",3,7),
            "fraser", new Pin("E6BB9569","Fraser Health · Feedback about patient care quality",3,7));
    static final Map<String,String> FACTS = Map.of(
            "notice", "For detention under section 22(1), the director must give you notice both in writing and aloud.",
            "advisor", "You can ask aloud or in writing to be contacted by an independent rights advisor.",
            "hearing", "If you’re detained under section 22, you or someone acting for you can request a review panel hearing. Timing rules apply.",
            "panel", "The panel considers whether the legal conditions for continuing detention still apply.",
            "form", "Form 7 is the application for a review panel hearing.",
            "board", "Check the Review Board’s instructions for the current form and how to submit it.",
            "fraser", "For this practice draft, use Fraser Health’s Patient Care Quality Office as the recipient. Check the official feedback page before taking any action.");
    static final Map<String,List<?>> TOPICS = Map.of(
            "rights", List.of("What are my rights in B.C.?",List.of("notice","advisor","hearing")),
            "advisor", List.of("How do I speak to a rights advisor?",List.of("advisor")),
            "notice", List.of("How can I ask for my rights notice?",List.of("notice")),
            "hearing", List.of("How do I request a hearing?",List.of("hearing","form","board")),
            "panel", List.of("What does the review panel decide?",List.of("panel")),
            "form", List.of("Show me Form 7.",List.of("form","board")));
    static final Map<String,List<String>> STEPS;
    static {
        var steps = new LinkedHashMap<String,List<String>>(Map.of(
            "notice", List.of("Could you give me my rights notice and go through it one point at a time?","Could we read the notice together?"),
            "advisor", List.of("Please help me arrange a private meeting with a rights advisor.","I’d like to speak with a rights advisor. Who can help me arrange that?"),
            "hearing", List.of("I’d like a review panel hearing. Could you help me find Form 7?","Can you explain which hearing dates apply to me?"),
            "panel", List.of("What facts are being considered today?","Can you explain the reasons for continuing detention in plain language?"),
            "form", List.of("Could you help me fill out Form 7?","Where can I get the current version of Form 7?")));
        steps.put("rights", List.of("notice","advisor","hearing").stream().map(k -> steps.get(k).getFirst()).toList());
        STEPS = Map.copyOf(steps);
    }

    // Exact UTF-8 bytes of the approved catalogue format, including separators.
    private static String array(List<?> values) {
        return values.stream().map(Json::stringify).collect(Collectors.joining(", ", "[", "]"));
    }
    static String fingerprint(String key, Map<String,Object> ref, Map<String,String> facts) {
        var claims = new ArrayList<>(List.of(facts.get(key)));
        if (key.equals("hearing")) claims.add(facts.get("panel"));
        var data = List.of("asset","seq","part","url","location","excerpt","directory").stream().map(ref::get).toList();
        return digest(("[" + array(data) + ", " + array(claims) + "]").getBytes(UTF_8));
    }
    static List<String> inspect(String key, Map<String,Map<String,Object>> refs, Map<String,String> facts,
                                String approved, LocalDate today) {
        var flags = new ArrayList<String>();
        var ref = refs.get(key);
        if (ref == null) flags.add("Missing reference");
        else if (!fingerprint(key,ref,facts).equals(approved)) flags.add("Source or answer changed");
        if (today.isBefore(CHECKED) || today.isAfter(CHECKED.plusDays(MAX_AGE_DAYS))) flags.add("Recheck due");
        if (ref != null && refs.values().stream().anyMatch(other -> Objects.equals(other.get("part"),ref.get("part")) &&
                List.of("asset","seq","url","excerpt").stream().anyMatch(field -> !Objects.equals(other.get(field),ref.get(field)))))
            flags.add("Conflicting copies");
        return flags;
    }

    static String read(Path path) {
        try { return Files.readString(path); }
        catch (IOException failure) { throw new UncheckedIOException(failure); }
    }
    private static Map<String,Map<String,Object>> index(Path file, String key) {
        return rows(Json.parse(read(file))).stream().collect(Collectors.toMap(row -> str(row,key), row -> row));
    }
    static String excerpt(byte[] data, String expected, Pin pin) {
        require(digest(data).equals(expected));
        var lines = new String(data,UTF_8).lines().toList();
        require(pin.start >= 0 && pin.end > pin.start && lines.size() >= pin.end);
        var result = String.join("\n",lines.subList(pin.start,pin.end));
        require(!result.isBlank());
        return result;
    }
    static Map<String,Map<String,Object>> evidence() {
        try {
            var pins = obj(Json.parse(read(PINS_FILE)));
            var root = LIBRARY.toRealPath();
            var parts = index(root.resolve("Parts.json"), "part_id");
            var sources = index(root.resolve("Sources.json"), "key");
            var refs = new LinkedHashMap<String,Map<String,Object>>();
            for (var entry : PINS.entrySet()) {
                String key = entry.getKey();
                var pin = entry.getValue();
                var part = parts.get(pin.part);
                require(part != null && part.equals(pins.get(pin.part)));
                var path = root.resolve(str(part,"file")).toRealPath();
                require(path.startsWith(root));
                var excerpt = excerpt(Files.readAllBytes(path),str(part,"sha256"),pin);
                require(str(part,"url").startsWith("https://"));
                var src = sources.get(str(part,"key"));
                for (String field : List.of("key","seq","url","asset_id","locator"))
                    require(src != null && src.containsKey(field) && Objects.equals(src.get(field), part.get(field)));
                refs.put(key, map("title",pin.title,"url",part.get("url"),"asset",part.get("asset_id"),
                        "seq",part.get("seq"),"part",pin.part,"location",part.get("locator") + " · lines " +
                        (pin.start + 1) + "–" + pin.end + " of part","excerpt",excerpt,"directory",Set.of("board","fraser").contains(key)));
            }
            LocalDate today = LocalDate.now(ZoneOffset.UTC);
            refs.forEach((key,ref) -> ref.put("review",map("checked",CHECKED.toString(),
                    "flags",inspect(key,refs,FACTS,APPROVED.get(key),today),"professional","No professional review recorded")));
            return refs;
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }
    static String contract() {
        return contract(read(CONTRACT),str(obj(Json.parse(read(PINS_FILE))),"contract"));
    }
    static String contract(String text, String expected) {
        require(digest(text.getBytes(UTF_8)).equals(expected));
        int start = text.indexOf("## 9. Implementation and release checks"), end = text.indexOf("## 10.",start);
        require(start >= 0 && end > start);
        String section = text.substring(start, end);
        require(section.contains("Keep automatic model calls disabled") && section.contains("Validate source IDs"));
        return "6BEB2BE4 · SEQ 16";
    }
    public static void main(String[] args) {
        require(args.length == 0);
        Map<String,Map<String,Object>> refs;
        try { refs = evidence(); } catch (RuntimeException invalid) { refs = Map.of(); }
        boolean blocked = false;
        for (var entry : APPROVED.entrySet()) {
            var issues = inspect(entry.getKey(),refs,FACTS,entry.getValue(),LocalDate.now(ZoneOffset.UTC));
            System.out.println(entry.getKey() + " | " + CHECKED + " | " +
                    (issues.isEmpty() ? "Matches reviewed snapshot" : String.join(", ",issues)) + " | No professional review recorded");
            blocked |= !issues.isEmpty();
        }
        if (blocked) System.exit(1);
    }
}
