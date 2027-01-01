public final class OutputsAwsDevBundleShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("outputs/AWS/dev/bundle.sh")) {
            f.copy("outputs/AWS/gee-com/ai/Json.java", "outputs/AWS/shared/Aws.java", "outputs/AWS/dev/java",
                    "outputs/AWS/dev/WorkerBundle.java", "outputs/AWS/dev/mark.png", "outputs/AWS/dev/fixtures.json",
                    "outputs/AWS/dev/media", "outputs/tests/Fictional-Record.pdf", "outputs/tests/fictional");
            String zip = "worker bundle.zip";
            String key = f.run(0, zip).strip();
            f.same("build/" + f.sha256(zip) + ".zip", key);
            f.entries(zip, "Pipeline.class", "DevStore.class", "Speech.class", "fixtures.json",
                    "samples/note.txt", "samples/Fictional-Record.pdf", "media/manifest.json");
            f.contains(f.run(1, zip), "Unsafe bundle entry or invalid fixture");
            f.same(key, "build/" + f.sha256(zip) + ".zip");
        }
    }
}
