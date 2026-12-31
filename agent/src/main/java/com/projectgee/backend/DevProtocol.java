package com.projectgee.backend;

import com.projectgee.orchestration.AgentOrchestrator.Event;
import com.projectgee.orchestration.AgentOrchestrator.Result;
import com.projectgee.rpc.v1.RpcFormat;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Adapt the original scenario-only DEV invocation to the current RPC format. */
final class DevProtocol {
    private DevProtocol() {}

    enum Scenario {
        MAP, UNSUPPORTED, MISSING, STALE, UNSAFE, CANCEL, TIMEOUT, INTERRUPTED, INVALID;

        static Scenario parse(Map<String, Object> event) {
            if (event == null) return INVALID;
            Map<String, Object> input = event;
            if (!event.containsKey("version")) {
                if (event.size() != 1 || !(event.get("scenario") instanceof String key)) return INVALID;
                input = Map.of("version", RpcFormat.VERSION, "scenario", key);
            }
            if (!RpcFormat.valid("request", input)) return INVALID;
            return valueOf(((String) input.get("scenario")).toUpperCase(Locale.ROOT));
        }
    }

    static Map<String, Object> response(Result result, boolean versioned) {
        if (result.outcome() != Event.READY) {
            return outcome(result.outcome().name().toLowerCase(Locale.ROOT), versioned);
        }
        var proof = result.verdict();
        if (proof.totalClaims() <= 0 || proof.supportedClaims() != proof.totalClaims()) return unavailable(versioned);
        return encode(Map.of("version", RpcFormat.VERSION, "outcome", "ready",
                "answer", String.join(" ", result.draft().segments()), "ask", result.draft().ask(),
                "citations", result.draft().citations(), "coveragePercent", 100), versioned);
    }

    static Map<String, Object> unavailable(boolean versioned) {
        return outcome("unavailable", versioned);
    }

    private static Map<String, Object> outcome(String code, boolean versioned) {
        return encode(Map.of("version", RpcFormat.VERSION, "outcome", code), versioned);
    }

    private static Map<String, Object> encode(Map<String, Object> reply, boolean versioned) {
        RpcFormat.require("response", reply);
        if (versioned) return reply;
        var legacy = new HashMap<>(reply);
        legacy.remove("version");
        return Map.copyOf(legacy);
    }
}
