public final class OutputsAwsGeeComDeployPlanShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("outputs/AWS/gee-com/deploy/plan.sh")) {
            String base = "outputs/AWS/gee-com/";
            f.copy(base + "ai/Json.java", base + "deploy/Plan.java", base + "deploy/Slots.java",
                    base + "deploy/RouterMigration.java");
            f.write("deployed.json", """
                    {"Parameters":{"CodeKey":{}},"Resources":{
                      "Probe":{"Properties":{"State":"DISABLED"}},
                      "Target":{"Properties":{"IntegrationUri":{"Fn::GetAtt":["Answer","Arn"]}}},
                      "Invoke":{"Properties":{"FunctionName":{"Ref":"Answer"}}},
                      "FindAnswer":{"Properties":{"Environment":{"Variables":{"GEE_REVISION":"0123456789abcdef"}}}},
                      "FactCheck":{"Properties":{"Environment":{"Variables":{"GEE_REVISION":"0123456789abcdef"}}}}
                    }}
                    """);
            String version = "const catalog={\"version\":\"0123456789abcdef\"}\n";
            f.write("page.html", version.repeat(2));
            String log = f.run(0, "drain", "deployed.json", "page.html", "new plan");
            f.contains(log, "Candidate logical ID: GreenAnswer   Template changed: false");
            f.same("[{\"ParameterKey\":\"CodeKey\",\"UsePreviousValue\":true}]", f.read("new plan/parameters.json"));
            f.contains(f.read("new plan/template.json"), "\"Fn::GetAtt\":[\"Answer\",\"Arn\"]");
            f.write("page.html", version + version.replace("0123", "abcd"));
            f.contains(f.run(1, "drain", "deployed.json", "page.html", "unsafe"), "Expected matching page and story versions");
            f.absent("unsafe");
        }
    }
}
