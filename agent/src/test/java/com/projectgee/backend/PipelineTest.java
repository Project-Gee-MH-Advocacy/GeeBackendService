package com.projectgee.backend;

import com.projectgee.testing.AgentContract;
import com.projectgee.rpc.v1.RpcFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** Executes against the exact packaged JAR. No model or AWS client is needed. */
public final class PipelineTest {
    private PipelineTest() {}

    public static void main(String[] args) {
        publicContract();
        versionedContract();
        telemetryFailure();
        schedulerFailure();
        queuedMetrics();
        System.out.println("Passed 17 DEV requests, versioned RPC, aggregate totals and exporter failures");
    }

    private static void versionedContract() {
        try (DevHandler handler = new DevHandler(new ServiceTotals(Runnable::run, ignored -> {}))) {
            // Exercise the same consumer expectations through the opt-in v1 adapter.
            AgentContract.verify(input -> {
                var request = new HashMap<>(input);
                request.put("version", 1);
                var response = new HashMap<>(handler.handleRequest(request));
                require(RpcFormat.valid("response", response));
                require(Integer.valueOf(1).equals(response.remove("version")));
                return response;
            });
            var withheld = Map.of("version", 1, "outcome", "unavailable");
            for (Object version : List.of(0, 2, -1, "1", true, 1.1)) {
                require(handler.handleRequest(Map.of("version", version, "scenario", "map")).equals(withheld));
            }
            require(handler.handleRequest(Map.of("version", 1, "scenario", "map", "question", "private"))
                    .equals(withheld));
            require(handler.totals().started() == 24 && handler.totals().observed() == 24);
            require(handler.totals().ready() == 2 && handler.totals().unavailable() == 19);
        }
    }

    private static void publicContract() {
        List<String> totals = new ArrayList<>();
        try (DevHandler handler = new DevHandler(new ServiceTotals(Runnable::run, batch -> totals.add(ServiceTotals.encode(batch))))) {
            AgentContract.verify(handler::handleRequest);
            var counts = handler.totals();
            require(counts.started() == 17 && counts.observed() == 17);
            require(counts.ready() == 2 && counts.unavailable() == 12);
            require(counts.cancelled() == 1 && counts.interrupted() == 1 && counts.timedOut() == 1);
            require(totals.size() == 34);
            for (int i = 0; i < totals.size(); i++) {
                String log = totals.get(i);
                require(log.contains("\"started\":" + (i % 2 == 0 ? 1 : 0)));
                require(!log.contains("map") && !log.contains("guide") && !log.contains("scenario"));
            }
            var response = handler.handleRequest(Map.of("scenario", "map", "question", "violet paper boat"));
            require(response.equals(Map.of("outcome", "unavailable")));
            require(totals.stream().noneMatch(log -> log.contains("violet")));
            require(handler.handleRequest(null).equals(Map.of("outcome", "unavailable")));
        }
    }

    private static void telemetryFailure() {
        AtomicInteger calls = new AtomicInteger();
        try (DevHandler handler = new DevHandler(new ServiceTotals(Runnable::run, batch -> {
            calls.incrementAndGet();
            throw new java.io.IOException("Simulated sink unavailable");
        }))) {
            require("ready".equals(handler.handleRequest(Map.of("scenario", "map")).get("outcome")));
            require(calls.get() == 2 && handler.totals().started() == 1);
        }
    }

    private static void schedulerFailure() {
        AtomicInteger attempts = new AtomicInteger();
        var totals = new ServiceTotals(task -> {
            attempts.incrementAndGet();
            throw new IllegalStateException("Synthetic exporter startup failure");
        }, batch -> { throw new AssertionError("No export should be attempted"); });
        try (DevHandler handler = new DevHandler(totals)) {
            require("ready".equals(handler.handleRequest(Map.of("scenario", "map")).get("outcome")));
            require("unavailable".equals(handler.handleRequest(null).get("outcome")));
            var counts = handler.totals();
            require(attempts.get() == 4 && counts.started() == 2 && counts.observed() == 2);
            require(counts.ready() == 1 && counts.unavailable() == 1);
        }
    }

    private static void queuedMetrics() {
        List<Runnable> queue = new ArrayList<>();
        List<Long> deliveries = new ArrayList<>();
        var counters = new ServiceTotals(task -> {
            if (!queue.isEmpty()) throw new java.util.concurrent.RejectedExecutionException();
            queue.add(task);
        }, batch -> deliveries.add(batch.started()));
        try (DevHandler handler = new DevHandler(counters)) {
            AgentContract.verify(handler::handleRequest);
            require(deliveries.isEmpty() && queue.size() == 1);
            queue.remove(0).run();
            require(deliveries.equals(List.of(17L)));
        }
    }

    private static void require(boolean condition) {
        if (!condition) throw new AssertionError("Synthetic pipeline contract failed");
    }
}
