import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Inspect the latest private main release. A stage or publication request requires
 * two consistent reads of main, the successful push, its attempt and its artifact.
 * This launcher never changes repository or workflow permissions.
 */
final class Dispatch {
    static final String URL = "https://github.com/" + ReleaseSource.REPO + "/actions/workflows/" + ReleaseSource.PROMOTION;
    private static final int MAX_METADATA = 8 * 1024 * 1024;
    private static final long MAX_ARCHIVE = 128L * 1024 * 1024;
    private static final Set<String> SCOPES = Set.of("patient", "founder", "both", "kb");
    private static final Set<String> ACTIONS = Set.of("--check", "--offline", "--stage", "--publish");
    private static final String USAGE = """
            bash ci/dispatch.sh --scope patient|founder|both|kb [--check|--offline|--stage|--publish] [--sha SHA]
            --check reads release metadata and is the default. --offline performs no network calls.
            --stage requests staging without publication. --publish requires the reviewed full main SHA.
            Review the exact release and its media before approving publication. Keep Actions paused until authorized.
            """;

    @FunctionalInterface
    interface Command {
        String run(List<String> args, int timeoutSeconds, boolean sending) throws IOException, InterruptedException;
    }

    private static String execute(List<String> args, int timeout, boolean sending)
            throws IOException, InterruptedException {
        var builder = new ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().put("GH_PROMPT_DISABLED", "1");
        builder.environment().put("GH_NO_UPDATE_NOTIFIER", "1");
        builder.environment().put("GH_HOST", "github.com");
        if (sending) builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        Process child;
        try {
            child = builder.start();
        } catch (IOException unavailable) {
            throw new FileNotFoundException();
        }
        // Bound both the elapsed time and metadata bytes. Never print CLI output or credentials.
        var read = new FutureTask<>(() -> child.getInputStream().readNBytes(MAX_METADATA + 1));
        try {
            child.getOutputStream().close();
            Thread.startVirtualThread(read);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeout);
            byte[] bytes = read.get(timeout, TimeUnit.SECONDS);
            require(bytes.length <= MAX_METADATA, "Oversized metadata response.");
            if (!child.waitFor(deadline - System.nanoTime(), TimeUnit.NANOSECONDS) || child.exitValue() != 0) {
                throw new IOException();
            }
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (TimeoutException | ExecutionException error) {
            throw new IOException();
        } finally {
            if (child.isAlive()) child.destroyForcibly();
            read.cancel(true);
        }
    }

    private record Options(String scope, String action, String sha) {
        static Options parse(String[] args) {
            String scope = null, action = null, sha = null;
            var seen = new HashSet<String>();
            for (int i = 0; i < args.length; i++) {
                String[] parts = args[i].split("=", 2);
                String flag = parts[0];
                require(seen.add(flag), "Each argument may be supplied only once.");
                if (ACTIONS.contains(flag)) {
                    require(action == null && parts.length == 1, "Select exactly one release action.");
                    action = flag;
                } else {
                    require(flag.equals("--scope") || flag.equals("--sha"), "Unknown option.");
                    require(parts.length == 2 || i + 1 < args.length, "Missing option value.");
                    String value = parts.length == 2 ? parts[1] : args[++i];
                    if (flag.equals("--scope")) scope = value;
                    else sha = value;
                }
            }
            require(scope != null && SCOPES.contains(scope), "Specify a valid site scope.");
            require(sha == null || sha.matches("[0-9a-f]{40}"), "--sha needs the full lowercase GitHub commit SHA.");
            require(!"--publish".equals(action) || sha != null, "Review the release and media first, then supply --publish --sha SHA.");
            return new Options(scope, action == null ? "--check" : action, sha);
        }
    }

    private static final class Refused extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;
        Refused(String message) { super(message); }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new Refused(message);
    }

    private static Map<?, ?> object(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) throw new Refused("Invalid GitHub metadata.");
        return map;
    }

    private static long positive(Object value) {
        if ((value instanceof Integer || value instanceof Long) && ((Number) value).longValue() > 0) {
            return ((Number) value).longValue();
        }
        throw new Refused("Expected a positive integer in release metadata.");
    }

    private static Map<?, ?> only(Map<?, ?> result, String key, String message) {
        require(positive(result.get("total_count")) == 1, message);
        if (!(result.get(key) instanceof List<?> items) || items.size() != 1) throw new Refused(message);
        return object(items.getFirst());
    }

    private final Command gh;
    Dispatch(Command gh) { this.gh = gh; }

    private Map<?, ?> get(String path, int timeout) throws IOException, InterruptedException {
        String json = gh.run(List.of("gh", "api", "--hostname", "github.com", "--method", "GET",
                "repos/" + ReleaseSource.REPO + (path.isEmpty() ? "" : "/" + path)), timeout, false);
        return object(Json.parse(json));
    }

    private void checkSource() throws IOException, InterruptedException {
        var repo = get("", 30);
        require(ReleaseSource.matches(repo) && "main".equals(repo.get("default_branch")),
                "Unexpected repository, owner or default branch.");
        require(Boolean.TRUE.equals(repo.get("private")),
                "Release blocked. The website archive requires a private source repository.");
        for (String file : List.of(ReleaseSource.BUILD, ReleaseSource.PROMOTION)) {
            var workflow = get("actions/workflows/" + file, 30);
            require((ReleaseSource.WORKFLOWS + file).equals(workflow.get("path")) && "active".equals(workflow.get("state")),
                    "Release blocked. Expected an active workflow at " + file);
        }
    }

    private String tip() throws IOException, InterruptedException {
        var ref = get("git/ref/heads/main", 30);
        var commit = object(ref.get("object"));
        require("refs/heads/main".equals(ref.get("ref")) && "commit".equals(commit.get("type"))
                && commit.get("sha") instanceof String sha && sha.matches("[0-9a-f]{40}"), "Invalid main revision.");
        return (String) commit.get("sha");
    }

    private record Candidate(long run, long attempt, long artifact, String digest, long size) {}

    private Candidate candidate(String sha) throws IOException, InterruptedException {
        var listing = get("actions/workflows/" + ReleaseSource.BUILD + "/runs?branch=main&event=push&head_sha="
                          + sha + "&per_page=1", 180);
        long id = positive(only(listing, "workflow_runs", "Expected one push run for the current main revision.").get("id"));
        String base = "actions/runs/" + id;
        var run = get(base, 180);
        require(ReleaseSource.privateRun(run), "Unexpected private source repository.");
        require(positive(run.get("id")) == id && (ReleaseSource.WORKFLOWS + ReleaseSource.BUILD).equals(run.get("path"))
                && "push".equals(run.get("event")) && "main".equals(run.get("head_branch"))
                && sha.equals(run.get("head_sha")), "Expected the exact reviewed main push and workflow.");
        long attempt = positive(run.get("run_attempt"));
        require("completed".equals(run.get("status")) && "success".equals(run.get("conclusion")),
                "The full run must complete successfully.");
        String name = "verified-" + sha + "-" + attempt;
        var item = only(get(base + "/artifacts?name=" + name, 180), "artifacts",
                        "Expected one release artifact for this run attempt.");
        var source = object(item.get("workflow_run"));
        require(positive(source.get("id")) == id && positive(source.get("repository_id")) == ReleaseSource.ID
                && positive(source.get("head_repository_id")) == ReleaseSource.ID
                && "main".equals(source.get("head_branch")) && sha.equals(source.get("head_sha")),
                "Artifact does not belong to the requested push.");
        require(name.equals(item.get("name")) && Boolean.FALSE.equals(item.get("expired")), "Unexpected or expired artifact.");
        long size = positive(item.get("size_in_bytes"));
        require(size <= MAX_ARCHIVE && item.get("digest") instanceof String digest && digest.matches("sha256:[0-9a-f]{64}"),
                "Invalid archive size or missing SHA-256 digest.");
        return new Candidate(id, attempt, positive(item.get("id")), (String) item.get("digest"), size);
    }

    int run(String[] args, PrintStream out, PrintStream err) {
        if (List.of(args).contains("--help") || List.of(args).contains("-h")) {
            out.println(USAGE + URL);
            return 0;
        }
        Options options;
        try {
            options = Options.parse(args);
        } catch (Refused refused) {
            err.println(refused.getMessage());
            err.print(USAGE);
            return 2;
        }
        if (options.action.equals("--offline")) {
            out.println("Launcher syntax OK for " + options.scope + ". No network calls made.");
            return 0;
        }
        out.println(URL);
        boolean sending = false;
        try {
            checkSource();
            String sha = tip();
            require(options.sha == null || options.sha.equals(sha), "The requested SHA differs from current main.");
            Candidate release = candidate(sha);
            out.println(options.scope + " · main " + sha);
            out.println("Successful push run " + release.run + ", attempt " + release.attempt
                        + ", artifact " + release.artifact + ", " + release.digest);
            if (options.action.equals("--check")) {
                out.println("Read-only check complete. Review the package and media before requesting publication.");
                return 0;
            }
            checkSource();
            require(candidate(sha).equals(release) && tip().equals(sha),
                    "The run, artifact or branch changed. Review the new release first.");
            boolean publish = options.action.equals("--publish");
            String approval = publish ? "PUBLISH " + sha : "";
            sending = true;
            gh.run(List.of("gh", "workflow", "run", ReleaseSource.PROMOTION, "--repo", ReleaseSource.REPO, "--ref", "main",
                           "-f", "run_id=" + release.run, "-f", "scope=" + options.scope, "-f", "approval=" + approval),
                    45, true);
            out.println(publish ? "Publication requested." : "Staging requested without production approval.");
            out.println("Check the workflow for the final result.");
            return 0;
        } catch (FileNotFoundException missing) {
            err.println("GitHub CLI (gh) was not found. Open the workflow link above in your browser.");
        } catch (Refused refused) {
            err.println(refused.getMessage());
        } catch (IOException | InterruptedException | IllegalArgumentException failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            err.println(sending ? "Dispatch unconfirmed. Check GitHub Actions before retrying."
                    : "Unable to verify the release. Check gh authentication, access and run status.");
        }
        return 1;
    }

    public static void main(String[] args) {
        System.exit(new Dispatch(Dispatch::execute).run(args, System.out, System.err));
    }
}
