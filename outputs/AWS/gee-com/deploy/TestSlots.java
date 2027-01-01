import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Exercise both colours, the direct-to-router transition and an existing inline stack. */
public final class TestSlots {
    private static final String A = "a".repeat(16), B = "b".repeat(16), C = "c".repeat(16);
    private static final Map<String,Object> ART = Map.of("CodeKey", "gateway", "CodeVersion", "v1",
            "WorkerKey", "workers", "WorkerVersion", "v2");
    private static final Map<String,Object> NEXT = Map.of("CodeKey", "other", "CodeVersion", "v3",
            "WorkerKey", "other-workers", "WorkerVersion", "v4");
    private static final Slots.Color BLUE = Slots.Color.BLUE, GREEN = Slots.Color.GREEN;
    private static String source;

    private static Slots build(String revision) {
        return new Slots(Slots.map(Json.parse(source.replace("@REVISION@", revision))));
    }

    private static String page(String version) {
        return ("const catalog={\"version\":\"" + version + "\"}\n").repeat(2);
    }

    private static Map<String,Object> props(Slots stack, String name) {
        return Slots.map(stack.template, "Resources", name, "Properties");
    }

    private static void check(boolean condition) { if (!condition) throw new AssertionError("Slot check failed"); }

    private static void reject(Runnable attempt) {
        try { attempt.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Accepted invalid plan");
    }

    private static Slots cycle() {
        var original = build(A);
        var staged = original.stage(A, build(B), ART);
        check(original.template.equals(build(A).template));
        Slots.map(original.template, "Resources").forEach((name, value) ->
                check(value.equals(Slots.map(staged.template, "Resources").get(name))));
        check("gee-find-answer-green".equals(props(staged, "GreenFindAnswer").get("FunctionName")));
        check("green".equals(staged.vars("GreenAnswer").get("GEE_SLOT")));
        check(!staged.vars("Router").containsKey("GREEN"));
        check("java21".equals(props(staged, "Router").get("Runtime")));
        check("Router::handleRequest".equals(props(staged, "Router").get("Handler")));
        check(props(staged, "Router").get("Code").equals(props(staged, "GreenAnswer").get("Code")));
        check("v2".equals(Slots.map(props(staged, "GreenFindAnswer"), "Code").get("S3ObjectVersion")));
        reject(() -> staged.enable(A, C));
        var both = staged.enable(A, B);
        check(both.active(A) == BLUE && both.active(B) == GREEN);
        reject(() -> both.stage(B, build(C), NEXT));
        var rollback = both.drain(A);
        check(!rollback.vars("Router").containsKey("GREEN") && !rollback.vars("Router").containsKey("GREEN_CHAT"));
        var ready = both.drain(B);
        check(!ready.vars("Router").containsKey("BLUE"));
        var blue = ready.stage(B, build(C), NEXT);
        for (String part : Slots.PARTS)
            check(Slots.map(blue.template, "Resources", "Green" + part).equals(Slots.map(both.template, "Resources", "Green" + part)));
        check(props(blue, "Router").equals(props(ready, "Router")));
        var enabled = blue.enable(B, C);
        check(enabled.vars("Router").get("BLUE_CHAT").equals(C) && enabled.vars("Router").get("GREEN_CHAT").equals(B));
        check(Slots.map(props(enabled, "Router"), "Code").get("S3ObjectVersion").equals("v3"));
        check(!enabled.drain(C).vars("Router").containsKey("GREEN_CHAT"));
        check(enabled.active(C) == BLUE && enabled.active(B) == GREEN && enabled.drain(B).active(B) == GREEN);
        reject(() -> enabled.drain(A));
        return both;
    }

    private static void migrate(String live) {
        var deployed = new Slots(Slots.map(Json.parse(Json.stringify(cycle().template))));
        var router = props(deployed, "Router");
        router.put("Runtime", "legacy");
        router.put("Handler", "index.handler");
        router.put("Code", Map.of("ZipFile", "previous"));
        reject(() -> deployed.stage(live, build(C), NEXT));
        var color = live.equals(A) ? BLUE : GREEN;
        String gate = color + "_CHAT";
        deployed.vars("Router").remove(gate);
        reject(() -> deployed.drain(live));
        deployed.vars("Router").put(gate, C);
        reject(() -> deployed.drain(live));
        deployed.vars("Router").put(gate, live);
        var direct = deployed.drain(live);
        check(direct.active(live) == color);
        check(props(direct, "Target").get("IntegrationUri").equals(Map.of("Fn::GetAtt", List.of(color.answer(), "Arn"))));
        var staged = direct.stage(live, build(C), NEXT);
        check(staged.active(live) == color && "java21".equals(props(staged, "Router").get("Runtime")));
        check(!Json.stringify(staged.template).contains("ZipFile"));
        var both = staged.enable(live, C);
        check(both.active(live) == color && both.active(C) == color.other());
        check(!Slots.map(both.drain(C).template, "Resources").containsKey("GreenInvoke"));
    }

    private static void negative() {
        reject(() -> Plan.observed(page(A) + page(B)));
        reject(() -> Plan.observed("missing"));
        reject(() -> Plan.observed(page(A).replaceFirst(A, B)));
        reject(() -> build(A).stage(A, build(A), ART));
        reject(() -> build(A).stage(A, build(B), Map.of()));
        reject(() -> build(A).stage(A, build(B), Map.of("CodeKey", "x", "CodeVersion", "null", "WorkerKey", "y", "WorkerVersion", "v")));
        var mismatched = build(A);
        mismatched.vars("FactCheck").put("GEE_REVISION", C);
        reject(() -> mismatched.active(A));
        var running = build(A);
        props(running, "Probe").put("State", "ENABLED");
        reject(() -> running.active(A));
        var stale = build(B);
        props(stale, "Answer").put("Runtime", "retired");
        reject(() -> build(A).stage(A, stale, ART));

        var drift = build(A).stage(A, build(B), ART);
        props(drift, "GreenAnswer").put("Code", props(drift, "Answer").get("Code"));
        reject(() -> drift.enable(A, B));
        var permission = build(A).stage(A, build(B), ART);
        Slots.map(permission.template, "Resources").remove("RouterInvoke");
        reject(() -> permission.enable(A, B));
        for (Object version : List.of("null", " ", Map.of("Ref", "CodeVersion"))) {
            var mutable = build(A).stage(A, build(B), ART);
            props(mutable, "Router").put("Code", Map.of("S3Bucket", Map.of("Ref", "CodeBucket"),
                    "S3Key", "gateway", "S3ObjectVersion", version));
            reject(() -> mutable.enable(A, B));
        }
    }

    private static void guards(Slots both) throws IOException {
        var policy = Slots.map(Json.parse(Files.readString(Path.of("../deploy/protect.json"))));
        var deny = Slots.map(((List<?>)policy.get("Statement")).get(1));
        check("Update:Delete".equals(deny.get("Action")));
        for (Object name : (List<?>)deny.get("Resource"))
            check(Slots.map(both.template, "Resources").containsKey(name.toString().split("/")[1]));
        String site = Files.readString(Path.of("../Site.yml"));
        check(site.contains("Path: !Sub '/project-gee/pages/${PageKey}/'") && site.contains(":${Website}/${PageKey}")
                && site.split("s3:GetObject", -1).length == 2);
    }

    private static void cli(Path root) throws IOException {
        Files.createDirectory(root);
        String live = root.resolve("live.json").toString(), html = root.resolve("live.html").toString();
        String candidate = root.resolve("candidate.json").toString(), artifacts = root.resolve("artifacts.json").toString();
        Files.writeString(Path.of(live), Json.stringify(build(A).template));
        Files.writeString(Path.of(html), page(A));
        Files.writeString(Path.of(candidate), Json.stringify(build(B).template));
        Files.writeString(Path.of(artifacts), Json.stringify(ART));
        String stage = root.resolve("stage").toString(), enable = root.resolve("enable").toString();
        Plan.main(new String[]{"stage", live, html, stage, "--build", candidate, "--artifacts", artifacts});
        String params = Files.readString(Path.of(stage, "parameters.json"));
        check(!params.contains("ParameterValue") && params.contains("UsePreviousValue"));
        Plan.main(new String[]{"enable", stage + "/template.json", html, enable, "--verified", B});
        Files.writeString(Path.of(html), page(B));
        String drain = root.resolve("drain").toString(), next = root.resolve("next").toString();
        String[] command = {"drain", enable + "/template.json", html, drain};
        Plan.main(command);
        try {
            Plan.main(command);
            throw new AssertionError("Overwrote a plan");
        } catch (FileAlreadyExistsException expected) { /* refuse reuse */ }
        Files.writeString(Path.of(candidate), Json.stringify(build(C).template));
        Files.writeString(Path.of(artifacts), Json.stringify(NEXT));
        Plan.main(new String[]{"stage", drain + "/template.json", html, next, "--artifacts", artifacts, "--build", candidate});
        var overrides = (List<?>)Json.parse(Files.readString(Path.of(next, "parameters.json")));
        check(overrides.size() == 8);
        for (Object item : overrides) {
            var entry = Slots.map(item);
            Object key = entry.get("ParameterKey");
            check(NEXT.containsKey(key) ? NEXT.get(key).equals(entry.get("ParameterValue"))
                    : Boolean.TRUE.equals(entry.get("UsePreviousValue")));
        }
    }

    public static void main(String[] args) throws IOException {
        var generated = Files.readString(Path.of(args[0]));
        String revision = new Slots(Slots.map(Json.parse(generated))).revision(BLUE);
        source = generated.replace(revision, "@REVISION@");
        guards(cycle());
        migrate(A);
        migrate(B);
        negative();
        cli(Path.of(args[1], "slot-checks"));
        System.out.println("PASS two-slot planner, legacy migration, rollback, artifact pins, guards and offline CLI");
    }
}
