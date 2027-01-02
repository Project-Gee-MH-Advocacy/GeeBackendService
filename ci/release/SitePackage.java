import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.Inflater;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;

/** Select only the reviewed website bytes, without evaluating scripts or loading referenced resources. */
final class SitePackage extends ReleaseSupport {
    record Candidate(Map<String,byte[]> files, String answer) {}
    static final Map<String,Integer> FOUNDER = Map.of("index.html", 5*MIB, "Project-G.svg", MIB/4, "style.css", MIB);
    static final String ESSAY = "<!--GEE_ESSAY-->", ROUTE = "<!--GEE_PAGE-->";
    static final String KB = "<div id=\"kb-catalogue\" hidden>";
    private static final Pattern REVISION = Pattern.compile("\"version\"\\s*:\\s*\"([a-f0-9]{16})\"");
    private static final Pattern CSS = Pattern.compile("@import|url\\s*\\(|<|\\x00", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTRIBUTE = Pattern.compile(
            "([^\\s/>=<`'\"\\x00]+)(?:\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s'\"<>`]+)))?");

    private static void check(boolean valid) { require(valid, "Unexpected public page, asset or answer version."); }

    static Candidate readPackage(Path root, String scope) throws Exception {
        require(Set.of("both", "patient", "founder", "kb").contains(scope), "Unknown site scope.");
        var template = object(Json.parse(text(read(root.resolve("gee-answer.json"), 2*MIB))));
        String answer = string(object(object(template.get("Outputs")).get("Revision")).get("Value"));
        return select(scope,answer,root,null,null);
    }

    // Bind the two public downloads to the original build before unpacking either.
    static Candidate website(Path root, boolean production, String expected) throws Exception {
        byte[] page = read(root.resolve(PAGE), 8*MIB), archive = read(root.resolve("public.zip"), 8*MIB);
        require(expected.equals("sha256:"+digest(bytes(digest(page)+digest(archive)))), "Website package changed.");
        var revision = REVISION.matcher(text(page));
        require(revision.find(), "Missing website revision.");
        var both = select("kb",revision.group(1),root,page,archive);
        return production ? new Candidate(Map.of(PAGE,page),both.answer()) : both;
    }

    private static Candidate select(String scope, String answer, Path root, byte[] page, byte[] archive) throws Exception {
        check(answer.matches("[0-9a-f]{16}"));
        var files = new TreeMap<String,byte[]>();
        String founder = "";
        if (!scope.equals("patient")) {
            files.putAll(ReleaseArchive.unpack(archive==null ? read(root.resolve("public.zip"), 8*MIB) : archive, FOUNDER, 8*MIB));
            assets(files);
            founder = text(files.get("index.html"));
            page(founder, null);
        }
        if (!scope.equals("founder")) {
            byte[] data = page==null ? read(root.resolve(PAGE), 8*MIB) : page;
            files.put(PAGE, data);
            String[] docs = text(data).split(ESSAY, -1);
            check(docs.length == 2 && count(docs[0], ROUTE) == 4);
            for (String doc : docs) page(doc, answer);
            if (scope.equals("kb"))
                require(catalogue(founder, false).equals(catalogue(docs[0], true)), "Public source catalogues disagree.");
        }
        return new Candidate(Map.copyOf(files), answer);
    }

    // Read the finite set of HTML boundaries emitted by the builders. Reject duplicate
    // attributes, malformed quoting and ambiguous tags. JS and CSS are raw text.
    static void page(String source, String revision) {
        boolean patient = revision != null;
        String lower = source.toLowerCase(Locale.ROOT);
        check(lower.startsWith("<!doctype html>") && source.stripTrailing().endsWith("</html>")
                && count(lower, "</html>") == 1 && source.contains("Project Gee") && source.indexOf(0) < 0);
        var roles = new ArrayList<String>();
        int forms = scanTags(source,patient,roles);
        if (patient) {
            var versions = REVISION.matcher(source);
            check(count(source,"VISITORS") == 1 && source.contains("<script nonce=\"GEE_NONCE\">")
                    && source.contains("<style nonce=\"GEE_NONCE\">") && versions.find()
                    && revision.equals(versions.group(1)) && !versions.find());
        } else {
            check(forms == 1 && roles.equals(List.of("0","1","2","3")) &&
                    List.of("href=\"/style.css\"","href=\"/Project-G.svg\"","gee-launch","ENTRY_NONCE","BOOK_NONCE")
                            .stream().allMatch(source::contains));
        }
    }

    static int scanTags(String source, boolean patient, List<String> roles) {
        int forms = 0, pos = 15;
        var attr = ATTRIBUTE.matcher(source);
        while ((pos = source.indexOf('<', pos)) >= 0) {
            if (source.startsWith("<!--", pos)) {
                int end = source.indexOf("-->", pos+4);
                check(end >= 0);
                pos = end+3;
                continue;
            }
            pos++;
            if (pos >= source.length() || !Character.isLetter(source.charAt(pos))) continue;
            int start = pos;
            while (pos < source.length() && !Character.isWhitespace(source.charAt(pos)) && "/>".indexOf(source.charAt(pos)) < 0) pos++;
            String tag = source.substring(start, pos).toLowerCase(Locale.ROOT);
            check(!Set.of("base", "embed", "object", "iframe").contains(tag));
            var attrs = new HashMap<String,String>();
            while (true) {
                while (pos < source.length() && Character.isWhitespace(source.charAt(pos))) pos++;
                if (source.startsWith("/>", pos)) { pos += 2; break; }
                if (source.startsWith(">", pos)) { pos++; break; }
                check(pos < source.length() && attr.region(pos, source.length()).lookingAt());
                String key = attr.group(1).toLowerCase(Locale.ROOT);
                String value = attr.group(2) != null ? attr.group(2) : attr.group(3) != null ? attr.group(3)
                        : attr.group(4) != null ? attr.group(4) : "";
                check(!key.startsWith("on") && !key.equals("formaction") && attrs.putIfAbsent(key, value) == null);
                pos = attr.end();
            }
            if (tag.equals("script") || tag.equals("style")) {
                var allowed = patient ? Set.of("GEE_NONCE") : Set.of("ENTRY_NONCE","BOOK_NONCE");
                check(allowed.contains(attrs.getOrDefault("nonce","")) && !attrs.containsKey("src"));
                int end = pos;
                String close = "</" + tag + ">";
                while ((end = source.indexOf('<', end)) >= 0 && !source.regionMatches(true,end,close,0,close.length())) end++;
                check(end >= 0);
                pos = end + close.length();
            } else if (tag.equals("form")) {
                check(!patient && "auth".equals(attrs.get("id")) && "post".equals(attrs.get("method"))
                        && "/rights".equals(attrs.get("action")));
                forms++;
            } else if (tag.equals("input")) {
                String type = attrs.getOrDefault("type","").toLowerCase(Locale.ROOT);
                String name = attrs.getOrDefault("name","");
                check(!type.contains("&") && !Set.of("password","file").contains(type)
                        && Set.of("", "nickname", "rights", "waiver","role").contains(name));
                if (name.equals("role") && type.equals("radio")) roles.add(attrs.get("value"));
            }
        }
        return forms;
    }

    static void assets(Map<String,byte[]> files) throws Exception {
        String css = text(files.get("style.css"));
        // Allow only the same two static accessibility masks reviewed by PublicSite.
        var masks = Set.of("dcb69fe30d5f295026c66a5fd96aab3a98898692f3f8741796dc1eee367c0d2f",
                "4bae0a6e6da8f4fd95f33a356188159344977169694e593cf81f054fc21401f1");
        css = Pattern.compile("url\\(data:image/svg\\+xml;base64,[A-Za-z0-9+/=]+\\)").matcher(css)
                .replaceAll(match -> masks.contains(digest(bytes(match.group()))) ? "" : match.group());
        check(css.contains("{") && css.contains("}") && !CSS.matcher(css).find());
        String svg = text(files.get("Project-G.svg"));
        check(!Pattern.compile("<!(?!--)|<\\?").matcher(svg).find());
        var factory = DocumentBuilderFactory.newNSInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var doc = factory.newDocumentBuilder().parse(new ByteArrayInputStream(files.get("Project-G.svg")));
        var all = doc.getElementsByTagName("*");
        check("svg".equals(doc.getDocumentElement().getLocalName()) && all.getLength() > 1);
        var shapes = Set.of("svg","title","g","path","circle","defs","linearGradient","stop","clipPath","use");
        var url = Pattern.compile("url\\s*\\((?!#)", Pattern.CASE_INSENSITIVE);
        for (int i=0; i<all.getLength(); i++) {
            Element el = (Element)all.item(i);
            check("http://www.w3.org/2000/svg".equals(el.getNamespaceURI()) && shapes.contains(el.getLocalName()));
            var attrs = el.getAttributes();
            for (int j=0; j<attrs.getLength(); j++) {
                var a = attrs.item(j);
                String name = a.getLocalName().toLowerCase(Locale.ROOT), value = a.getNodeValue();
                check(!name.startsWith("on") && !name.equals("style") && (!name.equals("href") || value.startsWith("#"))
                        && !url.matcher(value).find());
            }
        }
    }

    static List<?> catalogue(String source, boolean packed) throws Exception {
        check(count(source, KB) == 1 && source.contains("mountKnowledgeBase") && source.contains("/rights/data-sources"));
        int start = source.indexOf(KB) + KB.length(), stop = source.indexOf("</div>", start);
        check(stop > start);
        String data = source.substring(start, stop);
        if (packed) {
            var z = new Inflater();
            try {
                z.setInput(Base64.getDecoder().decode(data));
                byte[] buffer = new byte[4*MIB+1];
                int n = z.inflate(buffer);
                check(n <= 4*MIB && z.finished() && z.getRemaining() == 0);
                data = text(Arrays.copyOf(buffer, n));
            } finally { z.end(); }
            int sep = data.indexOf(0);
            if (sep >= 0) {
                String css = data.substring(0,sep);
                check(css.contains("{") && css.contains("}") && !CSS.matcher(css).find());
                data = data.substring(sep+1);
            }
        }
        var rows = list(Json.parse(data));
        check(!rows.isEmpty());
        for (var item : rows) {
            var row = object(item);
            check(!string(row.get("title")).isBlank() && !string(row.get("note")).isBlank()
                    && string(row.get("url")).startsWith("https://"));
        }
        return rows;
    }
}
