public final class OutputsAwsProdPublishShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("outputs/AWS/prod/publish.sh")) {
            f.copy("ci/dispatch.sh", "ci/Dispatch.java", "outputs/AWS/gee-com/ai/Json.java");
            f.contains(f.run(0, "--offline"), "Launcher syntax OK for founder. No network calls made.");
            f.contains(f.run(2, "--offline", "--scope", "patient"), "Each argument may be supplied only once.");
        }
    }
}
