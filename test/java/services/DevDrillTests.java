import java.util.*;

/** Script service responses and check ordering, retry bounds and cleanup of temporary resources. */
public final class DevDrillTests extends DevOfflineTests {
    static final String TABLE=DevDataTests.TABLE, KEY=DevDataTests.KEY;
    static final String ROOT_ARN="arn:aws:dynamodb:"+REGION+":"+ACCOUNT+":table/";
    static final String ALARM="ProjectGee-DEV-AlertTest";
    static final Drills.Pause PAUSE=millis->check(millis==5000 || millis==10000 || millis==18000);
    static Map<String,Object> stack(Map<String,?> outputs) {
        return map("Stacks",List.of(map("StackStatus","UPDATE_COMPLETE","Outputs",outputs.entrySet().stream()
                .map(e->map("OutputKey",e.getKey(),"OutputValue",e.getValue())).toList())));
    }
    static Map<String,Object> tableInfo(String name) {
        return map("TableArn",ROOT_ARN+name,"TableStatus","ACTIVE","SSEDescription",map("KMSMasterKeyArn",KEY),
                "GlobalSecondaryIndexes",List.of(map("IndexName","other"),map("IndexName","Timeline")));
    }
    static Map<String,Object> message(String alarm,String time,String id) {
        return map("ReceiptHandle",id,"Attributes",map("SentTimestamp",time),"Body",
                Json.stringify(map("detail",map("alarmName",alarm,"state",map("value","ALARM")))));
    }

    static final class Service extends Aws {
        String target,metric,policyError;
        String point="arn:aws:backup:"+REGION+":"+ACCOUNT+":recovery-point:example";
        final Map<String,Object> job=map("ResourceArn",ROOT_ARN+TABLE,"State","COMPLETED","BackupVaultName",Drills.VAULT);
        final Map<String,Object> meta=map("originalTableName",TABLE,"encryptionType","KMS","kmsMasterKeyArn",KEY);
        final Map<String,Object> alarm=map("MetricName","AlertTest","Namespace","ProjectGee/DEV","StateValue","ALARM");
        final List<String> actions=new ArrayList<>();
        int backupPolls,restorePolls,receives;
        boolean missingAlert,emptyAlarms,unencrypted,failedRestore;
        @Override public Map<String,Object> call(String service,String op,Map<String,?> args) {
            actions.add(op);
            return switch(service+"."+op) {
                case "cloudformation.DescribeStacks" -> {
                    eq(args.get("StackName"),"project-gee-operations-dev");
                    yield stack(map("AlertQueue","queue","BackupRoleArn","role"));
                }
                case "cloudwatch.DescribeAlarms" -> map("MetricAlarms",args.containsKey("AlarmNames")?List.of(alarm):Collections.nCopies(emptyAlarms?0:10,alarm));
                case "cloudwatch.GetDashboard" -> map("DashboardBody","fixture-activity");
                case "cloudwatch.SetAlarmState" -> { eq(args.get("StateValue"),"OK"); yield map(); }
                case "cloudwatch.PutMetricData" -> {
                    metric=str(rows(args.get("MetricData")).getFirst(),"MetricName");
                    eq(args.get("Namespace"),"ProjectGee/DEV"); yield map();
                }
                case "sqs.GetQueueAttributes" -> map("Attributes",map("KmsMasterKeyId",unencrypted?" ":KEY));
                case "sqs.ReceiveMessage" -> {
                    receives++;
                    if (missingAlert || receives==1) yield map();
                    yield map("Messages",List.of(message("other","1","unrelated"),message(ALARM,"0","old"),
                            message(ALARM,Long.toString(System.currentTimeMillis()),"fresh")));
                }
                case "sqs.DeleteMessage" -> { eq(args.get("ReceiptHandle"),"fresh"); yield map(); }
                case "sqs.ChangeMessageVisibility" -> {
                    check(Set.of("old","unrelated").contains(args.get("ReceiptHandle")));
                    eq(args.get("VisibilityTimeout"),15); yield map();
                }
                case "iam.CreateRole" -> {
                    target=str(args,"RoleName");
                    check(target.startsWith("project-gee-dev-drill-"));
                    check(str(args,"AssumeRolePolicyDocument").contains(ACCOUNT));
                    yield map("Role",map("Arn","role"));
                }
                case "iam.PutRolePolicy" -> {
                    check(str(args,"PolicyDocument").contains(ROOT_ARN+target)); yield map();
                }
                case "iam.DeleteRolePolicy" -> {
                    eq(args.get("RoleName"),target);
                    if (policyError!=null) throw new Failure(policyError,400);
                    yield map();
                }
                case "iam.DeleteRole" -> { eq(args.get("RoleName"),target); yield map(); }
                default -> throw new AssertionError(op);
            };
        }
        @Override public Response exchange(String service,String method,String path,Map<String,String> query,
                                            Map<String,String> headers,byte[] body) {
            eq(service,"backup");
            eq(method,body.length==0?"GET":"PUT");
            Map<String,Object> data;
            if (path.equals("/backup-jobs")) {
                var request=parse(body);
                eq(request.get("ResourceArn"),ROOT_ARN+TABLE); eq(request.get("BackupVaultName"),Drills.VAULT);
                data=map("BackupJobId","b1");
            } else if (path.equals("/backup-jobs/b1")) {
                job.put("RecoveryPointArn",point);
                data=metric!=null && ++backupPolls<3 ? map("State","RUNNING"):job;
            } else if (path.equals("/restore-jobs")) {
                eq(obj(parse(body),"Metadata").get("targetTableName"),target);
                data=map("RestoreJobId","r1");
            } else if (path.equals("/restore-jobs/r1")) {
                data=map("Status",failedRestore?"FAILED":++restorePolls==1?"RUNNING":"COMPLETED","CreatedResourceArn",ROOT_ARN+target);
            } else if (path.endsWith("/restore-metadata")) data=map("RestoreMetadata",meta);
            else {
                eq(path,"/backup-vaults/"+Drills.VAULT+"/recovery-points/"+point);
                data=map("EncryptionKeyArn","vault-key");
            }
            return new Response(200,Map.of(),bytes(data));
        }
    }

    static final class Restore extends DevTests.Local {
        final Service service;
        final Map<String,Object> approved=map("id","0123ABCD","sha",DevTests.sha("note.txt"),"timeline","approved",
                "snapshot","record","snapshotVersion","v1","seq",0,"pageUIDs",List.of("P"));
        String cleanupError,cleanupState="ACTIVE";
        int descriptions,reads,corrupt;
        boolean deleted,backupDeleted,wrongTable,reusedVersion;
        Map<String,Object> marker;
        Restore() { this(new Service()); }
        Restore(Service service) {
            super(service); this.service=service;
            objects.put("record#v1",bytes(approved));
        }
        @Override String put(String path,byte[] data) {
            return reusedVersion?"same":super.put(path,data);
        }
        @Override byte[] read(String path,String version) {
            if (path.startsWith("recovery/") && ++reads==corrupt) return new byte[]{0};
            return super.read(path,version);
        }
        @Override Map<String,Object> db(String op,Map<String,?> args) {
            String name=(String)args.get("TableName");
            return switch(op) {
                case "DescribeContinuousBackups" -> map("ContinuousBackupsDescription",map("PointInTimeRecoveryDescription",map("PointInTimeRecoveryStatus","ENABLED")));
                case "CreateBackup" -> {
                    marker=records.values().iterator().next();
                    yield map("BackupDetails",map("BackupArn","backup"));
                }
                case "DescribeBackup" -> map("BackupDescription",map("BackupDetails",map("BackupStatus","AVAILABLE")));
                case "DeleteItem" -> { records.remove(item(args.get("Key")).get("id")); yield map(); }
                case "RestoreTableFromBackup" -> {
                    service.target=str(args,"TargetTableName");
                    eq(obj(args,"SSESpecificationOverride").get("KMSMasterKeyId"),KEY); yield map();
                }
                case "DescribeTable" -> {
                    if (TABLE.equals(name)) yield map("Table",tableInfo(name));
                    eq(name,service.target);
                    descriptions++;
                    if (deleted && descriptions>=5)
                        throw new Aws.Failure(cleanupError==null?"ResourceNotFoundException":cleanupError,400);
                    var info=tableInfo(wrongTable?"other":name);
                    if (marker==null && descriptions>1) {
                        if (cleanupError!=null) throw new Aws.Failure(cleanupError,400);
                        info.put("TableStatus",cleanupState);
                        if (cleanupState.equals("renamed")) info.put("TableArn","other");
                    }
                    yield map("Table",info);
                }
                case "Scan" -> {
                    eq(name,service.target); check(!args.containsKey("FilterExpression"));
                    yield map("Items",List.of(attributes(map("timeline","pending")),attributes(map("timeline","approved")),attributes(approved)));
                }
                case "GetItem" -> TABLE.equals(name)?super.db(op,args):map("Item",attributes(marker));
                case "DeleteTable" -> { eq(name,service.target); check(!name.equals(TABLE)); deleted=true; yield map(); }
                case "DeleteBackup" -> { eq(args.get("BackupArn"),"backup"); backupDeleted=true; yield map(); }
                default -> super.db(op,args);
            };
        }
        void command(String... args) throws Exception {
            DevCommand.run(args,()->this,()->service,PAUSE,System::nanoTime);
        }
        void vault() throws Exception { command("vault_restore","b1"); }
    }
    static void operations() throws Exception {
        var s=new Restore();
        s.command("dev_operations");
        eq(s.service.metric,"AlertTest");
        eq(s.service.receives,2); eq(s.service.backupPolls,3);
        var calls=s.service.actions;
        check(calls.indexOf("SetAlarmState")<calls.indexOf("PutMetricData"));
        eq(Collections.frequency(calls,"ChangeMessageVisibility"),2);
        eq(Collections.frequency(calls,"DeleteMessage"),1);
        var timeout=new Restore();
        timeout.service.alarm.put("StateValue","OK"); timeout.service.missingAlert=true;
        expect(IllegalStateException.class,()->timeout.command("dev_operations"));
        eq(timeout.service.receives,240); check(!timeout.service.actions.contains("SetAlarmState"));
        var empty=new Restore(); empty.service.emptyAlarms=true;
        denied(()->empty.command("dev_operations"));
        var plain=new Restore(); plain.service.unencrypted=true;
        denied(()->plain.command("dev_operations"));
        var failed=new Restore(); failed.service.job.put("State","FAILED");
        denied(()->failed.command("dev_operations"));
        for (String key:List.of("MetricName","Namespace")) {
            var bad=new Restore(); bad.service.alarm.put(key,"other");
            denied(()->bad.command("dev_operations")); eq(bad.service.metric,null);
        }
    }
    static void recovery() throws Exception {
        var s=new Restore();
        s.command("recovery");
        eq(s.service.metric,"RecoveryPassed"); check(s.deleted && s.backupDeleted); eq(s.reads,4);
        for (int bad:List.of(2,3,4)) {
            var tamper=new Restore(); tamper.corrupt=bad;
            denied(()->tamper.command("recovery"));
            eq(tamper.service.metric,"RecoveryFailure"); check(!tamper.backupDeleted);
        }
        var other=new Restore(); other.wrongTable=true;
        denied(()->other.command("recovery")); check(!other.deleted);
        var reused=new Restore(); reused.reusedVersion=true;
        denied(()->reused.command("recovery")); check(!reused.backupDeleted);
        var failure=new Restore(); failure.cleanupError="Denied";
        expect(Aws.Failure.class,()->failure.command("recovery"));
        eq(failure.service.metric,"RecoveryFailure");
        for (var change:List.of(map("TableStatus","CREATING"),map("SSEDescription",map("KMSMasterKeyArn","bad")),map("GlobalSecondaryIndexes",List.of()))) {
            var info=tableInfo(TABLE); info.putAll(change);
            denied(()->Drills.validate(info,KEY,ROOT_ARN+TABLE));
        }
    }
    static void vault() throws Exception {
        var s=new Restore();
        s.vault();
        check(s.deleted); eq(s.service.restorePolls,2);
        eq(s.service.actions,List.of("CreateRole","PutRolePolicy","DeleteRolePolicy","DeleteRole"));
        var backup=new Restore(); backup.service.point=backup.tableArn()+"/backup/one";
        backup.vault(); check(backup.deleted);
        var empty=new Restore(); empty.approved.remove("snapshot");
        denied(empty::vault); check(empty.deleted);
        var failed=new Restore(); failed.service.failedRestore=true;
        denied(failed::vault); eq(failed.service.actions.getLast(),"DeleteRole");
        for (String field:List.of("ResourceArn","State","BackupVaultName","originalTableName","encryptionType","point")) {
            var invalid=new Restore();
            if (field.equals("point")) invalid.service.point="other";
            else (invalid.service.job.containsKey(field)?invalid.service.job:invalid.service.meta).put(field,"bad");
            denied(invalid::vault); check(invalid.service.actions.isEmpty());
        }
        for (String field:List.of("id","sha","seq")) {
            var invalid=new Restore(); invalid.approved.put(field,"bad");
            denied(invalid::vault); check(invalid.deleted);
            eq(invalid.service.actions.getLast(),"DeleteRole");
        }
        for (String state:List.of("CREATING","renamed")) {
            var other=new Restore(); other.cleanupState=state;
            other.vault(); check(!other.deleted); eq(other.service.actions.getLast(),"DeleteRole");
        }
        var missing=new Restore(); missing.cleanupError="ResourceNotFoundException"; missing.service.policyError="NoSuchEntity";
        missing.vault(); check(!missing.deleted); eq(missing.service.actions.getLast(),"DeleteRole");
        for (boolean table:List.of(true,false)) {
            var failure=new Restore();
            if (table) failure.cleanupError="Denied"; else failure.service.policyError="Denied";
            expect(Aws.Failure.class,failure::vault);
            eq(failure.service.actions.getLast(),"DeleteRole");
        }
    }
    public static void main(String[] args) throws Exception {
        expect(IllegalStateException.class,()->Drills.waitFor(2,5,PAUSE,()->false));
        operations(); recovery(); vault();
        System.out.println("PASS DEV alarm, backup, restore and cleanup");
    }
}
