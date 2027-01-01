import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Common validation and encoding for the synthetic stack. */
abstract class Dev {
    static final String REGION="ca-central-1", ACCOUNT="436001847949", PROFILE="project-g-dev";
    static final String BUCKET="project-g-synthetic-dev-"+ACCOUNT+"-"+REGION;
    static final Set<String> TYPES=Set.of("text","image","audio","video");
    static final Path ROOT=Path.of(System.getProperty("gee.dev","outputs/AWS/dev")).toAbsolutePath();
    private static final SecureRandom RANDOM=new SecureRandom();
    static void require(boolean ok) {
        if (!ok) throw new SecurityException("DEV policy denied");
    }
    static String now() {
        return DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC).format(Instant.now());
    }
    static long epoch() { return Instant.now().getEpochSecond(); }
    static long stamp() {
        var t=Instant.now();
        return t.getEpochSecond()*1_000_000_000L+t.getNano();
    }
    static String token(int bytes) {
        byte[] data=new byte[bytes];
        RANDOM.nextBytes(data);
        return HexFormat.of().formatHex(data);
    }
    static String digest(byte[] data) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    static byte[] bytes(Object o) { return Json.stringify(o).getBytes(UTF_8); }
    static byte[] resource(String name) {
        return resource(name,Dev.class::getResourceAsStream);
    }
    static byte[] resource(String name,java.util.function.Function<String,InputStream> loader) {
        require(name.matches("[A-Za-z0-9._/-]+") && !name.contains("..") && !name.startsWith("/"));
        try (var in=loader.apply("/"+name)) {
            return in!=null ? in.readAllBytes() : Files.readAllBytes(resourcePath(name));
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }
    private static Path resourcePath(String name) {
        if (!name.startsWith("samples/")) return ROOT.resolve(name);
        Path tests=ROOT.resolve("../../tests");
        return (name.endsWith(".pdf") ? tests : tests.resolve("fictional")).resolve(name.substring(8));
    }
    static Map<String,Object> parse(byte[] data) { return obj(Json.parse(new String(data,UTF_8))); }
    static Map<String,Object> map(Object... pairs) {
        var m=new LinkedHashMap<String,Object>();
        for (int i=0;i<pairs.length;i+=2) m.put((String)pairs[i],pairs[i+1]);
        return m;
    }
    @SuppressWarnings("unchecked")
    static Map<String,Object> obj(Object in,String... keys) {
        for (String key:keys) in=((Map<?,?>)in).get(key);
        require(in instanceof Map);
        return (Map<String,Object>)in;
    }
    static List<Map<String,Object>> rows(Object items) {
        return items==null?List.of():((List<?>)items).stream().map(v->obj(v)).toList();
    }
    static String str(Map<String,?> m,String key) {
        if (m.get(key) instanceof String s) return s;
        throw new IllegalArgumentException("Missing DEV field: "+key);
    }
    static int num(Map<String,?> m,String key) { return ((Number)m.get(key)).intValue(); }
    static double decimal(Object n) { return Double.parseDouble(String.valueOf(n)); }
    static Map<String,Object> attribute(Object value) {
        return switch (value) {
            case String s -> map("S",s);
            case Number n -> map("N",n.toString());
            case Boolean b -> map("BOOL",b);
            case Map<?,?> m -> map("M",attributes(obj(m)));
            case List<?> l -> map("L",l.stream().map(Dev::attribute).toList());
            case null -> map("NULL",true);
            default -> throw new IllegalArgumentException("Invalid DynamoDB value");
        };
    }
    static Map<String,Object> attributes(Map<String,?> values) {
        var out=map();
        values.forEach((key,value)->out.put(key,attribute(value)));
        return out;
    }
    static Object unpack(Object attribute) {
        var a=obj(attribute);
        require(a.size()==1);
        return switch(a.keySet().iterator().next()) {
            case "S" -> a.get("S");
            case "N" -> Json.parse(str(a,"N"));
            case "BOOL" -> a.get("BOOL");
            case "NULL" -> null;
            case "M" -> item(a.get("M"));
            case "L" -> ((List<?>)a.get("L")).stream().map(Dev::unpack).toList();
            default -> throw new IllegalArgumentException("Unexpected DynamoDB value");
        };
    }
    static Map<String,Object> item(Object raw) {
        var out=map();
        if (raw!=null) obj(raw).forEach((key,value)->out.put(key,unpack(value)));
        return out;
    }
    static Map<String,Object> outputs(Aws aws,String stack) {
        var s=rows(aws.call("cloudformation","DescribeStacks",map("StackName",stack)).get("Stacks")).getFirst();
        require(Set.of("CREATE_COMPLETE","UPDATE_COMPLETE").contains(s.get("StackStatus")));
        if (stack.equals("project-g-identity-dev"))
            require(rows(s.get("Tags")).contains(map("Key","Environment","Value","DEV")));
        var result=map();
        for (var row:rows(s.get("Outputs"))) result.put(str(row,"OutputKey"),row.get("OutputValue"));
        return result;
    }
    static Aws local() {
        var aws=new Aws(PROFILE);
        require(ACCOUNT.equals(aws.call("sts","GetCallerIdentity",Map.of()).get("Account")));
        return aws;
    }
}
