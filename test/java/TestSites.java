import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Malformed synthetic pages and locally modified copies of the public statistics. */
final class TestSites {
    private static final String PAGE = "<!--GEE_PAGE-->";
    private static final String ESSAY = "<!--GEE_ESSAY-->";
    private static final String CONTRACT = "href=\"https://github.com/Project-Gee-MH-Advocacy/"
            + "GeeBackendService/blob/main/outputs/Gee-Operating-Contract.md\" rel=\"noreferrer\" target=\"_blank\"";

    private interface Action { void run() throws Exception; }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Site fixture failed");
    }

    private static void reject(Action action) throws Exception {
        try {
            action.run();
            throw new AssertionError("Accepted invalid public content");
        } catch (IllegalArgumentException expected) {
            check(!expected.getMessage().isBlank());
        }
    }

    private static void markup() throws Exception {
        for (String html : List.of("<script>", "<form method=get>", "<form method=post action=/other>",
                "<input id=other>", "<input name=other>", "<p onclick=x>", "<p srcdoc=x>",
                "<a src=other>", "<p src=/unknown>", "<!--<p>-->", "<!--", "<div ", "<p@>",
                "<p @>", "<p id=x ID=x>")) {
            reject(() -> PublicSite.checkMarkup(html, false));
        }
        for (String html : List.of("<input>", "<a href=bad>")) reject(() -> PublicSite.checkMarkup(html, true));
        reject(() -> PublicSite.adminFooter(""));
        reject(() -> PublicSite.newTabIcons("/* Shared new-tab icons */</SCRIPT>/* End new-tab icons */"));
        reject(() -> PublicSite.removeSection("end", "start", "end"));
        reject(() -> PublicSite.removeSection("start", "start", "end"));
        check(PublicSite.publicStyles("plain").equals("plain"));
        for (byte[] bad : List.of(new byte[0], new byte[4], new byte[5]))
            reject(() -> PublicSite.encodeImage("sample.jpg", bad, 4));
        for (String bad : List.of("$" + "{expression}", "Gabriel says", "empty"))
            reject(() -> PublicSite.checkGuide(bad));
        var images = List.of("M0", "M1", "M2", "M3");
        var roles = List.of("A", "B", "C");
        reject(() -> PublicSite.privateRoles(List.of(), roles));
        reject(() -> PublicSite.privateRoles(images, List.of()));
        reject(() -> PublicSite.privateRoles(List.of("?", "M1", "M2", "M3"), roles));
        reject(() -> PublicSite.privateRoles(images, List.of("?", "B", "C")));
        reject(() -> PublicSite.main(new String[0]));
    }

    private static void frame(Path work) throws Exception {
        reject(() -> SiteBuild.section("", "a", "b"));
        reject(() -> SiteBuild.section("aab", "a", "b"));
        reject(() -> SiteBuild.section("ba", "a", "b"));
        reject(() -> SiteBuild.checkFrame(CONTRACT));
        reject(() -> SiteBuild.checkFrame(CONTRACT + "GEE_NONCE".repeat(2)));
        reject(() -> SiteBuild.checkFrame(CONTRACT + "https://gabrielisntcrazy.com"));
        reject(() -> SiteBuild.checkRecord("<section id=\"target\">", "source", "target"));
        reject(() -> SiteBuild.readingControls("function prepareStory(article) if($('logout'))signedStoryNavigation"));
        reject(() -> SiteBuild.storyStyles(""));
        String js = "// keep\n// remove\n  run()";
        check(SiteBuild.compact(js, "// keep").equals("// keep\nrun()"));
        check(SiteBuild.compact(js, null).equals("run()"));
        String once = "a".repeat(40);
        String output = SiteBuild.compactGuide("const items=" + Json.stringify(Map.of("a", List.of(once))) + "\n");
        check(output.contains(once));
        reject(() -> SiteBuild.checkPanels("empty"));
        String page = PAGE.repeat(4);
        reject(() -> SiteBuild.checkPanels("x".repeat(900_000) + page));
        reject(() -> SiteBuild.packageSite("", ""));
        reject(() -> SiteBuild.packageSite("é".repeat(480_000) + page, ""));
        reject(() -> SiteBuild.packageSite(page, "x".repeat(4_000_000)));
        reject(() -> SiteBuild.offline(work.resolve("home.html"), page));
        reject(() -> SiteBuild.offline(work.resolve("privacy.HTML"), page + ESSAY + "story"));
        reject(() -> SiteBuild.offline(work.resolve("bad'.html"), page + ESSAY + "story"));
        Path home = Files.writeString(work.resolve("home.html"), "existing");
        reject(() -> SiteBuild.offline(home, page + ESSAY + "story"));
        check(Files.readString(home).equals("existing"));
        reject(() -> SiteBuild.main(new String[]{"home", "data", "--unexpected"}));
    }

    private static void pageOnly(Path work) throws Exception {
        Path bridge = work.resolve("data/bridge.json");
        String generated = Files.readString(bridge);
        String original = generated.replaceFirst("[a-f0-9]{16}", "1234567890abcdef");
        String prefix = "<!doctype html>\n<script>\nconst catalog=";
        String suffix = "\n</script></html>";
        String rendered = prefix + original + suffix;
        String page = prefix + original + "\n" + PAGE.repeat(4) + suffix;
        String bundle = page + ESSAY + rendered;
        check(SiteBuild.matchingCatalogue(rendered, generated).equals(original));
        check(SiteBuild.matchingCatalogue(bundle, generated).equals(original));
        for (String bad : List.of("", page, bundle + ESSAY, page + ESSAY + prefix + generated + suffix,
                rendered + rendered, rendered.replace("</html>", ""), prefix + original + "</html>",
                prefix + "{}" + suffix, rendered.replace("1234567890abcdef", "bad"),
                rendered.replace("\"packed\":\"", "\"packed\":\"x"),
                rendered.replace("\"packed\":", "\"extra\":true,\"packed\":"))) {
            reject(() -> SiteBuild.matchingCatalogue(bad, generated));
        }
        Path source = work.resolve("snapshot.html"), output = work.resolve("paired.html");
        String[] args = {output.toString(), bridge.toString(), "--match-page", source.toString()};
        reject(() -> SiteBuild.main(new String[]{"out", "in", "--other", "source"}));
        Files.writeString(source, "x".repeat(8_388_609));
        reject(() -> SiteBuild.main(args));
        Files.writeString(source, rendered.replace("\"packed\":\"", "\"packed\":\"x"));
        reject(() -> SiteBuild.main(args));
        check(Files.notExists(output));
        Files.writeString(source, bundle.replace("<script>", "<script>oldCodeMustNotRun()"));
        SiteBuild.main(args);
        String result = Files.readString(output);
        check(SiteBuild.matchingCatalogue(result, generated).equals(original));
        check(!result.contains("oldCodeMustNotRun"));
        check(result.contains("Go to latest reply"));
        String[] documents = result.split(ESSAY, -1);
        check(!documents[1].contains("document.cookie"));
        String pageBody = documents[0];
        reject(() -> SiteBuild.checkStorage(pageBody + "document.cookie"));
        reject(() -> SiteBuild.checkStorage(pageBody.replace("Secure; SameSite=Lax", "SameSite=None")));
        reject(() -> SiteBuild.checkStorage(pageBody.replace("/* End recruitment banner */",
            "document.cookie='extra=1'\n/* End recruitment banner */")));
        reject(() -> SiteBuild.checkStorage(pageBody + "localStorage"));
        reject(() -> SiteBuild.checkStorage(pageBody + "sessionStorage"));
    }

    private static void catalogue() throws Exception {
        reject(() -> SiteBuild.catalogue("[]"));
        for (var row : List.of(Map.of(), Map.of("note", ""), Map.of("note", "x"),
                Map.of("note", "x", "url", "http://example.invalid")))
            reject(() -> SiteBuild.library(List.of(row)));
        var item = Map.of("note", "x", "url", "https://example.invalid", "id", "");
        check(SiteBuild.library(List.of(item)).equals(Map.of("entries", 1, "assets", 0, "links", 1)));
        reject(() -> SiteBuild.checkStatisticsSize("é".repeat(21_000), ""));
    }

    @SuppressWarnings("unchecked")
    private static Map<String,Object> object(Object value) { return (Map<String,Object>) value; }

    @SuppressWarnings("unchecked")
    private static List<Object> array(Object value) { return (List<Object>) value; }

    private static void statistics() throws Exception {
        var rows = array(Json.parse("[{\"a\":0},null,{\"b\":8,\"a\":3},{\"b\":null}]"));
        var table = SiteBuild.columns(rows);
        check(table.get("keys").equals(List.of("a","b")));
        check(table.get("rows").equals(Json.parse("[[0,null],null,[3,8],[null,null]]")));
        String source = Files.readString(Path.of("stats.json"));
        var snapshot = object(Json.parse(source));
        SiteBuild.validateStatistics(snapshot);
        SiteBuild.packStatistics(snapshot);
        var report = object(snapshot.get("report"));
        check(report.get("days").equals(List.of(1,7,30)));
        for (String key : List.of("chat","web"))
            check(array(object(report.get(key)).get("rows")).size()==3);
        var offline = object(Json.parse(source));
        offline.remove("report");
        SiteBuild.packStatistics(offline);
        check(!offline.containsKey("report"));
        for (String key : List.of("review","load")) check(offline.get(key).equals(snapshot.get(key)));
        for (String section : List.of("review", "load"))
            corrupt(source, data -> data.put(section, List.of()));
        for (var change : List.of(Map.of("receipts", -1), Map.of("scores", List.of()), Map.of("direct", -1000),
                Map.of("clean", -1), Map.of("clean", 99, "gaps", List.of(0)),
                Map.of("clean", 99, "gaps", List.of(101)), Map.of("ok", -1), Map.of("total", -1)))
            corrupt(source, data -> object(array(data.get("review")).getFirst()).putAll(change));
        for (var change : List.of(Map.of("seconds", -1), Map.of("sessions", -1), Map.of("bins", List.of()),
                Map.of("bins", List.of(-1,0,0,0,0)), Map.of("timed", -1), Map.of("cited", -1000)))
            corrupt(source, data -> object(array(data.get("load")).getFirst()).putAll(change));
        for (String key : List.of("passed", "retest"))
            corrupt(source, data -> object(data.get("hard")).put(key, -1));
        corrupt(source, data -> topics(data).clear());
        corrupt(source, data -> topics(data).add(topics(data).getFirst()));
        corrupt(source, data -> array(topics(data).getFirst()).add(0));
        for (int index : List.of(2, 3)) {
            for (int value : List.of(-1, 101)) corrupt(source, data -> array(topics(data).getFirst()).set(index, value));
        }
        for (int index : List.of(1, 2, 3)) {
            corrupt(source, data -> {
                var first = array(topics(data).getFirst());
                first.set(index, (int)first.get(index) + 1);
            });
        }
        for (String key : List.of("ratings", "reports"))
            corrupt(source, data -> object(data.get("feedback")).put(key, List.of()));
    }

    private static List<Object> topics(Map<String,Object> data) {
        return array(object(data.get("hard")).get("topics"));
    }

    private static void corrupt(String source, Consumer<Map<String,Object>> change) throws Exception {
        var data = object(Json.parse(source));
        change.accept(data);
        reject(() -> SiteBuild.validateStatistics(data));
    }

    public static void main(String[] args) throws Exception {
        markup();
        frame(Files.createDirectory(Path.of(args[0], "site-cases")));
        pageOnly(Path.of(args[0]));
        catalogue();
        statistics();
        System.out.println("PASS site markup, story links, offline paths, statistics and size limits");
    }
}
