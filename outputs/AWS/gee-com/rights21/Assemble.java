import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Add the reviewed V22 guide to one already-built website. No AWS access. */
public final class Assemble {
    private static final String GUIDE_SHA256 = "e8ed84ac1ebec873bb425b17c1c79815962b6b358c414fad95075220d4a931ea";
    private static final String PAGE = "<!--GEE_PAGE-->";
    private static final String ESSAY = "<!--GEE_ESSAY-->";
    private static final String SCRIPT = "<script nonce=\"GEE_NONCE\">";
    private static final String ICONS = "/* Shared new-tab icons */";
    private static final Pattern VERSION = Pattern.compile("(?m)^const catalog=\\{\"version\":\"([a-f0-9]{16})\"");

    // Keep the historical template id, deep links, nonce and classic fallback.
    private static final String LOADER = """
        if(location.pathname==='/rights'&&!location.search&&!location.hash&&window.DecompressionStream&&window.crypto?.subtle&&document.getElementById('geeRights21')){
        (async(nonce)=>{
        const binary=atob(document.getElementById('geeRights21').content.textContent)
        const bytes=await new Response(new Blob([Uint8Array.from(binary,c=>c.charCodeAt(0))]).stream().pipeThrough(new DecompressionStream('deflate'))).arrayBuffer()
        const hash=Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',bytes)),x=>x.toString(16).padStart(2,'0')).join('')
        if(hash!=='DIGEST21')throw Error('Unexpected guide')
        const page=new DOMParser().parseFromString(new TextDecoder().decode(bytes),'text/html')
        const source=page.querySelector('script')
        const run=document.createElement('script')
        run.nonce=nonce;run.textContent=source.textContent;source.remove()
        const styles=document.createElement('style')
        styles.nonce=nonce;styles.textContent=[...page.querySelectorAll('style')].map(e=>e.textContent).join('\\n')
        // Keep only the shared icon rules when replacing the classic reader's stylesheet.
        const icons=document.head.querySelector('style').textContent.split('/* Shared new-tab icons */')[1]
        if(icons)styles.textContent+=icons.split('/* End new-tab icons */')[0]
        document.head.querySelectorAll('style').forEach(e=>e.remove())
        document.head.append(styles)
        document.title=page.title
        document.body.replaceChildren(...page.body.childNodes)
        document.body.append(run)
        })(document.currentScript.nonce).catch(()=>location.replace('/rights?view=classic'))
        }else{
        """.replace("DIGEST21", GUIDE_SHA256);

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalArgumentException(message);
    }

    private static byte[] read(Path path, int limit) throws IOException {
        try (var in = Files.newInputStream(path)) {
            byte[] bytes = in.readNBytes(limit + 1);
            require(bytes.length <= limit, "Input exceeds size limit");
            return bytes;
        }
    }

    static void checkPacked(String packed) {
        require(packed.length() <= 256 * 1024, "Guide exceeds the monitor budget");
    }

    static String assemble(String original, byte[] guide) throws IOException, NoSuchAlgorithmException {
        require(guide.length <= 512 * 1024 && GUIDE_SHA256.equals(
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(guide))),
                "Expected the reviewed V22 guide");
        require(!original.contains("geeRights21") && original.split("GEE_NONCE", -1).length == 5,
                "Expected an unextended package with four nonce slots");
        String[] documents = original.split(ESSAY, -1);
        require(documents.length == 2 && !documents[1].isBlank(), "Expected one story");
        var versions = VERSION.matcher(original);
        require(versions.find() && versions.start() < documents[0].length(), "Missing page revision");
        String revision = versions.group(1);
        require(versions.find() && versions.start() > documents[0].length()
                && revision.equals(versions.group(1)) && !versions.find(), "Inconsistent story revision");

        String[] panels = documents[0].split(PAGE, -1);
        require(panels.length == 5 && panels[2].contains("class=\"reader guide\""), "Missing classic guide");
        String tail = panels[4];
        int start = tail.indexOf(SCRIPT);
        int end = tail.indexOf("</script>");
        require(start >= 0 && start == tail.lastIndexOf(SCRIPT) && end > start + SCRIPT.length()
                && end == tail.lastIndexOf("</script>"), "Unexpected page script");
        int body = start + SCRIPT.length();
        int icons = tail.indexOf(ICONS, body);
        // Older base pages keep all their scripts inside the classic branch.
        if (icons < 0) icons = end;
        require(icons <= end, "Shared link observer outside page script");
        panels[4] = tail.substring(0, body) + LOADER + tail.substring(body, icons) + "\n}\n" + tail.substring(icons);

        String packed = Stack.deflate(guide);
        checkPacked(packed);
        panels[2] = "<template id=\"geeRights21\">" + packed + "</template>" + panels[2];
        require((panels[0] + panels[2] + panels[4]).getBytes(UTF_8).length - packed.length() <= 1024 * 1024,
                "Classic reader exceeds the monitor budget");
        String result = String.join(PAGE, panels) + ESSAY + documents[1];
        require(result.getBytes(UTF_8).length < 6_000_000, "Package exceeds the page switch limit");
        return result;
    }

    public static void main(String[] args) throws Exception {
        require(args.length == 3, "Expected GUIDE BASE NEW_FILE");
        byte[] guide = read(Path.of(args[0]), 512 * 1024);
        byte[] base = read(Path.of(args[1]), 4_000_000);
        String original = UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(base)).toString();
        String result = assemble(original, guide);
        Files.writeString(Path.of(args[2]), result, UTF_8, StandardOpenOption.CREATE_NEW);
    }
}
