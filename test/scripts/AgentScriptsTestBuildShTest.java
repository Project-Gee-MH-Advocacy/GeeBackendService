public final class AgentScriptsTestBuildShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("agent/scripts/test-build.sh")) {
            f.copy("agent/sources.lock", "agent/scripts/test-lock.sh", "agent/scripts/check-lock.sh",
                    "agent/scripts/prompts.sh", "agent/scripts/resolve.sh");
            f.fake("git", "exit 97");
            f.write("agent/build.sh", """
                    set -eu
                    mkdir -p build
                    echo fixture > build/LeakedTest.class
                    for jar in agent GeeAgentBusinessLogicImpl GeeRpcFormat; do
                      jar --create --file "build/$jar.jar" -C build LeakedTest.class
                    done
                    """);
            f.fake("jq", "echo 'class Fixtures { public static void main(String[] args) {} }'");
            String result = f.run(1);
            f.contains(result, "Six invalid locks rejected.");
            f.contains(result, "Unexpected development resources in first JAR");
        }
    }
}
