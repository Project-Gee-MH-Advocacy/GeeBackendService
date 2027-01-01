import static java.nio.charset.StandardCharsets.UTF_8;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.security.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;

/** Transport for the isolated runtimes. Fixed AWS endpoints, no redirects or implicit retries.
 * Lambda uses its execution role. Only explicit workstation calls use CLI profile credentials.
 */
public class Aws {
    public static class Failure extends RuntimeException {
        private static final long serialVersionUID = 1L;
        public final String code;
        public final int status;
        public Failure(String code, int status) {
            super("AWS operation failed (" + status + ")");
            this.code = code;
            this.status = status;
        }
    }
    public record Response(int status, Map<String,String> headers, byte[] body) {
        public String header(String name) { return headers.get(name.toLowerCase(Locale.ROOT)); }
    }
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'",Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(2)).proxy(HttpClient.Builder.NO_PROXY).followRedirects(HttpClient.Redirect.NEVER).build();
    private static final Map<String,String> TARGETS = Map.ofEntries(
        Map.entry("cognito-idp","AWSCognitoIdentityProviderService"),Map.entry("dynamodb","DynamoDB_20120810"),
        Map.entry("logs","Logs_20140328"),Map.entry("secretsmanager","secretsmanager"),
        Map.entry("transcribe","Transcribe"),Map.entry("sqs","AmazonSQS"),
        Map.entry("events","AWSEvents"),Map.entry("service-quotas","ServiceQuotasV20190624"),
        Map.entry("kms","TrentService"),Map.entry("ssm","AmazonSSM"),Map.entry("states","AWSStepFunctions"));
    private static final Map<String,String> VERSIONS = Map.of("sts","2011-06-15","cloudformation","2010-05-15",
        "cloudwatch","2010-08-01","sns","2010-03-31","iam","2010-05-08");
    private final String profile, region;
    private final int timeout;
    public Aws() { this(null); }
    public Aws(String profile) { this(profile,"ca-central-1"); }
    public boolean isProfile(String expected) { return expected.equals(profile)&&region.equals("ca-central-1"); }
    public Aws(String profile,String region) { this(profile,region,profile==null?5:35); }
    public Aws(String profile,String region,int timeout) {
        if(!region.matches("[a-z]{2}-[a-z]+-[0-9]")) throw new IllegalArgumentException();
        this.profile=profile; this.region=region; this.timeout=timeout;
    }
    String environment(String name) { return System.getenv(name); }
    Process start(ProcessBuilder command) throws IOException { return command.start(); }
    HttpResponse<InputStream> send(HttpRequest request) throws IOException,InterruptedException {
        return HTTP.send(request,HttpResponse.BodyHandlers.ofInputStream());
    }
    private String[] credentials() throws Exception {
        if(profile==null) return new String[]{Objects.requireNonNull(environment("AWS_ACCESS_KEY_ID")),
            Objects.requireNonNull(environment("AWS_SECRET_ACCESS_KEY")),environment("AWS_SESSION_TOKEN")};
        var p=start(new ProcessBuilder("aws","configure","export-credentials","--profile",profile,"--format","process")
            .redirectError(ProcessBuilder.Redirect.DISCARD));
        try (var in=p.getInputStream()) {
            var c=(Map<?,?>)Json.parse(new String(in.readNBytes(65536),UTF_8));
            if(p.waitFor()!=0) throw new Failure("Profile",0);
            return new String[]{(String)c.get("AccessKeyId"),(String)c.get("SecretAccessKey"),(String)c.get("SessionToken")};
        } finally { p.destroy(); }
    }
    static String enc(String raw) {
        return URLEncoder.encode(raw,UTF_8).replace("+","%20").replace("*","%2A").replace("%7E","~");
    }
    static String pairs(Map<String,String> data) {
        return data.entrySet().stream().map(e->enc(e.getKey())+"="+enc(e.getValue())).sorted()
            .collect(java.util.stream.Collectors.joining("&"));
    }
    static String hash(byte[] b) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)); }
        catch(GeneralSecurityException e) { throw new IllegalStateException(e); }
    }
    static byte[] mac(byte[] key,String value) {
        try {
            var m=Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key,"HmacSHA256"));
            return m.doFinal(value.getBytes(UTF_8));
        } catch(GeneralSecurityException e) { throw new IllegalStateException(e); }
    }
    HttpRequest sign(String service,String method,String path,Map<String,String> query,Map<String,String> headers,
                     byte[] body,Instant now,String[] credentials) {
        if(!service.matches("[a-z0-9-]+") || !path.startsWith("/") || path.matches(".*/[.]{1,2}(/.*)?"))
            throw new IllegalArgumentException();
        String name=switch(service) {
            case "bedrock-runtime" -> "bedrock";
            case "email" -> "ses";
            case "service-quotas" -> "servicequotas";
            case "cloudwatch" -> "monitoring";
            default -> service;
        };
        String host=(switch(service){
            case "cloudwatch" -> "monitoring";
            case "service-quotas" -> "servicequotas";
            case "ses" -> "email";
            default -> service;
        })+"."+region+".amazonaws.com";
        if (service.equals("iam")) host="iam.amazonaws.com";
        String signingRegion=service.equals("iam")?"us-east-1":region;
        String stamp=STAMP.format(now),day=stamp.substring(0,8),scope=day+"/"+signingRegion+"/"+name+"/aws4_request";
        String uri=enc(path).replace("%2F","/"),params=pairs(query),digest=hash(body);
        // A table backup ARN may contain slashes. It is one REST path label.
        String marker="/recovery-points/", metadata="/restore-metadata";
        if(service.equals("backup")&&path.contains(marker)) {
            int begin=path.indexOf(marker)+marker.length();
            String suffix=path.endsWith(metadata)?metadata:"";
            uri=enc(path.substring(0,begin)).replace("%2F","/")+
                enc(path.substring(begin,path.length()-suffix.length()))+suffix;
        }
        var h=new TreeMap<String,String>();
        headers.forEach((k,v)->h.put(k.toLowerCase(Locale.ROOT),v.trim().replaceAll("[ \\t]+"," ")));
        h.put("host",host);
        h.put("x-amz-date",stamp);
        h.put("x-amz-content-sha256",digest);
        if(credentials[2]!=null&&!credentials[2].isEmpty()) h.put("x-amz-security-token",credentials[2]);
        String keys=String.join(";",h.keySet());
        StringBuilder lines=new StringBuilder();
        h.forEach((k,v)->lines.append(k).append(':').append(v).append('\n'));
        String canonical=String.join("\n",method,service.equals("s3")?uri:uri.replace("%","%25"),params,lines,keys,digest);
        String toSign=String.join("\n","AWS4-HMAC-SHA256",stamp,scope,hash(canonical.getBytes(UTF_8)));
        byte[] signingKey=mac(mac(mac(mac(("AWS4"+credentials[1]).getBytes(UTF_8),day),signingRegion),name),"aws4_request");
        var req=HttpRequest.newBuilder(URI.create("https://"+host+uri+(params.isEmpty()?"":"?"+params)))
            .timeout(Duration.ofSeconds(timeout)).header("Authorization","AWS4-HMAC-SHA256 Credential="+credentials[0]+
                "/"+scope+", SignedHeaders="+keys+", Signature="+HexFormat.of().formatHex(mac(signingKey,toSign)));
        h.remove("host"); h.forEach(req::header);
        return req.method(method,body.length==0?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofByteArray(body)).build();
    }
    public Response exchange(String service,String method,String path,Map<String,String> query,Map<String,String> headers,byte[] body) {
        try {
            var req=sign(service,method,path,query,headers,body,Instant.now(),credentials());
            var reply=send(req);
            byte[] bytes;
            try(var in=reply.body()) {
                var timer=java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
                try {
                    timer.schedule(()->{try {reply.body().close();} catch(IOException ignored){}},timeout,java.util.concurrent.TimeUnit.SECONDS);
                    int limit=64*1024*1024;
                    bytes=in.readNBytes(limit+1);
                    if(bytes.length>limit) throw new Failure("Oversize",reply.statusCode());
                } finally {timer.shutdownNow();}
            }
            var h=new HashMap<String,String>();
            reply.headers().map().forEach((k,v)->h.put(k.toLowerCase(Locale.ROOT),String.join(",",v)));
            if(reply.statusCode()/100!=2) {
                String code=h.getOrDefault("x-amzn-errortype","Unknown").split(":")[0];
                try {
                    String s=new String(bytes,UTF_8);
                    if(s.stripLeading().startsWith("<")) code=xml(bytes).getElementsByTagName("Code").item(0).getTextContent();
                    else {
                        var error=(Map<?,?>)Json.parse(s);
                        for(String key:List.of("__type","code","Code")) if(error.get(key) instanceof String x) code=x.replaceFirst("^.*#","").split(":")[0];
                    }
                } catch(Exception ignored) {}
                throw new Failure(code,reply.statusCode());
            }
            return new Response(reply.statusCode(),Map.copyOf(h),bytes);
        } catch(Failure e) { throw e; }
        catch(Exception e) {
            if(e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new Failure("Transport",0);
        }
    }
    public byte[] request(String service,String method,String path,Map<String,String> query,Map<String,String> headers,byte[] body) {
        return exchange(service,method,path,query,headers,body).body();
    }
    private static Document xml(byte[] bytes) throws Exception {
        var f=DocumentBuilderFactory.newInstance();
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
        f.setExpandEntityReferences(false);
        return f.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
    }
    static Object fromXml(Node node) {
        var fields=new LinkedHashMap<String,Object>();
        var members=new ArrayList<>();
        for(Node child=node.getFirstChild();child!=null;child=child.getNextSibling()) {
            if(child.getNodeType()!=Node.ELEMENT_NODE) continue;
            if(child.getNodeName().equals("member")) members.add(fromXml(child));
            else fields.put(child.getNodeName(),fromXml(child));
        }
        if(!members.isEmpty()) return members;
        if(!fields.isEmpty()) return fields;
        String raw=node.getTextContent();
        if(Set.of("EnableTerminationProtection","DisableRollback","ActionsEnabled","DetailedStatusEnabled").contains(node.getNodeName()))
            return Boolean.parseBoolean(raw);
        if(raw.isEmpty()&&Set.of("Stacks","Tags","Outputs","MetricAlarms","Parameters","StackResources","StackEvents","Datapoints").contains(node.getNodeName()))
            return List.of();
        return raw;
    }
    static void flatten(Map<String,String> out,String prefix,Object obj) {
        if(obj instanceof Map<?,?> map) map.forEach((k,v)->flatten(out,prefix+k+".",v));
        else if(obj instanceof List<?> list) {
            for(int i=0;i<list.size();i++) flatten(out,prefix+"member."+(i+1)+".",list.get(i));
        } else out.put(prefix.substring(0,prefix.length()-1),String.valueOf(obj));
    }
    @SuppressWarnings("unchecked")
    public Map<String,Object> call(String service,String operation,Map<String,?> args) {
        if(VERSIONS.containsKey(service)) {
            var fields=new TreeMap<String,String>();
            fields.put("Action",operation); fields.put("Version",VERSIONS.get(service)); flatten(fields,"",args);
            byte[] bytes=request(service,"POST","/",Map.of(),Map.of("content-type","application/x-www-form-urlencoded; charset=utf-8"),pairs(fields).getBytes(UTF_8));
            try {
                Node result=xml(bytes).getElementsByTagName(operation+"Result").item(0);
                return result!=null&&fromXml(result) instanceof Map<?,?> m?(Map<String,Object>)m:Map.of();
            } catch(Exception e) { throw new Failure("Protocol",0); }
        }
        String target=Objects.requireNonNull(TARGETS.get(service))+"."+operation;
        String type=Set.of("dynamodb","sqs","states").contains(service)?"1.0":"1.1";
        byte[] bytes=request(service,"POST","/",Map.of(),Map.of("x-amz-target",target,"content-type","application/x-amz-json-"+type),Json.stringify(args).getBytes(UTF_8));
        return bytes.length==0?Map.of():(Map<String,Object>)Json.parse(new String(bytes,UTF_8));
    }
}
