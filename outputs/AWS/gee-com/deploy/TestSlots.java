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

    private static Slots copy(Slots stack) {
        return new Slots(Slots.map(Json.parse(Json.stringify(stack.template))));
    }

    private static Slots inline(Slots both) {
        var deployed = copy(both);
        var router = props(deployed, "Router");
        router.put("Runtime", "legacy");
        router.put("Handler", "index.handler");
        router.put("Code", Map.of("ZipFile", "previous"));
        return deployed;
    }

    private static void migrate(Slots both, String live) {
        var deployed = inline(both);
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
        var enabled = staged.enable(live, C);
        check(enabled.active(live) == color && enabled.active(C) == color.other());
        check(!Slots.map(enabled.drain(C).template, "Resources").containsKey("GreenInvoke"));
    }

    private static final Map<String,Object> PIN = Map.of("CodeKey",
            "releases/answer/" + C + "/" + "d".repeat(64) + "/gee-answer.jar", "CodeVersion", "v3");

    private static void routerOnly(Slots both, String live, boolean blueChat, boolean greenChat) {
        var baseline = inline(both);
        var routes = baseline.vars("Router");
        if (blueChat) routes.put("BLUE_CHAT", A); else routes.remove("BLUE_CHAT");
        if (greenChat) routes.put("GREEN_CHAT", B); else routes.remove("GREEN_CHAT");
        var original = copy(baseline);
        var expected = copy(baseline);
        var resources = Slots.map(expected.template, "Resources");
        var current = copy(baseline);
        for (String phase : List.of("prepare", "transfer", "convert", "return", "finish")) {
            var before = current;
            var stale = copy(before);
            props(stale, "Answer").put("Timeout", 19);
            reject(() -> RouterMigration.plan(phase, baseline, stale, live, PIN));
            if (!phase.equals("finish")) reject(() -> RouterMigration.plan("finish", baseline, before, live, PIN));
            current = RouterMigration.plan(phase, baseline, before, live, PIN);
            check(before.template.equals(expected.template) && baseline.template.equals(original.template));
            if (!phase.equals("finish")) {
                var pending = current;
                reject(() -> pending.drain(live));
                reject(() -> pending.stage(live, build(C), NEXT));
                reject(() -> pending.enable(live, C));
            }

            // Compare entire templates so neither slot, either chat gate nor any role can drift.
            switch (phase) {
                case "prepare" -> {
                    var temporary = copy(baseline);
                    props(temporary, "Router").putAll(Map.of("Runtime", "java21", "Handler", "Router::handleRequest",
                            "Code", Map.of("S3Bucket", Map.of("Ref", "CodeBucket"),
                                    "S3Key", PIN.get("CodeKey"), "S3ObjectVersion", PIN.get("CodeVersion"))));
                    props(temporary, "RouterInvoke").put("FunctionName", Map.of("Ref", "TemporaryRouter"));
                    resources.put("TemporaryRouter", Slots.map(temporary.template, "Resources", "Router"));
                    resources.put("TemporaryInvoke", Slots.map(temporary.template, "Resources", "RouterInvoke"));
                }
                case "transfer" -> {
                    Slots.map(resources, "Target").put("DependsOn", "TemporaryInvoke");
                    props(expected, "Target").put("IntegrationUri", Map.of("Fn::GetAtt", List.of("TemporaryRouter", "Arn")));
                }
                case "convert" -> resources.put("Router", resources.get("TemporaryRouter"));
                case "return" -> resources.put("Target", Slots.map(original.template, "Resources", "Target"));
                case "finish" -> {
                    resources.remove("TemporaryRouter");
                    resources.remove("TemporaryInvoke");
                }
                default -> throw new AssertionError(phase);
            }
            if (!current.template.equals(expected.template)) throw new AssertionError("Unexpected change in " + phase);
        }
        check(current.active(A) == BLUE && current.active(B) == GREEN);
    }

    private static void routerGuards(Slots both) {
        var base = inline(both);
        reject(() -> RouterMigration.plan("unknown", base, base, A, PIN));
        reject(() -> RouterMigration.plan("transfer", base, base, A, PIN));
        reject(() -> RouterMigration.plan("prepare", base, base, C, PIN));
        reject(() -> RouterMigration.plan("prepare", base, base, A, Map.of("CodeKey", "unverified", "CodeVersion", "v3")));
        reject(() -> RouterMigration.plan("prepare", base, base, A, Map.of("CodeKey", PIN.get("CodeKey"), "CodeVersion", "null")));
        var pending = RouterMigration.plan("prepare", base, base, A, PIN);
        reject(() -> RouterMigration.plan("transfer", base, pending, A,
                Map.of("CodeKey", PIN.get("CodeKey"), "CodeVersion", "changed")));
        var badGate = inline(both);
        badGate.vars("Router").put("GREEN_CHAT", A);
        reject(() -> RouterMigration.plan("prepare", badGate, badGate, A, PIN));
        var wrong = inline(both);
        wrong.vars("Router").put("GREEN", C);
        reject(() -> RouterMigration.plan("prepare", wrong, wrong, A, PIN));
        var swapped = inline(both);
        swapped.vars("Router").put("BLUE_FN", Map.of("Ref", "GreenAnswer"));
        reject(() -> RouterMigration.plan("prepare", swapped, swapped, B, PIN));
        var broad = inline(both);
        props(broad, "RouterInvoke").put("SourceArn", "*");
        reject(() -> RouterMigration.plan("prepare", broad, broad, A, PIN));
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

    private static void routerCli(Slots both, Path root) throws IOException {
        Files.createDirectory(root);
        var baseline = Files.writeString(root.resolve("base.json"), Json.stringify(inline(both).template));
        var pin = Files.writeString(root.resolve("pin.json"), Json.stringify(PIN));
        var original = Files.writeString(root.resolve("base.html"), page(A));
        var html = Files.writeString(root.resolve("served.html"), page(A) + "updated");
        var current = baseline;
        for (String phase : List.of("prepare", "transfer", "convert", "return", "finish")) {
            var output = root.resolve(phase);
            String[] arguments = {"router", current.toString(), html.toString(), output.toString(),
                    "--phase", phase, "--baseline", baseline.toString(), "--artifacts", pin.toString(),
                    "--baseline-page", original.toString()};
            if (phase.equals("prepare")) {
                try {
                    Plan.main(arguments);
                    throw new AssertionError("Accepted a changed page with the same revision");
                } catch (IllegalArgumentException expected) { check(!Files.exists(output)); }
                Files.writeString(html, page(A));
            }
            Plan.main(arguments);
            var params = (List<?>)Json.parse(Files.readString(output.resolve("parameters.json")));
            check(params.size() == 8);
            for (var item : params) check(Boolean.TRUE.equals(Slots.map(item).get("UsePreviousValue")));
            current = output.resolve("template.json");
        }
        var migrated = new Slots(Slots.map(Json.parse(Files.readString(current))));
        check(migrated.active(A) == BLUE && migrated.active(B) == GREEN);
        check("java21".equals(props(migrated, "Router").get("Runtime")));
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
        var both = cycle();
        guards(both);
        for (String live : List.of(A, B)) {
            migrate(both, live);
            for (int mask = 0; mask < 4; mask++)
                routerOnly(both, live, (mask & 1) != 0, (mask & 2) != 0);
        }
        routerGuards(both);
        routerCli(both, Path.of(args[1], "router-checks"));
        negative();
        cli(Path.of(args[1], "slot-checks"));
        System.out.println("PASS two-slot planner, five-phase router migration, rollback, artifact pins, guards and offline CLI");
    }
}
