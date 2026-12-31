import java.time.Instant;
import java.util.*;

/** Explicit integration command. Never use a pre-existing table, pool, username, or real email. */
final class CognitoLive extends Web {
    private static final String IDP="cognito-idp";
    private record User(String username,String password,String role,String seed,String subject) {}

    static void waitTable(Aws aws,String table,boolean deleting) throws InterruptedException {
        for (int attempt=0;attempt<60;attempt++) {
            try {
                var description=aws.call("dynamodb","DescribeTable",Map.of("TableName",table));
                if (!deleting && str(description,"Table","TableStatus").equals("ACTIVE")) return;
            } catch (Aws.Failure e) {
                if (!e.code.equals("ResourceNotFoundException")) throw e;
                if (deleting) return;
            }
            Thread.sleep(2000);
        }
        throw new IllegalStateException("Temporary table lifecycle timed out.");
    }

    private static void denied(MemberAuth auth,String session) {
        try { auth.check(session,false); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Session was still active.");
    }
    private static long now() { return Instant.now().getEpochSecond(); }

    private static void exercise(Aws aws,String name,String pool) throws Exception {
        aws.call(IDP,"SetUserPoolMfaConfig",map("UserPoolId",pool,"MfaConfiguration","ON",
                "SoftwareTokenMfaConfiguration",Map.of("Enabled",true)));
        var client=obj(aws.call(IDP,"CreateUserPoolClient",map("UserPoolId",pool,"ClientName",name,"GenerateSecret",true,
                "ExplicitAuthFlows",List.of("ALLOW_ADMIN_USER_PASSWORD_AUTH"),"EnableTokenRevocation",true,
                "PreventUserExistenceErrors","ENABLED","ReadAttributes",List.of("email","email_verified"),
                "WriteAttributes",List.of("email"))).get("UserPoolClient"));
        var auth=new MemberAuth(aws,pool,str(client,"ClientId"),str(client,"ClientSecret"),name,CognitoLive::now);
        var users=new ArrayList<User>();
        for (String role : new TreeSet<>(MemberAuth.ROLES)) {
            String username="synthetic"+users.size(), initial="Aa5!"+token(22), password="Aa5!"+token(22);
            String subject=IdentityTools.create(aws,pool,username,initial,username+"@example.invalid");
            aws.call("dynamodb","PutItem",map("TableName",name,"Item",IdentityTools.grant(subject,role,true),
                    "ConditionExpression","attribute_not_exists(pk)"));
            var challenge=auth.begin(username,initial,role);
            require("NEW_PASSWORD_REQUIRED".equals(challenge.get("challenge")));
            var setup=auth.answer(str(challenge,"handle"),password);
            require("MFA_SETUP".equals(setup.get("challenge")));
            String seed=str(setup,"setupKey");
            String session=str(auth.answer(str(setup,"handle"),AuthTests.otp(seed,now())),"session");
            require(role.equals(auth.check(session,true).get("role")));
            auth.logout(session);
            denied(auth,session);
            users.add(new User(username,password,role,seed,subject));
            System.out.println("PASS "+role+" enrolment, MFA and logout");
        }
        Thread.sleep(31_000);
        for (var user : users) {
            var challenge=auth.begin(user.username,user.password,user.role);
            require("SOFTWARE_TOKEN_MFA".equals(challenge.get("challenge")));
            String session=str(auth.answer(str(challenge,"handle"),AuthTests.otp(user.seed,now())),"session");
            require(user.role.equals(auth.check(session,false).get("role")));
            aws.call("dynamodb","PutItem",map("TableName",name,"Item",IdentityTools.grant(user.subject,user.role,false),
                    "ConditionExpression","attribute_exists(pk)"));
            denied(auth,session);
            System.out.println("PASS "+user.role+" returning MFA and revocation");
        }
    }
    static void run(Aws aws) throws Exception {
        IdentityTools.account(aws);
        String name="project-g-synthetic-login-"+IdentityTools.random(5);
        aws.call("dynamodb","CreateTable",map("TableName",name,
                "KeySchema",List.of(Map.of("AttributeName","pk","KeyType","HASH")),
                "AttributeDefinitions",List.of(Map.of("AttributeName","pk","AttributeType","S")),
                "BillingMode","PAY_PER_REQUEST","SSESpecification",map("Enabled",true,"SSEType","KMS"),
                "Tags",List.of(Map.of("Key","Environment","Value","DEV"))));
        String pool=null;
        try {
            waitTable(aws,name,false);
            var created=aws.call(IDP,"CreateUserPool",map("PoolName",name,
                    "AdminCreateUserConfig",Map.of("AllowAdminCreateUserOnly",true),"UsernameConfiguration",Map.of("CaseSensitive",false),
                    "Policies",map("PasswordPolicy",map("MinimumLength",15,"RequireSymbols",true,"RequireNumbers",true,
                            "RequireUppercase",true,"RequireLowercase",true,"TemporaryPasswordValidityDays",1)),
                    "Schema",List.of(map("Name","email","AttributeDataType","String","Required",true,"Mutable",true)),
                    "UserPoolTags",Map.of("Environment","DEV")));
            pool=str(created,"UserPool","Id");
            require(!pool.isBlank());
            exercise(aws,name,pool);
        } finally {
            try {
                if (pool!=null && !pool.isBlank()) aws.call(IDP,"DeleteUserPool",Map.of("UserPoolId",pool));
            } finally {
                aws.call("dynamodb","DeleteTable",Map.of("TableName",name));
                waitTable(aws,name,true);
            }
        }
        System.out.println("PASS synthetic environment cleanup");
    }
}
