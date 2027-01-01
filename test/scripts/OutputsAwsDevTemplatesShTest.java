public final class OutputsAwsDevTemplatesShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("outputs/AWS/dev/templates.sh")) {
            String dev = "outputs/AWS/dev/";
            f.copy("outputs/AWS/gee-com/ai/Json.java", dev + "DevTemplates.java", dev + "operations-template.json");
            String table = "project-g-synthetic-dev-Records-demo";
            String target = "new template.json";
            f.run(0, "operations", table, target);
            f.same(f.read(dev + "operations-template.json").replace("project-g-synthetic-dev-Records-DEVPLACEHOLDER", table),
                    f.read(target));
            f.contains(f.run(1, "operations", "shared", "rejected.json"), "Invalid DEV template or input");
            f.absent("rejected.json");
        }
    }
}
