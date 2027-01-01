import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.time.Instant;
import java.util.*;
import javax.net.ssl.SSLSession;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Sign real requests, replacing only the environment, process and HTTP boundaries. */
final class AwsTransportTests extends Web {
    static final Instant NOW=Instant.parse("2026-05-01T02:03:04Z");
    static final byte[] EMPTY=new byte[0];

    static void eq(Object actual,Object expected) {
        if(!Objects.equals(actual,expected)) throw new AssertionError(actual+" != "+expected);
    }
    static void failure(String code,int status,Runnable operation) {
        try {operation.run();}
        catch(Aws.Failure e) {
            eq(e.code,code);eq(e.status,status);
            eq(e.getMessage(),"AWS operation failed ("+status+")");
            return;
        }
        throw new AssertionError("Expected "+code);
    }
    static HttpRequest sign(String service,String path,String token) {
        return new Aws().sign(service,"GET",path,Map.of(),Map.of(),EMPTY,NOW,new String[]{"demo","sample",token});
    }
    static void signing() {
        eq(new Aws("sample").isProfile("sample"),true);
        eq(new Aws("sample").isProfile("other"),false);
        eq(new Aws("sample","us-east-1").isProfile("sample"),false);
        PublicTests.invalid(()->new Aws(null,"invalid.region"));
        PublicTests.invalid(()->sign("invalid.host","/",null));
        PublicTests.invalid(()->sign("s3","relative",null));
        PublicTests.invalid(()->sign("s3","/a/../b",null));
        var aliases=Map.of("bedrock-runtime","bedrock","email","ses","ses","ses",
            "service-quotas","servicequotas","cloudwatch","monitoring","iam","iam","s3","s3");
        for(var entry:aliases.entrySet()) {
            String service=entry.getKey();
            var req=sign(service,"/a b",null);
            String endpoint=Map.of("ses","email","service-quotas","servicequotas","cloudwatch","monitoring").getOrDefault(service,service);
            eq(req.uri().getHost(),service.equals("iam")?"iam.amazonaws.com":endpoint+".ca-central-1.amazonaws.com");
            String region=service.equals("iam")?"us-east-1":"ca-central-1";
            String auth=req.headers().firstValue("Authorization").orElseThrow();
            PublicTests.present(auth,"Credential=demo/20260501/"+region+"/"+entry.getValue()+"/aws4_request",
                "SignedHeaders=host;x-amz-content-sha256;x-amz-date, Signature=");
            eq(req.headers().firstValue("x-amz-security-token"),Optional.empty());
        }
        eq(sign("backup","/vaults/a/b","").uri().getRawPath(),"/vaults/a/b");
        for(String suffix:List.of("","/restore-metadata")) {
            String path="/recovery-points/arn:table/a/b"+suffix;
            eq(sign("backup",path,"").uri().getRawPath(),"/recovery-points/arn%3Atable%2Fa%2Fb"+suffix);
        }
        var req=new Aws().sign("s3","PUT","/bucket/a b",Map.of("z","a b","a","~*"),
            Map.of("X-Sample","  A \t B "), "abc".getBytes(UTF_8),NOW,new String[]{"demo","sample","temporary"});
        eq(req.uri().getRawQuery(),"a=~%2A&z=a%20b");eq(req.uri().getRawPath(),"/bucket/a%20b");
        eq(req.bodyPublisher().orElseThrow().contentLength(),3L);
        eq(req.headers().firstValue("x-sample").orElseThrow(),"A B");
        eq(req.headers().firstValue("x-amz-date").orElseThrow(),"20260501T020304Z");
        eq(req.headers().firstValue("x-amz-security-token").orElseThrow(),"temporary");
        eq(req.headers().firstValue("x-amz-content-sha256").orElseThrow(),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    static final class Export extends Process {
        boolean destroyed;
        int exit;
        public int waitFor() {return exit;}
        public int exitValue() {return exit;}
        public void destroy() {destroyed=true;}
        public OutputStream getOutputStream() {throw new AssertionError();}
        public InputStream getErrorStream() {throw new AssertionError();}
        public InputStream getInputStream() {
            return new ByteArrayInputStream(Json.stringify(map("AccessKeyId","profile-key",
                "SecretAccessKey","sample","SessionToken","profile-token")).getBytes(UTF_8));
        }
    }
    record Reply(HttpRequest request,int statusCode,HttpHeaders headers,InputStream body) implements HttpResponse<InputStream> {
        public HttpClient.Version version() {return HttpClient.Version.HTTP_1_1;}
        public Optional<HttpResponse<InputStream>> previousResponse() {return Optional.empty();}
        public Optional<SSLSession> sslSession() {return Optional.empty();}
        public URI uri() {return request.uri();}
    }
    static class Transport extends Aws {
        final Export export=new Export();
        HttpRequest sent;
        int status=200;
        String response="{}";
        InputStream stream;
        Transport(String profile) {super(profile);}
        @Override String environment(String key) {
            return Map.of("AWS_ACCESS_KEY_ID","local-key","AWS_SECRET_ACCESS_KEY","sample").get(key);
        }
        @Override Process start(ProcessBuilder command) {
            eq(command.command(),List.of("aws","configure","export-credentials","--profile","fixture","--format","process"));
            eq(command.redirectError(),ProcessBuilder.Redirect.DISCARD);
            return export;
        }
        @Override HttpResponse<InputStream> send(HttpRequest request) throws InterruptedException {
            sent=request;
            var headers=HttpHeaders.of(Map.of("X-Amzn-Errortype",List.of("Fallback:detail"),
                "X-Values",List.of("a","b")),(k,v)->true);
            return new Reply(request,status,headers,stream!=null?stream:new ByteArrayInputStream(response.getBytes(UTF_8)));
        }
        Response get() {return exchange("s3","GET","/fixture",Map.of(),Map.of(),EMPTY);}
    }
    static void exchange() {
        var local=new Transport(null);
        var reply=local.get();
        eq(reply.status(),200);eq(reply.header("X-VALUES"),"a,b");eq(new String(reply.body(),UTF_8),"{}");
        PublicTests.present(local.sent.headers().firstValue("Authorization").orElseThrow(),"Credential=local-key/");
        var profile=new Transport("fixture");
        profile.get();
        eq(profile.export.destroyed,true);
        eq(profile.sent.headers().firstValue("x-amz-security-token").orElseThrow(),"profile-token");
        PublicTests.present(profile.sent.headers().firstValue("Authorization").orElseThrow(),"Credential=profile-key/");
        var failed=new Transport("fixture");
        failed.export.exit=1;
        failure("Profile",0,failed::get);eq(failed.export.destroyed,true);eq(failed.sent,null);

        local.status=403;
        local.response="  <Error><Code>Denied</Code></Error>";
        failure("Denied",403,local::get);
        local.response="{\"__type\":\"service#Expired:details\"}";
        failure("Expired",403,local::get);
        local.response="not JSON";
        failure("Fallback",403,local::get);
        local.status=200;
        local.stream=new InputStream() {
            public int read() {throw new AssertionError("Unbounded read");}
            public byte[] readNBytes(int limit) {
                eq(limit,64*1024*1024+1);
                return new byte[limit];
            }
        };
        failure("Oversize",200,local::get);
        local.stream=new InputStream() {
            public int read() throws IOException {throw new IOException("closed");}
        };
        failure("Transport",0,local::get);
        var interrupted=new Transport(null) {
            @Override HttpResponse<InputStream> send(HttpRequest request) throws InterruptedException {
                throw new InterruptedException();
            }
        };
        failure("Transport",0,interrupted::get);
        eq(Thread.interrupted(),true);
    }
    static void protocols() {
        var local=new Transport(null);
        local.response="{\"Item\":{\"name\":\"sample\"}}";
        eq(str(local.call("dynamodb","GetItem",map()),"Item","name"),"sample");
        eq(local.sent.headers().firstValue("x-amz-target").orElseThrow(),"DynamoDB_20120810.GetItem");
        eq(local.sent.headers().firstValue("content-type").orElseThrow(),"application/x-amz-json-1.0");
        local.response="";
        eq(local.call("logs","PutLogEvents",map()),map());
        eq(local.sent.headers().firstValue("content-type").orElseThrow(),"application/x-amz-json-1.1");
        local.response="""
            <Response><DescribeStacksResult>
              <Stacks><member><Tags/><DisableRollback>true</DisableRollback><Name>test</Name></member></Stacks>
            </DescribeStacksResult></Response>
            """;
        var stacks=local.call("cloudformation","DescribeStacks",map("StackName","test"));
        eq(stacks,map("Stacks",List.of(map("Tags",List.of(),"DisableRollback",true,"Name","test"))));
        var fields=new TreeMap<String,String>();
        Aws.flatten(fields,"",map("Tags",List.of(map("Key","one"),map("Key","two"))));
        eq(fields,Map.of("Tags.member.1.Key","one","Tags.member.2.Key","two"));
        for(String body:List.of("<Response/>","<Response><DescribeStacksResult/></Response>")) {
            local.response=body;
            eq(local.call("cloudformation","DescribeStacks",map()),map());
        }
    }
    public static void main(String[] args) {
        signing();exchange();protocols();
        System.out.println("PASS AwsTransportTests");
    }
}
