public final class CiDispatchShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("ci/dispatch.sh")) {
            f.copy("ci/Dispatch.java", "ci/TestDispatch.java", "outputs/AWS/gee-com/ai/Json.java");
            f.contains(f.run(0, "--test"), "PASS offline launcher, scope, explicit approval");
            f.contains(f.run(0, "--offline", "--scope", "patient"), "Launcher syntax OK for patient. No network calls made.");
        }
    }
}
