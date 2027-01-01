import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Every command, including the final workflow request, is an in-memory stub. */
final class TestDispatch {
    private static final String SHA = "a".repeat(40);
    private static final String OTHER = "b".repeat(40);
    private static final String REPO = "Project-Gee-MH-Advocacy/GeePrivateBackend";
    private static final long ID = 1519397221L;
    private static final String NAME = "verified-" + SHA + "-2";
    private static final String DIGEST = "sha256:" + "d".repeat(64);

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Launcher contract failed");
    }

    private static final class Fake implements Dispatch.Command {
        final Map<String, Object> repository = new HashMap<>(Map.of("full_name", REPO, "id", ID, "private", true));
        final Map<String, Object> run = new HashMap<>(Map.of(
                "id", 123, "head_sha", SHA, "run_attempt", 2, "path", ".github/workflows/local-development.yml",
                "event", "push", "status", "completed", "conclusion", "success", "head_branch", "main",
                "repository", repository, "head_repository", Map.of("id", ID)));
        final Map<String, Object> source = new HashMap<>(Map.of("id", 123, "head_branch", "main", "head_sha", SHA,
                "repository_id", ID, "head_repository_id", ID));
        final Map<String, Object> item = new HashMap<>(Map.of("name", NAME, "id", 85, "expired", false,
                "workflow_run", source, "size_in_bytes", 5000, "digest", DIGEST));
        final Map<String, Object> listing = new HashMap<>(Map.of("total_count", 1, "workflow_runs", List.of(Map.of("id", 123))));
        final List<List<String>> requests = new ArrayList<>();
        int calls, reads;
        String nextTip = SHA;
        Object firstRef = Map.of("ref","refs/heads/main","object",Map.of("type","commit","sha",SHA));
        String output;
        boolean missing, failure;
        Runnable changed = () -> {};

        @Override public String run(List<String> command, int timeout, boolean sending) throws IOException {
            calls++;
            if (missing) throw new FileNotFoundException();
            if (sending) {
                check(timeout == 45);
                requests.add(command);
                if (failure) throw new IOException("private marker");
                return "";
            }
            check(command.subList(0, 6).equals(List.of("gh", "api", "--hostname", "github.com", "--method", "GET")));
            String base = "repos/" + REPO + "/";
            check(command.size() == 7 && command.getLast().startsWith(base));
            String path = command.getLast().substring(base.length());
            if (path.equals("git/ref/heads/main")) {
                check(timeout == 30);
                if (reads++ == 0) return Json.stringify(firstRef);
                return Json.stringify(Map.of("ref", "refs/heads/main", "object", Map.of("type", "commit", "sha", nextTip)));
            }
            check(timeout == 180);
            if (path.equals("actions/workflows/local-development.yml/runs?branch=main&event=push&head_sha=" + SHA + "&per_page=1")) {
                if (calls == 5) changed.run();
                return Json.stringify(listing);
            }
            if (path.equals("actions/runs/123")) return Json.stringify(run);
            check(path.equals("actions/runs/123/artifacts?name=" + NAME));
            return Json.stringify(Map.of("artifacts", List.of(item), "total_count", 1));
        }

        int invoke(String... args) {
            var buffer = new ByteArrayOutputStream();
            try (var stream = new PrintStream(buffer)) {
                int result = new Dispatch(this).run(args, stream, stream);
                output = buffer.toString();
                return result;
            }
        }
    }

    private static void readOnly() {
        var f = new Fake();
        for (String help : List.of("-h", "--help"))
            check(f.invoke(help) == 0 && f.output.contains(Dispatch.URL) && f.output.contains("--offline"));
        check(f.invoke("--scope", "patient", "--offline") == 0 && f.calls == 0);
        check(f.invoke("--scope=patient") == 0 && f.output.contains(SHA));
        check(f.invoke("--scope", "patient", "--check", "--sha", SHA) == 0);
        check(f.calls == 8 && f.requests.isEmpty());
    }

    private static void explicit() {
        var f = new Fake();
        check(f.invoke("--scope", "kb", "--publish", "--sha", SHA) == 0);
        check(f.calls == 9 && f.requests.equals(List.of(List.of(
                "gh", "workflow", "run", "verify-package.yml", "--repo", REPO, "--ref", "main",
                "-f", "run_id=123", "-f", "scope=kb", "-f", "approval=PUBLISH " + SHA))));
        var stage = new Fake();
        check(stage.invoke("--scope", "both", "--stage") == 0);
        check(stage.calls == 9 && stage.requests.equals(List.of(List.of(
                "gh", "workflow", "run", "verify-package.yml", "--repo", REPO, "--ref", "main",
                "-f", "run_id=123", "-f", "scope=both", "-f", "approval="))));
    }

    private static void invalidOptions() {
        var f = new Fake();
        for (var input : List.of("--pub --sha " + SHA, "--publish", "--publish --sha aaaaaaaa",
                "--check --publish --sha " + SHA, "--stage --offline", "--scope founder", "--scope=patient",
                "--sha " + SHA + " --sha=" + SHA, "--publish --sha " + SHA + " --stage", "--local",
                "--export-ci", "--sha", "--check --check", "--publish=1", "--publish --sha " + SHA.toUpperCase())) {
            check(f.invoke(("--scope founder " + input).split(" ")) == 2);
        }
        check(f.invoke("--stage") == 2 && f.invoke("--scope=any") == 2);
        check(f.calls == 0);
    }

    private static void changes() {
        var stale = new Fake();
        check(stale.invoke("--scope", "patient", "--publish", "--sha", OTHER) == 1);
        check(stale.calls == 1 && stale.requests.isEmpty());
        var edits = List.<Consumer<Fake>>of(f -> f.nextTip = OTHER,
                f -> f.item.put("digest", "sha256:" + OTHER + "b".repeat(24)),
                f -> f.item.put("id", 86), f -> f.item.put("size_in_bytes", 5001));
        for (var edit : edits) {
            var f = new Fake();
            f.changed = () -> edit.accept(f);
            check(f.invoke("--scope", "patient", "--publish", "--sha", SHA) == 1);
            check(f.requests.isEmpty());
        }
    }

    private static void refuseWrongCandidate() {
        var edits = List.<Consumer<Fake>>of(f -> f.listing.put("total_count", 2),
                f -> f.firstRef = List.of(), f -> f.firstRef = Map.of("ref","wrong","object",Map.of()),
                f -> f.firstRef = Map.of("ref","refs/heads/main","object",Map.of("type","tag")),
                f -> f.firstRef = Map.of("ref","refs/heads/main","object",Map.of("type","commit","sha",1)),
                f -> f.firstRef = Map.of("ref","refs/heads/main","object",Map.of("type","commit","sha","abc")),
                f -> f.listing.put("workflow_runs", Map.of()), f -> f.listing.put("workflow_runs", List.of()),
                f -> f.run.put("id", 124), f -> f.run.put("head_repository", Map.of("id", 42)),
                f -> f.source.put("repository_id", 17), f -> f.item.put("digest","sha256:short"),
                f -> f.listing.put("workflow_runs", List.of(Map.of("id", true))),
                f -> f.run.put("status", "queued"), f -> f.run.put("conclusion", "failure"),
                f -> f.run.put("path", "other.yml"), f -> f.run.put("head_sha", OTHER),
                f -> f.run.put("head_branch", "other"), f -> f.run.put("event", "pull_request"),
                f -> f.run.put("run_attempt", 0), f -> f.repository.put("private", false),
                f -> f.repository.put("full_name", "untrusted/repo"), f -> f.repository.put("id", 99),
                f -> f.item.put("expired", true), f -> f.item.put("name", "verified-wrong"),
                f -> f.item.put("digest", null), f -> f.item.put("size_in_bytes", 128L * 1024 * 1024 + 1),
                f -> f.source.put("id", 321), f -> f.source.put("head_repository_id", 99),
                f -> f.source.put("head_sha", OTHER), f -> f.source.put("head_branch", "other"));
        for (var edit : edits) {
            var f = new Fake();
            edit.accept(f);
            check(f.invoke("--scope", "patient", "--stage") == 1 && f.requests.isEmpty());
        }
        var large = new Fake();
        large.item.put("id", 4_000_000_000L);
        check(large.invoke("--scope=both") == 0 && large.output.contains("artifact 4000000000,"));
    }

    private static void errors() {
        var absent = new Fake();
        absent.missing = true;
        check(absent.invoke("--scope", "patient") == 1 && absent.requests.isEmpty());
        check(absent.output.contains(Dispatch.URL) && absent.output.contains("GitHub CLI"));
        var unknown = new Fake();
        unknown.failure = true;
        check(unknown.invoke("--scope", "founder", "--publish", "--sha", SHA) == 1);
        check(unknown.requests.size() == 1 && unknown.output.contains("unconfirmed"));
        check(!unknown.output.contains("private marker"));
        var log = new ByteArrayOutputStream();
        try (var out = new PrintStream(log)) {
            var interrupted = new Dispatch((args, timeout, sending) -> { throw new InterruptedException(); });
            check(interrupted.run(new String[]{"--scope=patient"}, out, out) == 1);
            check(Thread.interrupted() && log.toString().contains("Unable to verify"));
        }
    }

    // A local Java child exercises process I/O without invoking a command-line client.
    static final class Child {
        public static void main(String[] args) throws InterruptedException {
            switch (args[0]) {
                case "ok" -> System.out.print(System.getenv("GH_HOST") + ":" + System.getenv("GH_PROMPT_DISABLED")
                        + ":" + System.getenv("GH_NO_UPDATE_NOTIFIER"));
                case "error" -> System.exit(7);
                case "large" -> System.out.writeBytes(new byte[8 * 1024 * 1024 + 1]);
                case "wait" -> { System.out.close(); Thread.sleep(30_000); }
                default -> throw new AssertionError();
            }
        }
    }

    private static List<String> child(String mode) {
        return List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), Child.class.getName(), mode);
    }

    private static void process() throws Exception {
        check(Dispatch.execute(child("ok"), 10, false).equals("github.com:1:1"));
        check(Dispatch.execute(child("ok"), 10, true).isEmpty());
        try {
            Dispatch.execute(List.of(Path.of(System.getProperty("java.home"), "missing-command").toString()), 1, false);
            throw new AssertionError("Missing CLI accepted");
        } catch (FileNotFoundException expected) { }
        try {
            Dispatch.execute(child("large"), 10, false);
            throw new AssertionError("Oversized output accepted");
        } catch (IllegalArgumentException expected) { check(expected.getMessage().contains("Oversized")); }
        for (String mode : List.of("error", "wait")) {
            try {
                Dispatch.execute(child(mode), 2, false);
                throw new AssertionError("Failed command accepted");
            } catch (IOException expected) { check(expected.getMessage() == null); }
        }
    }

    public static void main(String[] args) throws Exception {
        readOnly();
        explicit();
        invalidOptions();
        changes();
        refuseWrongCandidate();
        errors();
        process();
        System.out.println("PASS offline launcher, scope, explicit approval, metadata, branch changes and dispatch failures");
    }
}
