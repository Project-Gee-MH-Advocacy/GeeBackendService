public final class OutputsAwsGeeComRights21AssembleShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("outputs/AWS/gee-com/rights21/assemble.sh")) {
            String base = "outputs/AWS/gee-com/";
            f.copy(base + "ai/Json.java", base + "ai/Prompts.java", base + "ai/Stack.java",
                    base + "rights21/Assemble.java", base + "rights21/guide.html");
            String version = "\nconst catalog={\"version\":\"0123456789abcdef\"}\n";
            String story = "<!--GEE_ESSAY-->GEE_NONCE story GEE_NONCE" + version;
            String page = String.join("<!--GEE_PAGE-->", "GEE_NONCE", "home", "<div class=\"reader guide\">classic</div>",
                    "sources", "<script nonce=\"GEE_NONCE\">" + version + "</script>") + story;
            f.write("base page.html", page);
            f.run(0, "base page.html", "assembled.html");
            String html = f.read("assembled.html");
            f.contains(html, "<template id=\"geeRights21\">");
            f.contains(html, "</template><div class=\"reader guide\">classic</div>");
            f.contains(html, f.sha256(base + "rights21/guide.html"));
            f.same(story, html.substring(html.indexOf("<!--GEE_ESSAY-->")));
            f.same(page, f.read("base page.html"));
        }
    }
}
