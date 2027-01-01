public final class MonitoringHealthShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("monitoring/health.sh")) {
            f.fake("aws", """
                    echo "$* [$AWS_PAGER] $AWS_IGNORE_CONFIGURED_ENDPOINT_URLS" >> calls
                    echo '{"Account":"123456789012"}'
                    """);
            f.contains(f.run(1, "deploy"), "Unexpected AWS account.");
            f.contains(f.run(1, "verify"), "Unexpected AWS account.");
            f.same("--region ca-central-1 --output json sts get-caller-identity [] true\n".repeat(2), f.read("calls"));
        }
    }
}
