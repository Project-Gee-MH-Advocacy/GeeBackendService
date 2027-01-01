import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Reuse the offline session store for expiry, validation and session rotation. */
final class LoginBoundaryTests extends Web {
    static final String ROLE=AuthTests.ROLE, HOST=AuthTests.HOST, LOOPBACK="127.0.0.1:47921";

    static void inputs() {
        var f=new AuthTests();
        for(String id:new String[]{null,"x".repeat(39),"x".repeat(129)})
            AuthTests.denied(()->MemberAuth.key("session",id));
        for(String name:new String[]{null,"ab","alice!"})
            AuthTests.denied(()->f.auth.begin(name,"sample",ROLE));
        for(String password:new String[]{null,"","x".repeat(257)})
            AuthTests.denied(()->f.auth.begin("alex",password,ROLE));
        for(String role:new String[]{null,"unknown"})
            AuthTests.denied(()->f.auth.begin("alex","sample",role));
        require(f.m.attempts==0);
        for(String body:List.of("%FF=x","x=%FF","x","x=1&y=2","x".repeat(33)))
            AuthTests.denied(()->form(map("body",body),32,1));
        String body=Base64.getEncoder().encodeToString("x=a+b%3D".getBytes(UTF_8));
        require(form(map("body",body,"isBase64Encoded",true),32,1).equals(Map.of("x","a b=")));
        AuthTests.denied(()->MemberAuth.sub(List.of(map("Name","email"),map("Name","sub","Value",""))));
        AuthTests.denied(()->f.auth.grant("alex","unapproved"));
        f.m.rows.get("grant#123").put("version",0);
        AuthTests.denied(f::login);
        f.m.grant("alex","123",ROLE,"example");
        String id=f.login();
        f.m.grant("alex","456",ROLE,"example");
        AuthTests.denied(()->f.auth.check(id,true));
    }
    static void challenges() {
        var f=new AuthTests();
        AuthTests.denied(()->f.auth.answer(f.begin(),null));
        AuthTests.denied(()->f.auth.answer(f.begin(),"12a456"));
        f.m.secrets.clear();
        AuthTests.denied(()->f.auth.answer(f.begin(),"x".repeat(257)));
        for(var reply:List.of(map("ChallengeName","CUSTOM_CHALLENGE","Session","active"),
                map("ChallengeName","SOFTWARE_TOKEN_MFA"),map("AuthenticationResult",map())))
            AuthTests.denied(()->f.auth.transition(reply,"alex",ROLE,true));

        var fake=new Aws() {
            Map<String,Object> setup=map();
            @Override public Map<String,Object> call(String service,String operation,Map<String,?> args) {
                return switch(operation) {
                    case "AdminGetUser" -> map("Enabled",true,"UserStatus","UNCONFIRMED");
                    case "AssociateSoftwareToken" -> setup;
                    case "UpdateItem" -> map();
                    default -> throw new AssertionError(operation);
                };
            }
        };
        var auth=new MemberAuth(fake,"pool","client","sample","sessions",()->1000);
        AuthTests.denied(()->auth.grant("alex",ROLE));
        require(!auth.withinLimit("source"));
        for(var data:List.of(map("SecretCode","key"),map("Session","session"))) {
            fake.setup=data;
            AuthTests.denied(()->auth.transition(map("ChallengeName","MFA_SETUP","Session","challenge"),"alex",ROLE,false));
        }
    }
    static Map<String,Object> request(String host,String path,String cookie) {
        return AuthTests.event(host,"https://"+host,path,"",List.of(cookie));
    }
    static void gateway() {
        var f=new AuthTests();
        String id=f.login(),cookie=LoginGateway.SESSION+"="+id;
        f.post("/session","unexpected=1",cookie,403);
        f.post("/session","","",403);
        f.post("/touch","",cookie,403);
        var event=request(HOST,"/session",cookie);
        obj(event.get("headers")).put("content-type","text/plain");
        require(LoginGateway.dispatch(event,f.auth,false).equals(LoginGateway.denied()));
        event=request(HOST,"/session",cookie);
        obj(at(event,"requestContext","http")).put("method","GET");
        require(LoginGateway.dispatch(event,f.auth,false).equals(LoginGateway.denied()));
        require(LoginGateway.dispatch(request(LOOPBACK,"/unknown",cookie),f.auth,true).equals(LoginGateway.denied()));
        f.m.now+=200;
        var touched=LoginGateway.dispatch(request(LOOPBACK,"/touch",cookie),f.auth,true);
        require(number(touched,"statusCode")==200&&str(Json.parse(str(touched,"body")),"subject").equals("123"));
        require(number(f.m.rows.get(MemberAuth.key("session",id)),"idle")==f.m.now+900);
        String handle=f.begin();
        var rotated=f.post("/challenge","value=123456",cookie+"; "+LoginGateway.STEP+"="+handle,200);
        AuthTests.denied(()->f.auth.check(id,false));
        f.post("/session","",AuthTests.cookieAt(rotated,1),200);
    }
    static void failures() {
        var failing=new Aws() {
            String error="CodeMismatchException";
            @Override public Map<String,Object> call(String service,String op,Map<String,?> args) {
                if(op.equals("DescribeUserPoolClient")) {
                    require(args.equals(map("UserPoolId","pool","ClientId","client")));
                    return map("UserPoolClient",map("ClientSecret","sample"));
                }
                if(!op.equals("UpdateItem")) throw new AssertionError(op);
                throw new Failure(error,400);
            }
        };
        var env=Map.of("POOL","pool","CLIENT","client","TABLE","sessions");
        var event=request(HOST,"/sign-in","");
        require(LoginGateway.handle(event,()->failing,env::get).equals(LoginGateway.denied()));
        failing.error="Unavailable";
        require(LoginGateway.handle(event,()->failing,env::get).equals(LoginGateway.unavailable()));
        require(LoginGateway.handle(request(HOST,"/private",""),()->failing,key->null).equals(LoginGateway.unavailable()));
    }
    public static void main(String[] args) {
        inputs();challenges();gateway();failures();
        System.out.println("PASS LoginBoundaryTests");
    }
}
