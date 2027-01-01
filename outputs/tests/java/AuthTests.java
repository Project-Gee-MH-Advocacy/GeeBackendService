import java.util.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.time.Instant;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import static java.nio.charset.StandardCharsets.UTF_8;

/** In-memory service boundary. The session, grant, rate limit and HTTP implementations are the production classes. */
final class AuthTests extends Web {
    static final String ROLE="Friend or Family Member",HOST="gabrielisntcrazy.com",ALPHABET="ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    static String otp(String base32,long seconds) {
        try {
            int bits=0,buffer=0;
            var secret=new ByteArrayOutputStream();
            for(char c:base32.replace("=","").toCharArray()) {
                int n=ALPHABET.indexOf(c); require(n>=0);
                buffer=(buffer<<5)|n; bits+=5;
                if(bits>=8) { bits-=8; secret.write(buffer>>bits); }
            }
            var mac=Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret.toByteArray(),"HmacSHA1"));
            byte[] data=mac.doFinal(ByteBuffer.allocate(8).putLong(seconds/30).array());
            int code=(ByteBuffer.wrap(data,data[19]&15,4).getInt()&0x7fffffff)%1000000;
            return String.format(Locale.ROOT,"%06d",code);
        } catch(java.security.GeneralSecurityException e) {throw new AssertionError(e);}
    }
    static final class Memory extends Aws {
        final Map<String,Map<String,Object>> rows=new HashMap<>();
        final Map<String,String> password=new HashMap<>(),subjects=new HashMap<>(),secrets=new HashMap<>();
        boolean disabled,skipMfa,fixture;
        int attempts;
        long now=1000;
        final MemberAuth auth=new MemberAuth(this,"pool","client","secret","sessions",()->now);
        void grant(String user,String sub,String role,String pass) {
            password.put(user,pass);subjects.put(user,sub);
            rows.put("grant#"+sub,map("pk","grant#"+sub,"role",role,"version",1,"active",true,"verified",true));
        }
        void verify(String user,String code) {
            long t=Instant.now().getEpochSecond();
            require(fixture?code.equals("123456"):code.equals(otp(secrets.get(user),t))||code.equals(otp(secrets.get(user),t-30)));
        }
        @Override public Map<String,Object> call(String svc,String op,Map<String,?> a) {
            String name=str(a,"Session");
            var success=map("AuthenticationResult",map("AccessToken","synthetic"));
            if(svc.equals("dynamodb")) {
                require("sessions".equals(a.get("TableName")));
                String pk=str(a,"Key","pk","S");
                switch(op) {
                    case "PutItem" -> {
                        var record=MemberAuth.decode(a.get("Item"));
                        require(rows.putIfAbsent(str(record,"pk"),record)==null);
                        return map();
                    }
                    case "DeleteItem","GetItem" -> {
                        var record=op.equals("GetItem")?rows.get(pk):rows.remove(pk);
                        return record==null?map():map(op.equals("GetItem")?"Item":"Attributes",MemberAuth.encode(record));
                    }
                    case "UpdateItem" -> {
                        var v=MemberAuth.decode(a.get("ExpressionAttributeValues"));
                        if(pk.startsWith("limit#")) {
                            var row=rows.computeIfAbsent(pk,k->map());
                            row.put("attempts",number(row,"attempts")+number(v,":one"));
                            return map("Attributes",MemberAuth.encode(row));
                        }
                        var row=rows.get(pk);
                        require(row!=null&&number(row,"idle")>now&&number(row,"expires")>now);
                        row.put("idle",v.get(":deadline")); return map();
                    }
                    default -> throw new AssertionError(op);
                }
            }
            require(svc.equals("cognito-idp"));
            switch(op) {
                case "AdminGetUser" -> {
                    String user=str(a,"Username");
                    require(subjects.containsKey(user));
                    return map("Enabled",!disabled,"UserStatus","CONFIRMED","UserAttributes",List.of(map("Name","sub","Value",subjects.get(user))));
                }
                case "AdminInitiateAuth" -> {
                    attempts++;
                    String user=str(a,"AuthParameters","USERNAME");
                    require(str(a,"AuthParameters","PASSWORD").equals(password.get(user)));
                    require(str(a,"AuthParameters","SECRET_HASH").equals(auth.credentials(user).get("SECRET_HASH")));
                    if(skipMfa) return success;
                    return map("Session",user,"ChallengeName",secrets.containsKey(user)?"SOFTWARE_TOKEN_MFA":"NEW_PASSWORD_REQUIRED");
                }
                case "AssociateSoftwareToken" -> {
                    StringBuilder key=new StringBuilder();
                    for(int i=0;i<32;i++) key.append(ALPHABET.charAt(RNG.nextInt(32)));
                    secrets.put(name,key.toString());
                    return map("SecretCode",key.toString(),"Session",name);
                }
                case "VerifySoftwareToken" -> {
                    verify(name,str(a,"UserCode")); return map("Status","SUCCESS","Session",name);
                }
                case "AdminRespondToAuthChallenge" -> {
                    String challenge=str(a,"ChallengeName");
                    if(challenge.equals("NEW_PASSWORD_REQUIRED")) {
                        password.put(name,str(a,"ChallengeResponses","NEW_PASSWORD"));
                        return map("ChallengeName","MFA_SETUP","Session",name);
                    }
                    if(challenge.equals("SOFTWARE_TOKEN_MFA")) verify(name,str(a,"ChallengeResponses","SOFTWARE_TOKEN_MFA_CODE"));
                    return success;
                }
                default -> throw new AssertionError(op);
            }
        }
    }
    final Memory m=new Memory();
    final MemberAuth auth=m.auth;
    AuthTests() {
        m.fixture=true;
        m.grant("alex","123",ROLE,"example");
        m.secrets.put("alex","sample");
    }
    static void denied(Runnable check) {
        try{ check.run(); } catch(IllegalArgumentException ok) {return;}
        throw new AssertionError("Accepted an invalid session or challenge");
    }
    String begin(){return str(auth.begin("alex","example",ROLE),"handle");}
    String login(){return str(auth.answer(begin(),"123456"),"session");}
    static Map<String,Object> event(String host,String origin,String path,String body,List<?> cookies) {
        return map("rawPath",path,"headers",map("origin",origin,"content-type","application/x-www-form-urlencoded"),
            "requestContext",map("domainName",host,"http",map("method","POST","sourceIp","127.0.0.1")),"cookies",cookies,"body",body);
    }
    Map<String,Object> post(String path,String body,String cookie,int code) {
        var reply=LoginGateway.dispatch(event(HOST,"https://"+HOST,path,body,List.of(cookie)),auth,false);
        require(number(reply,"statusCode")==code);
        return reply;
    }
    static String cookieAt(Object response,int i){return list(at(response,"cookies")).get(i).toString().split(";",2)[0];}
    void run(String test) {
        switch(test) {
            case "mfa_replay_logout" -> {
                String h=begin(),token=str(auth.answer(h,"123456"),"session");
                denied(()->auth.answer(h,"123456"));
                require(auth.check(token,true).get("role").equals(ROLE)&&!m.rows.toString().contains(token));
                auth.logout(token);
                denied(()->auth.check(token,false));
            }
            case "setup" -> {
                m.secrets.clear();
                denied(()->auth.answer(begin(),"short"));
                var step=auth.answer(begin(),"Synthetic passphrase 123!");
                require(str(step,"setupKey").length()==32);
                require(auth.answer(str(step,"handle"),"123456").containsKey("session"));
                require(otp("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ",59).equals("287082"));
            }
            case "denials" -> {
                for(String k:List.of("active","verified","role")) {
                    m.grant("alex","123",ROLE,"example");
                    m.rows.get("grant#123").put(k,k.equals("role")?"admin":false);
                    denied(this::login);
                }
                m.rows.clear();denied(this::login);
                m.skipMfa=true;denied(this::begin);
            }
            case "revocation" -> {
                String first=login();
                m.rows.get("grant#123").put("version",2);
                denied(()->auth.check(first,false));
                String second=login();m.disabled=true;
                denied(()->auth.check(second,false));
            }
            case "expiry" -> {
                String h=begin();m.now+=181;denied(()->auth.answer(h,"123456"));
                String t=login();m.now+=901;denied(()->auth.check(t,false));
                String next=login();m.now+=28801;denied(()->auth.check(next,false));
            }
            case "http_roles" -> {
                for(String role:MemberAuth.ROLES) {
                    m.grant("alex","123",role,"example");
                    boolean admin=role.equals("admin");
                    var step=post(admin?"/admin":"/sign-in","username=alex&password=example"+(admin?"":"&role="+Aws.enc(role)),"",200);
                    require(!str(step,"body").contains("handle"));
                    var r=post("/challenge","value=123456",cookieAt(step,0),200);
                    require(!str(r,"body").contains("synthetic")&&list(r.get("cookies")).get(1).toString().contains("HttpOnly; Secure; SameSite=Strict"));
                    String cookie=cookieAt(r,1);
                    require(str(post("/session","",cookie,200),"body").contains(role));
                    post("/logout","",cookie,200);post("/session","",cookie,403);
                }
            }
            case "cross_origin_and_role" -> {
                for(String path:List.of("/sign-in","/admin")) post(path,"username=alex&password=example&role=admin","",403);
                for(String bad:List.of("null","http://"+HOST,"https://example.invalid")) {
                    var reply=LoginGateway.dispatch(event(HOST,bad,"/admin","username=alex&password=example",List.of()),auth,false);
                    require(number(reply,"statusCode")==403);
                }
                post("/admin","username=alex&username=alex&password=example","",403);
                require(m.attempts==0);
            }
            case "rate_limit" -> {
                for(int i=0;i<12;i++) post("/sign-in","","",403);
                post("/sign-in","","",429);m.now+=61; post("/sign-in","","",403);
            }
            default -> throw new IllegalArgumentException();
        }
    }
    static void broker() throws IOException {
        var store=new Memory();
        Object answers=null;
        var reader=new BufferedReader(new InputStreamReader(System.in,UTF_8));
        for(String line;(line=reader.readLine())!=null;) {
            try {
                var r=obj(Json.parse(line));
                Object out;
                switch(str(r,"op")) {
                    case "create" -> {
                        String id=UUID.randomUUID().toString();
                        store.grant(str(r,"username"),id,str(r,"role"),str(r,"password"));
                        out=id;
                    }
                    case "revoke" -> {store.rows.remove("grant#"+str(r,"sub"));out=true;}
                    case "answers" -> {if(r.containsKey("keys")) answers=r.get("keys");out=answers;}
                    case "invoke" -> {
                        String host="127.0.0.1:47921",path=str(r,"path");
                        if(path.equals("/logout")) store.now+=61;
                        var req=event(host,"https://"+host,path,str(r,"body"),list(r.get("cookies")));
                        var result=LoginGateway.dispatch(req,store.auth,true);
                        out=map("status",result.get("statusCode"),"body",Json.parse(str(result,"body")),
                            "cookies",result.get("cookies"),"requestId",UUID.randomUUID().toString());
                    }
                    default -> throw new IllegalArgumentException();
                }
                System.out.println(Json.stringify(map("result",out)));
            } catch(RuntimeException bad) {System.out.println("{\"error\":true}");}
        }
    }
    public static void main(String[] args) throws IOException {
        if(args[0].equals("login_broker")) {broker();return;}
        boolean ran=false;
        for(String name:List.of("mfa_replay_logout","setup","denials","revocation","expiry","http_roles","cross_origin_and_role","rate_limit")) {
            String id="test_member_auth."+name;
            if(args[0].equals("all")||args[0].equals("test_member_auth")||args[0].equals(id)) {
                new AuthTests().run(name);
                System.out.println("PASS "+id);ran=true;
            }
        }
        require(ran);
    }
}
