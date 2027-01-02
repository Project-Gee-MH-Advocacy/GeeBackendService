import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.stream.Collectors.joining;

/** Build the patient website from reviewed local sources and the matching answer catalogue. */
public final class SiteBuild {
    private static final String PAGE = "<!--GEE_PAGE-->";
    private static final String ESSAY = "<!--GEE_ESSAY-->";
    private static final Pattern REVISION = Pattern.compile("\\{\"version\":\"([0-9a-f]{16})\",");
    private static final String TITLE = "Project Gee | Help for involuntary patients in B.C.";
    private static final String STATS = "/* INSERT_STATS */";
    private static final String HOW = "<!--GEE_HOW_IT_WORKS-->";
    private static final String PUBLIC_STYLES = "/* INSERT_PUBLIC_STYLES */";
    private static final String STORY_STYLES = "/* INSERT_STORY_STYLES */";
    private static final String LOAD_CATALOGUE = """
        if($('.knowledge')){
         const index=$('#kb-catalogue')
         const bytes=Uint8Array.from(atob(index.textContent),c=>c.charCodeAt(0))
         async function loadCatalogue(){
          const stream=new Blob([bytes]).stream().pipeThrough(new DecompressionStream('deflate'))
          const [css,records]=(await new Response(stream).text()).split(String.fromCharCode(0))
          document.querySelector('style').append(css)
          index.textContent=records
          mountKnowledgeBase($('#kb-browser'))
         }
         loadCatalogue().catch(()=>{index.hidden=false;index.textContent='The source list could not load. Please try a current browser.'})
        }""";

    private static void check(boolean valid, String message) {
        if (!valid) throw new IllegalArgumentException(message);
    }

    private static String read(String name) throws IOException {
        return Files.readString(Path.of(name));
    }

    private static String pinned(String name, String expected) throws IOException {
        byte[] bytes = Files.readAllBytes(Path.of(name));
        try {
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            check(hash.equals(expected), "Review the changed evidence or policy in " + name);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        return new String(bytes, UTF_8);
    }

    private static int unique(String text, String anchor) {
        int index = text.indexOf(anchor);
        check(index >= 0 && index == text.lastIndexOf(anchor), "Expected one occurrence of " + anchor);
        return index;
    }

    static String section(String text, String start, String end) {
        int i = unique(text, start), j = unique(text, end);
        check(i < j, "Reversed section " + start);
        return text.substring(i, j + end.length());
    }

    private static String replace(String text, String anchor, String value) {
        unique(text, anchor);
        return text.replace(anchor, value);
    }

    private static void exclude(String text, String... forbidden) {
        for (String entry : forbidden) check(!text.contains(entry), "Forbidden public content: " + entry);
    }

    private static int count(String text, String part) {
        int total = 0;
        for (int p = text.indexOf(part); p >= 0; p = text.indexOf(part, p + part.length())) total++;
        return total;
    }

    static void checkFrame(String page) {
        // Require exactly one contract link with referrer sharing disabled.
        String contract = "href=\"https://github.com/Project-Gee-MH-Advocacy/GeeBackendService/blob/main/outputs/Gee-Operating-Contract.md\" rel=\"noreferrer\" target=\"_blank\"";
        exclude(replace(page, contract, ""), "https://gabrielisntcrazy.com");
        check(count(page, "GEE_NONCE") == 2 && count(page, "VISITORS") == 1, "Invalid page placeholders");
    }

    // Only the landing banner may read or write this fixed, non-identifying preference.
    static void checkStorage(String page) {
        String banner = section(page, "/* Recruitment banner */", "/* End recruitment banner */");
        String read = "document.cookie.split(';').some(part=>part.trim()==='geeBannerClosed=1')";
        String write = "document.cookie='geeBannerClosed=1; Domain=projectgee.com; Path=/; Max-Age=34560000; Secure; SameSite=Lax'";
        exclude(replace(replace(banner, read, ""), write, ""), "document.cookie");
        exclude(replace(page, banner, ""), "document.cookie");
        exclude(page, "localStorage", "sessionStorage");
    }

    static void checkRecord(String record, String origin, String target) {
        PublicSite.checkMarkup(record, false, "#" + origin);
        unique(record, "id=\"" + target + "\"");
        check(count(record, "href=\"#" + origin + "\"") == 2, "Broken return links in " + origin);
    }

    static String readingControls(String reading) {
        int toolbar = unique(reading, " if($('logout'))signedStoryNavigation");
        // Home and My Story share the patient site's counter and clipboard handler.
        int story = unique(reading, "function prepareStory(article)");
        check(story > toolbar, "Unexpected reading controls");
        return (replace(reading.substring(0, toolbar), "prepareStoryShare(article)", "")
            + " if($('logout'))article.querySelectorAll('a[href=\"/\"]').forEach(a=>a.textContent='← Back to my guide')\n"
            + reading.substring(story)).replace("href=\"/landing\"", "href=\"/\"");
    }

    static String storyStyles(String shared) throws IOException {
        String[] sections = shared.split(Pattern.quote("/* Shared story begins */"), -1);
        check(sections.length == 6, "Missing shared story styles");
        return Arrays.stream(sections).skip(1).map(s -> s.substring(0, unique(s, "/* Shared story ends */")))
            .collect(joining("\n")).replace("href=\"/landing\"", "href=\"/\"") + read("essay.css");
    }

    private static String storyDocument(String frame, String shared) throws IOException {
        String article = PublicSite.publicStory().replace("href=\"/landing\"", "href=\"/\"");
        // Keep the full records on the patient story page and make both links work offline.
        for (var pair : List.of(Map.entry("december-22-messages", "original-messages"),
                                Map.entry("christmas-eve", "original-email"))) {
            String origin = pair.getKey(), target = pair.getValue();
            String record = read(origin + ".html");
            checkRecord(record, origin, target);
            article = replace(article, "href=\"https://projectgee.com/my-story#" + target + "\"", "href=\"#" + target + "\"");
            article = replace(article, "</article>", record + "</article>");
        }
        // Reader preferences on this site last only as long as the current page.
        String reading = read("../prod/reading.js").lines().filter(s -> !s.contains("localStorage."))
            .collect(joining("\n"));
        reading = readingControls(reading);
        String css = storyStyles(shared);
        exclude(reading.toLowerCase(Locale.ROOT), "</script");
        String[] parts = frame.split(PAGE, -1);
        String before = parts[0].replace("<body id=\"top\">", "<body id=\"top\" class=\"signedout reading\">")
            .replace(TITLE, "My Story. My Mission. | Project Gee");
        // The standalone story links to the guide and catalogue on their own routes.
        // Avoid shipping the guide and the unused search code twice in the package.
        String after = replace(parts[4], HOW, "");
        after = replace(after, section(after, "/* Recruitment banner */", "/* End recruitment banner */"), "");
        after = replace(after, section(after, "/* Shared source browser */", LOAD_CATALOGUE), "");
        after = replace(after, "</script>", "\n;" + reading + "\n</script>");
        exclude(css.toLowerCase(Locale.ROOT), "</style");
        String result = replace(before, STORY_STYLES, compactCss(css)) + article + after;
        checkFrame(result);
        unique(result, "<h1");
        exclude(result, "<form", "auth/", "href=\"/login", "href=\"/admin", "localStorage",
            "sessionStorage", "document.cookie");
        return result;
    }

    // The browser unpacks the catalogue as data only when the source browser is opened.
    private static String pack(String css, String entries) throws IOException {
        exclude(css + entries, "\0");
        return Stack.deflate((css + "\0" + entries).getBytes(UTF_8));
    }

    // Both frames carry chat styles. Preserve whitespace between selector and property
    // tokens, dropping indentation, standalone comments and breaks after delimiters.
    private static String compactCss(String css) {
        return css.lines().map(String::stripLeading)
            .filter(line -> line.equals(PUBLIC_STYLES) || !line.matches("/\\* [^*]+ \\*/\\s*"))
            .collect(joining("\n")).replaceAll("(?<=[{};,])\\n+", "");
    }

    // Keep the main chat immediately usable while secondary reading styles unpack.
    private static String packedStyle(String css) throws IOException {
        exclude(css.toLowerCase(Locale.ROOT), "</style");
        return """
            ;(async()=>{
             const bytes=Uint8Array.from(atob('%s'),c=>c.charCodeAt(0))
             const stream=new Blob([bytes]).stream().pipeThrough(new DecompressionStream('deflate'))
             document.querySelector('style').append(await new Response(stream).text())
            })().catch(()=>{})
            """.formatted(Stack.deflate(css.getBytes(UTF_8)));
    }

    static String compact(String script, String preserve) {
        return script.lines().filter(line -> !line.stripLeading().startsWith("//")
            || (preserve != null && line.startsWith(preserve))).map(String::stripLeading).collect(joining("\n"));
    }

    // Intern repeated string literals only. The published cards and the independent
    // checks must still be distinct objects, including their nested source arrays.
    static String compactGuide(String script) {
        String items = "const items=";
        int start = unique(script, items) + items.length();
        String literal = script.substring(start, script.indexOf('\n', start));
        var phrases = new java.util.ArrayList<String>();
        String original = script;
        for (Object card : object(Json.parse(literal)).values()) {
            for (Object value : array(card)) {
                if (!(value instanceof String text) || text.length() < 40) continue;
                String quoted = Json.stringify(text);
                if (script.indexOf(quoted) == script.lastIndexOf(quoted)) continue;
                script = script.replace(quoted, "_g[" + phrases.size() + "]");
                phrases.add(text);
            }
        }
        String expanded = script;
        for (int index = 0; index < phrases.size(); index++) {
            expanded = expanded.replace("_g[" + index + "]", Json.stringify(phrases.get(index)));
        }
        check(expanded.equals(original), "Changed guide wording");
        return replace(script, items, "const _g=Object.freeze(" + Json.stringify(phrases) + ")\n" + items);
    }

    private static String scripts(String browser, String catalogue) throws IOException {
        String evidence = pinned("../evidence.json", "47511d4cd214074bb587df211ff209a628e4991ca0a8ff491502a2e7203f534c");
        String policy = pinned("../check-evidence.js", "7dc70e1c661ea968c0bc7a254e27ce2f5c25ce71f3d888e654c9a35c43bda8b9");
        String reviewed = pinned("reviewed.json", "d690dd8a9785044fdfa7490977fcb8255e13b2e666e2ab6bc16a57b724da5b13");
        String site = read("site.js");
        String ask = read("conversation.js") + "\n" + read("ask.js");
        String practical = PublicSite.practicalScript();
        // Compact only the three JSON literals in the pinned guide shared by both pages.
        for (String key : List.of("items", "sources", "checks")) {
            int start = unique(practical, "const " + key + "=") + key.length() + 7;
            String literal = practical.substring(start, practical.indexOf("\n}", start) + 2);
            String packed = Json.stringify(Json.parse(literal));
            check(Json.parse(packed).equals(Json.parse(literal)), "Changed guide data");
            practical = replace(practical, literal, packed);
        }
        check(catalogue.equals(Json.stringify(Json.parse(catalogue))), "Expected a compact answer catalogue");
        exclude(catalogue, "<");
        String bridge = replace(read("ai/bridge.js"), "GEE_PUBLIC_AI", catalogue);
        exclude(browser + ask + practical + bridge + site + PublicSite.FACT_CHECKER_JS + PublicSite.CHAT_OPENING_JS, String.valueOf((char) 96));
        exclude(practical + site, "\\\n");
        String compactEvidence = Json.stringify(Json.parse(evidence));
        exclude(compactEvidence, "<");
        check(Json.parse(compactEvidence).equals(Json.parse(evidence)), "Changed public evidence");
        String checker = replace(compact(policy, null), "__APPROVED_PUBLIC_EVIDENCE__", compactEvidence + "\n");
        String questions = Json.stringify(Json.parse(reviewed));
        exclude(questions, "<");
        check(Json.parse(questions).equals(Json.parse(reviewed)), "Changed reply data");
        String kb = compact(browser, null);
        String script = replace(compact(site, null), "/* INSERT_SHARED_KB */", kb);
        script = replace(script, "if($('.knowledge'))mountKnowledgeBase($('#kb-browser'))", LOAD_CATALOGUE);
        String result = String.join("\n;", checker, compact(PublicSite.FACT_CHECKER_JS, null),
            compact(PublicSite.CHAT_OPENING_JS, null), compact(bridge, null),
            compactGuide(compact(practical, null)),
            replace(compact(ask, null) + "\n", "__REVIEWED_SURFACES__", questions), script);
        exclude(result.toLowerCase(Locale.ROOT), "</script");
        return result;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Object value) {
        return (Map<String, Object>) value;
    }

    private static List<?> array(Object value) {
        return (List<?>) value;
    }

    private static int number(Object value) {
        return (Integer) value;
    }

    private static int sum(Object values) {
        return array(values).stream().mapToInt(SiteBuild::number).reduce(0, Math::addExact);
    }

    static void validateStatistics(Map<String, Object> data) {
        check(array(data.get("review")).size() == 5 && array(data.get("load")).size() == 3,
            "Unexpected number of chart series");
        for (Object record : array(data.get("review"))) {
            var r = object(record);
            var gaps = array(r.get("gaps"));
            var claims = array(r.get("claims"));
            check(number(r.get("receipts")) == 100 && sum(r.get("scores")) == 100
                && number(r.get("direct")) + number(r.get("partial")) + number(r.get("missed")) == 100,
                "Inconsistent review scores");
            check(number(r.get("clean")) == 100 - new HashSet<>(gaps).size()
                && gaps.stream().allMatch(g -> number(g) >= 1 && number(g) <= 100), "Inconsistent review gaps");
            check(r.get("ok").equals(claims.getFirst()) && sum(claims) == number(r.get("total")), "Inconsistent claims");
        }
        for (Object record : array(data.get("load"))) {
            var r = object(record);
            var bins = array(r.get("bins"));
            int responses = number(r.get("responses"));
            check(number(r.get("seconds")) == 60 && number(r.get("sessions")) == 6 && bins.size() == 5
                && sum(bins) == responses && number(r.get("timed")) == responses
                && responses == number(r.get("cited")) + number(r.get("other")), "Inconsistent load test");
        }
        var hard = object(data.get("hard"));
        check(number(hard.get("passed")) == 100 && "17:01".equals(hard.get("retest")), "Unexpected retest");
        Set<String> labels = new HashSet<>();
        var exceptions = new LinkedHashMap<String, Integer>();
        int total = 0, initial = 0, current = 0;
        for (Object entry : array(hard.get("topics"))) {
            var row = array(entry);
            String name = (String) row.getFirst();
            int n = number(row.get(1)), first = number(row.get(2)), last = number(row.get(3));
            check(row.size() == 4 && labels.add(name) && first >= 0 && first <= n && last >= 0 && last <= n,
                "Invalid topic row");
            total += n;
            initial += first;
            current += last;
            if (n != last) exceptions.put(name, n - last);
        }
        check(labels.size() == 9 && total == 100 && initial == 8 && current == 98, "Inconsistent topic totals");
        check(List.copyOf(exceptions.entrySet()).equals(List.of(
            Map.entry("Leave and recall", 1), Map.entry("Transfers and warrants", 1))), "Unexpected exceptions");
        var feedback = object(data.get("feedback"));
        check(sum(feedback.get("ratings")) == 6 && sum(feedback.get("reports")) == 4, "Inconsistent feedback");
    }

    private static String howItWorks(String frame) throws IOException {
        String guide = read("how-it-works.html");
        unique(guide, "<article id=\"how-it-works\">");
        exclude(guide.toLowerCase(Locale.ROOT), "<script", "<style", "<form", "auth/", "/login", "/admin",
            "localstorage", "sessionstorage", "document.cookie", "https://gabrielisntcrazy.com");
        exclude(guide, PAGE, ESSAY, STATS, HOW, "PAINTING", "SHIELD");
        return replace(frame, HOW, guide);
    }

    static Map<String, Object> library(List<?> entries) {
        Set<Object> links = new HashSet<>(), assets = new HashSet<>();
        for (Object item : entries) {
            var row = object(item);
            check(row.get("note") instanceof String note && !note.isEmpty()
                && row.get("url") instanceof String url && url.startsWith("https://"), "Incomplete public catalogue");
            links.add(row.get("url"));
            if (row.get("id") != null && !row.get("id").equals("")) assets.add(row.get("id"));
        }
        var library = new LinkedHashMap<String, Object>();
        library.put("entries", entries.size());
        library.put("links", links.size());
        library.put("assets", assets.size());
        return library;
    }

    // Share repeated field names only in the embedded snapshot. The public API
    // and the reviewed file keep named fields. Missing values stay unknown.
    static Map<String, Object> columns(List<?> records) {
        var keys = records.stream().filter(row -> row != null)
            .flatMap(row -> object(row).keySet().stream()).distinct().toList();
        var rows = records.stream().map(row -> row == null ? null
            : keys.stream().map(object(row)::get).toList()).toList();
        var table = new LinkedHashMap<String, Object>();
        table.put("keys", keys);
        table.put("rows", rows);
        return table;
    }

    static void packStatistics(Map<String, Object> stats) {
        for (String key : List.of("review", "load")) stats.put(key, columns(array(stats.get(key))));
        if (stats.get("report") != null) {
            var report = object(stats.get("report"));
            var periods = array(report.remove("periods")).stream().map(SiteBuild::object).toList();
            report.put("days", periods.stream().map(p -> p.get("days")).toList());
            for (String key : List.of("chat", "web"))
                report.put(key, columns(periods.stream().map(p -> p.get(key)).toList()));
        }
    }

    private static String statistics(String frame, List<?> entries) throws IOException {
        var stats = object(Json.parse(read("stats.json")));
        stats.put("library", library(entries));
        validateStatistics(stats);
        packStatistics(stats);
        String payload = Json.stringify(stats);
        exclude(payload, "<", "&");
        String script = replace(compact(read("stats.js"), null), "__GEE_STATS__", payload);
        String css = read("stats.css");
        exclude(script.toLowerCase(Locale.ROOT), "</script");
        exclude(script, "/admin", "/live-answers", "/site-logs", "/site-totals", "localStorage",
            "sessionStorage", "document.cookie");
        checkStatisticsSize(script, css);
        return replace(frame, STATS, packedStyle(css) + script);
    }

    private static String image(String file, String type) throws IOException {
        return "data:" + type + ";base64," + Base64.getEncoder().encodeToString(Files.readAllBytes(Path.of(file)));
    }

    static void checkStatisticsSize(String script, String css) {
        check((script + css).getBytes(UTF_8).length < 42_000, "Statistics assets too large");
    }

    static List<?> catalogue(String data) {
        List<?> entries = array(Json.parse(data));
        check(entries.size() >= 250, "Incomplete public catalogue");
        return entries;
    }

    static void checkPanels(String page) {
        String[] panels = page.split(Pattern.quote(PAGE), -1);
        check(panels.length == 5, "Expected three public page bodies");
        for (int i = 1; i <= 3; i++) {
            String route = panels[0] + panels[i] + panels[4];
            int length = route.codePointCount(0, route.length());
            check(length < 900_000, "Invalid public page " + i + " size " + length);
        }
    }

    static String packageSite(String page, String story) {
        String output = page + ESSAY + story;
        check(count(page, PAGE) == 4 && page.getBytes(UTF_8).length < 960_000
            && output.getBytes(UTF_8).length < 4_000_000, "Invalid public package " + page.getBytes(UTF_8).length + " " + output.getBytes(UTF_8).length);
        return output;
    }

    // A page-only build can keep the deployed gateway only for an identical public catalogue.
    // Accept a rendered page for local checks or the complete page and story from PageKey.
    static String matchingCatalogue(String snapshot, String generated) {
        String[] docs = snapshot.split(ESSAY, 3);
        check(docs.length <= 2 && count(docs[0], PAGE) == (docs.length == 2 ? 4 : 0), "Incomplete page or story");
        var expected = object(Json.parse(generated));
        String marker = "\nconst catalog=";
        String selected = null;
        for (String doc : docs) {
            check(doc.startsWith("<!doctype html>") && doc.stripTrailing().endsWith("</html>"),
                    "Expected a complete Gee page");
            int start = unique(doc, marker + "{") + marker.length();
            int end = doc.indexOf('\n', start);
            check(end > start, "Missing end of catalogue");
            String line = doc.substring(start, end);
            var revision = REVISION.matcher(line);
            check(revision.lookingAt(), "Invalid page revision");
            // Only the revision can differ. Never incorporate markup or other fields from a snapshot.
            expected.put("version", revision.group(1));
            String candidate = Json.stringify(expected);
            check(line.equals(candidate), "Public catalogue changed. Build the gateway and page together.");
            check(selected == null || selected.equals(line), "Page and story revisions differ");
            selected = candidate;
        }
        return selected;
    }

    static String build(String bridge, boolean offline) throws IOException {
        String app = read("../../app.js"), styles = read("../../style.css");
        String js = section(app, " /* Shared source browser */", " /* End shared source browser */");
        String css = section(styles, "/* Project Gee public catalogue */", "/* End Project Gee public catalogue */");
        String data = section(app, "<div id=\"kb-catalogue\" hidden>[", "]</div>\n<ul id=\"results\"");
        data = data.substring(data.indexOf(" hidden>") + " hidden>".length(), data.indexOf("</div>"));
        exclude(data, "<");
        exclude(css.toLowerCase(Locale.ROOT), "</style");
        List<?> entries = catalogue(data);
        String base = read("style.css");
        // These controls only exist when the catalogue is available.
        String search = section(base, "/* Source search */", "/* End source search */");
        base = replace(base, search, "");
        String page = replace(read("index.html"), "__PUBLIC_KB_INDEX__", pack(compactCss(search + css), data));
        String icons = section(styles, "/* Shared new-tab icons */", "/* End new-tab icons */");
        String origin = section(base, "/* Origin styles */", "/* End origin styles */");
        String how = section(base, "/* How Gee works */", "/* Same-tab pages and inline controls. */");
        String help = section(base, "/* Direct help and situation-based reading */",
            "/* A fixed writing area leaves the conversation independently scrollable. */");
        // Compress secondary styles together, keeping footer rules in cascade order.
        // Keep the composer, answer text and direct links usable before optional styles load.
        String status = section(base, "/* AI response status */", "/* End AI response status */");
        String welcome = section(base, "/* Chat welcome */", "/* End chat welcome */");
        String quality = section(base, "/* Answer quality */", "/* End answer quality */");
        String sources = section(base, "/* Answer sources */", "/* End answer sources */");
        String footer = section(base, "/* Same footer as the founder site. */", "/* End shared footer */");
        String refinements = section(base, "/* Quiet mobile footer.", "/* End footer refinements */");
        check(PublicSite.ADMIN_CSS.startsWith(PublicSite.PRACTICAL_CSS), "Expected shared styles first");
        String admin = offline ? "" : PublicSite.ADMIN_CSS.substring(PublicSite.PRACTICAL_CSS.length());
        String share = section(base, "/* Share panel */", "/* End share panel */");
        String details = section(base, "/* Home details */", "/* End home details */");
        var secondary = List.of(footer, status, refinements, origin, help, how, quality, sources, welcome, share, details);
        for (String block : secondary) base = replace(base, block, "");
        String extra = String.join("\n", PublicSite.PRACTICAL_CSS, PublicSite.FACT_CHECKER_CSS,
            admin, String.join("\n", secondary));
        page = replace(page, "STYLES", replace(compactCss(base), PUBLIC_STYLES, STORY_STYLES) + icons);
        page = replace(page, "WHY_GEE", read("story.html"));
        // The local guide replaces the classic reader, but both use the same link observer.
        page = replace(page, "SCRIPTS", scripts(js, bridge) + packedStyle(compactCss(extra))
            + "\n/* Shared new-tab icons */" + PublicSite.newTabIcons(app));
        page = replace(page, "SIGNATURE", read("signature.svg"));
        page = replace(page, "<link rel=\"icon\" href=\"SHIELD\">",
            offline ? "" : "<link rel=\"icon\" href=\"/favicon.ico\">");
        String landscape = image("inlet.webp", "image/webp");
        page = page.replace("PAINTING", landscape)
            .replace("SHIELD", "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(
                read("Project-G.svg").replaceAll(">\\s+<", "><").getBytes(UTF_8)));
        // The handler selects one body between the shared header and footer.
        // Measure each route separately. The final byte caps below still cover the entire package.
        checkPanels(page);
        checkFrame(page);
        exclude(page, "PAINTING", "<form", "auth/", "/login", "/admin");
        checkStorage(page);
        if (!offline) page = PublicSite.adminFooter(page);
        // Build the standalone story before adding the patient-only guide and statistics.
        // The story never displays the landing illustration. Use the same soft
        // colours in its chat welcome instead of embedding another 470 KB image.
        String story = storyDocument(replace(page, "url(\"" + landscape + "\")",
            "linear-gradient(125deg,#daf0ed,#b0d4db)"), styles);
        for (String block : List.of(
                "const isStats=servicePath==='/rights/how-it-works'&&new URLSearchParams(location.search).get('view')==='stats'\n",
                "isStats?null:", "isStats?nav.querySelector('.stats-link'):", "if(isStats){\n" + STATS + "\n}else ")) {
            story = replace(story, block, "");
        }
        page = statistics(howItWorks(replace(page, STORY_STYLES, "")), entries);
        checkFrame(page);
        return packageSite(page, story);
    }

    private record Page(String route, String file, String body, String title) {}

    static void offline(Path destination, String output) throws IOException {
        String[] documents = output.replace("VISITORS", "").replace(" nonce=\"GEE_NONCE\"", "").split(ESSAY, -1);
        check(documents.length == 2, "Missing story");
        String[] pieces = documents[0].split(PAGE, -1);
        String home = pieces[1], name = destination.getFileName().toString();
        // The filename also appears inside HTML attributes and one JavaScript string.
        check(name.matches("[a-zA-Z0-9._ -]+"), "Unsafe offline filename");
        List<Page> pages = List.of(
            new Page("/", name, home, ""),
            new Page("/my-story", "Project-Gee-Story.html", documents[1], null),
            new Page("/rights", "Project-Gee-Rights.html", pieces[2], "Know your rights"),
            new Page("/rights/data-sources", "Project-Gee-Sources.html", pieces[3], "Data Sources (KB)"),
            new Page("/rights/how-it-works?view=stats", "Our-Stats.html", home, "Our Stats"),
            new Page("/rights/how-it-works", "How-Gee-works.html", home, "How Gee works"),
            new Page("/rights/privacy", "Privacy.html", home, "Privacy"),
            new Page("/rights/why-gee", "Why-G.html", home, "Why \"G\"?"),
            new Page("/get-help", "Find-an-advocate.html", home, "Find an advocate"));
        check(pages.stream().map(p -> p.file().toLowerCase(Locale.ROOT)).distinct().count() == pages.size(),
            "Offline page names collide");
        for (Page item : pages) {
            check(Files.notExists(destination.resolveSibling(item.file()), LinkOption.NOFOLLOW_LINKS),
                "Choose an empty output directory. A page already exists: " + item.file());
        }
        for (Page item : pages) {
            String page = item.title() == null ? item.body() : pieces[0] + item.body() + pieces[4];
            if (item.title() != null && !item.title().isEmpty()) page = page.replace(TITLE, item.title() + " | Project Gee");
            for (Page link : pages) {
                for (String suffix : List.of("\"", "#", "?")) {
                    page = page.replace("href=\"" + link.route() + suffix, "href=\"" + link.file() + suffix);
                }
            }
            String route = item.route().split("[?]", 2)[0];
            page = page.replace("rightsURL='/rights'", "rightsURL='Project-Gee-Rights.html'")
                .replace("const servicePath=location.pathname", "const servicePath='" + route + "'")
                .replace("back.href='/rights/how-it-works'", "back.href='How-Gee-works.html'")
                .replace("single?rightsURL:'/'", "single?rightsURL:'" + name + "'")
                .replace("parentPage?'/rights/how-it-works':servicePath", "parentPage?'How-Gee-works.html':'" + item.file() + "'");
            if (item.route().endsWith("?view=stats"))
                page = page.replace("new URLSearchParams(location.search).get('view')==='stats'", "true");
            Files.writeString(destination.resolveSibling(item.file()), page, StandardOpenOption.CREATE_NEW);
        }
    }

    public static void main(String[] args) throws IOException {
        boolean offline = args.length == 3 && args[2].equals("--offline");
        boolean match = args.length == 4 && args[2].equals("--match-page");
        check(args.length == 2 || offline || match, "Usage: SiteBuild PAGE BRIDGE_JSON [--offline | --match-page SNAPSHOT]");
        Path destination = Path.of(args[0]);
        String bridge = Files.readString(Path.of(args[1]));
        if (match) {
            Path snapshot = Path.of(args[3]);
            check(Files.size(snapshot) <= 8_388_608, "Oversize page snapshot");
            bridge = matchingCatalogue(Files.readString(snapshot), bridge);
            System.out.println("Page uses existing gateway revision " + object(Json.parse(bridge)).get("version"));
        }
        String output = build(bridge, offline);
        if (offline) offline(destination, output);
        else Files.writeString(destination, output, StandardOpenOption.CREATE_NEW);
    }
}

