import java.util.List;
import java.util.Map;
import java.util.Set;

/** Migrate the inline router without retiring a catalogue or changing the website. */
final class RouterMigration {
    private static final List<String> PHASES = List.of("prepare", "transfer", "convert", "return", "finish");
    private static final String SOURCE =
            "arn:aws:execute-api:${AWS::Region}:${AWS::AccountId}:${Gateway}/$default/POST/gee-answer";

    private static void validate(Slots base, String observed, Map<String,Object> coordinates) {
        base.active(observed);
        var router = base.props("Router");
        Slots.require(Slots.map(base.template, "Parameters").containsKey("CodeBucket")
                && "AWS::Lambda::Function".equals(Slots.map(base.resources, "Router").get("Type"))
                && router.keySet().equals(Set.of("Runtime", "Handler", "Code", "Timeout", "MemorySize",
                        "Role", "LoggingConfig", "Environment"))
                && "index.handler".equals(router.get("Handler"))
                && Slots.map(router, "Code").get("ZipFile") instanceof String source && !source.isBlank()
                && Slots.arn("RouterRole").equals(router.get("Role"))
                && "AWS::IAM::Role".equals(Slots.map(base.resources, "RouterRole").get("Type")),
                "Expected the shared inline router");
        Slots.require("AWS::ApiGatewayV2::Integration".equals(Slots.map(base.resources, "Target").get("Type"))
                && Slots.arn("Router").equals(base.props("Target").get("IntegrationUri"))
                && "RouterInvoke".equals(Slots.map(base.resources, "Target").get("DependsOn"))
                && Slots.ref("Gateway").equals(base.props("Target").get("ApiId"))
                && Map.of("Type", "AWS::Lambda::Permission", "Properties", Map.of(
                        "Action", "lambda:InvokeFunction", "FunctionName", Slots.ref("Router"),
                        "Principal", "apigateway.amazonaws.com", "SourceArn", Map.of("Fn::Sub", SOURCE)))
                        .equals(base.resources.get("RouterInvoke")), "Unexpected API Gateway permission");
        var routes = base.vars("Router");
        Slots.require(Set.of("BLUE", "BLUE_FN", "BLUE_CHAT", "GREEN", "GREEN_FN", "GREEN_CHAT")
                .containsAll(routes.keySet()), "Unknown router settings");
        for (var color : Slots.Color.values()) {
            String revision = base.revision(color);
            Slots.require(base.active(revision) == color
                    && revision.equals(routes.getOrDefault(color + "_CHAT", revision)), "Invalid routing table");
        }
        Slots.require(coordinates.keySet().equals(Set.of("CodeKey", "CodeVersion"))
                && coordinates.get("CodeKey") instanceof String key
                && key.matches("releases/answer/[0-9a-f]{16}/[0-9a-f]{64}/gee-answer[.]jar")
                && Slots.immutable(coordinates.get("CodeVersion"))
                && coordinates.get("CodeVersion").toString().matches("[!-~]{1,1024}"),
                "Expected a versioned router artifact");
    }

    static void apply(Slots next, String phase, Map<String,Object> coordinates) {
        switch (phase) {
            case "prepare" -> {
                var temp = Slots.copy(next.props("Router"));
                temp.put("Runtime", "java21");
                temp.put("Handler", Slots.HANDLER);
                temp.put("Code", Slots.code("Code", coordinates));
                next.resources.put("TemporaryRouter", Map.of("Type", "AWS::Lambda::Function", "Properties", temp));
                next.resources.put("TemporaryInvoke", Slots.copy(next.resources.get("RouterInvoke")));
                next.props("TemporaryInvoke").put("FunctionName", Slots.ref("TemporaryRouter"));
            }
            case "transfer" -> next.pointTo("TemporaryRouter", "TemporaryInvoke");
            case "convert" -> Slots.map(next.resources, "Router").put("Properties", Slots.copy(next.props("TemporaryRouter")));
            case "return" -> next.pointTo("Router", "RouterInvoke");
            case "finish" -> {
                next.resources.remove("TemporaryInvoke");
                next.resources.remove("TemporaryRouter");
            }
            default -> throw new IllegalArgumentException("Unknown router migration phase");
        }
    }

    static void verifyRoutes(Slots baseline, Slots next) {
        for (var color : Slots.Color.values())
            Slots.require(next.serving(baseline.revision(color)) == color, "Lost a route");
    }

    static Slots plan(String phase, Slots baseline, Slots current, String observed, Map<String,Object> coordinates) {
        validate(baseline, observed, coordinates);
        // Derive the expected prior state from the original snapshot, never from a drifting stack.
        var expected = new Slots(Slots.copy(baseline.template));
        for (String step : PHASES) {
            if (step.equals(phase)) {
                Slots.require(expected.template.equals(current.template), "Unexpected phase, artifact or stack drift");
                apply(expected, step, coordinates);
                verifyRoutes(baseline, expected);
                return expected;
            }
            apply(expected, step, coordinates);
        }
        throw new IllegalArgumentException("Unknown router migration phase");
    }
}
