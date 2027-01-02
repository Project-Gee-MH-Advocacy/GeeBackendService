public final class OutputsAwsGeeComBuildShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("outputs/AWS/gee-com/build.sh")) {
            f.copy("outputs/AWS/gee-com/ai/Json.java", "outputs/AWS/prod", "outputs/AWS/practical.js",
                    "outputs/AWS/practical.css", "outputs/AWS/fact-checker.js", "outputs/AWS/fact-checker.css",
                    "outputs/AWS/chat-opening.js",
                    "outputs/AWS/evidence.json", "outputs/AWS/check-evidence.js", "outputs/index.html",
                    "outputs/Gee-Operating-Contract.md", "outputs/app.js", "outputs/Project-G.svg", "outputs/style.css",
                    "outputs/story-cover.jpg", "outputs/story-home.jpg", "outputs/story-wedding.jpg", "outputs/story-first-night.jpg",
                    "outputs/story-harbour.jpg", "outputs/story-flight.jpg", "outputs/story-mug.jpg", "outputs/story-care-team.jpg",
                    "outputs/rights-scenes.jpg", "outputs/rights-phone.jpg", "outputs/rights-forms.jpg",
                    "outputs/rights-advisor.jpg",
                    "outputs/form-signed.png", "outputs/form-admission.png");
            String target = "founder site.zip";
            f.run(0, "founder", target);
            f.entries(target, "index.html", "style.css", "Project-G.svg");
            String original = f.sha256(target);
            f.contains(f.run(2, "founder", target), "Choose a new output path.");
            f.same(original, f.sha256(target));
            f.contains(f.run(2, "patient"), "Usage:");
            f.contains(f.run(2, "patient", "out", "--match-page"), "Usage:");
            f.contains(f.run(2, "patient", "out", "--match-page", ""), "Usage:");
            f.contains(f.run(2, "patient", "out", "--offline", "source"), "Usage:");
            f.copy("outputs/AWS/gee-com");
            f.run(0, "patient", "starting page.html");
            String snapshot = f.read("starting page.html").replaceAll(
                    "const catalog=\\{\"version\":\"[a-f0-9]{16}\"", "const catalog={\"version\":\"0123456789abcdef\"");
            f.write("snapshot page.html", snapshot);
            String matched = f.run(0, "patient", "new page.html", "--match-page", "snapshot page.html");
            f.contains(matched, "Page uses existing gateway revision 0123456789abcdef");
            if (!snapshot.equals(f.read("new page.html"))) throw new AssertionError("Unexpected page changes");
            f.write("different.html", snapshot.replace("\"packed\":\"", "\"packed\":\"x"));
            f.contains(f.run(1, "patient", "bad.html", "--match-page", f.file("different.html").toString()),
                    "Public catalogue changed");
            f.absent("bad.html");
        }
    }
}
