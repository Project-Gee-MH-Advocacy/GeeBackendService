import java.io.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/** The only network operation here is a bounded GET through an authenticated GitHub CLI. */
final class FetchRelease extends ReleaseSupport {
    static final String WORKFLOW = ".github/workflows/local-development.yml";
    static final int MAX_ARCHIVE = 128*MIB, MAX_OUTPUT = 256*MIB;
    static final Set<String> FILES = Set.of("gee-contract-results.json", "gee-guidance-results.json",
            "identity-ready.yml", "identity-dev.yml", "workers.zip", "public.zip", "runtime.jar", PAGE, "gee-answer.json", "public-monitor.json");
    record Receipt(long artifact, long attempt, String digest) {}
    private record Run(long repo, long attempt) {}

    interface Source { byte[] get(String endpoint, int limit) throws Exception; }
    private final Source source;
    FetchRelease(Source source) { this.source = source; }

    static byte[] github(String endpoint, int limit) throws Exception {
        return download(command(endpoint).start(),limit);
    }
    static ProcessBuilder command(String endpoint) {
        var pb = new ProcessBuilder("gh", "api", "--hostname", "github.com", "--method", "GET",
                "repos/" + REPO + "/actions/" + endpoint).redirectError(ProcessBuilder.Redirect.DISCARD);
        pb.environment().put("GH_PROMPT_DISABLED", "1");
        pb.environment().put("GH_NO_UPDATE_NOTIFIER", "1");
        return pb;
    }
    static byte[] download(Process child, int limit) throws Exception {
        try {
            child.getOutputStream().close();
            try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var result = pool.submit(() -> {
                    try (var reader = child.getInputStream()) { return reader.readNBytes(limit + 1); }
                });
                try {
                    var bytes = result.get(180, TimeUnit.SECONDS);
                    require(bytes.length <= limit && child.waitFor(2, TimeUnit.SECONDS) && child.exitValue() == 0,
                            "GitHub download failed or exceeded its limit.");
                    return bytes;
                } finally { child.destroyForcibly(); }
            }
        } finally { child.destroyForcibly(); }
    }
    private Map<?,?> metadata(String endpoint) throws Exception {
        return object(Json.parse(text(source.get(endpoint, 8*MIB))));
    }
    private Run verifyRun(String sha, long id) throws Exception {
        var run = metadata("runs/" + id);
        var repo = object(run.get("repository"));
        long repoId = positive(repo.get("id"));
        require(REPO.equals(repo.get("full_name")) && Boolean.TRUE.equals(repo.get("private"))
                && positive(object(run.get("head_repository")).get("id")) == repoId, "Unexpected source repository.");
        require(positive(run.get("id")) == id && WORKFLOW.equals(run.get("path")) && "push".equals(run.get("event"))
                && "main".equals(run.get("head_branch")) && sha.equals(run.get("head_sha"))
                && "completed".equals(run.get("status")) && "success".equals(run.get("conclusion")),
                "Expected the exact completed, successful main push.");
        return new Run(repoId, positive(run.get("run_attempt")));
    }
    Receipt fetch(String sha, long id, Path output, Long required, String priorDigest) throws Exception {
        checkSha(sha);
        positive(id);
        if (required != null) positive(required);
        newFolder(output);
        var run = verifyRun(sha, id);
        String name = "verified-" + sha + "-" + run.attempt;
        var listing = metadata("runs/" + id + "/artifacts?name=" + name);
        var artifacts = list(listing.get("artifacts"));
        require(positive(listing.get("total_count")) == 1 && artifacts.size() == 1, "Expected a single artifact.");
        var item = object(artifacts.getFirst());
        var origin = object(item.get("workflow_run"));
        long artifact = positive(item.get("id"));
        require(positive(origin.get("id")) == id && positive(origin.get("repository_id")) == run.repo
                && positive(origin.get("head_repository_id")) == run.repo && "main".equals(origin.get("head_branch"))
                && sha.equals(origin.get("head_sha")) && name.equals(item.get("name")) && Boolean.FALSE.equals(item.get("expired"))
                && (required == null || artifact == required), "Unexpected or expired artifact.");
        String expected = string(item.get("digest"));
        checkDigest(expected);
        require(priorDigest.isEmpty() || expected.equals(priorDigest), "Artifact changed since the previous stage.");
        long size = positive(item.get("size_in_bytes"));
        require(size <= MAX_ARCHIVE, "Oversized release archive.");
        byte[] data = source.get("artifacts/" + artifact + "/zip", (int)size);
        require(data.length == size && expected.equals("sha256:" + digest(data)), "Archive size or SHA-256 mismatch.");
        var limits = FILES.stream().collect(Collectors.toMap(s -> s, s -> MAX_OUTPUT));
        var files = ReleaseArchive.unpack(data, limits, MAX_OUTPUT);
        require(run.equals(verifyRun(sha, id)), "The run changed during download.");
        save(output, files);
        return new Receipt(artifact, run.attempt, expected);
    }
}
