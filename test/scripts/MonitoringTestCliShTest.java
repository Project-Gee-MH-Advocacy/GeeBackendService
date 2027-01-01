public final class MonitoringTestCliShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("monitoring/test-cli.sh")) {
            f.copy("monitoring/health.sh", "monitoring/canary.cjs", "monitoring/stack.cjs", "dev/tests/health.test.mjs");
            f.fake("aws", "echo forbidden > \"$HOME/outer-call\"; exit 92");
            String before = f.sha256("monitoring/health.sh");
            f.contains(f.run(0), "Health deployment and schedule verification passed with simulated AWS CLI.");
            f.same(before, f.sha256("monitoring/health.sh"));
            f.absent("../home/outer-call");
        }
    }
}
