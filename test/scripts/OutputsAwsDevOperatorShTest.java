public final class OutputsAwsDevOperatorShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("outputs/AWS/dev/operator.sh")) {
            // Substitute the operator itself so no service implementation can be reached.
            String dev = "outputs/AWS/dev";
            f.copy("outputs/AWS/shared/Aws.java", "outputs/AWS/gee-com/ai/Json.java");
            f.write(dev + "/java/DevCommand.java", """
                    public class DevCommand {
                        public static void main(String[] args) {
                            System.out.println(System.getProperty("gee.dev"));
                            System.out.println(System.getProperty("java.awt.headless"));
                            System.out.println(String.join("|", args));
                            System.exit(23);
                        }
                    }
                    """);
            f.same(f.file(dev) + "\ntrue\nintegration|fixture directory\n", f.run(23, "integration", "fixture directory"));
        }
    }
}
