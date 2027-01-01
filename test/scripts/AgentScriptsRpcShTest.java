import java.nio.file.Files;

public final class AgentScriptsRpcShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("agent/scripts/rpc.sh")) {
            f.copy("agent/GeeRpcFormat");
            // This script runs from the agent checkout and takes an absolute output directory.
            Files.move(f.file("agent/GeeRpcFormat"), f.file("GeeRpcFormat"));
            String work = Files.createDirectory(f.file("rpc build")).toString();
            f.contains(f.run(0, work, "21", "2025-01-01T00:00:00Z"), "GeeRpcFormat passed");
            f.entries("rpc build/GeeRpcFormat.jar", "com/projectgee/rpc/v1/RpcFormat.class",
                    "rpc/VERSION", "rpc/v1/asset.schema.json");
            String version = f.read("GeeRpcFormat/rpc/VERSION");
            f.write("GeeRpcFormat/rpc/VERSION", "2.0.0\n");
            String wrongVersion = Files.createDirectory(f.file("wrong version")).toString();
            f.contains(f.run(1, wrongVersion, "21", "2025-01-01T00:00:00Z"), "Expected RPC version");
            f.absent("wrong version/GeeRpcFormat.jar");
            f.write("GeeRpcFormat/rpc/VERSION", version);
            f.write("GeeRpcFormat/rpc/v1/asset.schema.json", "{\"$id\":\"unexpected\"}\n");
            String rejected = Files.createDirectory(f.file("rejected")).toString();
            f.run(1, rejected, "21", "2025-01-01T00:00:00Z");
            f.absent("rejected/GeeRpcFormat.jar");
        }
    }
}
