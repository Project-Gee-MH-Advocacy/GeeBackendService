import java.nio.file.Files;

public final class CiPublicContractSyncShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("ci/public-contract/sync.sh")) {
            Files.createDirectory(f.file("source"));
            Files.createDirectory(f.file("docs"));
            f.env.put("MODE", "regular");
            f.fake("git", """
                    echo "$*" >> calls
                    case "$3" in
                      fetch) [[ "$GIT_TERMINAL_PROMPT" == 0 ]] || exit 12 ;;
                      rev-parse) if [[ "$5" == FETCH_HEAD ]]; then echo "$2-head"; else echo same-blob; fi ;;
                      ls-tree)
                        if [[ "$4" == --name-only ]]; then echo 'documentation/contract/Gee-Operating-Contract.md'
                        elif [[ "$MODE" == symlink ]]; then echo '120000 blob linked'
                        else echo '100644 blob same-blob'; fi ;;
                      cat-file) printf '# Contract\\n\\nv 1.27\\n' ;;
                      *) exit 81 ;;
                    esac
                    """);
            f.fake("node", "echo \"$2 $3\" >> ../checked");
            f.contains(f.run(0), "Verified v 1.27 at docs docs-head. Identical Git blob same-blob.");
            f.same("--check source-head\n", f.read("checked"));
            f.contains(f.read("calls"), "-C docs ls-tree docs-head -- documentation/contract/Gee-Operating-Contract.md");
            f.env.put("MODE", "symlink");
            f.contains(f.run(1), "Expected a regular file at outputs/Gee-Operating-Contract.md");
            f.same("--check source-head\n", f.read("checked"));
            f.absent("docs/contract");
            f.absent("docs/documentation");
        }
    }
}
