public final class CiPublicContractTestShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("ci/public-contract/test.sh")) {
            // Simulate an unsafe sync that accepts the very first unnumbered change.
            f.fake("git", """
                    [[ "$GIT_ALLOW_PROTOCOL" == file && "$GIT_CONFIG_NOSYSTEM" == 1 ]] || exit 63
                    case "$1" in
                      init) mkdir -p "$5" ;;
                      clone) mkdir -p "${!#}" ;;
                      -C)
                        case "$3" in
                          add|commit|remote|pull|push) ;;
                          show) cat editor/contract/Gee-Operating-Contract.md ;;
                          *) exit 64 ;;
                        esac ;;
                      *) exit 65 ;;
                    esac
                    """);
            f.fake("node", """
                    if [[ "$1" == -e ]]; then echo '{}'; else echo "${1##*/} $2" >> "$HOME/number"; fi
                    """);
            f.write("ci/public-contract/sync.sh", """
                    cat upstream/outputs/Gee-Operating-Contract.md >> "$HOME/seen"
                    echo 'Verified v 1.27 at docs test'
                    """);
            f.contains(f.run(1), "Unnumbered change leaked");
            f.same("test-number.cjs no-writes\n", f.read("../home/number"));
            String snapshots = f.read("../home/seen");
            f.contains(snapshots, "v 1.27\n\nOld lines");
            f.contains(snapshots, "# Gee Operating Contract v1.27\n\nNew lines. $HOME stays literal.");
        }
    }
}
