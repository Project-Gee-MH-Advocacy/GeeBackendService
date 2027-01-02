import java.nio.file.*;
import java.util.*;
import java.util.function.IntFunction;

/** Local release commands. Only the promote command may use a cloud identity. */
final class Release extends ReleaseSupport {
    private static final Path AWS = Path.of(System.getProperty("gee.root")).resolve("outputs/AWS");
    private static String argument(Map<String,String> options, String key) {
        String value = options.remove("--"+key);
        require(value != null && !value.isBlank(),"Missing required option --"+key);
        return value;
    }
    private static String optional(Map<String,String> options, String key, String fallback) {
        String value = options.remove("--"+key);
        return value==null ? fallback : value;
    }
    private static void done(Map<String,String> options) {
        require(options.isEmpty(),"Unknown or inapplicable option.");
    }
    private static void append(String path, String line) throws Exception {
        if (path!=null)
            Files.writeString(Path.of(path),line+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
    }
    private static void receipt(Map<String,String> env, Map<String,?> report) throws Exception {
        String json = Json.stringifySorted(report);
        System.out.println(json);
        append(env.get("GITHUB_STEP_SUMMARY"),"\n```json\n"+json+"\n```");
    }

    static void authorize(String stage, String sha, Map<String,String> env) {
        require(sha.equals(env.get("GITHUB_SHA")) && "refs/heads/main".equals(env.get("GITHUB_REF"))
                && "Project-Gee-MH-Advocacy/GeeBackendService".equals(env.get("GITHUB_REPOSITORY"))
                && "1520090859".equals(env.get("GITHUB_REPOSITORY_ID"))
                && "375974457".equals(env.get("GITHUB_REPOSITORY_OWNER_ID"))
                && "workflow_dispatch".equals(env.get("GITHUB_EVENT_NAME"))
                && "1".equals(env.get("GITHUB_RUN_ATTEMPT")), "Expected a reviewed main commit.");
        if (stage.equals("prod")) {
            require(("PUBLISH "+sha).equals(env.get("RELEASE_APPROVAL")),
                    "Production requires a fresh dispatch confirming the reviewed SHA.");
        } else require(Set.of("alpha","gamma","inspect").contains(stage),"Unknown test stage.");
    }
    static void ensureOffline(Map<String,String> env) {
        for (var key : List.of("AWS_ACCESS_KEY_ID","AWS_SECRET_ACCESS_KEY","AWS_SESSION_TOKEN","AWS_WEB_IDENTITY_TOKEN_FILE"))
            require(env.getOrDefault(key,"").isEmpty(),"Rehearsal requires a runner without AWS credentials.");
    }
    static void execute(String[] args) throws Exception {
        execute(args,System.getenv(),FetchRelease::github,
                timeout -> new ReleaseCloud(new Aws(null,ReleaseCloud.REGION,timeout)),AWS,SiteTargets::verifyPublic);
    }
    static void execute(String[] args, Map<String,String> env, FetchRelease.Source source,
                        IntFunction<ReleaseCloud> connect, Path root, SiteTargets.Probe probe) throws Exception {
        require(args.length>0, "Expected fetch-release, promote or rehearse.");
        String mode = args[0];
        boolean fetch = mode.equals("fetch-release"), offline = mode.equals("rehearse");
        require(fetch || offline || mode.equals("promote"), "Unknown release command.");
        int i = fetch ? 1 : 2;
        require(args.length>=i && (args.length-i)%2==0, "Expected --option value pairs.");
        String stage = fetch ? "fetch" : args[1];
        var options = new HashMap<String,String>();
        for (; i<args.length; i+=2) require(options.put(args[i],args[i+1])==null,"Repeated option.");
        String sha = argument(options,"sha");
        checkSha(sha);
        var github = new FetchRelease(source);
        if (fetch) {
            long run = positive(Long.parseLong(argument(options,"run-id")));
            Path output = Path.of(argument(options,"output"));
            Long id = options.containsKey("--artifact-id") ? Long.parseLong(argument(options,"artifact-id")) : null;
            done(options);
            var result = github.fetch(sha,run,output,id,"");
            System.out.printf("Verified %s run %d attempt %d artifact %d %s%n",sha,run,result.attempt(),result.artifact(),result.digest());
            return;
        }
        Path folder = Path.of(argument(options,"folder"));
        String digest = optional(options,"digest","");
        long run = offline ? 0 : positive(Long.parseLong(argument(options,"run")));
        if (stage.equals("fetch") && !offline) {
            done(options);
            var result = github.fetch(sha,run,folder,null,digest);
            var candidate = SitePackage.readPackage(folder,"both");
            SiteTargets.validate(candidate,sha);
            receipt(env,Map.of("revision",sha,"run",run,"attempt",result.attempt(),"artifact",result.artifact(),
                    "sha256",result.digest(),"assets",candidate.files().keySet().stream().sorted().toList()));
            append(env.get("GITHUB_OUTPUT"),"digest="+result.digest());
            return;
        }
        checkDigest(digest);
        if (offline) {
            ensureOffline(env);
            require(Set.of("alpha","gamma").contains(stage), "Only nonproduction stages can be rehearsed.");
        } else authorize(stage,sha,env);
        boolean inspect = stage.equals("inspect");
        boolean prod = stage.equals("prod") || inspect;
        boolean website = options.remove("--source","website");
        String scope = prod ? optional(options,"scope",website?"patient":"both") : "both";
        require(!website || !prod || scope.equals("patient"),"The website workflow only publishes the patient page.");
        Path output = prod ? null : Path.of(argument(options,"output"));
        done(options);
        var candidate = website ? SitePackage.website(folder,prod,digest) : SitePackage.readPackage(folder,scope);
        SiteTargets.validate(candidate,sha);
        var cloud = offline ? new Stage.Memory() : connect.apply(prod?55:8);
        if (!prod) {
            var report = new Stage(stage,sha,digest,candidate.files(),cloud,System::nanoTime).deploy(output);
            receipt(env,Map.of("stage",stage,"revision",sha,"digest",digest,"checks",report,
                    "mode",offline?"rehearsal":"AWS","aws_deployed",!offline));
            return;
        }
        String function = env.get("GEE_SWITCH_FUNCTION_ARN");
        var targets = new SiteTargets(cloud,candidate,sha,function,root);
        String plan = targets.inspect();
        if (website) targets.checkCatalogues();
        if (!inspect) new SiteTargets(cloud,candidate,sha,function,root).apply(plan,probe);
        receipt(env,Map.of("stage",stage,"revision",sha,"digest",digest,"scope",scope,
                "verified",candidate.files().keySet().stream().sorted().toList()));
    }
    public static void main(String[] args) {
        try { execute(args); }
        catch (Refused e) { System.err.println(e.getMessage()); System.exit(1); }
        catch (Exception e) { System.err.println("Release stopped. Check access, inputs and service status."); System.exit(1); }
    }
}
