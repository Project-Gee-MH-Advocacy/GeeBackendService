import java.util.zip.ZipFile;

public final class CiReleaseShTest {
    public static void main(String[] args) throws Exception {
        try (var f = new ScriptFixture("ci/release.sh")) {
            f.copy("ci/release/ReleaseSupport.java", "ci/release/ReleaseCloud.java", "ci/release/PageSwitch.java",
                    "outputs/AWS/gee-com/ai/Json.java", "outputs/AWS/shared/Aws.java");
            String site = "outputs/AWS/gee-com/Site.yml";
            f.write(site, "Description: offline fixture\n");
            String jar = "page switch.jar";
            f.run(0, "package-switch", jar);
            f.entries(jar, "PageSwitch.class", "site.sha256");
            try (var zip = new ZipFile(f.file(jar).toFile())) {
                var digest = zip.getInputStream(zip.getEntry("site.sha256")).readAllBytes();
                f.same(f.sha256(site), new String(digest, java.nio.charset.StandardCharsets.US_ASCII).strip());
            }
            String original = f.sha256(jar);
            f.contains(f.run(2, "package-switch", jar), "package-switch NEW_JAR");
            f.same(original, f.sha256(jar));
        }
    }
}
