public final class OutputsAwsProdGatewayMonitorShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("outputs/AWS/prod/gateway/monitor.sh")) {
            f.copy("outputs/AWS/gee-com/ai/Json.java", "outputs/AWS/prod/gateway");
            f.contains(f.run(0, "--test"), "PASS public monitor counters, isolation, deployment inputs and inactive schedule");
            String template = f.run(0, "--stack");
            f.contains(template, "\"State\":\"DISABLED\"");
            f.contains(template, "GatewayMonitor monitor.cjs public-preview");
        }
    }
}
