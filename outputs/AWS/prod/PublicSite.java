import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Offline build of the guest sign-in and rights guide. Run from outputs/AWS/gee-com. */
public final class PublicSite {
    private static final Path AWS = Path.of("..").toAbsolutePath().normalize();
    private static final Path ROOT = AWS.getParent();
    private static final Path PROD = AWS.resolve("prod");
    private static final String GUIDE = "https://www2.gov.bc.ca/assets/gov/health/managing-your-health/mental-health-substance-use/one_pager_involuntary_patients_all_ages_print_readypdf.pdf";
    private static final String GUIDE_STYLES = "/* Illustrated patient guide */";
    private static final String LAUNCH = "<button class=\"gee-launch\" type=\"button\" disabled>";
    private static final String STORY = "<template id=\"myStory\">";
    private static final List<String> PHOTOS = List.of("story-cover.jpg", "story-home.jpg", "story-wedding.jpg", "story-first-night.jpg",
        "story-harbour.jpg", "story-flight.jpg", "story-mug.jpg", "story-care-team.jpg", "form-signed.png", "form-admission.png");

    private static void require(boolean ok, String description) {
        if (!ok) throw new IllegalArgumentException(description);
    }

    private static String read(Path file) {
        try { return Files.readString(file); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }

    private static String checked(String text, String forbidden) {
        require(!text.toLowerCase(Locale.ROOT).contains(forbidden), "Unexpected markup " + forbidden);
        return text;
    }

    private static String digest(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static String pinned(String file, String sha256) {
        try {
            byte[] data = Files.readAllBytes(AWS.resolve(file));
            require(digest(data).equals(sha256), "Review source edition before changing " + file);
            return new String(data, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static int locate(String text, String token, int start) {
        int index = text.indexOf(token, start);
        require(index >= 0, "Missing section " + token);
        return index;
    }

    private static String between(String text, String start, String end) {
        int from = locate(text, start, 0) + start.length();
        return text.substring(from, locate(text, end, from));
    }

    private static int count(String text, String token) {
        int matches = 0;
        for (int at = 0; (at = text.indexOf(token, at)) >= 0; at += token.length()) matches++;
        return matches;
    }

    private static String replaceOne(String text, String token, String value) {
        require(count(text, token) == 1, "Expected one insertion point");
        return text.replace(token, value);
    }

    static String removeSection(String text, String start, String end) {
        require(count(text, start) == 1 && count(text, end) == 1, "Missing or duplicated private section");
        int from = text.indexOf(start);
        return text.substring(0, from) + text.substring(locate(text, end, from) + end.length());
    }

    static final String FACT_CHECKER_JS = checked(read(AWS.resolve("fact-checker.js")), "</script");
    static final String CHAT_OPENING_JS = checked(read(AWS.resolve("chat-opening.js")), "</script");
    static final String FACT_CHECKER_CSS = checked(read(AWS.resolve("fact-checker.css")), "</style");
    static final String PRACTICAL_CSS = checked(read(AWS.resolve("practical.css")), "</style");
    static final String ADMIN_CSS = PRACTICAL_CSS + checked(read(PROD.resolve("admin.css")), "</style");

    static String practicalScript() {
        return checked(pinned("practical.js", "9a5bc0d110b5d9437605f24f23510244db3e26b9fee3950f9e79c9ee69966565"), "</script");
    }

    // Deliberate navigation only. No probe, return URL, or credentials on either public host.
    static String adminFooter(String page) {
        String end = "</small></span></footer>";
        String releaseUid = "a6f2776f-b27f-4180-ab54-d1e2b8e8e45c";
        String link = "<span class=\"release-meta\"><code>v" + releaseUid.substring(releaseUid.length()-7) + "</code>"
            + "<a class=\"mac-admin\" href=\"http://127.0.0.1:46921/admin#prod-telemetry\" "
            + "target=\"_blank\" rel=\"noopener noreferrer\" referrerpolicy=\"no-referrer\">Admin Login</a></span>";
        return replaceOne(page, end, link + end);
    }

    private static String image(String filename, int limit) throws IOException {
        return encodeImage(filename, Files.readAllBytes(ROOT.resolve(filename)), limit);
    }

    static String encodeImage(String filename, byte[] photo, int limit) {
        boolean png = filename.endsWith(".png");
        byte[] magic = HexFormat.of().parseHex(png ? "89504e470d0a1a0a" : "ffd8ff");
        require(photo.length <= limit && photo.length >= magic.length
            && Arrays.equals(photo, 0, magic.length, magic, 0, magic.length), "Unexpected image " + filename);
        return (png ? "data:image/png;base64," : "data:image/jpeg;base64,") + Base64.getEncoder().encodeToString(photo);
    }

    static String publicStory() throws IOException {
        String story = between(read(ROOT.resolve("index.html")), STORY, "</template>");
        checkMarkup(story, false);
        for (String file : PHOTOS) {
            story = replaceOne(story, "src=\"/" + file + "\"", "src=\"" + image(file, 500_000) + "\"");
        }
        return story;
    }

    private static final Set<String> SECTIONS = Set.of("/rights/why-gee", "/rights/operating-contract",
        "/rights/data-sources", "/rights/privacy");
    private static final Set<String> RESOURCES = Set.of("#shape", "/my-story", "/landing",
        "/style.css", "/Project-G.svg", "https://aws.amazon.com/bedrock/", GUIDE);
    private static final Set<String> STORY_LINKS = Set.of(
        "https://www.psychiatry.org/getmedia/fd3dfaad-d409-4e94-8605-0350adec5b91/APA-DSM5TR-PersistentDepressive.pdf",
        "https://www.pilotmd.ca/wp-content/uploads/2023/07/DEPRESSION-AND-ANTIDEPRESSANT-MEDICATIONS.pdf#page=5",
        "https://www.cbc.ca/news/canada/british-columbia/plane-crash-mission-bc-1.5665679",
        "https://tc.canada.ca/en/aviation/medical-fitness-aviation/apply-manage-aviation-medical-certificate/medical-certificate-categories",
        "https://988.ca/?oai_link_source=model_response_hotline", "tel:988?oai_link_source=model_response_hotline",
        "sms:988?oai_link_source=model_response_hotline",
        "https://projectgee.com/my-story#original-messages", "https://projectgee.com/my-story#original-email",
        "mailto:icareaboutyou@projectgee.com", "https://github.com/Project-Gee-MH-Advocacy");
    private static final Pattern GUIDE_LINK = Pattern.compile("https://[a-z0-9.-]+/[^\\s]*|tel:\\+1[0-9]{10}|mailto:[a-zA-Z0-9.@-]+");
    private static final Pattern TAG = Pattern.compile("<([a-zA-Z][a-zA-Z0-9:-]*)");
    private static final Pattern ATTR = Pattern.compile(
        "([a-zA-Z_:][a-zA-Z0-9_.:-]*)(?:\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'=<>`]+)))?");

    private static void checkTag(String tag, Map<String,String> attrs, boolean book) {
        require(!Set.of("script", "iframe", "embed", "object", "base", "style").contains(tag), "Unexpected " + tag);
        if (book) require(!Set.of("template", "form", "input", "meta", "link").contains(tag), "Unexpected guide tag " + tag);
        if (tag.equals("form")) require("post".equals(attrs.get("method")) && "/rights".equals(attrs.get("action")), "Unexpected form");
        if (tag.equals("input")) {
            boolean local = !attrs.containsKey("name") && ("nickname".equals(attrs.get("id")) || "remember-name".equals(attrs.get("class")));
            require(local || Set.of("nickname", "rights", "waiver", "role").contains(attrs.getOrDefault("name", "")), "Unexpected input");
        }
        if (book && tag.equals("a")) require(attrs.containsKey("href"), "Guide link without destination");
        for (var entry : attrs.entrySet()) {
            String key = entry.getKey(), value = entry.getValue();
            require(!key.startsWith("on") && !Set.of("srcset", "srcdoc", "xlink:href", "formaction").contains(key), "Unexpected attribute " + key);
            if (!key.equals("href") && !key.equals("src")) continue;
            if (tag.equals("a") && key.equals("href")) {
                if (book) {
                    require(SECTIONS.contains(value) || GUIDE_LINK.matcher(value).matches(), "Unexpected guide link");
                    continue;
                }
                if (STORY_LINKS.contains(value)) continue;
            }
            require(RESOURCES.contains(value) || SECTIONS.contains(value) || value.startsWith("/") && PHOTOS.contains(value.substring(1)),
                "Unexpected resource " + key);
        }
    }

    // Accept only the limited HTML and SVG syntax used by the reviewed templates.
    // Reject ambiguous markup, duplicate attributes and event handlers before inserting any script.
    static void checkMarkup(String html, boolean book) {
        checkMarkup(html, book, null);
    }

    static void checkMarkup(String html, boolean book, String backLink) {
        int pos = 0;
        while ((pos = html.indexOf('<', pos)) >= 0) {
            if (html.startsWith("<!--", pos)) {
                int end = locate(html, "-->", pos+4);
                require(!html.substring(pos+4, end).contains("<"), "Nested markup in comment");
                pos = end + 3;
                continue;
            }
            if (html.startsWith("<!doctype html>", pos)) { pos += 15; continue; }
            if (html.startsWith("</", pos)) {
                int end = locate(html, ">", pos+2);
                require(html.substring(pos+2, end).matches("[a-zA-Z][a-zA-Z0-9:-]*\\s*"), "Invalid closing tag");
                pos = end+1;
                continue;
            }
            Matcher start = TAG.matcher(html).region(pos, html.length());
            require(start.lookingAt(), "Invalid element at " + pos);
            String name = start.group(1).toLowerCase(Locale.ROOT);
            pos = start.end();
            var attrs = new HashMap<String,String>();
            while (true) {
                int before = pos;
                while (pos < html.length() && " \t\r\n\f".indexOf(html.charAt(pos)) >= 0) pos++;
                if (html.startsWith("/>", pos)) { pos += 2; break; }
                if (html.startsWith(">", pos)) { pos++; break; }
                Matcher attr = ATTR.matcher(html).region(pos, html.length());
                require(pos > before && attr.lookingAt(), "Malformed " + name + " at " + pos);
                String key = attr.group(1).toLowerCase(Locale.ROOT);
                String value = Objects.requireNonNullElse(attr.group(2), Objects.requireNonNullElse(attr.group(3),
                    Objects.requireNonNullElse(attr.group(4), "")));
                require(attrs.putIfAbsent(key, value) == null, "Repeated attribute " + key);
                pos = attr.end();
            }
            if (backLink != null) {
                require(Set.of("section", "a", "svg", "path", "div", "small", "h3", "em", "time",
                    "p", "b", "i", "span", "strong", "br").contains(name), "Unexpected story record tag");
                if (name.equals("a")) require(backLink.equals(attrs.remove("href")), "Invalid story link");
                require(Collections.disjoint(attrs.keySet(), Set.of("href", "src", "style")), "Invalid story attribute");
            }
            checkTag(name, attrs, book);
        }
    }

    static String newTabIcons(String app) {
        return checked(between(app, "/* Shared new-tab icons */", "/* End new-tab icons */"), "</script");
    }

    private static String enablePreview(String markup) {
        return replaceOne(markup, LAUNCH, "<button class=\"gee-launch\" type=\"button\">")
            .replace("AI Powered Chat Bot", "Ask about your rights in B.C. Gee drafts an answer and checks it against public sources."
                + "<span class=\"gee-mode\">Opens ProjectGee.com in a new tab</span>")
            .replace(">Coming Soon</span>", " data-new-tab>Gee AI</span>");
    }

    // Keep the established whitespace in the signed site payload.
    private static String evidenceJson(Object value) {
        if (value instanceof Map<?,?> fields) {
            var out = new StringJoiner(", ", "{", "}");
            fields.forEach((key, data) -> out.add(Json.stringify(key) + ": " + evidenceJson(data)));
            return out.toString();
        }
        if (value instanceof List<?> items) {
            var out = new StringJoiner(", ", "[", "]");
            for (var item : items) out.add(evidenceJson(item));
            return out.toString();
        }
        return Json.stringify(value);
    }

    private static String previewScript() {
        String evidence = pinned("evidence.json", "47511d4cd214074bb587df211ff209a628e4991ca0a8ff491502a2e7203f534c");
        String policy = pinned("check-evidence.js", "7dc70e1c661ea968c0bc7a254e27ce2f5c25ce71f3d888e654c9a35c43bda8b9");
        // The guest guide uses four public topics. Exclude patient-only checks from this route.
        Map<?,?> approved = (Map<?,?>) Json.parse(evidence);
        var subset = new LinkedHashMap<String,Object>();
        for (String key : List.of("notice", "advisor", "panel", "form")) subset.put(key, Objects.requireNonNull(approved.get(key)));
        String checker = replaceOne(policy, "__APPROVED_PUBLIC_EVIDENCE__", evidenceJson(subset));
        for (String group : List.of("claims", "admission", "opinion", "directory")) {
            checker = removeSection(checker, "// Patient " + group + " only", "// End patient " + group);
        }
        String js = checker + "\n;" + FACT_CHECKER_JS + "\n;" + CHAT_OPENING_JS + "\n;" + practicalScript() + ";"
            + "document.addEventListener('DOMContentLoaded',()=>{\n const chapters=document.querySelectorAll('.book-pages > details.chapter')\n"
            + " if(chapters.length===6&&location.pathname==='/rights')geePractical.guide(chapters,true)\n})\n;"
            + read(PROD.resolve("gee-preview.js"));
        return "(function(){" + checked(js, "</script") + "})();\n";
    }

    static void checkGuide(String book) {
        require(!book.contains("${") && !book.contains("Gabriel says") && count(book, "class=\"rights-warning\"") == 9,
            "Unexpected guide content");
    }

    static String publicStyles(String css) {
        if (css.contains("\n/* Owner activity */")) css = removeSection(css, "\n/* Owner activity */", "/* End owner activity */\n");
        return css;
    }

    private static String guestBook(String app, String notice, String styles, String preview) throws IOException {
        String start = "<section class=\"advocacy guest-home book\">";
        String book = start + between(app, start, "`");
        String account = "<div class=\"personal-account\">";
        book = replaceOne(book, account + between(book, account, "</div>") + "</div>", "");
        String warning = between(app, "const rightsWarning=`", "`");
        String origin = between(app, "function geeOrigin(){\n return `", "`");
        book = book.replace("${geeOrigin()}", origin).replace("${notice}", notice).replace("${rightsWarning}", warning);
        checkGuide(book);
        book = enablePreview(book).replace("<a href=\"/rights/", "<a target=\"_blank\" rel=\"noopener noreferrer\" href=\"/rights/");
        checkMarkup(book, true);

        // Exclude local Activity styles and location controls from the public guide.
        String css = publicStyles(styles.substring(locate(styles, GUIDE_STYLES, 0) + GUIDE_STYLES.length()));
        for (String name : List.of("scenes", "phone", "forms", "advisor")) {
            String file = "rights-" + name + ".jpg";
            css = css.replace("url(/" + file + ")", "url(" + image(file, Integer.MAX_VALUE) + ")");
        }
        checkStyles(css.replace("url(data:image/jpeg;base64,", ""));
        String setup = "function setupRightsBook(book){";
        int from = locate(app, setup, 0);
        int end = locate(app, "\n}\n", from);
        String js = preview + app.substring(from, end).stripTrailing() + "\n}\n"
            + "document.addEventListener(\"DOMContentLoaded\",()=>setupRightsBook(document.querySelector(\".book\")))";
        return "<template id=\"rightsGuide\"><style nonce=\"BOOK_NONCE\">" + css + PRACTICAL_CSS + FACT_CHECKER_CSS
            + "</style>" + book + "<script nonce=\"BOOK_NONCE\">" + checked(js, "</script") + "</script></template>";
    }

    private static void checkStyles(String css) {
        checked(css, "url(");
        checked(css, "@import");
        checked(css, "</style");
    }

    // The contract host shares two inline story icons. Keep rejecting every other URL.
    private static void checkEntryStyles(String css) {
        var approved = Set.of(
            "e69d5cea88f5c1251480418b3a7d87bde13b5cd8409d1179e5ce92926ed7104b", // message
            "112478bffc082a77ae783cb7ac079b2da8de86299cebae78b0b12779adc47c16"  // envelope
        );
        var masks = Pattern.compile("mask(?:-image)?:url\\(data:image/svg\\+xml;base64,([A-Za-z0-9+/]+=*)\\)").matcher(css);
        checkStyles(masks.replaceAll(match -> {
            byte[] svg = Base64.getDecoder().decode(match.group(1));
            require(approved.contains(digest(svg)), "Unreviewed story icon");
            return "";
        }));
    }

    private static String tile(int i, List<?> pictures, List<?> labels) {
        String role = i == 3 ? "Involuntarily Committed Patient" : (String) labels.get(i);
        String path = (String) pictures.get(i);
        require(path.matches("[A-Za-z0-9., -]+") && role.matches("[A-Za-z ]+"), "Expected static role labels");
        return "<label><input type=\"radio\" name=\"role\" value=\"" + i + "\" " + (i == 3 ? "checked" : "")
            + " required><span><svg aria-hidden=\"true\" viewBox=\"0 0 48 48\"><path d=\"" + path
            + "\"/></svg><b>" + role + "</b></span></label>";
    }

    static String privateRoles(List<?> pictures, List<?> labels) {
        require(pictures.size() == 4 && labels.size() == 3, "Unexpected roles");
        return tile(0, pictures, labels) + tile(1, pictures, labels) + tile(2, pictures, labels);
    }

    private static String guestPage(String html, String app, String story, String reflection, String scene, String notice) {
        String header = "<header" + between(html, "<header", "</header>").replace("/landing#my-story", "/my-story") + "</header>";
        String footer = between(html, "<footer>", "</footer>");
        String aside = "<aside class=\"crisis-help\"";
        String support = aside + between(footer, aside, "</aside>") + "</aside>";
        String copyright = "<span>" + between(footer, "<span>", "</span>") + "</span>";
        String launch = enablePreview(LAUNCH + between(app, LAUNCH, "</button>") + "</button>");
        // Parse the two literal arrays as data. Never evaluate the application.
        List<?> pictures = (List<?>)Json.parse(between(app, "const pictures=", "const legalFields=").replace('\'', '"'));
        List<?> labels = (List<?>)Json.parse(between(app, "const roleLabels=", "\n").replace('\'', '"'));
        String roles = privateRoles(pictures, labels);
        return read(PROD.resolve("guest.html")).stripTrailing()
            .replace("__HEADER__", header).replace("__SCENE__", scene).replace("__GUIDE__", GUIDE)
            .replace("__LAUNCH_BUTTON__", launch).replace("__PRIVATE_ROLES__", roles).replace("__GUEST_ROLE__", tile(3, pictures, labels))
            .replace("__NOTICE__", notice).replace("__REFLECTION__", reflection).replace("__STORY__", story)
            .replace("__SUPPORT__", support).replace("__COPYRIGHT__", copyright);
    }

    static Map<String,String> build() throws IOException {
        String index = read(ROOT.resolve("index.html"));
        String story = between(index, STORY, "</template>");
        String reflection = between(index, "<template id=\"personalReflection\">", "</template>");
        String contract = read(ROOT.resolve("Gee-Operating-Contract.md"))
            .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\u0060", "&#96;").replace("$", "&#36;").replace("\\", "&#92;");
        String app = replaceOne(read(ROOT.resolve("app.js")), "__GEE_CONTRACT_MD__", contract);
        String scene = between(app, "const entranceArt=`", "`");
        String notice = between(app, "const notice=`", "`");
        String html = guestPage(index, app, story, reflection, scene, notice);
        String svg = read(ROOT.resolve("Project-G.svg"));
        checkMarkup(html, false);
        checkMarkup(svg, false);
        html = adminFooter(replaceOne(html, story, publicStory()));
        String styles = read(ROOT.resolve("style.css"));
        String css = styles.substring(0, locate(styles, GUIDE_STYLES, 0)) + read(PROD.resolve("guest.css"))
            + read(PROD.resolve("entry.css")) + ADMIN_CSS + FACT_CHECKER_CSS;
        checkEntryStyles(css);

        // Keep scripts within the articles extracted by the route handler.
        String essay = checked(read(PROD.resolve("reflection.js")), "</script") + newTabIcons(app);
        String reading = checked(read(PROD.resolve("reading.js")), "</script") + newTabIcons(app);
        html = replaceOne(html, reflection, replaceOne(reflection, "</article>", "<script nonce=\"ENTRY_NONCE\">" + essay + "</script></article>"));
        html = replaceOne(html, "</article></template>", "</article><script nonce=\"ENTRY_NONCE\">" + reading + "</script></template>");
        String preview = previewScript() + newTabIcons(app);
        html = replaceOne(html, "</body>", guestBook(app, notice, styles, preview) + "</body>");
        String entry = read(PROD.resolve("zoom.js")) + replaceOne(read(PROD.resolve("entry.js")), "\"__PATIENT_INLET__\"",
            Json.stringify(scene).replace("<", "\\u003c"));
        html = replaceOne(html, "<!--end-entry-->", "<script nonce=\"ENTRY_NONCE\">" + checked(entry, "</script")
            + "\n" + preview + "</script><!--end-entry-->");
        var files = new LinkedHashMap<String,String>();
        files.put("index.html", html);
        files.put("style.css", css);
        files.put("Project-G.svg", svg);
        return files;
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 1) throw new IllegalArgumentException("Usage: PublicSite <output.zip>");
        var files = build();
        try (var zip = new ZipOutputStream(Files.newOutputStream(Path.of(args[0])))) {
            for (var file : files.entrySet()) {
                ZipEntry entry = new ZipEntry(file.getKey());
                entry.setTimeLocal(LocalDateTime.of(2000, 1, 1, 0, 0));
                zip.putNextEntry(entry);
                zip.write(file.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
    }
}
