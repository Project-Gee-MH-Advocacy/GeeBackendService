import java.io.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.zip.*;

/** Explicit operator entry point. Never used by package builds, preflight or tests. */
final class DeployWatch extends Dev {
    static final String STACK="project-gee-sonnet-watch-dev";
    static final String ARN="arn:aws:";
    static final String SUFFIX=":"+REGION+":"+ACCOUNT+":";
    static final String PROFILE_ARN=ARN+"bedrock"+SUFFIX+"inference-profile/"+Sonnet.MODEL;
    static final String RULE=ARN+"events"+SUFFIX+"rule/"+SonnetWatch.NAME;
    static Map<String,Object> arn(String resource) { return map("Fn::GetAtt",List.of(resource,"Arn")); }
    static Map<String,Object> allow(String actions,Object resource) {
        return map("Effect","Allow","Action",List.of(actions.split(" ")),"Resource",resource);
    }
    static Map<String,Object> restricted(String actions,Object resource,Map<String,Object> condition) {
        var result=allow(actions,resource); result.put("Condition",condition); return result;
    }
    static Map<String,Object> access(String table,String actions,String key) {
        return restricted(actions,ARN+"dynamodb"+SUFFIX+"table/"+table,
            map("ForAllValues:StringEquals",map("dynamodb:LeadingKeys",List.of(key)),"Null",map("dynamodb:LeadingKeys","false")));
    }
    static Map<String,Object> resource(String kind,Map<String,Object> properties) {
        return map("Type","AWS::"+kind,"Properties",properties);
    }
    static Map<String,Object> policy(List<?> statements) { return map("Version","2012-10-17","Statement",statements); }
    static Map<String,Object> role(String name,List<?> statements) {
        var trust=policy(List.of(map("Effect","Allow","Action","sts:AssumeRole","Principal",map("Service","lambda.amazonaws.com"))));
        return resource("IAM::Role",map("AssumeRolePolicyDocument",trust,
            "Policies",List.of(map("PolicyName",name,"PolicyDocument",policy(statements)))));
    }
    static Map<String,Object> template(String table,String mailbox,Map<String,Object> code,String logsKey,String tableKey) {
        require(table.startsWith("project-g-identity-dev-Sessions-") && code.get("S3Bucket").equals(BUCKET)
            && str(code,"S3Key").matches("build/sonnet-watch/[a-f0-9]{64}\\.zip") && !str(code,"S3ObjectVersion").isBlank());
        var resources=map();
        String address=ARN+"ses"+SUFFIX+"identity/"+mailbox;
        var common=List.of(
            restricted("kms:Decrypt kms:Encrypt kms:GenerateDataKey kms:DescribeKey",tableKey,
                map("StringEquals",map("kms:ViaService","dynamodb."+REGION+".amazonaws.com"))),
            restricted("servicequotas:GetServiceQuota bedrock:GetModelInvocationLoggingConfiguration","*",map("StringEquals",map("aws:RequestedRegion",REGION))),
            allow("bedrock:GetInferenceProfile",PROFILE_ARN));
        for(boolean chat:List.of(true,false)) {
            String name=chat?FictionalChat.NAME:SonnetWatch.NAME, prefix=chat?"Chat":"";
            resources.put(prefix+"Logs",resource("Logs::LogGroup",map("LogGroupName","/aws/lambda/"+name,"KmsKeyId",logsKey,"RetentionInDays",30)));
            var rules=new ArrayList<>(common);
            rules.add(allow("logs:CreateLogStream logs:PutLogEvents",arn(prefix+"Logs")));
            var env=map("TABLE",table,"DEV_ACCOUNT",map("Ref","AWS::AccountId"));
            if(chat) {
                rules.add(access(table,"dynamodb:GetItem",Sonnet.ACTIVATION));
                rules.add(access(table,"dynamodb:PutItem","dev#sonnet-probe"));
                rules.add(allow("bedrock:InvokeModel",PROFILE_ARN));
                rules.add(restricted("bedrock:InvokeModel",Sonnet.DESTINATIONS,map("StringEquals",map("bedrock:InferenceProfileArn",PROFILE_ARN))));
            } else {
                rules.add(access(table,"dynamodb:GetItem dynamodb:PutItem dynamodb:UpdateItem",Sonnet.ACTIVATION));
                rules.add(allow("lambda:InvokeFunction",arn("Chat")));
                rules.add(allow("events:DisableRule",RULE));
                rules.add(allow("ses:GetEmailIdentity",address));
                rules.add(restricted("ses:SendEmail",address,map("StringEquals",map("ses:FromAddress",mailbox),
                    "ForAllValues:StringEquals",map("ses:Recipients",List.of(mailbox)),"Null",map("ses:Recipients","false"))));
                env.put("OWNER",mailbox);
            }
            resources.put(prefix+"Role",role(chat?"DevFictionalChat":"DevQuotaWatch",rules));
            resources.put(chat?"Chat":"Check",resource("Lambda::Function",map("FunctionName",name,"Role",arn(prefix+"Role"),
                "Runtime","java21","Handler",(chat?"FictionalChat":"SonnetWatch")+"::handleRequest","Code",code,
                "MemorySize",512,"Timeout",chat?35:50,"Environment",map("Variables",env))));
        }
        resources.put("Retries",resource("Lambda::EventInvokeConfig",map("FunctionName",map("Ref","Check"),"Qualifier","$LATEST",
            "MaximumRetryAttempts",0,"MaximumEventAgeInSeconds",300)));
        resources.put("AllowSchedule",resource("Lambda::Permission",map("Action","lambda:InvokeFunction","Principal","events.amazonaws.com",
            "FunctionName",arn("Check"),"SourceArn",RULE,"SourceAccount",ACCOUNT)));
        var timer=resource("Events::Rule",map("Name",SonnetWatch.NAME,"State","ENABLED","ScheduleExpression","rate(30 minutes)",
            "Targets",List.of(map("Arn",arn("Check"),"Id","CheckSonnet","Input",Json.stringify(map("operation","check-dev-quota")),
            "RetryPolicy",map("MaximumRetryAttempts",2,"MaximumEventAgeInSeconds",300)))));
        timer.put("DependsOn",List.of("AllowSchedule","Retries")); resources.put("Timer",timer);
        for(boolean lambda:List.of(true,false)) {
            String metric=lambda?"Errors":"FailedInvocations";
            resources.put(metric,resource("CloudWatch::Alarm",map("AlarmName","ProjectGee-DEV-Sonnet"+metric,"Namespace",lambda?"AWS/Lambda":"AWS/Events",
                "MetricName",metric,"Statistic","Sum","Dimensions",List.of(map("Name",lambda?"FunctionName":"RuleName","Value",SonnetWatch.NAME)),
                "Period",300,"EvaluationPeriods",1,"Threshold",1,"ComparisonOperator","GreaterThanOrEqualToThreshold","TreatMissingData","notBreaching")));
        }
        return map("Resources",resources);
    }
    static byte[] archive() throws IOException {
        return archive(type->type.getResourceAsStream("/"+type.getName()+".class"));
    }
    static byte[] archive(java.util.function.Function<Class<?>,InputStream> classes) throws IOException {
        var out=new ByteArrayOutputStream();
        try(var zip=new ZipOutputStream(out)) {
            for(Class<?> type:List.of(Aws.class,Aws.Failure.class,Aws.Response.class,Json.class,Dev.class,Invitations.class,
                Sonnet.class,FictionalChat.class,FictionalChat.Topic.class,SonnetWatch.class,DevPrompt.class)) {
                String file=type.getName()+".class";
                try(var in=classes.apply(type)) {
                    require(in!=null);
                    var entry=new ZipEntry(file);
                    entry.setTimeLocal(LocalDateTime.of(2025,1,1,0,0)); zip.putNextEntry(entry);
                    in.transferTo(zip); zip.closeEntry();
                }
            }
            for(var prompt:DevPrompt.values()) {
                var entry=new ZipEntry(prompt.path);
                entry.setTimeLocal(LocalDateTime.of(2025,1,1,0,0)); zip.putNextEntry(entry);
                zip.write(Dev.resource(prompt.path)); zip.closeEntry();
            }
        }
        return out.toByteArray();
    }
    static void deploy(String op,java.util.function.Supplier<Aws> clients,Drills.Pause pause) throws Exception {
        require(Set.of("create","update").contains(op));
        var aws=clients.get();
        String table=str(outputs(aws,"project-g-identity-dev"),"SessionTable");
        require(table.startsWith("project-g-identity-dev-Sessions-"));
        var encryption=obj(aws.call("dynamodb","DescribeTable",map("TableName",table)),"Table","SSEDescription");
        require("ENABLED".equals(encryption.get("Status")) && !"verified".equals(Sonnet.row(aws,table).get("state")));
        String group="/aws/lambda/project-g-fixture-activity";
        var logs=rows(aws.call("logs","DescribeLogGroups",map("logGroupNamePrefix",group)).get("logGroups"));
        String logsKey=str(logs.stream().filter(r->group.equals(r.get("logGroupName"))).findFirst().orElseThrow(),"kmsKeyId");
        String owner=Invitations.owner(aws);
        var assets=outputs(aws,"project-g-synthetic-dev");
        var store=new DevStore(aws,str(assets,"Records"),str(assets,"Bucket"),str(assets,"ObjectsKey"),Map.of());
        byte[] content=archive();
        String key="build/sonnet-watch/"+digest(content)+".zip";
        var code=map("S3Bucket",store.bucket,"S3Key",key,"S3ObjectVersion",store.put(key,content));
        String body=Json.stringify(template(table,owner,code,logsKey,str(encryption,"KMSMasterKeyArn")));
        aws.call("cloudformation","ValidateTemplate",map("TemplateBody",body));
        aws.call("cloudformation",op.equals("create")?"CreateStack":"UpdateStack",map("StackName",STACK,
            "TemplateBody",body,"Capabilities",List.of("CAPABILITY_IAM"),"Tags",List.of(map("Key","Environment","Value","DEV"),map("Key","Project","Value","ProjectGee"))));
        for(int retry=0;retry<90;retry++) {
            pause.sleep(5000);
            String state=str(rows(aws.call("cloudformation","DescribeStacks",map("StackName",STACK)).get("Stacks")).getFirst(),"StackStatus");
            if(state.equals(op.toUpperCase(Locale.ROOT)+"_COMPLETE")) return;
            require(state.endsWith("_IN_PROGRESS") && !state.contains("ROLLBACK"));
        }
        throw new IllegalStateException("DEV watch timed out");
    }
}
