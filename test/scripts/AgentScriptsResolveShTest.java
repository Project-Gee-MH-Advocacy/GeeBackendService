import java.nio.file.Files;

public final class AgentScriptsResolveShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("agent/scripts/resolve.sh")) {
            String pin = "a".repeat(40);
            String name = "GeeTestingPlatform";
            f.env.put("GEE_SOURCES", f.file("local sources").toString());
            f.write("local sources/" + name + "/.git", "fixture");
            f.write("agent/src/sample", "pinned\n");
            Files.createDirectory(f.file("resolved"));
            f.fake("git", """
                    echo "$*" >> calls
                    case "$3" in
                      rev-parse) echo "$4" | grep -q -- '--verify' || exit 7
                                 printf '%.40s\\n' "$5" ;;
                      archive) tar -cf - "$6" ;;
                      *) exit 9 ;;
                    esac
                    """);
            f.write("pins", name + " main\n");
            f.contains(f.run(1, "pins", "resolved"), "Invalid dependency pin");
            f.absent("calls");
            f.absent("resolved/" + name);
            f.write("pins", name + " " + pin + "\n");
            f.contains(f.run(0, "pins", "resolved"), "Resolved " + name + " at " + pin);
            f.same("pinned\n", f.read("resolved/" + name + "/agent/src/sample"));
            String prefix = "-C " + f.file("local sources/" + name) + " ";
            f.same(prefix + "rev-parse --verify " + pin + "^{commit}\n" +
                    prefix + "archive --format=tar " + pin + " agent/src\n", f.read("calls"));
        }
    }
}
