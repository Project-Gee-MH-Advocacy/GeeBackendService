import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

public final class LoginGateway extends Web {
    static final String SESSION="__Host-gee",STEP="__Host-gee-step";
    static final Set<String> PATHS=Set.of("/session","/logout","/challenge","/sign-in","/admin");
    static final Set<String> DENIALS=Set.of("NotAuthorizedException","UserNotFoundException","CodeMismatchException",
        "InvalidPasswordException","ExpiredCodeException","EnableSoftwareTokenMFAException","InvalidParameterException",
        "UserNotConfirmedException","ConditionalCheckFailedException");
    static String set(String name,String value,int seconds) {
        return name+"="+value+"; Path=/; Max-Age="+seconds+"; HttpOnly; Secure; SameSite=Strict";
    }
    static Map<String,Object> reply(int status,Object body,String... cookies) {
        return map("statusCode",status,"headers",Map.of("Content-Type","application/json","Cache-Control","no-store",
            "X-Content-Type-Options","nosniff","Content-Security-Policy","default-src 'none'; frame-ancestors 'none'",
            "Strict-Transport-Security","max-age=31536000"),"body",Json.stringify(body),"cookies",List.of(cookies));
    }
    static Map<String,Object> denied() {return reply(403,Map.of("error","Access denied."));}
    static Map<String,Object> unavailable() {return reply(503,Map.of("error","Please try again later."));}
    static Map<String,Object> dispatch(Map<String,Object> event,MemberAuth auth,boolean dev) {
        try {
            String host=str(event,"requestContext","domainName"),path=str(event,"rawPath");
            require(dev?host.equals("127.0.0.1:47921"):Set.of("gabrielisntcrazy.com","www.gabrielisntcrazy.com").contains(host));
            require((PATHS.contains(path)||dev&&path.equals("/touch"))&&"POST".equals(str(event,"requestContext","http","method")));
            require(str(event,"headers","origin").equals("https://"+host)&&str(event,"headers","content-type").split(";",2)[0].equals("application/x-www-form-urlencoded"));
            var fields=form(event,4096,3);
            String sid=cookie(event,SESSION);
            if(Set.of("/session","/touch","/logout").contains(path)) {
                require(fields.isEmpty()&&!sid.isEmpty());
                if(path.equals("/logout")) {
                    auth.logout(sid);
                    return reply(200,Map.of(),set(SESSION,"",0),set(STEP,"",0));
                }
                var result=auth.check(sid,path.equals("/touch"));
                if(!dev) result.remove("subject");
                return reply(200,result);
            }
            if(!auth.withinLimit(str(event,"requestContext","http","sourceIp"))) return reply(429,Map.of("error","Try again later."));
            Map<String,Object> result;
            if(path.equals("/challenge")) {
                require(fields.keySet().equals(Set.of("value")));
                result=auth.answer(cookie(event,STEP),fields.get("value"));
            } else {
                boolean admin=path.equals("/admin");
                String role=admin?"admin":fields.remove("role");
                require(admin=="admin".equals(role)&&fields.keySet().equals(Set.of("username","password")));
                result=auth.begin(fields.get("username"),fields.get("password"),role);
            }
            if(result.containsKey("session")) {
                if(!sid.isEmpty()) auth.logout(sid);
                return reply(200,Map.of("signedIn",true),set(STEP,"",0),set(SESSION,str(result,"session"),28800));
            }
            return reply(200,result,set(STEP,(String)result.remove("handle"),180));
        } catch(IllegalArgumentException e) {return denied();}
        catch(Aws.Failure e) {return DENIALS.contains(e.code)?denied():unavailable();}
    }
    public Map<String,Object> handleRequest(Map<String,Object> event) {
        return handle(event,Aws::new,System::getenv);
    }
    static Map<String,Object> handle(Map<String,Object> event,Supplier<Aws> factory,Function<String,String> env) {
        Map<String,Object> result;
        try {
            var a=factory.get();
            String pool=env.apply("POOL"),client=env.apply("CLIENT");
            var details=a.call("cognito-idp","DescribeUserPoolClient",Map.of("UserPoolId",pool,"ClientId",client));
            var auth=new MemberAuth(a,pool,client,str(details,"UserPoolClient","ClientSecret"),env.apply("TABLE"),()->System.currentTimeMillis()/1000);
            result=dispatch(event,auth,Boolean.parseBoolean(env.apply("DEV")));
        } catch(RuntimeException e) { result=unavailable(); }
        String path=str(event,"rawPath");
        System.out.println(Json.stringify(map("action",PATHS.contains(path)?path:"unknown","id",str(event,"requestContext","requestId"),
            "time",System.currentTimeMillis()/1000,"status",result.get("statusCode"))));
        return result;
    }
}
