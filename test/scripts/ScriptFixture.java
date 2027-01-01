import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipFile;

/** Each shell runs in a private checkout with an empty home and an allowlist of local tools. */
final class ScriptFixture implements AutoCloseable {
    final Map<String, String> env = new HashMap<>();
    private final Path base = Files.createTempDirectory("gee scripts ").toRealPath();
    private final Path root = Files.createDirectory(base.resolve("repo"));
    private final Path temp = Files.createDirectory(base.resolve("tmp"));
    private final String script;

    ScriptFixture(String script) throws IOException {
        this.script = script;
        Path bin = Files.createDirectory(base.resolve("bin"));
        String jdk = System.getProperty("java.home");
        env.put("HOME", Files.createDirectory(base.resolve("home")).toString());
        env.put("TMPDIR", temp.toString());
        env.put("JAVA_HOME", jdk);
        env.put("PATH", bin + ":" + jdk + "/bin");
        env.put("LANG", "en_US.UTF-8");
        env.put("AWS_EC2_METADATA_DISABLED", "true");
        env.put("AWS_CONFIG_FILE", "/dev/null");
        env.put("AWS_SHARED_CREDENTIALS_FILE", "/dev/null");
        for (String tool : List.of("awk", "bash", "cat", "chmod", "cmp", "cp", "cut", "dirname",
                "grep", "jq", "mkdir", "mktemp", "mv", "node", "openssl", "rm", "sed", "sh",
                "sha256sum", "shasum", "sort", "tail", "tar", "wc")) {
            for (String dir : System.getenv("PATH").split(":")) {
                Path command = Path.of(dir, tool);
                if (command.isAbsolute() && Files.isExecutable(command)) {
                    Files.createSymbolicLink(bin.resolve(tool), command);
                    break;
                }
            }
        }
        copy(script);
    }

    Path file(String path) {
        return root.resolve(path);
    }

    void copy(String... paths) throws IOException {
        for (var path : paths) {
            try (var files = Files.walk(Path.of(path))) {
                for (var source : files.toList()) {
                    if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) continue;
                    var target = root.resolve(source);
                    Files.createDirectories(target.getParent());
                    Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    void write(String path, String content) throws IOException {
        Files.createDirectories(file(path).getParent());
        Files.writeString(file(path), content);
    }

    String read(String path) throws IOException {
        return Files.readString(file(path));
    }

    void fake(String command, String body) throws IOException {
        Path target = base.resolve("bin").resolve(command);
        Files.deleteIfExists(target); // Unlink an allowed tool before substituting its double.
        Files.writeString(target, "#!/bin/bash\nset -eu\n" + body + "\n");
        if (!target.toFile().setExecutable(true, true)) throw new IOException("Cannot run " + target);
    }

    String run(int expected, String... args) throws IOException, InterruptedException {
        String shell = read(script).startsWith("#!/bin/sh\n") ? "/bin/sh" : "/bin/bash";
        var command = new ArrayList<>(List.of(shell, script));
        command.addAll(List.of(args));
        return execute(expected, command);
    }

    String source(String body) throws IOException, InterruptedException {
        return execute(0, List.of("/bin/bash", "-ec", "source \"$1\"\n" + body, "test", script));
    }

    private String execute(int expected, List<String> command) throws IOException, InterruptedException {
        Path output = base.resolve("output");
        var builder = new ProcessBuilder(command).directory(root.toFile())
                .redirectErrorStream(true).redirectOutput(output.toFile());
        builder.environment().clear();
        builder.environment().putAll(env);
        var process = builder.start();
        process.getOutputStream().close();
        try {
            if (!process.waitFor(90, TimeUnit.SECONDS)) throw new AssertionError("Timed out: " + command);
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        }
        String text = Files.readString(output);
        if (process.exitValue() != expected) {
            throw new AssertionError(command + " expected exit " + expected + ", got " + process.exitValue() + "\n" + text);
        }
        try (var files = Files.list(temp)) {
            var leftovers = files.toList();
            if (!leftovers.isEmpty()) throw new AssertionError("Leaked temporary files: " + leftovers);
        }
        return text;
    }

    void contains(String actual, String part) {
        if (!actual.contains(part)) throw new AssertionError("Missing " + part + " in " + actual);
    }

    void same(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    void absent(String path) {
        if (Files.exists(file(path), LinkOption.NOFOLLOW_LINKS)) throw new AssertionError("Unexpected " + path);
    }

    String sha256(String path) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file(path))));
    }

    void entries(String path, String... required) throws IOException {
        try (var archive = new ZipFile(file(path).toFile())) {
            for (var name : required) {
                if (archive.getEntry(name) == null) throw new AssertionError("Missing " + name + " in " + path);
            }
            for (var name : archive.stream().map(e -> e.getName()).toList()) {
                if (name.endsWith(".java") || name.endsWith("Test.class") || name.startsWith("Test")) {
                    throw new AssertionError("Development file in " + path + ": " + name);
                }
            }
        }
    }

    @Override public void close() throws IOException {
        try (var paths = Files.walk(base)) {
            for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }
}
