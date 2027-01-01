import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Supplier;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Explicit synthetic-account integration and recovery operations. No automatic invocation. */
final class Drills extends Dev {
    static final String VAULT="project-gee-synthetic-dev";
    interface Pause { void sleep(long millis) throws InterruptedException; }
    static void waitFor(int tries,int seconds,Pause pause,java.util.function.BooleanSupplier complete) throws InterruptedException {
        for(int retry=0;retry<tries;retry++) {
            if(complete.getAsBoolean()) return;
            pause.sleep(seconds*1000L);
        }
        throw new IllegalStateException("DEV operation timed out");
    }
    static void integration(Path receipts,DevStore store,Pause pause) throws Exception {
        require(!Files.isSymbolicLink(receipts));
        var jobs=Files.exists(receipts)?parse(Files.readAllBytes(receipts)):map();
        require(Media.FIXTURES.values().containsAll(jobs.keySet()));
        for(var fixture:Media.FIXTURES.entrySet()) {
            String name=fixture.getValue().toString();
            if(jobs.containsKey(name)) continue;
            var row=Pipeline.intake(store,Media.sample(fixture.getKey()),"Contemporaneous Evidence",List.of("Medical"),"SELF",
                "A fictional training sample for pipeline verification.","2026-12-30",List.of(),null);
            jobs.put(name,row.get("id")); Files.write(receipts,bytes(jobs),StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING,LinkOption.NOFOLLOW_LINKS);
        }
        var states=map();
        waitFor(80,5,pause,()->{
            jobs.forEach((name,id)->{
                var row=store.get(id.toString());
                require(!row.containsKey("timeline") && Boolean.TRUE.equals(row.get("draft")) && name.equals(Media.FIXTURES.get(row.get("sha"))));
                String status=str(row,"status");
                if(status.equals("SCAN") && "NO_THREATS_FOUND".equals(store.scanStatus(id.toString(),str(row,"version"))))
                    Pipeline.route(store,id.toString(),str(row,"version"));
                if(!status.equals(states.put(name,status))) System.out.println(name+" "+status);
            });
            return new HashSet<>(states.values()).equals(Set.of("REVIEW"));
        });
        System.out.println("All jobs held for owner review.");
    }
    static void metric(Aws aws,String name) {
        aws.call("cloudwatch","PutMetricData",map("Namespace","ProjectGee/DEV","MetricData",List.of(map("MetricName",name,"Value",1,"Unit","Count"))));
    }
    static Map<String,Object> table(DevStore store,String name) {
        return obj(store.db("DescribeTable",map("TableName",name)),"Table");
    }
    static String kms(Map<String,Object> info) { return str(obj(info,"SSEDescription"),"KMSMasterKeyArn"); }
    static void validate(Map<String,Object> info,String key,String arn) {
        require(arn.equals(info.get("TableArn")) && "ACTIVE".equals(info.get("TableStatus")) && key.equals(kms(info))
            && rows(info.get("GlobalSecondaryIndexes")).stream().anyMatch(i->"Timeline".equals(i.get("IndexName"))));
    }
    static void recovery(DevStore store,Pause pause) throws Exception {
        try {
            String name=store.table,token=token(12),target="project-g-dev-restore-"+token;
            var backups=obj(store.db("DescribeContinuousBackups",map("TableName",name)),"ContinuousBackupsDescription","PointInTimeRecoveryDescription");
            require("ENABLED".equals(backups.get("PointInTimeRecoveryStatus")));
            var marker=map("id","check-"+token,"status","RECOVERY_TEST","expires",epoch()+86400);
            store.insert(marker);
            String arn=str(obj(store.db("CreateBackup",map("TableName",name,"BackupName",target)),"BackupDetails"),"BackupArn");
            waitFor(120,5,pause,()->"AVAILABLE".equals(obj(store.db("DescribeBackup",map("BackupArn",arn)),"BackupDescription","BackupDetails").get("BackupStatus")));
            var key=attributes(map("id",marker.get("id")));
            store.db("DeleteItem",map("TableName",name,"Key",key)); require(store.get(str(marker,"id")).isEmpty());
            String kms=kms(table(store,name));
            store.db("RestoreTableFromBackup",map("TargetTableName",target,"BackupArn",arn,"SSESpecificationOverride",map("Enabled",true,"SSEType","KMS","KMSMasterKeyId",kms)));
            waitFor(180,10,pause,()->"ACTIVE".equals(table(store,target).get("TableStatus")));
            String expected="arn:aws:dynamodb:"+REGION+":"+ACCOUNT+":table/"+target;
            try {
                validate(table(store,target),kms,expected);
                require(attributes(marker).equals(store.db("GetItem",map("TableName",target,"Key",key,"ConsistentRead",true)).get("Item")));
            } finally {
                if(expected.equals(table(store,target).get("TableArn"))) {
                    store.db("DeleteTable",map("TableName",target));
                    waitFor(120,5,pause,()->{
                        try { table(store,target); return false; }
                        catch(Aws.Failure e) { if(e.code.equals("ResourceNotFoundException")) return true; throw e; }
                    });
                }
            }
            String path="recovery/"+token;
            byte[] original="Synthetic stable version".getBytes(UTF_8),changed="Synthetic changed version".getBytes(UTF_8);
            String v1=store.put(path,original),v2=store.put(path,changed);
            require(!v1.equals(v2));
            String v3=store.put(path,store.read(path,v1));
            require(Arrays.equals(store.read(path,v3),original) && Arrays.equals(store.read(path,null),original) && Arrays.equals(store.read(path,v2),changed));
            metric(store.aws,"RecoveryPassed");
            store.db("DeleteBackup",map("BackupArn",arn));
        } catch(Exception e) { metric(store.aws,"RecoveryFailure"); throw e; }
    }
    static Map<String,Object> backup(Aws aws,String path,Map<String,Object> content) {
        return parse(aws.request("backup",content==null?"GET":"PUT",path,Map.of(),Map.of("content-type","application/json"),
            content==null?new byte[0]:bytes(content)));
    }
    static void operations(DevStore store,Pause pause) throws Exception {
        var aws=store.aws;
        var output=outputs(aws,"project-gee-operations-dev");
        String queue=str(output,"AlertQueue"),alarm="ProjectGee-DEV-AlertTest";
        require(rows(aws.call("cloudwatch","DescribeAlarms",map("AlarmNamePrefix","ProjectGee-DEV-")).get("MetricAlarms")).size()>=10);
        require(str(aws.call("cloudwatch","GetDashboard",map("DashboardName","ProjectGee-DEV")),"DashboardBody").contains("fixture-activity"));
        var attrs=obj(aws.call("sqs","GetQueueAttributes",map("QueueUrl",queue,"AttributeNames",List.of("KmsMasterKeyId"))),"Attributes");
        require(!str(attrs,"KmsMasterKeyId").isBlank());
        var canary=rows(aws.call("cloudwatch","DescribeAlarms",map("AlarmNames",List.of(alarm))).get("MetricAlarms")).getFirst();
        require("AlertTest".equals(canary.get("MetricName")) && "ProjectGee/DEV".equals(canary.get("Namespace")));
        if("ALARM".equals(canary.get("StateValue")))
            aws.call("cloudwatch","SetAlarmState",map("AlarmName",alarm,"StateValue","OK","StateReason","Reset the isolated synthetic test only"));
        long start=System.currentTimeMillis();
        metric(aws,"AlertTest");
        String job=str(backup(aws,"/backup-jobs",map("BackupVaultName",VAULT,"ResourceArn",store.tableArn(),
            "IamRoleArn",str(output,"BackupRoleArn"),"Lifecycle",map("DeleteAfterDays",7))),"BackupJobId");
        System.out.println("Synthetic backup "+job);
        boolean notified=false;
        for(int i=0;i<240;i++) {
            String state=str(backup(aws,"/backup-jobs/"+job,null),"State");
            require(!Set.of("FAILED","ABORTED","EXPIRED").contains(state));
            if(!notified) {
                var page=aws.call("sqs","ReceiveMessage",map("QueueUrl",queue,"MaxNumberOfMessages",10,"WaitTimeSeconds",5,"AttributeNames",List.of("SentTimestamp")));
                for(var msg:rows(page.get("Messages"))) {
                    var detail=obj(Json.parse(str(msg,"Body")),"detail");
                    var request=map("QueueUrl",queue,"ReceiptHandle",msg.get("ReceiptHandle"));
                    if(alarm.equals(detail.get("alarmName")) && Long.parseLong(str(obj(msg,"Attributes"),"SentTimestamp"))>=start) {
                        require("ALARM".equals(obj(detail,"state").get("value")));
                        aws.call("sqs","DeleteMessage",request); notified=true;
                    } else {
                        request.put("VisibilityTimeout",15); aws.call("sqs","ChangeMessageVisibility",request);
                    }
                }
            }
            if(notified && state.equals("COMPLETED")) return;
            pause.sleep(5000);
        }
        throw new IllegalStateException("Verify DEV alarm and backup");
    }
    static void vault(String jobId,Supplier<DevStore> stores,Pause pause) throws Exception {
        require(jobId.matches("[a-zA-Z0-9-]{1,128}"));
        var store=stores.get();
        var aws=store.aws;
        var job=backup(aws,"/backup-jobs/"+jobId,null);
        require(store.tableArn().equals(job.get("ResourceArn")) && "COMPLETED".equals(job.get("State")) && VAULT.equals(job.get("BackupVaultName")));
        String point=str(job,"RecoveryPointArn");
        require(point.startsWith("arn:aws:backup:"+REGION+":"+ACCOUNT+":recovery-point:") || point.startsWith(store.tableArn()+"/backup/"));
        String path="/backup-vaults/"+VAULT+"/recovery-points/"+point;
        String vaultKey=str(backup(aws,path,null),"EncryptionKeyArn");
        var meta=obj(backup(aws,path+"/restore-metadata",null),"RestoreMetadata");
        require(store.table.equals(meta.get("originalTableName")) && "KMS".equals(meta.get("encryptionType")));
        String key=kms(table(store,store.table));
        require(key.equals(meta.get("kmsMasterKeyArn")));
        String target="project-gee-dev-drill-"+token(9),arn="arn:aws:dynamodb:"+REGION+":"+ACCOUNT+":table/"+target;
        var keys=List.of(key,vaultKey);
        var policy=DeployWatch.policy(List.of(DeployWatch.allow("dynamodb:RestoreTableFromAwsBackup dynamodb:DescribeTable",arn),
            DeployWatch.allow("kms:DescribeKey kms:Decrypt kms:GenerateDataKey kms:Encrypt kms:ReEncryptFrom kms:ReEncryptTo kms:GenerateDataKeyWithoutPlaintext",keys),
            DeployWatch.restricted("kms:CreateGrant",keys,map("Bool",map("kms:GrantIsForAWSResource","true")))));
        var trust=DeployWatch.policy(List.of(map("Effect","Allow","Principal",map("Service","backup.amazonaws.com"),"Action","sts:AssumeRole",
            "Condition",map("StringEquals",map("aws:SourceAccount",ACCOUNT)))));
        var role=obj(aws.call("iam","CreateRole",map("RoleName",target,"AssumeRolePolicyDocument",Json.stringify(trust),
            "Tags",List.of(map("Key","Environment","Value","DEV")))),"Role");
        try {
            aws.call("iam","PutRolePolicy",map("RoleName",target,"PolicyName","RestoreOneTable","PolicyDocument",Json.stringify(policy)));
            pause.sleep(18000);
            String op=str(backup(aws,"/restore-jobs",map("RecoveryPointArn",point,"IamRoleArn",role.get("Arn"),"ResourceType","DynamoDB",
                "Metadata",map("encryptionType","KMS","kmsMasterKeyArn",key,"targetTableName",target))),"RestoreJobId");
            waitFor(180,10,pause,()->{
                var result=backup(aws,"/restore-jobs/"+op,null);
                require(!Set.of("FAILED","ABORTED").contains(result.get("Status")));
                if(!"COMPLETED".equals(result.get("Status"))) return false;
                require(arn.equals(result.get("CreatedResourceArn"))); return true;
            });
            validate(table(store,target),key,arn);
            var records=store.scan(target,null).stream().filter(r->"approved".equals(r.get("timeline")) && r.containsKey("snapshot")).toList();
            require(!records.isEmpty());
            for(var r:records) {
                require(Media.FIXTURES.containsKey(r.get("sha")) && str(r,"id").matches("[0-9A-F]{8}"));
                var saved=parse(store.read(str(r,"snapshot"),str(r,"snapshotVersion")));
                for(String field:List.of("id","seq","pageUIDs")) require(Objects.equals(saved.get(field),r.get(field)));
            }
        } finally {
            try {
                var info=table(store,target);
                if(arn.equals(info.get("TableArn")) && "ACTIVE".equals(info.get("TableStatus"))) store.db("DeleteTable",map("TableName",target));
            } catch(Aws.Failure e) {
                if(!"ResourceNotFoundException".equals(e.code)) throw e;
            } finally {
                try { aws.call("iam","DeleteRolePolicy",map("RoleName",target,"PolicyName","RestoreOneTable")); }
                catch(Aws.Failure e) { if(!"NoSuchEntity".equals(e.code)) throw e; }
                finally { aws.call("iam","DeleteRole",map("RoleName",target)); }
            }
        }
    }
}
