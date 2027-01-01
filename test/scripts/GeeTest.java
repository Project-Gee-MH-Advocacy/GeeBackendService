public final class GeeTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("gee")) {
            f.copy("dev/personal/env.sh");
            f.write("dev/snapshot/web/fixtures/sample", "synthetic");
            f.env.put("GEE_FUNCTION_ARN", "stale");
            f.env.put("AWS_PROFILE", "untrusted");
            f.fake("node", """
                    if [[ "$1" == -e ]]; then exit 0; fi
                    set +u
                    printf '%s\\n' "$*" "$GEE_TESTING_PLATFORM" "$GEE_FUNCTION_ARN" "$AWS_PROFILE" > launched
                    """);
            f.contains(f.run(2, "local", "--publish"), "Only --smoke is supported.");
            f.absent("launched");
            f.run(0, "local", "--smoke");
            f.same("dev/main.mjs local --smoke\n" + f.file("dev/snapshot") + "\n\n\n", f.read("launched"));
            f.contains(f.run(2, "browser"), "Place GeeTestingPlatform beside this repository");
        }
    }
}
