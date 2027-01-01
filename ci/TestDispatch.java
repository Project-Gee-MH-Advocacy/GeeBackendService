import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Every command, including the final workflow request, is an in-memory stub. */
final class TestDispatch {
    private static final String SHA = "a".repeat(40);
    private static final String OTHER = "b".repeat(40);
    private static final String REPO = "Project-Gee-MH-Advocacy/GeeBackendService";
    private static final long ID = 1520090859L;
    private static final String NAME = "verified-" + SHA + "-2";
    private static final String DIGEST = "sha256:" + "d".repeat(64);

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Launcher contract failed");
    }

    private static final class Fake implements Dispatch.Command {
        final Map<String, Object> repository = new HashMap<>(Map.of("full_name", REPO, "id", ID, "private", true,
                "owner", Map.of("id", 375974457), "default_branch", "main"));
        final Map<String, Object> current = new HashMap<>(repository);
        final Map<String, String> workflows = new HashMap<>(Map.of(
                "local-development.yml", "active", "verify-package.yml", "active"));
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
            String base = "repos/" + REPO;
            check(command.size() == 7);
            if (command.getLast().equals(base)) {
                check(timeout == 30);
                if (reads == 1) changed.run();
                return Json.stringify(current);
            }
            check(command.getLast().startsWith(base + "/"));
            String path = command.getLast().substring(base.length() + 1);
            for (var entry : workflows.entrySet()) {
                if (path.equals("actions/workflows/" + entry.getKey())) {
                    check(timeout == 30);
                    return Json.stringify(Map.of("path", ".github/workflows/" + entry.getKey(), "state", entry.getValue()));
                }
            }
            if (path.equals("git/ref/heads/main")) {
                check(timeout == 30);
                String tip = reads++ == 0 ? SHA : nextTip;
                return Json.stringify(Map.of("ref", "refs/heads/main", "object", Map.of("type", "commit", "sha", tip)));
            }
            check(timeout == 180);
            if (path.equals("actions/workflows/local-development.yml/runs?branch=main&event=push&head_sha=" + SHA + "&per_page=1")) {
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
        check(f.invoke("--scope", "patient", "--offline") == 0 && f.calls == 0);
        check(f.invoke("--scope=patient") == 0 && f.output.contains(SHA));
        check(f.invoke("--scope", "patient", "--check", "--sha", SHA) == 0);
        check(f.calls == 14 && f.requests.isEmpty());
    }

    private static void explicit() {
        var f = new Fake();
        check(f.invoke("--scope", "kb", "--publish", "--sha", SHA) == 0);
        check(f.calls == 15 && f.requests.equals(List.of(List.of(
                "gh", "workflow", "run", "verify-package.yml", "--repo", REPO, "--ref", "main",
                "-f", "run_id=123", "-f", "scope=kb", "-f", "approval=PUBLISH " + SHA))));
        var stage = new Fake();
        check(stage.invoke("--scope", "both", "--stage") == 0);
        check(stage.calls == 15 && stage.requests.equals(List.of(List.of(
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
        check(stale.calls == 4 && stale.requests.isEmpty());
        var edits = List.<Consumer<Fake>>of(f -> f.nextTip = OTHER,
                f -> f.current.put("private", false), f -> f.workflows.put("verify-package.yml", "disabled_manually"),
                f -> f.item.put("digest", "sha256:" + OTHER + "b".repeat(24)),
                f -> f.item.put("id", 86), f -> f.item.put("size_in_bytes", 5001));
        for (var edit : edits) {
            var f = new Fake();
            f.changed = () -> edit.accept(f);
            check(f.invoke("--scope", "patient", "--publish", "--sha", SHA) == 1);
            check(f.requests.isEmpty());
        }
    }

    private static void blockedSource() {
        for (var edit : List.<Consumer<Fake>>of(f -> f.current.put("id", 1519397221),
                f -> f.current.put("owner", Map.of("id", 1)), f -> f.current.remove("owner"),
                f -> f.current.put("default_branch", "production"), f -> f.current.put("private", false),
                f -> f.workflows.put("local-development.yml", "disabled_manually"),
                f -> f.workflows.put("verify-package.yml", "disabled_manually"))) {
            var f = new Fake();
            edit.accept(f);
            check(f.invoke("--scope", "patient", "--publish", "--sha", SHA) == 1);
            check(f.reads == 0 && f.requests.isEmpty());
        }
    }

    private static void refuseWrongCandidate() {
        var edits = List.<Consumer<Fake>>of(f -> f.listing.put("total_count", 2),
                f -> f.listing.put("workflow_runs", List.of(Map.of("id", true))),
                f -> f.run.put("status", "queued"), f -> f.run.put("conclusion", "failure"),
                f -> f.run.put("path", "other.yml"), f -> f.run.put("head_sha", OTHER),
                f -> f.run.put("head_branch", "other"), f -> f.run.put("event", "pull_request"),
                f -> f.run.put("run_attempt", 0), f -> f.repository.put("private", false),
                f -> f.repository.put("owner", Map.of("id", 1)), f -> f.run.put("head_repository", Map.of("id", 99)),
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
    }

    public static void main(String[] args) {
        readOnly();
        explicit();
        invalidOptions();
        blockedSource();
        changes();
        refuseWrongCandidate();
        errors();
        System.out.println("PASS offline launcher, scope, explicit approval, metadata, branch changes and dispatch failures");
    }
}
