public final class OutputsTestsServicesShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("outputs/tests/services.sh")) {
            f.copy("outputs/AWS/gee-com/ai/Json.java", "outputs/AWS/shared/Aws.java",
                    "outputs/AWS/prod/java", "outputs/AWS/prod/resources");
            String jar = "service runtime.jar";
            f.run(0, "package", jar);
            f.entries(jar, "FounderHandler.class", "PatientHandler.class", "Aws.class", "privacy.html");
            String digest = f.sha256(jar);
            f.run(2, "package", jar);
            f.same(digest, f.sha256(jar));
        }
    }
}
