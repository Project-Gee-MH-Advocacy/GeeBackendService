import java.nio.file.Files;
import java.nio.file.Path;

public final class EnableProjectGeeAdminCommandTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("Enable-Project-Gee-Admin.command")) {
            Path job = Path.of(f.env.get("HOME"), "Library/LaunchAgents/local.projectgee.owner-admin.plist");
            Files.createDirectories(job.getParent());
            f.write("untouched", "existing job\n");
            Files.createSymbolicLink(job, f.file("untouched"));
            // The launcher resets PATH. Define shell functions before it starts, including on Linux.
            f.write("mac-stubs", """
                    uname() { echo Darwin; }
                    id() { echo 501; }
                    launchctl() { echo forbidden > "$HOME/launchctl"; return 1; }
                    """);
            f.env.put("BASH_ENV", f.file("mac-stubs").toString());
            boolean root = Files.getAttribute(f.file("."), "unix:uid").equals(0);
            f.contains(f.run(1, "--remove"), root ? "without sudo" : "symbolic link. No changes made.");
            f.same(f.file("untouched").toString(), Files.readSymbolicLink(job).toString());
            f.same("existing job\n", f.read("untouched"));
            f.absent("../home/launchctl");
        }
    }
}
