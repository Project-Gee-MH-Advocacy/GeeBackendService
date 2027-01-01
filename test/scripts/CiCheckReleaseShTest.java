public final class CiCheckReleaseShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("ci/check-release.sh")) {
            String pin = "a".repeat(40);
            String workflow = ".github/workflows/local-development.yml";
            StringBuilder jobs = new StringBuilder("ref: " + pin + "\n");
            for (String job : new String[]{"tests", "modules", "release"}) {
                jobs.append("    uses: Project-Gee-MH-Advocacy/GeeTestingPlatform/.github/workflows/")
                        .append(job).append(".yml@").append(pin).append("\n      tests_sha: ").append(pin).append('\n');
            }
            f.write(workflow, jobs + "run: bash ci/release.sh test\n");
            f.write(".github/workflows/production-preview.yml", "");
            f.write(".github/workflows/verify-package.yml", "");
            f.write("README.md", "git -C GeeTestingPlatform switch --detach " + pin + "\n");
            String commands = """
                    ci/release.sh test
                    ci/dispatch.sh --test
                    outputs/AWS/prod/publish.sh --offline
                    ci/production-preview.sh --test
                    outputs/AWS/prod/gateway/monitor.sh --test
                    outputs/tests/gee_contract/contract.sh unit
                    """;
            for (String line : commands.lines().toList()) {
                f.write(line.split(" ")[0], "echo \"$0 $*\" >> calls\n");
            }
            f.contains(f.run(0), "Release checks passed for GeeTestingPlatform " + pin);
            f.same(commands, f.read("calls"));
            f.write(workflow, jobs.toString().replace("modules.yml@" + pin, "modules.yml@main"));
            f.contains(f.run(1), "Mismatched modules workflow revision.");
            f.same(commands, f.read("calls"));
        }
    }
}
