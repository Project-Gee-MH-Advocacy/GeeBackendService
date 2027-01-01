public final class CiProductionPreviewShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("ci/production-preview.sh")) {
            f.copy("ci/ProductionPreview.java", "ci/TestProductionPreview.java", "outputs/AWS/gee-com/ai/Json.java");
            f.contains(f.run(1), "Missing preview directory");
            f.contains(f.run(0, "--test"), "PASS preview download policy, isolated monitor and numeric reports (offline)");
            f.absent("production-preview.json");
        }
    }
}
