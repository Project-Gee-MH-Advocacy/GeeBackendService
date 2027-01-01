public final class DevTestsPersonalShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("dev/tests/personal.sh")) {
            f.copy("dev/personal/env.sh", "dev/personal/guard.mjs", "dev/personal/stack.sh",
                    "dev/template.json", "dev/simulator/index.js");
            f.fake("aws", "echo forbidden > \"$HOME/outer-call\"; exit 92");
            f.contains(f.run(0), "Personal sandbox checks passed with simulated AWS CLI.");
            f.absent("../home/outer-call");
        }
    }
}
