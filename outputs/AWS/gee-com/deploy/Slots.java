import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Pure CloudFormation transformations. Input maps are JSON documents and remain unchanged. */
final class Slots {
    enum Color {
        BLUE, GREEN;

        String id(String part) { return this == BLUE ? part : "Green" + part; }
        String answer() { return id("Answer"); }
        Color other() { return this == BLUE ? GREEN : BLUE; }
    }

    static final List<String> PARTS = List.of("FindAnswerRole", "FindAnswer", "FactCheckRole", "FactCheck", "Role", "Answer");
    private static final Set<String> ARTIFACTS = Set.of("CodeKey", "WorkerKey", "CodeVersion", "WorkerVersion");
    static final String HANDLER = "Router::handleRequest";
    final Map<String,Object> template;
    final Map<String,Object> resources;

    Slots(Map<String,Object> template) {
        this.template = template;
        resources = map(template, "Resources");
    }

    static void require(boolean ok, String message) {
        if (!ok) throw new IllegalArgumentException(message);
    }

    @SuppressWarnings("unchecked")
    static Map<String,Object> map(Object value, String... path) {
        for (String key : path) {
            if (!(value instanceof Map<?,?> parent)) throw new IllegalArgumentException("Missing object");
            value = parent.get(key);
        }
        if (!(value instanceof Map<?,?>)) throw new IllegalArgumentException("Expected a JSON object");
        return (Map<String,Object>) value;
    }

    static Map<String,Object> copy(Object value) { return map(Json.parse(Json.stringify(value))); }
    static Map<String,String> ref(String id) { return Map.of("Ref", id); }
    static Map<String,List<String>> arn(String id) { return Map.of("Fn::GetAtt", List.of(id, "Arn")); }

    Map<String,Object> props(String id) { return map(resources, id, "Properties"); }
    Map<String,Object> vars(String id) { return map(props(id), "Environment", "Variables"); }

    String revision(Color color) {
        Object first = vars(color.id("FindAnswer")).get("GEE_REVISION");
        require(first instanceof String value && value.matches("[0-9a-f]{16}")
                && value.equals(vars(color.id("FactCheck")).get("GEE_REVISION")), "Mismatched workers");
        return (String)first;
    }

    private boolean routed() { return arn("Router").equals(props("Target").get("IntegrationUri")); }

    Color active(String observed) {
        require(!resources.containsKey("TemporaryRouter") && !resources.containsKey("TemporaryInvoke"),
                "Finish the router migration before a slot release");
        return serving(observed);
    }

    Color serving(String observed) {
        require("DISABLED".equals(props("Probe").get("State")), "Unexpected probe");
        boolean temporary = arn("TemporaryRouter").equals(props("Target").get("IntegrationUri"));
        if (!routed() && !temporary) {
            for (Color c : Color.values()) {
                if (arn(c.answer()).equals(props("Target").get("IntegrationUri"))) {
                    require(observed.equals(revision(c)) && ref(c.answer()).equals(props(c.id("Invoke")).get("FunctionName")),
                            "Unexpected direct target");
                    return c;
                }
            }
            throw new IllegalArgumentException("Unknown target");
        }
        var routes = vars(temporary ? "TemporaryRouter" : "Router");
        Color live = observed.equals(routes.get("BLUE")) ? Color.BLUE : Color.GREEN;
        require(observed.equals(routes.get(live.name())) && !observed.equals(routes.get(live.other().name()))
                && ref(live.answer()).equals(routes.get(live + "_FN")) && observed.equals(revision(live)),
                "Live page and service disagree");
        return live;
    }

    private void outputs(String revision, Color color) {
        var outputs = map(template, "Outputs");
        outputs.put("Revision", Map.of("Value", revision));
        outputs.put("Function", Map.of("Value", ref(color.answer())));
    }

    void pointTo(String function, String permission) {
        map(resources, "Target").put("DependsOn", permission);
        props("Target").put("IntegrationUri", arn(function));
    }

    private void permission(String id, String target) {
        var permission = copy(resources.get("Invoke"));
        map(permission, "Properties").put("FunctionName", ref(target));
        resources.put(id, permission);
    }

    private boolean javaRouter() {
        var router = props("Router");
        var pin = map(router, "Code");
        return "java21".equals(router.get("Runtime")) && HANDLER.equals(router.get("Handler"))
                && ref("CodeBucket").equals(pin.get("S3Bucket"))
                && immutable(pin.get("S3Key")) && immutable(pin.get("S3ObjectVersion"));
    }

    Slots drain(String observed) {
        Color live = active(observed);
        var next = new Slots(copy(template));
        if (!routed()) return next;
        var routes = next.vars("Router");
        routes.remove(live.other().name());
        routes.remove(live.other() + "_CHAT");
        next.outputs(observed, live);
        if (!javaRouter()) {
            // An inline runtime cannot run a Java package between CloudFormation's separate
            // configuration and code updates. First route only the live revision directly.
            require(map(props("Router"), "Code").containsKey("ZipFile")
                    && "index.handler".equals(props("Router").get("Handler")), "Unknown router");
            // A direct invocation has no router to enforce a disabled chat revision.
            require(observed.equals(routes.get(live + "_CHAT")), "Direct migration would bypass the chat gate");
            if (live == Color.GREEN) next.permission("GreenInvoke", live.answer());
            next.pointTo(live.answer(), live.id("Invoke"));
        } else {
            next.resources.remove("GreenInvoke"); // temporary migration permission
        }
        return next;
    }

    private static Object rename(Object value, Color dest) {
        if (value instanceof Map<?,?> fields) {
            var renamed = new LinkedHashMap<String,Object>();
            fields.forEach((key, child) -> renamed.put((String)key, rename(child, dest)));
            return renamed;
        }
        if (value instanceof List<?> list) return list.stream().map(child -> rename(child, dest)).toList();
        return value instanceof String name && PARTS.contains(name) ? dest.id(name) : value;
    }

    static boolean immutable(Object value) {
        return value instanceof String text && !text.isBlank() && !"null".equals(text) && text.equals(text.strip());
    }

    static Map<String,Object> code(String prefix, Map<String,Object> artifacts) {
        return Map.of("S3Bucket", ref(prefix + "Bucket"), "S3Key", artifacts.get(prefix + "Key"),
                "S3ObjectVersion", artifacts.get(prefix + "Version"));
    }

    void requireInitialRoute(Color live) {
        require(live == Color.BLUE && !routed(), "Missing router");
    }

    private void createRouter(String observed) {
        var statements = List.of(
                Map.of("Effect", "Allow", "Action", "lambda:InvokeFunction",
                        "Resource", List.of(arn("Answer"), arn("GreenAnswer"))),
                Map.of("Effect", "Allow", "Action", List.of("logs:CreateLogStream", "logs:PutLogEvents"),
                        "Resource", arn("Log")));
        var policy = Map.of("PolicyName", "InvokeAnswerSlots", "PolicyDocument",
                Map.of("Version", "2012-10-17", "Statement", statements));
        resources.put("RouterRole", Map.of("Type", "AWS::IAM::Role", "Properties", Map.of(
                "AssumeRolePolicyDocument", props("Role").get("AssumeRolePolicyDocument"),
                "Policies", List.of(policy))));
        var variables = new LinkedHashMap<String,Object>();
        variables.put("BLUE_FN", ref("Answer"));
        variables.put("GREEN_FN", ref("GreenAnswer"));
        variables.put("BLUE", observed);
        var properties = new LinkedHashMap<String,Object>();
        properties.put("Timeout", 28);
        properties.put("MemorySize", 512);
        properties.put("Role", arn("RouterRole"));
        properties.put("LoggingConfig", props("Answer").get("LoggingConfig"));
        properties.put("Environment", Map.of("Variables", variables));
        resources.put("Router", Map.of("Type", "AWS::Lambda::Function", "Properties", properties));
        permission("RouterInvoke", "Router");
    }

    Slots stage(String observed, Slots build, Map<String,Object> artifacts) {
        Color live = active(observed), dest = live.other();
        String candidate = build.revision(Color.BLUE);
        require(!observed.equals(candidate) && candidate.equals(map(build.template, "Outputs", "Revision").get("Value")),
                "No distinct candidate");
        require(template.equals(drain(observed).template), "Drain the older mapping first");
        require(artifacts.keySet().equals(ARTIFACTS) && artifacts.values().stream().allMatch(Slots::immutable)
                && map(template, "Parameters").keySet().containsAll(ARTIFACTS), "Missing immutable artifact");

        var next = new Slots(copy(template));
        for (String part : PARTS) {
            var item = map(rename(build.resources.get(part), dest));
            var properties = map(item, "Properties");
            if (!part.endsWith("Role")) {
                boolean gateway = part.equals("Answer");
                String prefix = gateway ? "Code" : "Worker";
                String handler = gateway ? "LambdaHandler" : part + "Handler";
                require("java21".equals(properties.get("Runtime")) && (handler + "::handleRequest").equals(properties.get("Handler"))
                        && Map.of("S3Bucket", ref(prefix + "Bucket"), "S3Key", ref(prefix + "Key"),
                        "S3ObjectVersion", ref(prefix + "Version")).equals(properties.get("Code")), "Unexpected package");
                if (gateway) {
                    map(properties, "Environment", "Variables").put("GEE_SLOT", dest.name().toLowerCase(Locale.ROOT));
                    // Pin router bytes independently. Reusing blue's parameters must never update a live router.
                    item.putIfAbsent("Metadata", new LinkedHashMap<>());
                    map(item, "Metadata").put("RouterCandidate", Map.of("Revision", candidate, "Code", code("Code", artifacts)));
                } else if (dest == Color.GREEN) {
                    properties.put("FunctionName", properties.get("FunctionName") + "-green");
                }
                if (dest == Color.GREEN) properties.put("Code", code(prefix, artifacts));
            }
            next.resources.put(dest.id(part), item);
        }
        if (!next.resources.containsKey("Router")) {
            requireInitialRoute(live);
            next.createRouter(observed);
        }
        if (!routed()) {
            var router = next.props("Router");
            router.put("Runtime", "java21");
            router.put("Handler", HANDLER);
            router.put("Code", code("Code", artifacts));
        }
        next.verifyStage(observed, live, candidate);
        return next;
    }

    void verifyStage(String observed, Color live, String candidate) {
        require(javaRouter() && revision(live.other()).equals(candidate) && active(observed) == live,
                "Inconsistent slot mapping");
    }

    void verifyRoutes(String observed, Color live, String verified) {
        require(active(observed) == live && active(verified) == live.other(), "Missing route");
    }

    Slots enable(String observed, String verified) {
        Color live = active(observed), dest = live.other();
        require(javaRouter() && !observed.equals(verified) && revision(dest).equals(verified),
                "Candidate not verified");
        require(ref("Router").equals(props("RouterInvoke").get("FunctionName")), "Missing router permission");
        var receipt = map(resources, dest.answer(), "Metadata", "RouterCandidate");
        var artifact = map(receipt, "Code");
        require(verified.equals(receipt.get("Revision")) && ref("CodeBucket").equals(artifact.get("S3Bucket"))
                && immutable(artifact.get("S3Key")) && immutable(artifact.get("S3ObjectVersion"))
                && artifact.size() == 3, "Invalid router package");
        var next = new Slots(copy(template));
        // Green carries a literal code pin. Blue uses the stack's CodeKey and CodeVersion parameters.
        if (dest == Color.GREEN)
            require(artifact.equals(props(dest.answer()).get("Code")), "Candidate and router packages disagree");
        next.vars("Router").put(dest.name(), verified);
        next.vars("Router").put(dest + "_CHAT", verified);
        next.props("Router").put("Code", artifact);
        next.pointTo("Router", "RouterInvoke");
        next.outputs(verified, dest);
        next.verifyRoutes(observed, live, verified);
        return next;
    }
}
