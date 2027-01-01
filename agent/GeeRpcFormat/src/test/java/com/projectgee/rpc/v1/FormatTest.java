package com.projectgee.rpc.v1;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

/** Every schema gets an accepted example and missing, extra and mistyped field tests. */
public final class FormatTest {
    private static final Set<String> tested = new HashSet<>();
    private static int checks;

    private FormatTest() {}

    public static void main(String[] args) {
        media();
        references();
        messages();
        var ambiguous = Rules.oneOf(Rules.constant("map"), Rules.strings("map", "cancel"));
        if (ambiguous.test("map") || !ambiguous.test("cancel")) throw new AssertionError("Expected exactly one match");
        if (!tested.equals(RpcFormat.types())) throw new AssertionError("Incomplete RPC coverage");
        System.out.println("GeeRpcFormat passed " + checks + " checks across " + tested.size() + " schemas");
    }

    private static void media() {
        var text = example("text", Map.of("kind", "text", "pages", List.of("A page"), "pageCount", 1,
                "pageUIDs", List.of(), "turns", List.of(), "needsOCR", false));
        var image = example("image", Map.of("kind", "image", "pages", List.of(), "pageCount", 1,
                "pageUIDs", List.of("0123456789ABCDEF"), "turns", List.of(), "needsOCR", true));
        var turn = example("turn", Map.of("speaker", "Speaker 1", "start", 1.5, "end", 3, "text", "Hello"));
        var audio = example("audio", Map.of("kind", "audio", "duration", 30, "references", List.of(0, 30),
                "pageUIDs", List.of(), "turns", List.of(turn)));
        var video = example("video", with(audio, "kind", "video"));
        var asset = example("asset", Map.of("version", 1, "id", "DEADBEEF", "seq", 0, "created", "2024-02-29",
                "event", "", "updated", "2024-02-29 09:59:59 UTC", "matters", List.of("Medical"),
                "category", "Personal Account", "output", text));
        for (var output : List.of(text, image, audio, video)) {
            example("output", output);
            check(true, "asset", with(asset, "output", output));
            check(false, "asset", with(asset, "output", with(output, "kind", "other")));
        }
        check(false, "text", with(text, "pageCount", 2));
        var blank = with(text, "pages", List.of(" "));
        check(false, "text", blank);
        check(true, "text", with(blank, "needsOCR", true));
        check(true, "text", with(text, "pageUIDs", image.get("pageUIDs")));
        check(false, "text", with(text, "pageUIDs", List.of("0123456789ABCDEF", "1123456789ABCDEF")));
        check(false, "image", with(image, "needsOCR", false));
        check(false, "image", with(image, "pages", List.of("hidden")));
        check(false, "audio", with(audio, "references", List.of(0)));
        check(false, "video", with(video, "references", List.of(1, 30)));
        check(false, "video", with(video, "turns", List.of(with(turn, "end", 31))));
        check(false, "audio", with(audio, "turns", List.of(turn, with(turn, "start", 1))));
        check(false, "turn", with(turn, "start", 4));
        for (Object value : List.of(-1, 0, 86401, Double.NaN, Double.POSITIVE_INFINITY, Float.NaN, "3")) {
            check(false, "audio", with(audio, "duration", value));
        }
        for (Object v : List.of(BigInteger.ONE, (byte) 1, (short) 1, 1.0f)) {
            check(true, "asset", with(asset, "version", v));
        }
        for (Object v : List.of("1", true, 0, -1, 2, 1.5, new BigDecimal("1.00000000000000001"))) {
            check(false, "asset", with(asset, "version", v));
        }
        check(false, "asset", with(asset, "seq", -1));
        check(false, "asset", with(asset, "seq", 1.5));
        check(false, "asset", with(asset, "created", "2024-02-30"));
        check(true, "asset", with(asset, "event", "2024-02-29"));
        check(false, "asset", with(asset, "event", "2026-02-29"));
        check(false, "asset", with(asset, "updated", "2023-02-28 12:00:00 UTC"));
        for (String id : List.of("DEAD", "deadbeef", "DEADBEEF\n", "A".repeat(17))) {
            check(false, "asset", with(asset, "id", id));
        }
        check(false, "asset", with(asset, "matters", List.of("Medical", "Medical")));
        check(false, "asset", with(asset, "output", with(text, "extra", "secret")));
    }

    private static void references() {
        var ref = example("reference", Map.of("asset", "00112233", "seq", 0, "part", "AABBCCDD",
                "locator", "page 1", "url", "https://example.invalid/page", "edition", "2026-12-01",
                "sha256", "a".repeat(64), "spans", List.of("A fictional passage.")));
        var detail = Map.of("checked", "2026-12-31", "location", "desk", "excerpts", List.of("Open"));
        var provider = example("provider", with(with(with(ref, "edition", "Unknown"), "spans", List.of()),
                "provider", detail));
        example("evidence", ref);
        example("evidence", provider);
        check(false, "evidence", with(ref, "url", "https://user@example.invalid/"));
        check(false, "evidence", with(ref, "url", "https:///page"));
        check(false, "evidence", with(ref, "sha256", "bad"));
        check(false, "evidence", with(provider, "spans", List.of("unexpected")));
        check(false, "evidence", with(provider, "provider", with(detail, "checked", "2026-13-01")));
    }

    private static void messages() {
        var request = example("request", Map.of("version", 1, "scenario", "map"));
        RpcFormat.require("request", request);
        check(false, "request", with(request, "version", 2));
        check(false, "request", with(request, "scenario", "MAP"));
        var withheld = example("response", Map.of("version", 1, "outcome", "unavailable"));
        check(false, "response", with(withheld, "answer", "hidden"));
        var reply = example("response", Map.of("version", 1, "outcome", "ready", "answer", "Maps here.",
                "ask", "A map?", "citations", List.of("guide"), "coveragePercent", 100));
        check(false, "response", with(reply, "coveragePercent", 99));
        var passage = example("passage", Map.of("id", "guide:1", "edition", "A", "text", "Maps here."));
        var draft = example("draft", Map.of("segments", List.of("Maps here."), "ask", "A map?",
                "citations", List.of("guide")));
        check(false, "draft", with(draft, "segments", List.of("x".repeat(580), "y")));
        var selection = example("selection", Map.of("intent", 1, "topics", List.of(0), "style", "plain", "edition", "A"));
        check(false, "selection", with(selection, "topics", List.of()));
        check(false, "selection", with(selection, "topics", List.of("1")));
        check(false, "selection", with(selection, "topics", IntStream.range(0, 9).boxed().toList()));
        check(false, "selection", with(selection, "topics", List.of(1, 1L)));
        var generation = example("generation", Map.of("instruction", "Draft", "question", "Where?",
                "style", "Explain simply.", "sources", List.of(passage)));
        check(false, "generation", with(generation, "sources", List.of(passage, with(passage, "text", "Changed"))));
        var sources = IntStream.range(0, 8).mapToObj(i -> with(passage, "id", "source" + i + ":1")).toList();
        check(true, "generation", with(generation, "sources", sources.subList(0, 7)));
        check(false, "generation", with(generation, "sources", sources));
        check(false, "generation", with(generation, "sources", List.of(passage, with(sources.getFirst(), "edition", "B"))));
        var review = example("review", Map.of("instruction", "Check", "question", "Where?",
                "candidate", draft, "originals", List.of(passage)));
        check(false, "review", with(review, "originals", List.of(with(passage, "id", "other:1"))));
        var claim = example("claim", Map.of("segment", 1, "verdict", "S", "passageId", "guide:1"));
        check(false, "claim", with(claim, "verdict", "U"));
        example("claim", Map.of("segment", 1, "verdict", "U", "passageId", "-"));
        var audit = example("audit", Map.of("rows", List.of(claim), "relevant", true, "safe", false, "ask", "X"));
        check(false, "audit", with(audit, "rows", List.of(claim, with(claim, "segment", 1L))));
        example("totals", Map.of("version", 1, "population", "service", "started", 1L, "ready", 0L,
                "unavailable", 0L, "cancelled", 0L, "timed_out", 1L, "interrupted", 0L));
        check(false, "unknown", request);
        check(false, null, request);
        check(false, "request", null);
        check(false, "request", List.of(request));
        try {
            RpcFormat.require("request", Map.of("unknown", "sensitive"));
            throw new AssertionError("Invalid message accepted");
        } catch (IllegalArgumentException expected) {
            if (!"Invalid RPC v1 data".equals(expected.getMessage())) throw new AssertionError("Unsafe diagnostic");
        }
    }

    private static Map<String, Object> with(Map<String, ?> original, String key, Object value) {
        var copy = new HashMap<String, Object>(original);
        copy.put(key, value);
        return copy;
    }

    private static Map<String, Object> example(String type, Map<String, Object> input) {
        check(true, type, input);
        check(false, type, with(input, "extra", 1));
        for (String key : input.keySet()) {
            var missing = new HashMap<>(input);
            missing.remove(key);
            check(false, type, missing);
            check(false, type, with(input, key, null));
            check(false, type, with(input, key, Map.of()));
        }
        tested.add(type);
        return input;
    }

    private static void check(boolean expected, String type, Object input) {
        checks++;
        if (expected != RpcFormat.valid(type, input)) {
            throw new AssertionError("RPC check " + checks + " failed for " + type);
        }
    }
}
