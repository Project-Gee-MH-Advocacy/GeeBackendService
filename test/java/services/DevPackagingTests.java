import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;

/** Run the three build tools against disposable local inputs. */
public final class DevPackagingTests extends DevOfflineTests {
    private static final String TABLE="project-g-synthetic-dev-Records-Example";
    private static final String KEY="build/"+"a".repeat(64)+".zip";

    static void validate(String value) throws Exception {
        Files.writeString(Path.of("input"),value);
        DevValidation.main(new String[]{"input"});
    }
    static void validation() throws Exception {
        invalid(()->DevValidation.main(new String[0]));
        String bucket="AWS::S3::Bucket", lambda="AWS::Lambda::Function";
        var code=map("S3Bucket",map("Ref","Bucket"),"S3Key",map("Ref","Key"));
        var props=map("Runtime","java21","Handler","Pipeline::handleRequest","Code",code);
        var function=map("Type",lambda,"Properties",props);
        var resources=map("Bucket",map("Type",bucket),"Worker",function);
        var root=map("Resources",resources,"Parameters",map("Key",map("Type","String")),
                "Outputs",List.of(map("Ref","AWS::AccountId"),map("Fn::GetAtt",List.of("Worker","Arn"))));
        validate(Json.stringify(root));
        validate(Json.stringify(map("Resources",map("Bucket",map("Type",bucket)))));
        for (var bad:List.of(map(),map("Resources",map()),map("Resources",map("bad-id",function)),
                map("Resources",map("A",map())),map("Resources",map("A",map("Type","invalid"))),
                map("Resources",map("A",map("Type",lambda)))))
            invalid(()->validate(Json.stringify(bad)));
        for (Object bad:List.of(map("Ref","Other"),map("Fn::GetAtt",List.of("Worker")),
                map("Fn::GetAtt",List.of("Other","Arn")))) {
            root.put("Outputs",bad);
            invalid(()->validate(Json.stringify(root)));
        }
        root.remove("Outputs");
        for (String field:List.of("Runtime","Handler","Code")) {
            var value=props.remove(field);
            invalid(()->validate(Json.stringify(root)));
            props.put(field,value);
        }
        code.put("ZipFile","inline");
        invalid(()->validate(Json.stringify(root)));
        code.remove("ZipFile");
        for (String field:List.of("S3Bucket","S3Key")) {
            var value=code.remove(field);
            invalid(()->validate(Json.stringify(root)));
            code.put(field,value);
        }
        String yaml="""
                # offline package

                Parameters:
                  Key:
                    Type: String
                Resources:
                  Bucket:
                    Type: AWS::S3::Bucket
                  Worker:
                    Type: AWS::Lambda::Function
                    Properties:
                      Runtime: java21
                      Handler: Pipeline::handleRequest
                      Code:
                        S3Bucket: !Ref Bucket
                        S3Key: !Ref Key
                        S3ObjectVersion: v1
                Outputs:
                  Location:
                    Value: !GetAtt Worker.Arn
                  Account:
                    Value: !Ref AWS::AccountId
                """;
        validate(yaml);
        for (String bad:List.of("","bad-key:","Resources","Resources:\nResources:","Resources:\n  bad-key:","Resources:\n Worker:",
                "Resources:\n  Worker","Resources:\n    Type: "+bucket,"Resources:\n  Worker:",
                "Resources:\n\tWorker:","  ZipFile: inline",yaml.replace("  Worker:","  Key:"),
                yaml.replace(bucket,"invalid"),yaml.replace(bucket,bucket+"\n    Type: "+bucket),
                yaml.replace("java21","java17"),yaml.replace("Handler:","Missing:"),
                yaml.replace("Pipeline::handleRequest","invalid"),yaml.replace("Pipeline::handleRequest","A::b\n      Handler: A::b"),
                yaml.replace("S3ObjectVersion:","Version:"),yaml.replace("!Ref Key","!Ref Unknown")))
            invalid(()->validate(bad));
    }
    static void templates() throws Exception {
        for (String file:List.of("Delivery.json","FictionalDev.json","operations-template.json"))
            Files.copy(ROOT.resolve(file),Path.of(file));
        DevTemplates.main(new String[]{"delivery","copy"});
        eq(Files.mismatch(Path.of("Delivery.json"),Path.of("copy")),-1L);
        expect(FileAlreadyExistsException.class,()->DevTemplates.main(new String[]{"delivery","copy"}));
        DevTemplates.main(new String[]{"stack","base"});
        DevTemplates.main(new String[]{"stack",KEY,"stack"});
        var base=parse(Files.readAllBytes(Path.of("base")));
        var stack=parse(Files.readAllBytes(Path.of("stack")));
        check(!base.containsKey("Parameters") && !stack.containsKey("Parameters"));
        for (String name:List.of("Text","Image","Audio","Video")) {
            check(!obj(base,"Resources").containsKey(name));
            eq(obj(stack,"Resources",name,"Properties","Code").get("S3Key"),KEY);
        }
        DevTemplates.main(new String[]{"operations",TABLE,"ops"});
        String ops=Files.readString(Path.of("ops"));
        check(ops.contains(":table/"+TABLE) && !ops.contains("DEVPLACEHOLDER"));
        for (String[] args:List.of(new String[0],new String[]{"unknown","out"},new String[]{"delivery","x","out"},
                new String[]{"operations","out"},new String[]{"operations","other","out"},new String[]{"stack","bad","out"}))
            invalid(()->DevTemplates.main(args));
        var delivery=parse(Files.readAllBytes(Path.of("Delivery.json")));
        var stage=rows(obj(delivery,"Resources","Delivery","Properties").get("Stages")).getFirst();
        var config=obj(rows(stage.get("Actions")).getFirst(),"Configuration");
        for (String key:List.of("PollForSourceChanges","BranchName")) {
            var old=config.put(key,"unexpected");
            Files.write(Path.of("Delivery.json"),bytes(delivery));
            invalid(()->DevTemplates.main(new String[]{"delivery","out"}));
            config.put(key,old);
        }
        var template=parse(Files.readAllBytes(Path.of("FictionalDev.json")));
        var props=obj(template,"Resources","Text","Properties");
        for (String field:List.of("S3Bucket","S3Key","Runtime","Handler")) {
            var source=field.startsWith("S3")?obj(props,"Code"):props;
            Object old=source.put(field,"other");
            Files.write(Path.of("FictionalDev.json"),bytes(template));
            invalid(()->DevTemplates.main(new String[]{"stack",KEY,"out"}));
            source.put(field,old);
        }
        Path operations=Path.of("operations-template.json");
        for (String name:List.of("TextLog","AudioReady")) {
            var resources=obj(template,"Resources");
            Object old=resources.remove(name);
            Files.write(Path.of("FictionalDev.json"),bytes(template));
            invalid(()->DevTemplates.main(new String[]{"stack","out"}));
            resources.put(name,old);
        }
        var spec=parse(Files.readAllBytes(operations));
        var selection=obj(spec,"Resources","Selection","Properties","BackupSelection");
        var targets=selection.get("Resources");
        for (var bad:List.of(List.of(targets),List.of("wrong",targets))) {
            selection.put("Resources",bad);
            Files.write(operations,bytes(spec));
            invalid(()->DevTemplates.main(new String[]{"operations",TABLE,"out"}));
        }
        Files.writeString(operations,"{}");
        invalid(()->DevTemplates.main(new String[]{"operations",TABLE,"out"}));
        check(!Files.exists(Path.of("out")));
    }

    static void archiveLimits() {
        var members=new ArrayList<WorkerBundle.Member>();
        Path deps=Path.of("deps");
        for (int i=0;i<65534;i++) members.add(new WorkerBundle.Member(deps,"Type"+i+".class",null));
        WorkerBundle.validate(members);
        members.add(new WorkerBundle.Member(deps,"Last.class",null));
        invalid(()->WorkerBundle.validate(members));
        invalid(()->WorkerBundle.className("/Dev.class"));
        invalid(()->WorkerBundle.fixture(Map.entry(1,"note.txt")));
    }
    static void bundle() throws Exception {
        Path root=Files.createDirectories(Path.of("outputs","AWS","dev"));
        Path deps=Files.createDirectory(Path.of("classes"));
        String dir=root.toString();
        Action build=()->WorkerBundle.main(new String[]{dir,"classes","archive.zip"});
        invalid(()->WorkerBundle.main(new String[0]));
        invalid(()->WorkerBundle.main(new String[]{"missing","classes","out"}));
        invalid(()->WorkerBundle.main(new String[]{dir,"missing","out"}));
        invalid(()->WorkerBundle.main(new String[]{dir,"classes","missing/out"}));
        invalid(build);
        for (Class<?> type:List.of(Pipeline.class,DevStore.class,Speech.class,Media.class,Media.Result.class,
                DevPdf.class,Json.class,Aws.class,Aws.Failure.class,Aws.Response.class,Dev.class)) {
            String file=type.getName()+".class";
            try (var in=type.getResourceAsStream("/"+file)) { Files.copy(in,deps.resolve(file)); }
        }
        for (String name:List.of("a:b","a\\b","bad\nname","other.txt")) {
            Path file=Files.createFile(deps.resolve(name));
            invalid(build);
            Files.delete(file);
        }
        Path file=deps.resolve("Bad.class");
        Files.createSymbolicLink(file,Path.of("Dev.class"));
        invalid(build);
        Files.delete(file);
        for (int[] header:List.of(new int[]{0,0,65},new int[]{0xcafebabe,1,65},new int[]{0xcafebabe,0,61})) {
            try (var out=new DataOutputStream(Files.newOutputStream(file))) {
                out.writeInt(header[0]); out.writeShort(header[1]); out.writeShort(header[2]);
            }
            invalid(build);
        }
        Files.delete(file);
        Path media=Files.createDirectory(root.resolve("media"));
        Path manifest=root.resolve("fixtures.json");
        invalid(build);
        Files.copy(ROOT.resolve("fixtures.json"),manifest);
        invalid(build);
        Path tests=Files.createDirectories(Path.of("outputs","tests"));
        for (Object bad:List.of(List.of(),map(),map("bad","note.txt"),map("a".repeat(64),1),
                map("a".repeat(64),"../note.txt"),map(DevTests.sha("note.txt"),"note.txt"))) {
            Files.write(manifest,bytes(bad));
            invalid(build);
        }
        Path samples=Files.createDirectory(tests.resolve("fictional"));
        for (var value:Media.FIXTURES.values()) {
            String name=value.toString();
            Files.write((name.endsWith(".pdf")?tests:samples).resolve(name),resource("samples/"+name));
        }
        var aliases=new LinkedHashMap<>(Media.FIXTURES);
        aliases.put(DevTests.sha("desk.png"),"note.txt");
        Files.write(manifest,bytes(aliases));
        invalid(build);
        Files.write(manifest,bytes(Media.FIXTURES));
        try (var files=Files.list(ROOT.resolve("media"))) {
            for (Path input:files.toList()) Files.copy(input,media.resolve(input.getFileName()));
        }
        Path note=samples.resolve("note.txt");
        Files.writeString(note,"tampered");
        Files.copy(ROOT.resolve("mark.png"),root.resolve("mark.png"));
        invalid(build);
        check(!Files.exists(Path.of("archive.zip")));
        Files.write(note,resource("samples/note.txt"));
        build.run();
        invalid(build);
        WorkerBundle.main(new String[]{dir,"classes","repeat.zip"});
        eq(Files.mismatch(Path.of("archive.zip"),Path.of("repeat.zip")),-1L);
        try (var archive=new ZipFile("archive.zip")) {
            for (String key:Media.FIXTURES.keySet()) {
                try (var in=archive.getInputStream(archive.getEntry("samples/"+Media.FIXTURES.get(key)))) {
                    eq(digest(in.readAllBytes()),key);
                }
            }
            check(archive.getEntry("media/pattern.mp4.speech.flac")==null);
            check(archive.getEntry("media/dialogue.mp4.speech.flac")!=null);
        }
    }
    public static void main(String[] args) throws Exception {
        if (args.length==0) { isolated(DevPackagingTests.class,"build",false); return; }
        check(args[0].equals("build") && Files.isSameFile(Path.of(args[1]),Path.of(".")) && !Files.exists(Path.of("outputs")));
        validation();
        templates();
        archiveLimits();
        bundle();
        System.out.println("PASS offline DEV validation, rendering and packaging");
    }
}
