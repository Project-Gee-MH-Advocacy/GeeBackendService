public final class AgentScriptsCheckLockShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("agent/scripts/check-lock.sh")) {
            String path = "agent/sources.lock";
            f.copy(path);
            String lock = f.read(path);
            f.run(0, path);
            f.write(path, lock.replaceFirst("[a-f0-9]{40}", "main"));
            f.contains(f.run(1, path), "Invalid agent dependency list or revision");
            f.write(path, lock.stripTrailing());
            f.contains(f.run(1, path), "Incomplete dependency lock");
        }
    }
}
