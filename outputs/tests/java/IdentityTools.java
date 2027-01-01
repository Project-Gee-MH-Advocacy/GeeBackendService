import java.nio.file.*;
import java.util.*;

/** Build independent production and disposable DEV identity templates. Live checks are explicit commands. */
final class IdentityTools extends Web {
    static final String DEV_NAME="project-g-synthetic-identity-dev";
    static final String PROFILE="project-g-dev";
    static final Path SOURCE=Path.of("outputs/AWS/prod/Identity.yml");
    private static final String ANSWERS="""
              AnswerHashes:
                Type: AWS::SecretsManager::Secret
                Properties:
                  Description: Synthetic registration hashes only
                  KmsKeyId: !GetAtt SessionKey.Arn
                  SecretString: '{}'
            Outputs:
              Answers: {Value: !Ref AnswerHashes}
            """;
    static String build(String template,boolean dev) {
        for (var marker : List.of("Runtime: java21","Handler: LoginGateway::handleRequest",
                "S3ObjectVersion: !Ref RuntimeVersion","DEV: 'false'","project-g-production",
                "isolated production","/project-g/private/login","LoginFunction: {Value: !Ref Login}"))
            require(template.contains(marker));
        require(!template.contains("ZipFile:") && !template.contains("AnswerHashes:")
                && !template.contains("DEV: 'true'") && template.indexOf("\nOutputs:\n")>0
                && template.indexOf("\nOutputs:\n")==template.lastIndexOf("\nOutputs:\n"));
        if (!dev) return template;
        String result=template.replace("isolated production","isolated synthetic DEV")
                .replace("project-g-production",DEV_NAME)
                .replace("/project-g/private/login","/project-g/dev/private/login")
                .replace("DEV: 'false'","DEV: 'true'")
                .replace("\nOutputs:\n","\n"+ANSWERS);
        for (var forbidden : List.of("gabrielisntcrazy","project-g-production","/project-g/private/login","DEV: 'false'"))
            require(!result.contains(forbidden));
        return result;
    }
    static void account(Aws aws) {
        require(aws.isProfile(PROFILE) && "436001847949".equals(str(aws.call("sts","GetCallerIdentity",Map.of()),"Account")));
    }
    static Map<String,Object> stack(Aws aws,boolean dev) {
        account(aws);
        String name=dev?"project-g-identity-dev":"project-g-identity-prod";
        var stacks=list(aws.call("cloudformation","DescribeStacks",Map.of("StackName",name)).get("Stacks"));
        require(stacks.size()==1);
        var row=obj(stacks.getFirst());
        require(name.equals(str(row,"StackName")) && Set.of("CREATE_COMPLETE","UPDATE_COMPLETE").contains(str(row,"StackStatus")));
        if (dev) require(list(row.get("Tags")).contains(Map.of("Key","Environment","Value","DEV")));
        else require(Boolean.TRUE.equals(row.get("EnableTerminationProtection")));
        var out=map();
        for (Object item : list(row.get("Outputs"))) {
            String key=str(item,"OutputKey"), value=str(item,"OutputValue");
            require(!key.isBlank() && !value.isBlank() && out.put(key,value)==null);
        }
        require(out.keySet().containsAll(Set.of("Pool","SessionTable","Client","LoginFunction")));
        if (dev) require(out.containsKey("Answers"));
        return out;
    }
    static void verify(Aws aws) {
        var out=stack(aws,false);
        var args=Map.of("UserPoolId",str(out,"Pool"));
        String cognito="cognito-idp";
        var pool=obj(aws.call(cognito,"DescribeUserPool",args).get("UserPool"));
        require("project-g-production".equals(str(pool,"Name")) && "ACTIVE".equals(str(pool,"DeletionProtection")));
        require(Boolean.TRUE.equals(at(pool,"AdminCreateUserConfig","AllowAdminCreateUserOnly"))
                && number(pool,"Policies","PasswordPolicy","MinimumLength")>=15);
        var mfa=aws.call(cognito,"GetUserPoolMfaConfig",args);
        require("ON".equals(str(mfa,"MfaConfiguration")) &&
                Boolean.TRUE.equals(at(mfa,"SoftwareTokenMfaConfiguration","Enabled")));
        var client=obj(aws.call(cognito,"DescribeUserPoolClient",
                Map.of("UserPoolId",str(out,"Pool"),"ClientId",str(out,"Client"))).get("UserPoolClient"));
        require(!str(client,"ClientSecret").isBlank()
                && List.of("ALLOW_ADMIN_USER_PASSWORD_AUTH").equals(client.get("ExplicitAuthFlows"))
                && Boolean.TRUE.equals(client.get("EnableTokenRevocation"))
                && "ENABLED".equals(str(client,"PreventUserExistenceErrors")));
        var tableName=Map.of("TableName",str(out,"SessionTable"));
        var table=obj(aws.call("dynamodb","DescribeTable",tableName).get("Table"));
        require(Boolean.TRUE.equals(table.get("DeletionProtectionEnabled")) &&
                "ENABLED".equals(str(table,"SSEDescription","Status")));
        require(Boolean.TRUE.equals(aws.call("kms","GetKeyRotationStatus",
                Map.of("KeyId",str(table,"SSEDescription","KMSMasterKeyArn"))).get("KeyRotationEnabled")));
        require("ENABLED".equals(str(aws.call("dynamodb","DescribeTimeToLive",tableName),
                "TimeToLiveDescription","TimeToLiveStatus")));
        require("ENABLED".equals(str(aws.call("dynamodb","DescribeContinuousBackups",tableName),
                "ContinuousBackupsDescription","PointInTimeRecoveryDescription","PointInTimeRecoveryStatus")));
    }
    static String random(int count) {
        byte[] bytes=new byte[count];
        RNG.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
    static String create(Aws aws,String pool,String name,String password,String email) {
        var result=aws.call("cognito-idp","AdminCreateUser",map("UserPoolId",pool,"Username",name,
                "TemporaryPassword",password,"MessageAction","SUPPRESS",
                "UserAttributes",List.of(Map.of("Name","email","Value",email))));
        return MemberAuth.sub(at(result,"User","Attributes"));
    }
    static Map<String,Object> grant(String subject,String role,boolean active) {
        return MemberAuth.encode(map("pk","grant#"+subject,"role",role,"active",active,"verified",true,"version",active?1:2));
    }

    static void test() throws Exception {
        String source=Files.readString(SOURCE);
        require(build(source,false).equals(source));
        String dev=build(source,true);
        for (String item : List.of(DEV_NAME,"DEV: 'true'","/project-g/dev/private/login","\n  AnswerHashes:\n",
                "\nOutputs:\n  Answers: {Value: !Ref AnswerHashes}\n","Runtime: java21"))
            require(dev.contains(item));
        for (String bad : List.of(source.replace("java21","other"),source.replace("DEV: 'false'","DEV: 'true'"),
                source+"\nOutputs:\n",source+"\nZipFile:\n")) {
            try { build(bad,true); throw new AssertionError(); }
            catch (IllegalArgumentException expected) { /* Invalid base template. */ }
        }
        IdentityChecks.run();
        System.err.println("PASS identity templates, protected configuration, DEV broker lifecycle and synthetic cleanup");
    }

    public static void main(String[] args) throws Exception {
        require(args.length>0);
        switch (args[0]) {
            case "identity","build_identity" -> {
                require(args.length==2);
                String body=build(Files.readString(SOURCE),args[0].equals("identity"));
                Files.writeString(Path.of(args[1]),body,StandardOpenOption.CREATE_NEW);
            }
            case "verify_identity" -> {
                require(args.length==1);
                verify(new Aws(PROFILE));
                System.out.println("PASS protected production identity, invite-only access, MFA, revocation, encryption and recovery");
            }
            case "identity_bridge" -> {
                require(args.length==1);
                new IdentityBridge(new Aws(PROFILE),"1".equals(System.getenv("GEE_LOGIN_TEST"))).serve();
            }
            case "cognito_live" -> {
                require(args.length==1);
                CognitoLive.run(new Aws(PROFILE));
            }
            default -> throw new IllegalArgumentException("Unknown identity command.");
        }
    }
}
