package com.projectgee.backend;

import com.projectgee.orchestration.AgentOrchestrator.Event;
import com.projectgee.orchestration.AgentOrchestrator.Result;
import java.util.Locale;
import java.util.Map;

/** The only DEV wire format. Invalid requests and withheld drafts expose no input or evidence. */
final class DevProtocol {
    private DevProtocol() {}

    enum Scenario {
        MAP, UNSUPPORTED, MISSING, STALE, UNSAFE, CANCEL, TIMEOUT, INTERRUPTED, INVALID;

        static Scenario parse(Map<String, Object> event) {
            if (event == null || event.size() != 1 || !(event.get("scenario") instanceof String key)
                    || key.length() > 16) return INVALID;
            return switch (key) {
                case "map" -> MAP;
                case "unsupported" -> UNSUPPORTED;
                case "missing" -> MISSING;
                case "stale" -> STALE;
                case "unsafe" -> UNSAFE;
                case "cancel" -> CANCEL;
                case "timeout" -> TIMEOUT;
                case "interrupted" -> INTERRUPTED;
                default -> INVALID;
            };
        }
    }

    static Map<String, Object> response(Result result) {
        if (result.outcome() != Event.READY) {
            return Map.of("outcome", result.outcome().name().toLowerCase(Locale.ROOT));
        }
        var proof = result.verdict();
        return Map.of("outcome", "ready", "answer", String.join(" ", result.draft().segments()),
                "ask", result.draft().ask(), "citations", result.draft().citations(),
                "coveragePercent", 100 * proof.supportedClaims() / proof.totalClaims());
    }

    static Map<String, Object> unavailable() {
        return Map.of("outcome", "unavailable");
    }
}
