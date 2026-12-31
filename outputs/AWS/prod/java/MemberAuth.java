import static java.nio.charset.StandardCharsets.UTF_8;
import java.util.*;
import java.util.function.LongSupplier;

/** Only Cognito plus a separately approved, live and versioned grant can issue a session. */
class MemberAuth extends Web {
    static final Set<String> ROLES=Set.of("Friend or Family Member","Medical Treatment Provider","Retained Legal Counsel","admin");
    final Aws aws;
    final String pool,client,secret,table;
    final LongSupplier clock;
    MemberAuth(Aws aws,String pool,String client,String secret,String table,LongSupplier clock) {
        this.aws=aws; this.pool=pool; this.client=client; this.secret=secret; this.table=table; this.clock=clock;
    }
    static String key(String type,String id) {
        require(id!=null&&id.length()>=40&&id.length()<=128);
        return type+"#"+Aws.hash(id.getBytes(UTF_8));
    }
    static Object field(Object v) {
        if(v instanceof Boolean b) return Map.of("BOOL",b);
        if(v instanceof Number n) return Map.of("N",n.toString());
        return Map.of("S",(String)v);
    }
    static Map<String,Object> encode(Map<String,Object> row) {
        var out=map(); row.forEach((k,v)->out.put(k,field(v))); return out;
    }
    static Map<String,Object> decode(Object record) {
        var out=map();
        obj(record).forEach((k,v)->{
            var f=obj(v);
            if(f.containsKey("N")) out.put(k,number(f,"N"));
            else if(f.containsKey("BOOL")) out.put(k,f.get("BOOL"));
            else out.put(k,f.get("S"));
        });
        return out;
    }
    Map<String,Object> db(String action,Map<String,Object> request) {
        request.put("TableName",table);
        return aws.call("dynamodb",action,request);
    }
    Map<String,Object> idp(String action,Map<String,Object> request) {return aws.call("cognito-idp",action,request);}
    Map<String,Object> row(String pk,boolean consume) {
        var item=consume?db("DeleteItem",map("Key",Map.of("pk",field(pk)),"ReturnValues","ALL_OLD")).get("Attributes")
            :db("GetItem",map("Key",Map.of("pk",field(pk)),"ConsistentRead",true)).get("Item");
        require(item!=null);
        return decode(item);
    }
    void put(Map<String,Object> row) { db("PutItem",map("Item",encode(row),"ConditionExpression","attribute_not_exists(pk)")); }
    Map<String,Object> credentials(String username) {
        return map("USERNAME",username,"SECRET_HASH",Base64.getEncoder().encodeToString(Aws.mac(secret.getBytes(UTF_8),username+client)));
    }
    static String sub(Object attrs) {
        for(Object a:list(attrs)) if("sub".equals(str(a,"Name"))&&!str(a,"Value").isEmpty()) return str(a,"Value");
        throw new IllegalArgumentException();
    }
    Map<String,Object> grant(String name,String role) {
        var account=idp("AdminGetUser",map("Username",name,"UserPoolId",pool));
        require(Boolean.TRUE.equals(account.get("Enabled"))&&"CONFIRMED".equals(account.get("UserStatus"))&&ROLES.contains(role));
        String subject=sub(account.get("UserAttributes"));
        var g=row("grant#"+subject,false);
        require(Boolean.TRUE.equals(g.get("active"))&&Boolean.TRUE.equals(g.get("verified"))&&role.equals(g.get("role"))&&number(g,"version")>0);
        return map("subject",subject,"version",number(g,"version"));
    }
    Map<String,Object> begin(String name,String password,String role) {
        require(name!=null&&name.matches("[a-zA-Z0-9._-]{3,32}")&&password!=null&&!password.isEmpty()&&password.length()<=256&&role!=null&&ROLES.contains(role));
        name=name.toLowerCase(Locale.ROOT);
        var args=credentials(name);
        args.put("PASSWORD",password);
        return transition(idp("AdminInitiateAuth",map("UserPoolId",pool,"ClientId",client,"AuthFlow","ADMIN_USER_PASSWORD_AUTH",
            "AuthParameters",args)),name,role,false);
    }
    Map<String,Object> transition(Map<String,Object> response,String name,String role,boolean mfa) {
        String id=token(32);
        long now=clock.getAsLong();
        if(response.containsKey("AuthenticationResult")) {
            require(mfa&&!str(response,"AuthenticationResult","AccessToken").isEmpty());
            var record=grant(name,role);
            record.putAll(map("pk",key("session",id),"username",name,"role",role,"expires",now+28800,"idle",now+900));
            put(record);
            return map("session",id);
        }
        String step=str(response,"ChallengeName"),session=str(response,"Session");
        require(Set.of("NEW_PASSWORD_REQUIRED","MFA_SETUP","SOFTWARE_TOKEN_MFA").contains(step)&&!session.isEmpty());
        var result=map("challenge",step,"handle",id);
        if(step.equals("MFA_SETUP")) {
            var setup=idp("AssociateSoftwareToken",map("Session",session));
            session=str(setup,"Session");
            require(!session.isEmpty()&&!str(setup,"SecretCode").isEmpty());
            result.put("setupKey",setup.get("SecretCode"));
        }
        put(map("pk",key("challenge",id),"role",role,"username",name,"step",step,"challenge",session,"expires",now+180));
        return result;
    }
    Map<String,Object> answer(String id,String value) {
        var row=row(key("challenge",id),true);
        require(number(row,"expires")>clock.getAsLong()&&value!=null);
        String name=str(row,"username"),step=str(row,"step"),session=str(row,"challenge");
        var answers=credentials(name);
        boolean mfa=!step.equals("NEW_PASSWORD_REQUIRED");
        if(!mfa) {
            require(value.length()>=15&&value.length()<=256);
            answers.put("NEW_PASSWORD",value);
        } else {
            require(value.matches("[0-9]{6}"));
            if(step.equals("MFA_SETUP")) {
                var verified=idp("VerifySoftwareToken",map("Session",session,"UserCode",value));
                require("SUCCESS".equals(verified.get("Status")));
                session=str(verified,"Session");
            } else {
                require(step.equals("SOFTWARE_TOKEN_MFA"));
                answers.put("SOFTWARE_TOKEN_MFA_CODE",value);
            }
        }
        return transition(idp("AdminRespondToAuthChallenge",map("UserPoolId",pool,"ClientId",client,"ChallengeName",step,
            "ChallengeResponses",answers,"Session",session)),name,str(row,"role"),mfa);
    }
    Map<String,Object> check(String id,boolean touch) {
        String pk=key("session",id);
        var session=row(pk,false);
        long now=clock.getAsLong(),expires=number(session,"expires");
        require(expires>now&&number(session,"idle")>now);
        var g=grant(str(session,"username"),str(session,"role"));
        require(g.get("subject").equals(session.get("subject"))&&number(g,"version")==number(session,"version"));
        if(touch) db("UpdateItem",map("Key",Map.of("pk",field(pk)),"UpdateExpression","SET idle = :deadline",
            "ConditionExpression","attribute_exists(pk) AND idle > :now AND expires > :now",
            "ExpressionAttributeValues",encode(map(":now",now,":deadline",Math.min(now+900,expires)))));
        return map("subject",session.get("subject"),"role",session.get("role"));
    }
    void logout(String id) { db("DeleteItem",map("Key",Map.of("pk",field(key("session",id))))); }
    boolean withinLimit(String source) {
        long minute=clock.getAsLong()/60;
        var update=db("UpdateItem",map("Key",Map.of("pk",field("limit#"+Aws.hash((minute+"|"+source).getBytes(UTF_8)))),
            "UpdateExpression","SET expires=:ttl ADD attempts :one","ExpressionAttributeValues",encode(map(":ttl",(minute+2)*60,":one",1)),
            "ReturnValues","UPDATED_NEW"));
        long count=number(update,"Attributes","attempts","N");
        return count>0&&count<=12;
    }
}
