public final class OutputsAwsGeeComAiWorkersBuildShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("outputs/AWS/gee-com/ai/workers/build.sh")) {
            f.copy("outputs/AWS/gee-com/ai/workers");
            String jar = "offline workers.jar";
            String output = f.run(0, jar);
            f.contains(output, "PASS independent draft, review, follow-up and synthetic routes");
            f.contains(output, f.sha256(jar));
            f.entries(jar, "FactCheckHandler.class", "FindAnswerHandler.class", "worker.sha256");
            String digest = f.sha256(jar);
            f.contains(f.run(2, jar), "Choose a new output path.");
            f.same(digest, f.sha256(jar));
            f.contains(f.run(2, "--replay", "missing.json", "new.jar"), "Missing gateway replay data.");
            f.absent("new.jar");
        }
    }
}
