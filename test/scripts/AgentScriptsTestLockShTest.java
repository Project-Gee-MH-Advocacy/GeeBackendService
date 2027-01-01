public final class AgentScriptsTestLockShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("agent/scripts/test-lock.sh")) {
            f.copy("agent/sources.lock", "agent/scripts/check-lock.sh");
            String original = f.read("agent/sources.lock");
            f.contains(f.run(0), "Six invalid locks rejected.");
            f.same(original, f.read("agent/sources.lock"));
            f.write("agent/scripts/check-lock.sh", "exit 0\n");
            f.contains(f.run(1), "Accepted omission");
        }
    }
}
