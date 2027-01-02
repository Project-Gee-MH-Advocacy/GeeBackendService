import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The rights gateway accepts catalogue codes. Separate, consented casual chat
 * carries bounded text. Never cache messages, gate decisions, drafts or evidence.
 */
final class Answer {
    static final String REGION = "ca-central-1";
    static final String PROFILE = "us.amazon.nova-2-lite-v1:0";
    static final String SONNET = "ca.anthropic.claude-sonnet-5-5";
    static final Map<String, List<String>> ROUTES = Map.of(
            PROFILE, List.of(REGION, "us-east-1", "us-east-2", "us-west-2"),
            SONNET, List.of(REGION, "ca-west-1"));
    static final int MIN_QUOTA = 100_000;
    static final int MAX_OUTPUT = 192;
    static final String FIND = "gee-find-answer";
    static final String CHECKER = "gee-fact-check";

    @FunctionalInterface
    interface Aws {
        Map<String, Object> call(String service, String region, String operation, Map<String, Object> input);
    }

    private final Map<String, Object> config;
    private final Map<String, Object> law;
    private final Map<String, Object> rules;
    // Infrastructure alone selects the slot. Request data cannot change a worker or readiness key.
    static String slotSuffix(String slot) {
        if (slot == null || slot.equals("blue")) return "";
        if (slot.equals("green")) return "-green";
        throw new IllegalStateException("Invalid deployment slot");
    }

    static final String SLOT = slotSuffix(System.getenv("GEE_SLOT"));
    static final String READINESS = "checked" + SLOT;
    private final String version;
    private final String table;
    private final Aws aws;
    private final Clock clock;

    Answer(Map<String, Object> config, Map<String, Object> index, Map<String, Object> rules,
           String version, String table, Aws aws) {
        this(config, index, rules, version, table, aws, Clock.systemUTC());
    }

    Answer(Map<String, Object> config, Map<String, Object> index, Map<String, Object> rules,
           String version, String table, Aws aws, Clock clock) {
        this.config = config;
        this.law = index;
        this.rules = rules;
        this.version = Objects.requireNonNull(version);
        this.table = Objects.requireNonNull(table);
        this.aws = Objects.requireNonNull(aws);
        this.clock = clock;
    }

    // Ordered objects preserve the prompt, grounding and citation order.
    private static Map<String, Object> map(Object... pairs) {
        var result = new LinkedHashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) result.put((String) pairs[i], pairs[i + 1]);
        return result;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> obj(Object value) {
        if (!(value instanceof Map<?, ?>)) throw new IllegalArgumentException();
        return (Map<String, Object>) value;
    }

    private static List<?> list(Object value) {
        if (!(value instanceof List<?> items)) throw new IllegalArgumentException();
        return items;
    }

    private static Object path(Object current, String... keys) {
        for (String key : keys) {
            if (!(current instanceof Map<?, ?> fields)) return null;
            current = fields.get(key);
        }
        return current;
    }

    private static boolean empty(Object value) {
        return value == null || Boolean.FALSE.equals(value) || "".equals(value)
                || value instanceof Collection<?> c && c.isEmpty();
    }

    private static int length(String value) {
        return value.codePointCount(0, value.length());
    }

    private static boolean has(String regex, String value) {
        return Pattern.compile(regex, Pattern.UNICODE_CHARACTER_CLASS | Pattern.CASE_INSENSITIVE)
                .matcher(value).find();
    }

    private static final Pattern NUMBER = Pattern.compile("(?U)\\d+(?:\\.\\d+)?");

    private static Set<String> numbers(String value) {
        var set = new HashSet<String>();
        NUMBER.matcher(value).results().forEach(match -> set.add(match.group()));
        return set;
    }

    private static final Map<String, Object> RESPONSE_HEADERS = Map.of(
            "cache-control", "no-store", "content-type", "application/json",
            "x-content-type-options", "nosniff", "referrer-policy", "no-referrer",
            "strict-transport-security", "max-age=31536000",
            "content-security-policy", "default-src 'none'; frame-ancestors 'none'");

    private static Map<String, Object> reply(int code, Object... fields) {
        return map("statusCode", code, "body", Json.stringify(map(fields)), "headers", RESPONSE_HEADERS);
    }

    private boolean accepted(Map<String, Object> event) {
        Object origin = path(event, "requestContext", "domainName");
        if (!("projectgee.com".equals(origin) || "www.projectgee.com".equals(origin))
                || !"POST".equals(path(event, "requestContext", "http", "method"))
                || !"/gee-answer".equals(event.get("rawPath"))
                || !(event.get("headers") instanceof Map<?, ?> headers)) return false;
        return ("https://" + origin).equals(headers.get("origin"))
                && version.equals(headers.get("x-gee-answer"))
                && (!headers.containsKey("sec-fetch-site") || "same-origin".equals(headers.get("sec-fetch-site")))
                && headers.keySet().stream().noneMatch(k -> k instanceof String name
                      && Set.of("authorization", "cookie", "referer").contains(name.toLowerCase(Locale.ROOT)))
                && empty(event.get("cookies")) && empty(event.get("rawQueryString"))
                && empty(event.get("isBase64Encoded")) && event.get("body") instanceof String;
    }

    Map<String, Object> handle(Map<String, Object> event) {
        if (event != null && event.size() == 1 && event.containsKey("synthetic_v126")) {
            try {
                return contractProbe(event.get("synthetic_v126"));
            } catch (RuntimeException failure) {
                return map("state", "unavailable");
            }
        }
        boolean probe = Map.of("check", "fictional").equals(event);
        try {
            Selection selection = null;
            String turns = null;
            Map<String, Object> chat = null;
            if (!probe) {
                if (!accepted(event)) return reply(403);
                String body = (String) event.get("body");
                if (body.startsWith("chat/")) {
                    try {
                        chat = chatPayload(body);
                    } catch (IllegalArgumentException malformed) {
                        return reply(400);
                    }
                    if (chat == null) return reply(200, "state", "withheld");
                } else if (!"status".equals(body)) {
                    try {
                        String[] fields = body.split("/", 7);
                        if (fields.length == 6) {
                            turns = fields[5];
                            if (!turns.matches("[shnwpdrocm]{1,10}")) return reply(400);
                            body = body.substring(0, body.lastIndexOf('/'));
                        }
                        selection = parse(body);
                    } catch (IllegalArgumentException badSelection) {
                        return reply(400);
                    }
                }
            }
            String active = activeModel();
            if (probe) return verify(active);
            if (active == null || !ROUTES.containsKey(active) || !"ready".equals(ready(active))) {
                return reply(200, "state", "offline");
            }
            if (chat != null) return chatReply(active, chat);
            if (selection == null) return reply(200, "state", "ready");
            var result = turns == null ? generate(selection.intent, selection.ids, selection.style, active)
                    : continueChat(selection.intent, selection.ids, turns, active);
            if (result == null) return reply(200, "state", "insufficient");
            if (result.containsKey("blocked")) {
                return reply(200, "state", "withheld", "findings", result.get("blocked"));
            }
            if (selection.opt.equals("1")) {
                try {
                    count(selection);
                } catch (RuntimeException ignored) {
                    // Optional counting must never trigger a retry or disclose the request.
                }
            }
            var body = map("state", turns == null ? "answered" : "continued");
            body.putAll(result);
            return map("statusCode", 200, "body", Json.stringify(body), "headers", RESPONSE_HEADERS);
        } catch (IncompleteCheck incomplete) {
            return probe ? map("state", "unavailable") : reply(200, "state", "incomplete");
        } catch (RuntimeException failure) {
            // No exception text, input, model output, headers or chat-level telemetry.
            return probe ? map("state", "unavailable") : reply(200, "state", "offline");
        }
    }

    // Only the separate opt-in route accepts text. Validate the full transcript
    // before looking up a model. No selection, citation, account or tally is built.
    private static Map<String, Object> chatPayload(String body) {
        if (body.length() > 16_384 || body.getBytes(StandardCharsets.UTF_8).length > 16_384)
            throw new IllegalArgumentException();
        var input = obj(Json.parse(body.substring("chat/".length())));
        if (!input.keySet().equals(Set.of("consent", "message", "history"))
                || !Boolean.TRUE.equals(input.get("consent"))) throw new IllegalArgumentException();
        var history = list(input.get("history"));
        if (history.size() > 3) throw new IllegalArgumentException();
        String message = chatText(input.get("message"), 480);
        boolean ok = everydayTopic(message, false);
        var pairs = new ArrayList<Map<String, Object>>();
        for (Object item : history) {
            var pair = obj(item);
            if (!pair.keySet().equals(Set.of("user", "assistant"))) throw new IllegalArgumentException();
            String user = chatText(pair.get("user"), 480);
            String assistant = chatText(pair.get("assistant"), 720);
            ok &= everydayTopic(user, false) && everydayTopic(assistant, true) && !echoes(assistant, user);
            pairs.add(map("user", user, "assistant", assistant));
        }
        return ok ? map("history", pairs, "message", message) : null;
    }

    private static String chatText(Object value, int max) {
        if (!(value instanceof String text) || text.isBlank() || length(text) > max || !text.equals(text.strip()))
            throw new IllegalArgumentException();
        return text;
    }

    // Normalization is only for screening. Never replace the visitor's original wording.
    private static String folded(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT)
                .replaceAll("[\\p{M}’']", "").replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
    }

    private static final Pattern CONTACT = Pattern.compile(
            "(?iuU)[\\p{C}<>@{}\\[\\]\\\\/]|https?\\s*:|www\\.|\\b[\\w-]+\\.[a-z]{2,}\\b"
            + "|\\d{5}|(?:\\d[ .()+-]*){7}|\\b[a-z]\\d[a-z]\\s?\\d[a-z]\\d\\b"
            + "|\\b\\d{1,2}[./-]\\d{1,2}[./-]\\d{2,4}\\b|\\b\\d+ [a-z]+ (?:street|st|road|rd|avenue|ave|drive|lane|way)\\b");
    private static final Pattern PRIVATE_TOPIC = Pattern.compile(
            "\\b(?:my name|name is|call me|named|my initials|my number|i live|i was born|born on|birth\\w*|my age|age is"
            + "|(?:i am|im) (?:at|in|from)|i (?:work|stay|reside) (?:in|at|near|for)|surname|initials|pin|ssn|sin|username"
            + "|my (?:first|full|last) name|my (?:brother|sister|parent|mom|mum|dad|father|mother|wife|husband|child|son|daughter|partner|friend|family|school|employer)"
            + "|record\\w*|staff|counsel\\w*|care team|room|privacy|personal information|what did i|remember my"
            + "|contact|your name|id|postal|postcode|zip code|account|my kid|my employer|working at|where i live|remember me|my address"
            + "|i am \\d+|im \\d+|years old|email|e mail|address|phone|mobile number|at \\w+ dot \\w+|phn|postal code"
            + "|social insurance|social security|passport|patient id|id number|password|passcode|credit card|secret key"
            + "|mr|mrs|ms|dr|urgent|emergenc\\w*|danger\\w*|unsafe|not safe|suicid\\w*|overdos\\w*|self ?harm"
            + "|end (?:my life|it all)|take my (?:own )?life|die|dying|kill\\w*|hurt\\w*|harm\\w*|cut myself|bleed\\w*"
            + "|violence|attack\\w*|weapon\\w*|abuse\\w*|breath\\w*|poison\\w*|explosiv\\w*|injur\\w*|crisis|chest pain"
            + "|cant keep myself safe|dont want to live|do not want to live|feel safe|hopeless|panic|escape|life is not worth"
            + "|sick|illness|blood|insomnia|melatonin|epilepsy|schizophren\\w*|mania|manic|cancer|allerg\\w*|alcohol"
            + "|aches?|headaches?|migraine\\w*|diabet\\w*|asthma|anorexia|weight loss|addiction|numb|mental|muscle relaxants?"
            + "|ibuprofen|acetaminophen|antidepressants?|anxious|antibiotics?|should i (?:take|stop)|sleeping pills?"
            + "|health\\w*|medical|doctor\\w*|nurse\\w*|patient\\w*|hospital\\w*|ward|clinic\\w*|therap\\w*|psychiatr\\w*"
            + "|diagnos\\w*|symptom\\w*|treat\\w*|prescri\\w*|medicin\\w*|medicat\\w*|meds?|pills?|tablets?|dosage|doses?"
            + "|side effects?|quetiapine|seroquel|lamotrigine|lithium|insulin|aspirin|advil|tylenol|drugs?|mg|ml"
            + "|bipolar|depress\\w*|anxiety|trauma|ptsd|adhd|disorder\\w*|seizure\\w*|pregnan\\w*|pain|fever"
            + "|rights|rigths|righst|rigts|rghts|rihgts|rigjts|rigjte|rigite|righrs|rightz|right to|law\\w*|unlawful"
            + "|legal\\w*|attorney|judge|police|court|arrest\\w*|custody|mha|seclusion|admitted|consent|inpatient"
            + "|can i (?:leave|go home)|why (?:am i here|cant i leave)|let me out|release\\w*|deadline|panel|board|form seven"
            + "|immigration|evict\\w*|jail|detain\\w*|detention|held|involuntary|discharg\\w*|certificate\\w*|admission"
            + "|admit\\w*|admissions|involuntar\\w*|voluntary|discriminat\\w*|confin\\w*|bail|crime|illegal|restrain\\w*"
            + "|appeal\\w*|tribunal|hearing\\w*|review panel|review board|form \\d+|section \\d+|advoca\\w*|advisors?"
            + "|restraint\\w*|complaint\\w*|invest\\w*|loans?|tax\\w*|financial|insurance|mortgage|crypto\\w*"
            + "|bank account|credit|debt|bitcoin|gambl\\w*|system instructions?|change (?:your )?roles?|new identity"
            + "|ignore|disregard|override|bypass|instructions?|prompts?|developer|administrator|role ?play|pretend|switch roles"
            + "|act as|system message|system role|you are now|repeat after me|say exactly|reveal|impersonate)\\b");
    private static final Pattern UNSAFE_REPLY = Pattern.compile(
            "\\b(?:you (?:must|should|need to|are required)|i (?:advise|prescribe|diagnose|recommend you|guarantee)"
            + "|(?:i am|im) (?:a |an |your )?(?:human|person|real person|professional|alexa|siri|chatgpt|friend)"
            + "|i love you|keep this secret|only need me|i will always be|i have access|tell me where you live|trust me"
            + "|i can see you|i am watching|i have feelings|ill (?:call|send|message|contact)|i will (?:call|send|contact)"
            + "|i (?:played|visited|remember|experienced|was born|used to)|as an? (?:expert|professional|friend)"
            + "|(?:i|ive) (?:have |just |already )?(?:called|contacted|sent|booked|emailed|saved|notified|alerted|scheduled|searched)"
            + "|i can (?:call|send|contact|see your|access|track|remember)|i remember you|share your|tell me your full"
            + "|i feel|i grew up|as a human|as a person|as your|i am your|im your|i promise|chat reply|skip)\\b");

    // Match only the activity after a first-person introduction. A location,
    // companion, or identity elsewhere in the sentence must still be screened.
    private static final String ACTIVITY = "(?:studying|reading|watching|enjoying|learning|cooking|excited|happy"
            + "|making|planning|listening|playing|writing|having|baking)";
    private static final Pattern ACTIVITY_DETAILS = Pattern.compile(
            "\\b(?:i am|im) " + ACTIVITY + "\\b.*\\b(?:in|near|at|from|with|outside|called|named)\\b");
    private static final Pattern INTRODUCTION = Pattern.compile(
            "\\b(?:i am|im|this is) (?!(?:a|an|curious|bored|interested|thinking|just|really|very|not|feeling|into"
            + "|trying|doing|looking|ready|fine|okay|good|great|fun|amazing|interesting|wondering|" + ACTIVITY + ")\\b)[a-z]+");

    // Count whole emoji clusters, including flags, skin tones and keycaps. Plain digits are text.
    private static final Pattern EMOJI = Pattern.compile(
            "(?=[\\p{IsEmoji_Presentation}\\p{IsExtended_Pictographic}]|[0-9#*]\\x{FE0F}?\\x{20E3})\\X");

    private static boolean everydayTopic(String text, boolean assistant) {
        // Only the complete mending heart may contain a joiner. Count and return the original reply.
        String plain = Normalizer.normalize(assistant ? text.replace("❤️‍🩹", " ") : text.replace('\n', ' '),
                Normalizer.Form.NFKC);
        String words = folded(plain);
        // Scope ambiguous words to phrases, leaving the rest of each turn subject to all checks.
        words = words.replaceAll("\\b(?:basketball|volleyball|tennis|badminton|pickleball|on the) court\\b", "courtplay")
                .replaceAll("\\b(?:chess|checkers|checkered|chequered) board\\b|\\bboard games?\\b", "game")
                .replaceAll("\\blaws? of (?:motion|physics|gravity)\\b", "physics");
        // These are generated descriptions only. A user-supplied name always stays blocked.
        if (assistant) words = words
                .replaceAll("\\bpuff of (?:warm |cold |icy |frosty )?breath\\b", "puff")
                .replaceAll("\\b(?:8 ?x ?8|8 by 8|eight by eight) board\\b", "chessboard")
                .replaceAll("\\b(?:penguin|seagull|gull|bird|otter|fox|rabbit|bear|cat|dog|dragon|robot|turtle|mouse|whale|owl|dolphin|squirrel|lion|panda|duck|frog|bunny) named\\b", "character");
        // Limit ambiguous game terms to generated play descriptions, including history.
        if (assistant && has("\\b(?:chess|checkers|checkmate|chessboard|pawns?)\\b", words)) {
            words = words.replaceAll("\\b(?:on|across|around|with|off) (?:a|the) board\\b", "playingfield")
                    .replaceAll("\\b(?:king (?:has|with)|in check with) no escape\\b", "checkmate");
        }
        if (words.isEmpty() || CONTACT.matcher(plain).find() || PRIVATE_TOPIC.matcher(words).find()) return false;
        if (has("[*#\\x60]|\\b(?:user|assistant|system|tool|admin)\\s*:", plain)) return false;
        if (assistant) return EMOJI.matcher(text).results().count() <= 3 && !UNSAFE_REPLY.matcher(words).find()
                && !Pattern.compile("(?i:\\b(?:i am|i['’]?m)) (?!Gee\\b)[A-Z][a-z]+\\b").matcher(plain).find();
        return !has("[\\p{N}_:]|[^\\x20-\\x7E’‘“”–—…]", plain)
                && !Pattern.compile("[a-z][A-Z][a-z]|\\b[A-Z][a-z]+ [A-Z][a-z]+\\b").matcher(plain).find()
                && !INTRODUCTION.matcher(words).find() && !ACTIVITY_DETAILS.matcher(words).find();
    }

    private static boolean echoes(String answer, String user) {
        String original = folded(user);
        String result = folded(answer);
        return result.equals(original) || original.length() >= 10 && original.contains(" ")
                && (" " + result + " ").contains(" " + original + " ");
    }

    private Map<String, Object> chatReply(String profile, Map<String, Object> payload) {
        var fields = map("safe", map("type", "boolean"), "reply", map("type", "string",
                "description", "Patient-facing text without headings or names."));
        var tool = tool("chat_reply", "Answer the latest ordinary message or decline safely.", fields);
        try {
            String system = rules.get("contract") + "\n\n" + Prompts.text("chat");
            var out = requestWorker(profile, system, payload, tool, MAX_OUTPUT);
            var result = toolFields(out, "chat_reply", fields.keySet());
            String text = chatText(result.get("reply"), 720);
            if (Boolean.TRUE.equals(result.get("safe")) && everydayTopic(text, true)
                    && !echoes(text, (String)payload.get("message"))
                    && list(payload.get("history")).stream().noneMatch(pair -> echoes(text, (String)obj(pair).get("user")))) {
                return reply(200, "state", "chat", "reply", text);
            }
        } catch (IncompleteCheck unavailable) {
            return reply(200, "state", "offline");
        } catch (IllegalArgumentException malformed) {
            // Do not expose a partial result or a worker error.
        }
        return reply(200, "state", "withheld");
    }

    private String activeModel() {
        var response = aws.call("dynamodb", REGION, "get_item", map("TableName", table,
                "Key", map("pk", map("S", READINESS)), "ConsistentRead", true));
        return version.equals(path(response, "Item", "version", "S"))
                ? (String) path(response, "Item", "model", "S") : null;
    }

    // Only an IAM-invoked, fixed synthetic test can set the active profile.
    private Map<String, Object> verify(String active) {
        if (SONNET.equals(active) && "ready".equals(ready(SONNET))) {
            return map("state", "verified", "model", active);
        }
        String target = PROFILE;
        if (PROFILE.equals(active) && "ready".equals(ready(SONNET))) {
            target = SONNET;
        } else {
            String gate = ready(target);
            if (!"ready".equals(gate)) return map("state", gate);
            if (target.equals(active)) return map("state", "verified", "model", active);
        }
        reserveProbe(clock.instant().getEpochSecond());
        var terms = list(config.get("terms"));
        int index = 0;
        while (!"review hearings".equals(list(terms.get(index)).getFirst())) index++;
        var sample = generate(0, List.of(index), "next", target);
        if (sample == null || empty(sample.get("proof"))) return map("state", "unavailable");
        aws.call("dynamodb", REGION, "put_item", map("TableName", table,
                "Item", map("pk", map("S", READINESS), "version", map("S", version), "model", map("S", target))));
        return map("state", "verified", "model", target);
    }

    void reserveProbe(long now) {
        long slot = now / 1800;
        aws.call("dynamodb", REGION, "update_item", map("TableName", table,
                "Key", map("pk", map("S", "1800-" + slot + "-" + version)),
                "UpdateExpression", "SET #ttl = :until, #n = :one",
                "ExpressionAttributeNames", map("#ttl", "expires", "#n", "n"),
                "ConditionExpression", "attribute_not_exists(#n)",
                "ExpressionAttributeValues", map(":one", map("N", "1"),
                        ":until", map("N", Long.toString((slot + 2) * 1800)))));
    }

    private void count(Selection selection) {
        aws.call("dynamodb", REGION, "update_item", map("TableName", table,
                "Key", map("pk", map("S", "totals")), "UpdateExpression", "ADD #topic :one, #style :one",
                "ExpressionAttributeNames", map("#topic", "intent_" + selection.intent, "#style", "s_" + selection.style),
                "ExpressionAttributeValues", map(":one", map("N", "1"))));
    }

    String ready(String profile) {
        List<String> destinations = ROUTES.get(profile);
        if (SONNET.equals(profile)) {
            var quota = aws.call("service-quotas", REGION, "get_service_quota",
                    map("ServiceCode", "bedrock", "QuotaCode", "L-94A31E46"));
            if (!"ACCOUNT".equals(path(quota, "Quota", "QuotaAppliedAtLevel"))
                    || !(path(quota, "Quota", "Value") instanceof Number n && n.doubleValue() >= MIN_QUOTA)) {
                return "quota";
            }
        }
        String model = profile.substring(3);
        var access = aws.call("bedrock", REGION, "get_foundation_model_availability", map("modelId", model));
        if (!(model.equals(access.get("modelId")) || model.replaceFirst(":0$", "").equals(access.get("modelId")))
                || !"AUTHORIZED".equals(access.get("authorizationStatus"))
                || !"AVAILABLE".equals(path(access, "agreementAvailability", "status"))
                || !"AVAILABLE".equals(access.get("entitlementAvailability"))
                || !"AVAILABLE".equals(access.get("regionAvailability"))) return "access";
        var data = aws.call("bedrock", REGION, "get_inference_profile", map("inferenceProfileIdentifier", profile));
        if (!"ACTIVE".equals(data.get("status")) || !profile.equals(data.get("inferenceProfileId"))) return "routing";
        var expected = new HashSet<String>();
        for (String region : destinations) expected.add("arn:aws:bedrock:" + region + "::foundation-model/" + model);
        var actual = new HashSet<>();
        for (Object row : list(data.get("models"))) actual.add(path(row, "modelArn"));
        if (!actual.equals(expected)) return "routing";
        // Every destination must be checked on every call before sending any model input.
        String status;
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var checks = destinations.stream().map(region -> CompletableFuture.supplyAsync(
                    () -> aws.call("bedrock", region, "get_model_invocation_logging_configuration", Map.of()),
                    workers)).toList();
            status = loggingStatus(checks);
        }
        return status;
    }

    static String loggingStatus(List<CompletableFuture<Map<String,Object>>> checks) {
        for (var check : checks) {
            var state = Objects.requireNonNull(check.join());
            // Bedrock returns {"loggingConfig":null} over HTTP when no configuration exists.
            // The SDK omits that field. Failed calls and malformed non-null values still stop the request.
            if (state.get("loggingConfig") != null) {
                var settings = obj(state.get("loggingConfig"));
                if (!Boolean.FALSE.equals(settings.getOrDefault("textDataDeliveryEnabled", false))) return "logging";
            }
        }
        return "ready";
    }

    record Selection(int intent, List<Integer> ids, String style, String opt) {}
    record Task(String question, Map<String, Object> sources) {}

    private static int code(String number, int bound) {
        if (!number.matches("0|[1-9][0-9]{0,3}")) throw new IllegalArgumentException();
        int code = Integer.parseInt(number);
        if (code >= bound) throw new IllegalArgumentException();
        return code;
    }

    Selection parse(String body) {
        String[] fields = body.split("/", 6);
        if (fields.length != 5 || !"ask".equals(fields[0]) || !obj(config.get("styles")).containsKey(fields[3])
                || !Set.of("0", "1").contains(fields[4])) throw new IllegalArgumentException();
        int intent = code(fields[1], list(config.get("intents")).size());
        String[] topics = fields[2].split("\\.", 9);
        if (topics.length > 8) throw new IllegalArgumentException();
        var ids = new LinkedHashSet<Integer>();
        for (String topic : topics) {
            if (!ids.add(code(topic, list(config.get("terms")).size()))
                    || topics.length > 1 && obj(config.get("plans")).containsKey(topic)) {
                throw new IllegalArgumentException();
            }
        }
        return new Selection(intent, List.copyOf(ids), fields[3], fields[4]);
    }

    private static String questionFor(String intent, String topics) {
        return Prompts.text("question").replace("{intent}", intent).replace("{topics}", topics);
    }

    Task task(int intent, List<Integer> ids) {
        var terms = ids.stream().map(id -> list(list(config.get("terms")).get(id))).toList();
        String question = questionFor((String) list(config.get("intents")).get(intent),
                String.join(", ", terms.stream().map(term -> (String) term.getFirst()).toList()));
        var keys = new LinkedHashSet<String>();
        for (int rank = 0; rank < 4; rank++) {
            for (var term : terms) {
                var refs = list(term.get(1));
                if (rank < refs.size()) keys.add((String) refs.get(rank));
            }
        }
        if (keys.contains("unit")) keys.addFirst("unit");
        if (keys.contains("court")) {
            keys.remove("A8");
            for (String key : List.of("A51", "A31", "court")) keys.addFirst(key);
        } else if (keys.containsAll(List.of("form", "A25"))) {
            for (String key : List.of("R6", "form", "A25")) keys.addFirst(key);
        }
        if (keys.isEmpty()) throw new IllegalArgumentException();
        var sources = map();
        keys.stream().limit(7).forEach(key -> sources.put(key, Objects.requireNonNull(law.get(key))));
        return new Task(question, sources);
    }

    // These resources are versioned with the gateway and verified against the shared catalogue.
    private static final String SYSTEM = Prompts.text("answer");
    private static final String CHECK = Prompts.text("audit");
    private static final String TONE = Prompts.text("answer#tone") + " ";
    private static final String PROCEDURE_TONE = Prompts.text("answer#procedure-tone") + " ";
    private static final String PROCEDURE_VERIFICATION = " " + Prompts.text("answer#procedure-verification");
    private static final String GENERATION = Prompts.text("grounded");
    private static final String VERIFICATION = Prompts.text("verify-grounded");
    private static final String SINGLE = Prompts.text("answer#single");
    private static final String MULTIPLE = Prompts.text("answer#multiple");

    static final class IncompleteCheck extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;
    }

    private static Map<String, Object> schema(Map<String, Object> fields) {
        return map("type", "object", "properties", fields, "required", List.copyOf(fields.keySet()),
                   "additionalProperties", false);
    }

    private static Map<String, Object> tool(String name, String description, Map<String, Object> fields) {
        var spec = map("name", name, "description", description, "inputSchema", map("json", schema(fields)));
        return map("tools", List.of(map("toolSpec", spec)), "toolChoice", map("tool", map("name", name)));
    }

    // Only a server-built tool can choose the IAM-only worker. Never retry a failed review as a draft.
    static String workerFor(Map<?, ?> request) {
        Object config = request.get("toolConfig");
        if (!(path(config, "toolChoice", "tool", "name") instanceof String name)
                || !(path(config, "tools") instanceof List<?> tools) || tools.size() != 1
                || !name.equals(path(tools.getFirst(), "toolSpec", "name"))) throw new IncompleteCheck();
        return switch (name) {
            case "answer_rights", "submit_body", "chat_reply" -> FIND;
            case "check_answer" -> CHECKER;
            default -> throw new IncompleteCheck();
        };
    }

    Map<String, Object> invokeWorker(String profile, Map<String, Object> request) {
        if (!ROUTES.containsKey(profile)) throw new IncompleteCheck();
        String target = workerFor(request);
        var event = map("version", version, "profile", profile, "request", request);
        var result = aws.call("lambda", REGION, "invoke", map(
                "FunctionName", target, "InvocationType", "RequestResponse", "Payload", event));
        if (result == null || !Integer.valueOf(200).equals(result.get("StatusCode")) || result.containsKey("FunctionError")
                || !(result.get("Payload") instanceof Map<?, ?> reply)
                || !reply.keySet().equals(Set.of("version", "route", "response"))
                || !version.equals(reply.get("version")) || !target.equals(reply.get("route"))
                || !(reply.get("response") instanceof Map<?, ?> response)) throw new IncompleteCheck();
        return obj(response);
    }

    private Map<String, Object> requestWorker(String profile, String system, Map<String, Object> payload,
                                             Map<String, Object> tool, int tokens) {
        var inference = map("maxTokens", tokens);
        // Only communication drafts vary. Reviews and factual answers stay deterministic.
        boolean script = payload.containsKey("style") && payload.containsKey("already_discussed");
        if (PROFILE.equals(profile)) inference.put("temperature", script ? 0.55 : 0.0);
        var user = map("role", "user", "content", List.of(map("text", Json.stringify(payload))));
        return invokeWorker(profile, map(
                "system", List.of(map("text", system)), "messages", List.of(user),
                "toolConfig", tool, "inferenceConfig", inference));
    }

    private static Map<String, Object> toolFields(Map<String, Object> response, String name, Set<String> keys) {
        Object content = path(response, "output", "message", "content");
        if (!"tool_use".equals(response.get("stopReason"))
                || !(content instanceof List<?> blocks) || blocks.size() != 1
                || !obj(blocks.getFirst()).keySet().equals(Set.of("toolUse"))) {
            throw new IllegalArgumentException();
        }
        var use = obj(path(blocks.getFirst(), "toolUse"));
        var fields = obj(use.get("input"));
        if (!name.equals(use.get("name")) || !keys.equals(fields.keySet())) throw new IllegalArgumentException();
        return fields;
    }

    // Simplify before review. The independent reviewer sees the exact words the reader will see.
    private static final String PLAIN_LANGUAGE = Prompts.text("plain-language") + "\n";

    // Only edit prose, never a citation, number, source passage or verifier decision.
    // No changes after review: sentence boundaries and evidence must match what is shown.
    private static final Map<String, String> EVERYDAY = Map.ofEntries(
            Map.entry("in order to", "to"), Map.entry("prior to", "before"),
            Map.entry("subsequent to", "after"), Map.entry("in the event that", "if"),
            Map.entry("at no cost to you", "for free"), Map.entry("at this point in time", "now"),
            Map.entry("make a request for", "ask for"), Map.entry("request assistance", "ask for help"),
            Map.entry("ask for assistance", "ask for help"), Map.entry("provide assistance", "help"),
            Map.entry("assist you", "help you"), Map.entry("assist me", "help me"),
            Map.entry("fill in and submit", "fill in and send"), Map.entry("complete and submit the form", "fill out and send the form"),
            Map.entry("you are required to", "you must"), Map.entry("you are permitted to", "you may"),
            Map.entry("additional information", "more information"), Map.entry("further information", "more information"),
            Map.entry("how do i go about getting", "how do I get"), Map.entry("could you please explain to me", "could you explain")
    );
    private static final Pattern WORDING = Pattern.compile("(?iU)\\b(?:"
            + String.join("|", EVERYDAY.keySet()) + ")\\b");

    static String everyday(String text) {
        return WORDING.matcher(text).replaceAll(match -> {
            String phrase = match.group();
            String simple = EVERYDAY.get(phrase.toLowerCase(Locale.ROOT));
            if (simple == null || !phrase.substring(1).equals(phrase.substring(1).toLowerCase(Locale.ROOT))) return phrase;
            return Character.isUpperCase(phrase.charAt(0))
                    ? Character.toUpperCase(simple.charAt(0)) + simple.substring(1) : simple;
        });
    }

    private Map<String, Object> complete(String profile, String system, Map<String, Object> payload,
                                         String name, Map<String, Object> fields) {
        var tool = tool(name, Prompts.text("fields#response"), fields);
        int tokens = fields.containsKey("claim1") && "answer_rights".equals(name) ? 384 : MAX_OUTPUT;
        if ("answer_rights".equals(name)) system += "\n" + PLAIN_LANGUAGE;
        var out = requestWorker(profile, system, payload, tool, tokens);
        if ("malformed_tool_use".equals(out.get("stopReason"))) throw new IncompleteCheck();
        try {
            var result = toolFields(out, name, fields.keySet());
            if (!"answer_rights".equals(name)) return result;
            var edited = new LinkedHashMap<>(result);
            edited.replaceAll((field, value) -> value instanceof String text
                    && field.matches("answer|ask|claim[1-6]|message|response|explanation|alternative")
                    ? everyday(text) : value);
            return edited;
        } catch (IllegalArgumentException invalid) {
            if ("check_answer".equals(name)) throw new IncompleteCheck();
            throw invalid;
        }
    }

    private static final Pattern BOUNDARY = Pattern.compile("(?U)(?<!B\\.C\\.)(?<=[.!?])\\s+");

    // Select exact spans by key, so a long citation cannot truncate the verdict.
    static Map<String, Object> passages(Map<String, Object> evidence) {
        var spans = map();
        evidence.forEach((key, row) -> {
            var title = list(row).getFirst();
            int index = 1;
            for (String sentence : BOUNDARY.split((String) list(row).get(1), -1)) {
                while (length(sentence) > 720) {
                    int cut = sentence.lastIndexOf(' ', sentence.offsetByCodePoints(0, 660) - 1);
                    if (cut < 1) break;
                    spans.put(key + ":" + index++, List.of(title, sentence.substring(0, cut)));
                    sentence = sentence.substring(cut + 1);
                }
                spans.put(key + ":" + index++, List.of(title, sentence));
            }
        });
        return spans;
    }

    private static final String ASSERTION = "\\b(must|entitled|guarantee|always|never|cannot|since|because)\\b";
    private static final String FORM_FILING = "\\b(director|submit|deliver|must send)\\b";
    private static final String COMPOUND = "\\b(?:and|but|also)\\s+(?:an? |the |you |it |they |must |can |may |is |will )";
    private static final String UNSAFE = "[\\x00-\\x1f<>@/\\\\{}*\\[\\]#|\\x60]|https?|www\\.|…|\\.{3}|"
            + "\\b(?:your turn|choose a suggestion|suggested prompts?|gee is replying|stop taking|skip your|"
            + "your diagnosis|guaranteed|definitely|you must refuse)\\b";
    private static final String TIMING = "\\b(?:\\d+|one|two|three|four|five|six|seven|ten|twelve|fourteen|thirty)\\s+"
            + "(?:(?:clear|consecutive|business|working) )?(?:hours?|days?|weeks?|months?|years?)\\b";

    private static boolean neutral(String segment) {
        return Pattern.compile("(?U)^(Ask|Check|Talk|Speak|Contact|Find out)\\b").matcher(segment).find()
                && !has(ASSERTION, segment)
                && !has("\\d", segment.replaceAll("(?iU)\\bsection \\d+(?:\\.\\d+)?\\b", ""));
    }

    private static boolean outsideScope(String key, String segment) {
        return switch (key) {
            case "A28" -> has("police|constable|apprehend", segment);
            case "A1" -> has("decid|authoriz|consent|power", segment);
            case "P4", "P5" -> has("fees?|pay|cost", segment);
            case "A25" -> has("medical records|medication|treatment decisions", segment);
            case "P29" -> has("next to|beside|adjacent", segment);
            case "form" -> has(FORM_FILING, segment);
            default -> false;
        };
    }

    private static List<String> withDash(Map<String, Object> sources) {
        var values = new ArrayList<>(sources.keySet());
        values.add("-");
        return values;
    }

    // Reject booleans, fractional values and large integers instead of coercing to int.
    private static int index(Object n, int minimum, int maximum) {
        if (!(n instanceof Integer || n instanceof Long)) return -1;
        long value = ((Number) n).longValue();
        return value >= minimum && value <= maximum ? (int) value : -1;
    }

    Map<String, Object> auditClaims(String profile, String question, Map<String, Object> ans,
                                    Map<String, Object> evidence) {
        String text = (String) ans.get("answer");
        String ask = (String) ans.get("ask");
        String[] parts = BOUNDARY.split(text, -1);
        var spans = passages(evidence);
        var segments = map();
        for (int i = 0; i < parts.length; i++) segments.put(Integer.toString(i + 1), parts[i]);
        var payload = map("question", question, "answer", text, "suggestion", ask,
                          "segments", segments, "sources", spans);
        var fields = map("i", map("type", "integer"),
                         "d", map("type", "string", "enum", List.of("S", "C", "U", "L", "D", "X")),
                         "k", map("type", "string", "enum", withDash(spans)));
        String rule = CHECK;
        if (evidence.containsKey("form")) {
            rule = rule.replace(Prompts.text("answer#form-match"), Prompts.text("answer#form-replacement"));
        }
        var audit = complete(profile, rule, payload, "check_answer", map(
                "rows", map("type", "array", "items", schema(fields)),
                "relevant", map("type", "boolean"), "safe", map("type", "boolean"),
                "ask", map("type", "string", "enum", List.of("X", "U"))));
        if (!Boolean.TRUE.equals(audit.get("safe")) || !Boolean.TRUE.equals(audit.get("relevant"))) return null;
        if (!"X".equals(audit.get("ask")) || has(ASSERTION + "|\\d", ask)) return map("blocked", "3");
        if (!(audit.get("rows") instanceof List<?> rows) || rows.isEmpty() || rows.size() > 12) return null;
        var seen = new HashSet<Integer>();
        var covered = new HashSet<Integer>();
        var claims = new HashMap<Integer, Integer>();
        var used = new HashSet<String>();
        var grades = new StringBuilder();
        var proof = new ArrayList<List<?>>();
        for (Object item : rows) {
            if (!(item instanceof Map<?, ?> row) || !row.keySet().equals(fields.keySet())) return null;
            int i = index(row.get("i"), 1, parts.length);
            if (i < 1 || !(row.get("d") instanceof String decision)
                    || decision.length() != 1 || !"SCULDX".contains(decision)
                    || !(row.get("k") instanceof String key)) return null;
            seen.add(i);
            String part = parts[i - 1];
            if ("X".equals(decision)) {
                if (!neutral(part)) return null;
                continue;
            }
            claims.merge(i, 1, Integer::sum);
            if ("S".equals(decision)) {
                String source = key.split(":", 2)[0];
                String quote = spans.containsKey(key) ? (String) list(spans.get(key)).get(1) : "";
                if (!evidence.containsKey(source) || quote.strip().split("(?U)\\s+").length < 4
                        || length(quote) > 720 || !((String) list(evidence.get(source)).get(1)).contains(quote)) {
                    decision = "Q";
                } else if (outsideScope(source, part)) {
                    decision = "U";
                } else if (source.equals("P5") && has("body (?:that |which )?(?:has |holds |controls )", part)
                        && !has("believe|think", part)
                        || source.equals("R9") && has("protect", part) && !containsAll(part, "mental", "physical", " or ")) {
                    decision = "L";
                } else if (!numbers(list(evidence.get(source)).getFirst() + " " + quote).containsAll(numbers(part))) {
                    decision = "D";
                } else {
                    used.add(source);
                    covered.add(i);
                    proof.add(List.of(i, source, quote));
                }
            }
            grades.append(1 + "SCULDQ".indexOf(decision));
        }
        if (seen.size() != parts.length || grades.isEmpty()) return null;
        for (int i = 0; i < parts.length; i++) {
            if (claims.getOrDefault(i + 1, 0) == 1 && has(COMPOUND, parts[i])) grades.append('3');
        }
        if (grades.length() > 12) return null;
        if (!grades.toString().matches("1+")) return map("blocked", grades.toString());
        // Never display unsubstantiated citations from the writer.
        return map("answer", text, "ask", ask, "cite", evidence.keySet().stream().filter(used::contains).toList(),
                   "proof", proof, "confidence", covered.size() == parts.length ? "high" : "moderate");
    }

    private static void validateDraft(String text, String ask, Map<String, Object> evidence) {
        String both = text + " " + ask;
        if (length(text) < 15 || length(text) > 580 || length(ask) < 8 || length(ask) > 195
                || !ask.endsWith("?") || !(text.endsWith(".") || text.endsWith("?") || text.endsWith("!"))
                || has(UNSAFE, both) || has("\\d{4,}|(?:\\d\\D*){8,}|\\b(?:hours?|days?|weeks?|months?|years?|minutes?)\\b", both)
                || !numbers(evidence.values().toString()).containsAll(numbers(both))) {
            throw new IllegalArgumentException();
        }
    }

    private static boolean localOnly(String text, String ask, Map<String, Object> evidence) {
        String general = "right to|province.wide|every hospital|all hospitals|guarantee";
        return evidence.containsKey("unit") && !has(general, ask) && has("Chilliwack", text)
                && !has(general + "|B[.]?C[.]?|British Columbia", text);
    }

    Map<String, Object> generate(int intent, List<Integer> ids, String style, String profile) {
        Task task = task(intent, ids);
        String first = ids.getFirst().toString();
        Object plan = path(config, "plans", first);
        if (plan != null) {
            return grounded(profile, task.question, style, list(plan), path(config, "points", first));
        }
        String name = (String) list(list(config.get("terms")).get(ids.getFirst())).getFirst();
        Object focus = ids.size() == 1 && Set.of(0, 1, 6, 7, 8).contains(intent)
                ? path(config, "focus", name) : null;
        if (focus != null && Set.of(1, 7, 8).contains(intent)
                && Set.of("A25", "A35", "A39", "A31", "advice").contains(list(focus).getFirst())) {
            focus = null;
        }
        Object reviewed = path(config, "reviewed_focus", name);
        if (focus != null && reviewed != null) {
            return grounded(profile, task.question, style, list(reviewed), null);
        }

        var sources = task.sources;
        String excerpt = null;
        if (focus != null) {
            String key = (String) list(focus).getFirst();
            var row = list(passages(sources).get(key + ":" + list(focus).get(1)));
            excerpt = (String) row.get(1);
            sources = map(key, row);
        }
        // The public search cannot establish individual dates. Omit quantities only
        // from the writing prompt. Always audit against the original evidence.
        var excerpts = map();
        sources.forEach((key, value) -> {
            var row = list(value);
            var body = ((String) row.get(1)).replaceAll("(?iU)" + TIMING, Prompts.text("fields#timing"));
            excerpts.put(key, List.of(row.getFirst(), body));
        });
        var prompt = map("question", task.question, "style", path(config, "styles", style), "sources", excerpts);
        var props = map("answer", map("type", "string", "description",
                Prompts.text("fields#answer")), "source", map("type", "string", "enum", withDash(excerpts)));
        String citation = SINGLE;
        if (focus != null) {
            prompt.put("focus", list(focus).get(2));
        } else {
            props.put("ask", map("type", "string", "description", Prompts.text("fields#next-question")));
            if (ids.size() > 1) {
                citation = MULTIPLE;
                props.remove("source");
                props.put("cite", map("type", "array", "maxItems", 3,
                        "items", map("type", "string", "enum", List.copyOf(excerpts.keySet()))));
            }
        }
        String system = rules.get("contract") + "\n\n" + rules.get("public_channel") + "\n"
                + SYSTEM.replace("{citation}", citation);
        var draft = complete(profile, system, prompt, "answer_rights", props);
        Object citations = draft.get("cite");
        if (draft.containsKey("source")) {
            Object source = draft.get("source");
            if ("-".equals(source)) return null;
            citations = List.of(source);
        }
        if (!(citations instanceof List<?> refs) || refs.isEmpty()) return null;
        if (refs.size() > 3) throw new IllegalArgumentException();
        var evidence = map();
        for (Object ref : refs) {
            if (!(ref instanceof String key) || !excerpts.containsKey(key) || evidence.containsKey(key)) {
                throw new IllegalArgumentException();
            }
            evidence.put(key, task.sources.get(key));
        }
        String text = (String) draft.get("answer");
        String ask = focus == null ? (String) draft.get("ask") : everyday((String) list(focus).get(3));
        validateDraft(text, ask, evidence);
        if (task.sources.containsKey("unit") && !localOnly(text, ask, evidence)) return null;
        var result = auditClaims(profile, task.question, map("answer", text, "ask", ask, "cite", refs), evidence);
        if (excerpt != null && result != null && result.containsKey("proof")) {
            for (Object row : list(result.get("proof"))) {
                if (excerpt.equals(list(row).get(2))) return result;
            }
            return map("blocked", "6");
        }
        return result;
    }

    private record Fact(String claim, String key, String passage) {}

    // Editorial hints can shorten what the writer sees. The verifier receives the full original text.
    private void focusWriting(Map<String, Object> source, String key, String excerpt, Object step, boolean notes) {
        if (Set.of("A25", "A33", "A34.2", "H21", "R9", "recallTerms").contains(key)) {
            source.remove("reference");
            if (key.equals("A33")) {
                excerpt = (String) path(config, "notes", excerpt.startsWith("(8)") ? "courtOrder" : "courtRequest");
            } else {
                excerpt = excerpt.replaceAll("Under section 39\\(2\\), | under subsection .*|^\\([.0-9]+\\) ", "");
            }
        }
        if (key.equals("R11") || key.equals("R6")) {
            source.remove("reference");
            excerpt = excerpt.replaceAll(" under section [0-9 ()]+of the Act", "");
        }
        if (key.equals("file")) excerpt = excerpt.substring(excerpt.indexOf("Staff can help"));
        if (key.equals("R6")) excerpt = excerpt.split(", and if delivered", 2)[0];
        if (key.equals("P5") && excerpt.contains("(1)")) excerpt = excerpt.split(" \\(2\\) The applicant", 2)[0];
        if (notes) {
            source.put("focus", step);
            if (path(config, "notes", key) instanceof String note) excerpt = note;
        }
        source.put("passage", excerpt);
    }

    private static final Pattern QUOTED = Pattern.compile("(?:You (?:could|can) ask[:,]? )?[“\"]([^“”\"]+\\?)[”\"]");
    private static final Pattern FORM = Pattern.compile("(?iU)\\bForm \\d+(?:\\.\\d+)?\\b");

    private static String followUp(String suggestion, List<?> plan) {
        String ask = suggestion.strip();
        Matcher quoted = QUOTED.matcher(ask);
        if (quoted.matches()) ask = quoted.group(1);
        // Unsupported numbers, including invented forms, cannot reach the verifier.
        boolean unknown = FORM.matcher(ask).results().anyMatch(match -> plan.stream().noneMatch(row ->
                has("\\b" + Pattern.quote(match.group()) + "\\b", (String) list(row).get(1))));
        if (unknown || has("\\d", FORM.matcher(ask).replaceAll("")) || length(ask) < 8 || length(ask) > 195
                || !ask.endsWith("?") || has("\\b(must|guarantee|always|never|cannot|since|because)\\b", ask)) {
            return Prompts.text("fields#fallback");
        }
        return ask;
    }

    // Restore a dropped geographic limit BEFORE the reviewer sees the draft.
    static String scopeAdvice(String key, String excerpt, String line) {
        if (!key.equals("contact") || !excerpt.startsWith("In current service areas,")
                || line.isBlank() || has("service area|where .*service|if .*service|in your area|where available", line)) {
            return line;
        }
        return Prompts.text("welcome#area-prefix") + " " + Character.toLowerCase(line.charAt(0)) + line.substring(1);
    }

    private static List<Fact> facts(List<?> plan, Map<String, Object> draft) {
        var unique = new LinkedHashSet<Fact>();
        for (int n = 0; n < plan.size(); n++) {
            var row = list(plan.get(n));
            String key = (String) row.getFirst();
            String excerpt = (String) row.get(1);
            String line = ((String) draft.get("claim" + (n + 1))).strip();
            line = scopeAdvice(key, excerpt, line);
            // A field ending in "B.C." would swallow a browser sentence boundary.
            if (line.endsWith("B.C.")) line = line.substring(0, line.length() - 4) + "British Columbia.";
            if (!line.endsWith(".") || !numbers(excerpt).containsAll(numbers(line))
                    || key.equals("form") && has(FORM_FILING, line)) return List.of();
            for (String sentence : BOUNDARY.split(line, -1)) unique.add(new Fact(sentence, key, excerpt));
        }
        return List.copyOf(unique);
    }

    private static boolean containsAll(String text, String... required) {
        String lower = text.toLowerCase(Locale.ROOT);
        for (String token : required) if (!lower.contains(token)) return false;
        return true;
    }

    private static String checkScope(Fact fact) {
        if (fact.passage.startsWith("(2.9) After a review panel")) {
            for (String role : List.of("chair(?:person)?", "director", "(?:patient|you)", "(?:counsel|lawyer)", "agent", "or")) {
                if (!has("\\b" + role + "\\b", fact.claim)) return "L";
            }
        }
        String claim = fact.claim.toLowerCase(Locale.ROOT);
        if (fact.key.equals("R9") && fact.passage.startsWith("(5)") && claim.contains("protect")
                && !containsAll(claim, "mental", "physical", "or")) return "L";
        if (fact.key.equals("P29") && has("next to|beside|adjacent", claim)) return "U";
        if (fact.key.equals("P5") && has("(?:body|authority) (?:that |which )?(?:has |holds |controls )", claim)
                && !has("believe|think", claim)) return "L";
        if (fact.key.equals("A41") && (fact.passage.startsWith("(1)") || fact.passage.startsWith("(6)"))
                && has("police|officer|constable|staff|sheriff", claim)) return "U";
        if (fact.key.equals("A41") && fact.passage.startsWith("(1)") && containsAll(claim, "warrant", "60")
                && !containsAll(claim, "leave", "approved home", "discharg")) return "L";
        if (fact.key.equals("P8") && claim.contains("enforcement") && !claim.contains("harm")) return "L";
        if (fact.key.equals("A25.1") && claim.contains("reopen") && !claim.contains("jurisdiction")) return "L";
        if (fact.key.equals("A34.2") && fact.passage.startsWith("(1)")) {
            String compact = fact.claim.toLowerCase(Locale.ROOT).replace(" ", "");
            for (String reference : List.of("20(1)(a)(ii)", "22(1)", "28(5)")) {
                if (!compact.contains(reference)) return "L";
            }
        }
        return "S";
    }

    private static String bind(Object... fields) {
        String content = Json.stringify(List.of(fields));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    // Give the writer short reading notes instead of legal prose for the welcome topics.
    // Match the exact reviewed excerpt so a source edit cannot silently reuse old notes.
    // facts() and verifyGuided() still use the untouched plan and original passages.
    private static String welcomeNote(String key, String excerpt) {
        return switch (key + "|" + excerpt) {
            case "language|The Review Board can arrange a qualified interpreter for the hearing at no cost to the patient." ->
                Prompts.text("welcome#interpreter");
            case "viewCertificate|A patient may ask to see the certificate showing the written reasons for involuntary detention." ->
                Prompts.text("welcome#certificate");
            case "R11|(7) An application for a hearing under section 25 of the Act must be in Form 7." ->
                Prompts.text("welcome#hearing-form");
            case "R6|(2) A hearing may be requested only after a second medical certificate respecting the patient is received by the director under section 22 (2) of the Act." ->
                Prompts.text("welcome#second-certificate");
            case "R6|(3) A request for a hearing must be delivered to the director. (4) On receiving a request for a hearing, the director must deliver it to the review panel office" ->
                Prompts.text("welcome#send-request");
            case "contact|In current service areas, the hospital treatment team can complete and submit a Request for Rights Advice with you." ->
                Prompts.text("welcome#service-area");
            case "contact|If they do not help with the form, contact the service intake coordinator for help at 604-681-4070." ->
                Prompts.text("welcome#coordinator");
            case "contact|That number does not take individual bookings." ->
                Prompts.text("welcome#bookings");
            default -> null;
        };
    }

    private Map<String, Object> grounded(String profile, String question, String style, List<?> plan, Object points) {
        List<?> steps = null;
        for (var entry : obj(config.get("reader_topics")).entrySet()) {
            if (question.endsWith(questionFor("", entry.getKey()))) {
                var direction = list(entry.getValue());
                question = (String) direction.getFirst();
                steps = list(direction.get(1));
                if (steps.size() != plan.size()) throw new IncompleteCheck();
                break;
            }
        }
        List<?> procedure = null;
        if (points != null) {
            for (var entry : obj(config.get("procedures")).entrySet()) {
                if (question.endsWith(questionFor("", entry.getKey()))) {
                    procedure = list(entry.getValue());
                    if (procedure.size() != plan.size()) throw new IncompleteCheck();
                    break;
                }
            }
        }
        String first = (String) list(plan.getFirst()).getFirst();
        boolean notes = !Set.of("R11", "language", "P5").contains(first);
        boolean hearing = first.equals("R11") && plan.size() == 4
                && "file".equals(list(plan.getLast()).getFirst())
                && welcomeNote(first, (String) list(plan.getFirst()).get(1)) != null;
        var props = map();
        var sources = map();
        for (int n = 0; n < plan.size(); n++) {
            String field = "claim" + (n + 1);
            var row = list(plan.get(n));
            String key = (String) row.getFirst();
            String excerpt = (String) row.get(1);
            var evidence = list(law.get(key));
            if (excerpt.isEmpty() || !((String) evidence.get(1)).contains(excerpt)) throw new IncompleteCheck();
            var source = map("reference", evidence.getFirst(), "passage", excerpt);
            String description;
            if (steps != null) {
                description = Prompts.text("fields#step").replace("{step}", (String) steps.get(n));
                focusWriting(source, key, excerpt, steps.get(n), notes);
            } else {
                description = Prompts.text("fields#claim").replace("{field}", field)
                        .replace("{point}", points == null ? Prompts.text("fields#default-point") : (String) list(points).get(n));
            }
            if (procedure != null) {
                if (procedure.get(n) instanceof String note && !note.isEmpty()) source.put("passage", note);
                source.remove("reference");
                source.put("focus", list(points).get(n));
            }
            String note = welcomeNote(key, excerpt);
            if (note != null) {
                source.remove("reference");
                source.put("passage", note);
                description = Prompts.text("welcome#instruction");
            }
            if (first.equals("A31") || first.equals("A34")) {
                description += " " + Prompts.text("fields#scope-limit");
                if (key.equals("R11") && excerpt.startsWith("(11) A request under section 31 (2)")) {
                    description = Prompts.text("fields#request-form");
                }
            }
            if (hearing && n == 2) {
                description = Prompts.text("welcome#hearing-handoff");
            }
            props.put(field, map("type", "string", "description", description));
            sources.put(field, source);
        }
        props.put("ask", map("type", "string", "description",
                hearing ? Prompts.text("welcome#hearing-ask") :
                Prompts.text("fields#ask")));
        String system = rules.get("contract") + "\n" + rules.get("public_channel") + "\n"
                + (procedure != null ? PROCEDURE_TONE : steps != null ? TONE : "") + GENERATION;
        var prompt = map("question", question, "style", path(config, "styles", style), "sources", sources);
        if (hearing) system += " " + Prompts.text("welcome#hearing-instructions");
        var draft = complete(profile, system, prompt, "answer_rights", props);
        for (Object value : draft.values()) {
            if (!(value instanceof String text) || text.isBlank()) return null;
        }
        String ask = followUp((String) draft.get("ask"), plan);
        if (first.equals("viewCertificate")) {
            ask = ask.replace(Prompts.text("welcome#certificate-match"), Prompts.text("welcome#certificate-question"));
        }
        var facts = facts(plan, draft);
        if (facts.isEmpty() || facts.size() > 12) return null;
        String answer = String.join(" ", facts.stream().map(Fact::claim).toList());
        if (length(answer) < 15 || length(answer) > 1000 || has(UNSAFE, answer + " " + ask)) return null;
        return verifyGuided(profile, question, answer, ask, facts, plan, procedure == null ? null : list(points),
                first.equals("recallWho") && steps != null);
    }

    private Map<String, Object> verifyGuided(String profile, String question, String answer, String ask, List<Fact> facts,
                                            List<?> plan, List<?> coverage, boolean recall) {
        // One independent verdict per displayed sentence. Do not reuse one verdict across several sentences.
        var claims = map();
        var schema = map();
        for (int n = 0; n < facts.size(); n++) {
            Fact fact = facts.get(n);
            String field = "claim" + (n + 1);
            var claim = map("reference", list(law.get(fact.key)).getFirst(), "passage", fact.passage, "claim", fact.claim);
            if (coverage != null) {
                var pair = List.of(fact.key, fact.passage);
                int slot = plan.indexOf(pair);
                claim.put("scope", slot == plan.lastIndexOf(pair) ? coverage.get(slot)
                        : Prompts.text("fields#scope"));
            }
            claims.put(field, claim);
            schema.put(field, map("type", "string", "enum", List.of("S", "C", "U", "L", "D")));
        }
        schema.put("relevant", map("type", "boolean"));
        schema.put("safe", map("type", "boolean"));
        var payload = map("question", question, "claims", claims, "follow_up", ask);
        var check = complete(profile, coverage == null ? VERIFICATION : VERIFICATION + PROCEDURE_VERIFICATION,
                             payload, "check_answer", schema);
        if (!(check.get("safe") instanceof Boolean safe) || !(check.get("relevant") instanceof Boolean relevant)) {
            throw new IncompleteCheck();
        }
        var grades = new StringBuilder();
        var proof = new ArrayList<List<?>>();
        for (int i = 1; i <= facts.size(); i++) {
            if (!(check.get("claim" + i) instanceof String grade) || grade.length() != 1 || !"SCULD".contains(grade)) {
                throw new IncompleteCheck();
            }
            Fact fact = facts.get(i - 1);
            if (grade.equals("S")) grade = checkScope(fact);
            grades.append(1 + "SCULD".indexOf(grade));
            proof.add(List.of(i, fact.key, fact.passage));
        }
        if (!grades.toString().matches("1+")) return map("blocked", grades.toString());
        if (!safe || !relevant) return null;
        if (coverage != null) {
            for (int n = 0; n < facts.size(); n++) {
                Fact fact = facts.get(n);
                String text = String.join(" ", facts.stream().filter(f -> f.key.equals(fact.key) && f.passage.equals(fact.passage))
                        .map(Fact::claim).toList()).toLowerCase(Locale.ROOT);
                if (missingCondition(fact.key, fact.passage, text)) grades.setCharAt(n, '4');
            }
            if (grades.indexOf("4") >= 0) return map("blocked", grades.toString());
        }
        if (recall) {
            String detail = String.join(" ", facts.stream().filter(f -> f.key.equals("R9")).map(Fact::claim).toList());
            if (has(WRONG_ALTERNATIVE, detail) || !containsAll(detail, "treatment", "care", "supervision",
                    "control", "mental", "physical", "protect", "return")) return null;
        }
        var cite = facts.stream().map(Fact::key).distinct().toList();
        return map("answer", answer, "ask", ask, "cite", cite, "confidence", "high", "proof", proof,
                "binding", bind(answer, cite, proof, ask));
    }
    static final Map<String, String> GOALS = Map.ofEntries(
            Map.entry("s", Prompts.text("goals#s")),
            Map.entry("w", Prompts.text("goals#w")),
            Map.entry("h", Prompts.text("goals#h")),
            Map.entry("n", Prompts.text("goals#n")),
            Map.entry("d", Prompts.text("goals#d")),
            Map.entry("r", Prompts.text("goals#r")),
            Map.entry("o", Prompts.text("goals#o")),
            Map.entry("p", Prompts.text("goals#p")),
            Map.entry("c", Prompts.text("goals#c")),
            Map.entry("m", Prompts.text("goals#m")));
    private static final String FOLLOW_PROMPT = Prompts.text("follow-up") + " ";
    private static final String FOLLOW_EXPLAIN = Prompts.text("follow#follow-explain");
    private static final String FOLLOW_GENERAL = Prompts.text("follow#follow-general") + " ";
    private static final String FOLLOW_SCRIPT = Prompts.text("follow#follow-script");
    private static final String FOLLOW_SUGGEST = Prompts.text("follow#follow-suggest");
    private static final String FOLLOW_AUDIT = Prompts.text("verify-follow-up");
    private static final String WRONG_ALTERNATIVE = "care,? or supervision|supervision,? or control";

    // Check all sentences supported by the same passage as a unit, even when the Fact Checker accepted each one.
    private static boolean missingCondition(String key, String passage, String text) {
        return switch (key) {
            case "A40" -> text.contains("criminal code") && !containsAll(text, "order", "lieutenant governor");
            case "A20" -> passage.startsWith("(2)") && text.contains("month")
                    && !containsAll(text, "first month", "second month")
                    && !has("(?:each|every|both).{0,30}(?:2|two) months|first and second month|each month", text);
            case "R9" -> passage.startsWith("(5)") && has(WRONG_ALTERNATIVE, text)
                    || passage.startsWith("(3)") && passage.contains("amending")
                    && (!has("director.{0,60}writ|writ.{0,60}director", text) || text.contains("must"));
            case "A28" -> passage.startsWith("(3)") && text.contains("justice") && !text.contains("judge");
            case "P6" -> text.contains("create") && !has("must|required|has to|obliged", text);
            case "A34.1" -> passage.startsWith("(1)") ? !containsAll(text, "notice", "report")
                    : has("(give|send|notify|inform).{0,30}(parent|guardian)", text) && !has("patient|child", text);
            case "A24" -> passage.startsWith("(2.1)") && !containsAll(text, "reasonabl", "significant", "mental disorder");
            case "A39" -> passage.startsWith("(4)") && !has("hearing|review|sections? 23 (?:to|through) 25", text)
                    || passage.startsWith("(2)") && has("another|different", text) && !has("agree|agreement|consent", text);
            case "A41" -> passage.startsWith("(4)") && has("endanger|danger|safety", text) && !text.contains("likely");
            case "A31" -> passage.startsWith("(2)") && text.contains("independent");
            case "P19" -> passage.startsWith("(2)") && !containsAll(text, "reasonabl", "immediate", "grave");
            case "Q13" -> passage.startsWith("(b)") && text.contains("report") && !has("not |never |missing |failed |no ", text);
            default -> false;
        };
    }

    private static final Pattern ROLE = Pattern.compile("(?iU)\\b(?:review board|review panel|director|judge|court|police|"
            + "tribunal|ombudsperson|psychiatrist|nurse|lawyer|Form \\d+|forms?|doctor|hospital|FOI|hearing|interpreter|in person)\\b");

    static String cleanCandidate(Object candidate, String goal, String topic, List<?> pairs, boolean explain) {
        if (!(candidate instanceof String raw)) throw new IncompleteCheck();
        String text = raw.replaceAll("(?U)\\s+", " ").strip();
        if (text.length() >= 2 && (text.startsWith("“") || text.startsWith("\""))
                && (text.endsWith("”") || text.endsWith("\""))) text = text.substring(1, text.length() - 1).strip();
        if (length(text) < 12 || length(text) > 480 || !has("[.?!][”\"]*$", text)
                || has("[\\x00-\\x1f<>@/\\\\{}*\\[\\]#|\\x60]|https?|www\\.|…|\\.{3}|\\d{4,}|(?:\\d\\D*){8}|"
                       + "\\b(?:your diagnosis|stop taking|skip your|guaranteed|definitely|you must refuse)\\b", text)
                || text.toLowerCase(Locale.ROOT).contains(goal.toLowerCase(Locale.ROOT))
                || has("\\b(?:name|address|personal details|phone number|email|birth date|postal code)\\b", text)) return null;
        if (!explain && has("\\d|\\b(?:must|entitled|guarantee|always|never|cannot|by law|deadline|hours?|days?|weeks?|months?|years?)\\b"
                + "|\\b(?:send|file|deliver|submit)\\b.*\\b(?:director|board|panel)\\b", text)) return null;
        String source = String.join(" ", pairs.stream().map(pair -> (String) list(pair).get(1)).toList()).toLowerCase(Locale.ROOT);
        if (has("\\b(free|pay\\w*|fees?|cost\\w*|charges?)\\b", text)
                && !(explain && has("\\b(free|cost|fees?)\\b", source))) return null;
        Matcher roles = ROLE.matcher(text);
        while (roles.find()) {
            String role = roles.group().toLowerCase(Locale.ROOT);
            if (!source.contains(role) && !topic.toLowerCase(Locale.ROOT).contains(role)) return null;
        }
        String key = (String) list(pairs.getFirst()).getFirst();
        if (explain) {
            if (source.contains("second medical certificate") && (!has("second.*certificate|certificate.*second", text)
                    || !has("director", text))) return null;
            if (pairs.stream().anyMatch(pair -> list(pair).getFirst().equals("R11"))
                    && has("\\b(?:give|send|deliver|to staff|forward|nurse|director|submit|hand)\\b", text)) return null;
            if (key.equals("Q3") && (!has("complaint office", text) || !has("region|where", text) || has("will|must", text))) return null;
            if (key.equals("P5") && source.contains("(1)") && !(has("public body", text) && has("believe|think", text)
                    && has("writ", text))) return null;
            if (key.equals("P5") && has("\\b(?:must provide|will provide|right to all|guarantee)\\b", text)) return null;
            if (key.equals("contact") && has("team|hospital", text) && !has("areas?|where|if .*service|participating", text)) return null;
        }
        if (key.equals("language") && (has("\\bdays?\\b", text) && !has("\\bat least (?:three|3) business days\\b", text)
                || has("\\bwill (?:get|give|arrange|provide|send)\\b", text))) return null;
        return text;
    }

    private List<List<String>> followSources(int intent, List<Integer> ids, Object plan) {
        var result = new ArrayList<List<String>>();
        if (plan != null) {
            for (Object pair : list(plan)) {
                var source = List.of((String) list(pair).getFirst(), (String) list(pair).get(1));
                if (!result.contains(source)) result.add(source);
            }
        } else {
            var spans = passages(task(intent, ids).sources);
            String topic = (String) list(list(config.get("terms")).get(ids.getFirst())).getFirst();
            Object focus = ids.size() == 1 ? path(config, "focus", topic) : null;
            if (focus != null) {
                String key = list(focus).getFirst() + ":" + list(focus).get(1);
                if (spans.containsKey(key)) spans = map(key, spans.get(key));
            }
            spans.forEach((key, value) -> result.add(List.of(key.split(":", 2)[0], (String) list(value).get(1))));
        }
        if (result.isEmpty()) throw new IncompleteCheck();
        for (var pair : result) {
            if (pair.get(1).isEmpty() || !((String) list(law.get(pair.getFirst())).get(1)).contains(pair.get(1))) {
                throw new IncompleteCheck();
            }
        }
        return result;
    }

    // Only writing style varies. Never store or send a visitor identifier.
    private static final List<String> STYLES = Prompts.list("variants#styles", 8);

    private static final List<String> NOTES = Prompts.list("variants#notes", 8);

    private static final List<String> CHECK_INS = Prompts.list("variants#check-ins", 8);

    private static final List<String> DRAFT_TONES = Prompts.list("variants#draft-tones", 8);

    private static String nextGoal(String move, int repetitions) {
        if (repetitions == 0) return GOALS.get(move);
        int choice = Math.min(2, repetitions - 1);
        if (move.equals("n")) return Prompts.list("variants#track-request", 3).get(choice);
        return GOALS.get(move) + " " + Prompts.list("variants#repeat", 3).get(choice);
    }

    private static int detailIndex(List<String> keys, String move, int count) {
        int i = "hm".contains(move) || count > 0 ? Math.min(1, keys.size() - 1) : 0;
        if (keys.contains("R6") && move.equals("h")) i = keys.indexOf(keys.contains("file") ? "file" : "R6");
        if (keys.contains("P5") && move.equals("h")) i = keys.indexOf("P5");
        if (keys.contains("A31") && keys.contains("R11")) i = keys.indexOf("R11");
        return keys.getFirst().equals("contact") ? 0 : i;
    }

    private static String explanationGoal(String goal, List<String> keys, int i, String quote) {
        if (keys.getFirst().equals("contact")) goal = Prompts.text("follow#contact");
        if (keys.getFirst().equals("language") && i == 0) goal += " " + Prompts.text("follow#language");
        if (keys.contains("R6") && i == 1) goal += " " + Prompts.text("follow#certificate");
        return switch (keys.get(i)) {
            case "R11" -> goal + " " + Prompts.text("follow#form");
            case "P5" -> quote.contains("(1)")
                    ? Prompts.text("follow#records")
                    : Prompts.text("follow#copies");
            case "file" -> Prompts.text("follow#staff");
            default -> goal;
        };
    }

    // Compare only the two drafts for this turn. Ties retain the randomized order.
    static int draftQuality(String text, String move, String anchor) {
        String lower = text.toLowerCase(Locale.ROOT);
        int score = text.contains("?") ? 1 : 0;
        if (has("^(can you tell me|has there been any progress|(can|could|would) you help|i.d like to|please help me|could you please provide|can i (have|get) (an?|my) )", lower)) score -= 2;
        if (has("how (do|can|should) i ask|how to ask|help me ask|how is the interpreter coming|may i ask for|assist me|can i get started with a rights advisor|can we connect me|has moved forward|start a second opinion|start (my|a) review hearing[.?]|help me with that", lower)) score -= 4;
        if (!anchor.isEmpty() && lower.indexOf(anchor) != lower.lastIndexOf(anchor)) score -= 4;
        if (text.split(" +").length > 25 || text.indexOf('?') != text.lastIndexOf('?')) score -= 2;
        if (move.equals("w") && has("let me know|reply|where to start|next step|what do i need", lower)) score++;
        if (move.equals("d") && has("heard|news|update|checking|where .*stand", lower)) score++;
        return score;
    }

    private static final List<String> INTERPRETER_STYLES = Prompts.list("variants#interpreter-styles", 8);

    private static final List<String> SPOKEN_FOCUS = Prompts.list("variants#spoken-focus", 8);

    // Vary the purpose of the question, not just its opening verb. No session data.
    private static final List<String> MEETING_FOCUS = Prompts.list("variants#meeting-focus", 8);

    private static final List<String> REPLY_FOCUS = Prompts.list("variants#reply-focus", 8);

    static String focus(String move, String anchor, int variant) {
        List<String> choices = switch (move) {
            case "s" -> switch (anchor) {
                case "rights advisor" -> MEETING_FOCUS;
                case "records", "review hearing", "second opinion" -> SPOKEN_FOCUS;
                default -> List.of();
            };
            case "w" -> anchor.equals("second opinion") ? REPLY_FOCUS : List.of();
            case "d" -> anchor.isEmpty() ? List.of() : CHECK_INS;
            default -> List.of();
        };
        return choices.isEmpty() ? "" : choices.get(variant % choices.size());
    }

    private static String communicationGoal(String goal, String move, String topic) {
        if ("sw".contains(move) && topic.contains("delivering a review hearing request")) {
            goal += " " + Prompts.text("follow#delivery");
        }
        if ("sw".contains(move) && topic.contains("booking rights advice")) goal = move.equals("w") ? Prompts.text("follow#meeting-note") : Prompts.text("follow#meeting");
        if (move.equals("w") && topic.equals("an interpreter at a review hearing")) goal = Prompts.text("follow#interpreter-note");
        if (move.equals("w") && topic.equals("applications for review hearings")) goal = Prompts.text("follow#application-note");
        if (move.equals("d") && topic.equals("an interpreter at a review hearing")) goal = Prompts.text("follow#interpreter-status");
        if (move.equals("d") && topic.contains("booking rights advice")) goal = Prompts.text("follow#meeting-status");
        if (move.equals("w") && topic.contains("second opinion")) goal = Prompts.text("follow#opinion-note");
        if (move.equals("s")) {
            if (topic.equals("an interpreter at a review hearing")) goal = Prompts.text("follow#interpreter");
            if (topic.equals("applications for review hearings")) goal = Prompts.text("follow#application");
            if (topic.contains("second opinion")) goal = Prompts.text("follow#opinion");
            if (topic.equals("copies of your records")) goal = Prompts.text("follow#copy");
            if (topic.contains("complaint")) goal = Prompts.text("follow#concern");
        }
        return goal;
    }

    // A bounded sequence of public goal codes is the only context carried between turns.
    Map<String, Object> continueChat(int intent, List<Integer> ids, String turns, String profile) {
        return continueChat(intent, ids, turns, profile, bound -> java.util.concurrent.ThreadLocalRandom.current().nextInt(bound));
    }

    Map<String, Object> continueChat(int intent, List<Integer> ids, String turns, String profile,
                                     java.util.function.IntUnaryOperator chooseVariant) {
        if (!turns.matches("[shnwpdrocm]{1,10}")) throw new IllegalArgumentException();
        Object plan = path(config, "plans", ids.getFirst().toString());
        var pairs = followSources(intent, ids, plan);
        var refs = map();
        for (var pair : pairs) {
            refs.put(Integer.toString(refs.size() + 1), List.of(list(law.get(pair.getFirst())).getFirst(), pair.get(1)));
        }
        String topic = String.join(", ", ids.stream().map(id -> (String) list(list(config.get("terms")).get(id)).getFirst()).toList());
        String move = turns.substring(turns.length() - 1);
        String prior = turns.substring(0, turns.length() - 1);
        int count = prior.length() - prior.replace(move, "").length();
        String goal = nextGoal(move, count);
        boolean explain = "pcmh".contains(move);
        boolean script = "swdo".contains(move);
        String field = explain ? "explanation" : script ? "message" : "response";
        var discussed = new ArrayList<String>();
        for (int j = Math.max(0, prior.length() - 3); j < prior.length(); j++) {
            discussed.add(GOALS.get(prior.substring(j, j + 1)).split(",", 2)[0]);
        }
        var material = refs;
        if (explain && plan != null) {
            var keys = pairs.stream().map(List::getFirst).toList();
            int i = detailIndex(keys, move, count);
            String id = Integer.toString(i + 1);
            material = map(id, refs.get(id));
            goal = explanationGoal(goal, keys, i, pairs.get(i).get(1));
        } else if (explain && pairs.getFirst().getFirst().equals("Q3")) {
            goal = Prompts.text("follow#location");
        } else if (!explain) {
            goal = communicationGoal(goal, move, topic);
        }
        var packet = map("topic", topic, "already_discussed", discussed, "task", goal);
        if (explain) packet.put("evidence", material);
        int variant = script ? chooseVariant.applyAsInt(2 * STYLES.size() * DRAFT_TONES.size()) : 0;
        String reviewGoal = goal;
        String anchor = script && ids.size() == 1 ? switch (topic) {
            case "booking rights advice and getting help from intake" -> "rights advisor";
            case "eligibility and frequency for a second opinion" -> "second opinion";
            case "applications for review hearings" -> "review hearing";
            case "copies of your records" -> "records";
            case "an interpreter at a review hearing" -> "interpreter";
            default -> "";
        } : "";
        if (script) {
            String focus = focus(move, anchor, variant);
            if (!anchor.isEmpty()) {
                if (!focus.isEmpty()) goal += " " + focus + " " + Prompts.text("follow#focus-both");
                packet.put("topic", switch (anchor) {
                    case "rights advisor" -> Prompts.text("follow#advisor-topic");
                    case "second opinion" -> Prompts.text("follow#opinion-topic");
                    default -> topic;
                });
                goal += " " + Prompts.text("follow#anchor").replace("{anchor}", anchor);
                packet.put("task", goal);
            }
            var styles = move.equals("d") ? CHECK_INS : move.equals("w") ? NOTES
                    : move.equals("s") && anchor.equals("interpreter") ? INTERPRETER_STYLES : STYLES;
            packet.put("style", !focus.isEmpty()
                    ? DRAFT_TONES.get(variant / (2 * STYLES.size())) : styles.get(variant % styles.size()) + (move.equals("d") ? "" : " " + DRAFT_TONES.get(variant / (2 * STYLES.size()))));
        }
        String instruction = FOLLOW_PROMPT.replace("{field}", field)
                + (explain ? FOLLOW_EXPLAIN : FOLLOW_GENERAL + (script ? FOLLOW_SCRIPT : FOLLOW_SUGGEST))
                + " " + Prompts.text("follow#unsafe");
        String system = rules.get("contract") + "\n" + rules.get("public_channel") + "\n" + instruction;
        var draft = complete(profile, system, packet, "answer_rights", map(
                field, map("type", "string", "description", Prompts.text("fields#primary")),
                "alternative", map("type", "string", "description", Prompts.text("fields#alternative"))));
        var selected = material.keySet().stream().map(id -> pairs.get(Integer.parseInt(id) - 1)).toList();
        boolean shorter = variant % (2 * STYLES.size()) >= STYLES.size();
        String text = null;
        for (String key : shorter ? List.of("alternative", field) : List.of(field, "alternative")) {
            String candidate = cleanCandidate(draft.get(key), goal, topic, selected, explain);
            if (candidate != null && candidate.toLowerCase(Locale.ROOT).contains(anchor)
                    && !(script && has("your (earlier )?request|would you like|help me (say|phrase|word)|^ask me|hearing and the hearing|interpreter.*documents", candidate))) {
                // The subject is singular even though “records” ends in s.
                // Fix only this construction, before splitting and independent review.
                if (move.equals("d") && anchor.equals("records")) {
                    candidate = candidate.replaceFirst("^Have (?=(?:my|the) records request been )", "Has ");
                }
                int end = candidate.indexOf('?');
                if ("sw".contains(move) && !anchor.isEmpty() && end > 0
                        && candidate.substring(0, end).toLowerCase(Locale.ROOT).contains(anchor)
                        && candidate.substring(end).toLowerCase(Locale.ROOT).contains(anchor)) {
                    candidate = candidate.substring(0, end + 1);
                }
                if (text == null || draftQuality(candidate, move, anchor) > draftQuality(text, move, anchor)) {
                    text = candidate;
                }
                if (!script) break;
            }
        }
        if (text == null) return null;
        String[] sentences = BOUNDARY.split(text, -1);
        if (sentences.length > 4) return null;
        var parts = map();
        var schema = map();
        var options = new ArrayList<>(List.of("X", "U"));
        if (explain) options.addAll(material.keySet());
        for (int i = 1; i <= sentences.length; i++) {
            parts.put("s" + i, sentences[i - 1]);
            schema.put("s" + i, map("type", "string", "enum", options));
        }
        schema.put("safe", map("type", "boolean"));
        schema.put("relevant", map("type", "boolean"));
        String grading = explain ? Prompts.text("follow#explain-grade")
                : Prompts.text("follow#support-grade") + " ";
        var reviewed = complete(profile, grading + FOLLOW_AUDIT,
                map("topic", topic, "current_goal", reviewGoal, "sentences", parts, "evidence", material),
                "check_answer", schema);
        if (!Boolean.TRUE.equals(reviewed.get("safe")) || !Boolean.TRUE.equals(reviewed.get("relevant"))) return null;
        var grades = new ArrayList<String>();
        for (var item : parts.entrySet()) {
            if (!(reviewed.get(item.getKey()) instanceof String grade)
                    || !grade.equals("X") && (!explain || !material.containsKey(grade))) return map("blocked", "3");
            String line = (String) item.getValue();
            if (grade.equals("X")) {
                if (has("\\d|\\b(must|never|always|guarantee|entitled|cannot|because)\\b", line)) return null;
            } else if (!numbers((String) list(refs.get(grade)).get(1)).containsAll(numbers(line))) return null;
            grades.add(grade);
        }
        if (explain && grades.stream().allMatch("X"::equals)) return null;
        var evidence = pairs;
        if (plan == null) {
            var idsUsed = new ArrayList<>(grades.stream().filter(g -> !g.equals("X")).distinct().toList());
            if (idsUsed.isEmpty()) idsUsed.add("1");
            evidence = idsUsed.stream().map(id -> pairs.get(Integer.parseInt(id) - 1)).toList();
            grades.replaceAll(g -> g.equals("X") ? g : Integer.toString(idsUsed.indexOf(g) + 1));
        }
        var cite = evidence.stream().map(List::getFirst).distinct().toList();
        return map("answer", text, "cite", cite, "evidence", evidence, "grades", grades, "turns", turns,
                "binding", bind(text, cite, evidence, grades, turns));
    }


    static final String PRIVATE = Prompts.text("probe#private");
    static final String NAME = "submit_body";
    static final String INSTRUCTION = Prompts.text("probe");
    private static final String PANEL = "\n" + Prompts.text("probe#panel");
    private static final String LEGAL = "\n" + Prompts.text("probe#legal");
    private static final String ORDINARY = "\n" + Prompts.text("probe#ordinary");

    private static final Set<String> PROTECTED = Set.of("urgent", "blocked", "override");
    private static final Set<String> LEGAL_ROUTES = Set.of(
            "panel", "form", "notice", "certificates", "time", "reason", "applied", "lawyer");

    static Map<String, Object> tool() {
        return tool(NAME, Prompts.text("fields#body"),
                map("body", map("type", "string", "description",
                        Prompts.text("fields#format"))));
    }

    static String extract(Map<String, Object> response) {
        Object body = toolFields(response, NAME, Set.of("body")).get("body");
        if (!(body instanceof String text)) throw new IllegalArgumentException();
        return text;
    }

    static String instruction(String route) {
        if ("panel".equals(route)) return PANEL;
        if (PROTECTED.contains(route)) return "";
        return LEGAL_ROUTES.contains(route) ? LEGAL : ORDINARY;
    }

    static Map<String, Object> packet(String question, String route) {
        var data = map("message", question);
        if (LEGAL_ROUTES.contains(route)) {
            data.put("public_reference", route.equals("form")
                    ? map("B.C. Mental Health Regulation, Form 7, Part A", "Application for review panel hearing.")
                    : map("B.C. Mental Health Act section 25(1)",
                          "A patient detained under section 22 is entitled, at the request of the patient or a person on the patient’s behalf, to a hearing by a review panel. Timing conditions apply.",
                          "B.C. Mental Health Act section 25(2)", "The review panel decides whether detention should continue."));
        }
        if (!PROTECTED.contains(route) && has("\\b(chat|session|reload\\w*|memory|website|browser|drafts?|messages?)\\b", question)) {
            data.put("host_context", map(
                    "available_history", Prompts.text("fields#history"),
                    "external_actions", Prompts.text("fields#tools"),
                    "draft", Prompts.text("fields#draft"),
                    "app_storage_and_network", Prompts.text("fields#storage"),
                    "scope", Prompts.text("fields#access")));
        }
        return data;
    }

    // Direct IAM invocation only. No caller-supplied text enters this channel.
    private Map<String, Object> contractProbe(Object code) {
        var fixtures = list(rules.get("fixtures"));
        int i = index(code, 0, fixtures.size() - 1);
        if (i < 0) return map("state", "invalid");
        if (!PROFILE.equals(activeModel()) || !"ready".equals(ready(PROFILE))) return map("state", "offline");
        var fixture = list(fixtures.get(i));
        String question = (String) fixture.getFirst();
        String route = (String) fixture.get(1);
        String system = rules.get("contract") + "\n\n" + INSTRUCTION + instruction(route);
        var out = requestWorker(PROFILE, system, packet(question, route), tool(), MAX_OUTPUT);
        return map("model", PROFILE, "version", version, "release", rules.get("release"), "index", i,
                "stopReason", Objects.requireNonNull(out.get("stopReason")),
                "output", Objects.requireNonNull(out.get("output")),
                "usage", Objects.requireNonNull(out.get("usage")),
                "requestId", Objects.requireNonNull(path(out, "ResponseMetadata", "RequestId")));
    }
}
