import java.nio.file.Files;

public final class AgentBuildShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("agent/build.sh")) {
            f.copy("agent/.java-version");
            f.write("agent/scripts/rpc.sh", """
                    set -eu
                    [[ "$2" == 21 && "$3" == 2025-01-01T00:00:00Z ]] || exit 9
                    echo verified > "$1/GeeRpcFormat.jar"
                    """);
            String jar = "agent/build/GeeRpcFormat.jar";
            f.contains(f.run(0, "--rpc-only"), f.sha256(jar));
            f.same("verified\n", f.read(jar));
            f.absent("agent/build/agent.jar");
            f.absent("agent/build/GeeAgentBusinessLogicImpl.jar");
            f.write("agent/scripts/rpc.sh", "echo partial > \"$1/GeeRpcFormat.jar\"\nexit 17\n");
            f.run(17, "--rpc-only");
            f.same("verified\n", f.read(jar));
            try (var files = Files.list(f.file("agent/build"))) {
                f.same("[GeeRpcFormat.jar]", files.map(p -> p.getFileName().toString()).toList().toString());
            }
        }
    }
}
