import java.io.ByteArrayInputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.zip.InflaterInputStream;

/** Offline tests with the release guide and a synthetic site containing two independent documents. */
public final class TestAssemble {
    private static final String PAGE = "<!--GEE_PAGE-->";
    private static final String ESSAY = "<!--GEE_ESSAY-->";
    private static final String CATALOGUE = "\nconst catalog={\"version\":\"1234567890abcdef\"}\n";
    private static final String ICONS = "/* Shared new-tab icons */";
    private static final String STORY = "GEE_NONCE story GEE_NONCE" + CATALOGUE;
    private static final String BASE = String.join(PAGE, "GEE_NONCE", "home", "<div class=\"reader guide\">classic</div>",
            "sources", "<script nonce=\"GEE_NONCE\">" + CATALOGUE + ICONS + "</script>") + ESSAY + STORY;

    private static void check(boolean valid) {
        if (!valid) throw new AssertionError("V22 assembly check failed");
    }

    private static void reject(String page, byte[] guide) throws Exception {
        try {
            Assemble.assemble(page, guide);
            throw new AssertionError("Invalid package accepted");
        } catch (IllegalArgumentException expected) { /* fail closed */ }
    }

    public static void main(String[] args) throws Exception {
        byte[] guide = Files.readAllBytes(Path.of(args[0]));
        String result = Assemble.assemble(BASE, guide);
        check(result.equals(Assemble.assemble(BASE, guide)));
        check(result.endsWith(ESSAY + STORY) && result.split("GEE_NONCE", -1).length == 5);
        String[] panels = result.split(PAGE, -1);
        check(panels.length == 5 && panels[1].equals("home") && panels[3].equals("sources"));
        String marker = "<template id=\"geeRights21\">";
        check(panels[2].startsWith(marker) && panels[2].endsWith("</template>" + BASE.split(PAGE)[2]));
        String encoded = panels[2].substring(marker.length(), panels[2].indexOf("</template>"));
        check(encoded.length() <= 256 * 1024);
        String limit = "x".repeat(256 * 1024);
        Assemble.checkPacked(limit);
        try {
            Assemble.checkPacked(limit + "x");
            throw new AssertionError("Oversized packed guide accepted");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().equals("Guide exceeds the monitor budget"));
        }
        try (var input = new InflaterInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(encoded)))) {
            check(Arrays.equals(input.readAllBytes(), guide));
        }
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(guide));
        check(panels[4].contains("hash!=='" + digest + "'") && panels[4].contains("/rights?view=classic")
                && panels[4].contains("!location.search&&!location.hash") && panels[4].contains(CATALOGUE));
        reject(result, guide);
        check(panels[4].contains(CATALOGUE + "\n}\n" + ICONS));
        String legacy = Assemble.assemble(BASE.replace(ICONS, ""), guide);
        check(legacy.contains(CATALOGUE + "\n}\n</script>"));
        reject(BASE.replace(ICONS + "</script>", "</script>" + ICONS), guide);
        reject(BASE.replace(PAGE, ""), guide);
        reject(BASE.replace(ESSAY, ""), guide);
        reject(BASE.replace("GEE_NONCE", ""), guide);
        reject(BASE.replace("reader guide", "other"), guide);
        reject(BASE.replace("</script>", ""), guide);
        reject(BASE, new byte[512 * 1024 + 1]);
        reject(BASE.replace(ESSAY + STORY, "GEE_NONCE GEE_NONCE" + ESSAY + " "), guide);
        reject(BASE.replace(CATALOGUE, ""), guide);
        reject(BASE.replaceFirst("const catalog=", "const other="), guide);
        reject(BASE.replace(STORY, "GEE_NONCE story GEE_NONCE"), guide);
        reject(BASE.replace("home", CATALOGUE), guide);
        reject(BASE + CATALOGUE, guide);
        reject(BASE.replace("<script ", "<other "), guide);
        reject(BASE.replace("GEE_NONCE" + PAGE, PAGE)
                .replace("</script>", "<script nonce=\"GEE_NONCE\"></script>"), guide);
        reject(BASE.replace("</script>", "</script></script>"), guide);
        reject(BASE.replaceFirst("1234567890abcdef", "ffffffffffffffff"), guide);
        reject(BASE.replace("classic", "é".repeat(530_000)), guide);
        reject(BASE + "x".repeat(6_000_000), guide);
        byte[] modified = guide.clone();
        modified[0] ^= 1;
        reject(BASE, modified);

        Path folder = Files.createDirectory(Path.of(args[1], "V22 package"));
        Path input = Files.writeString(folder.resolve("base.html"), BASE);
        Path output = folder.resolve("new site.html");
        for (String[] bad : java.util.List.of(new String[0],
                new String[]{Files.write(folder.resolve("large"), new byte[512 * 1024 + 1]).toString(),
                        input.toString(), output.toString()})) {
            try {
                Assemble.main(bad);
                throw new AssertionError("Invalid input accepted");
            } catch (IllegalArgumentException expected) {
                check(Files.notExists(output));
            }
        }
        String[] command = { args[0], input.toString(), output.toString() };
        Assemble.main(command);
        check(Files.readString(output).equals(result));
        try {
            Assemble.main(command);
            throw new AssertionError("Overwrote an existing file");
        } catch (FileAlreadyExistsException expected) {
            check(Files.readString(output).equals(result) && Files.readString(input).equals(BASE));
        }
        System.out.println("PASS V22 guide integrity, classic fallback, catalogue pairing, size limits and write protection");
    }
}
