package com.projectgee.backend;

import com.projectgee.businesslogic.GeeAgentBusinessLogicImpl.Sources;
import com.projectgee.orchestration.AgentOrchestrator;
import com.projectgee.orchestration.AgentOrchestrator.Draft;
import com.projectgee.orchestration.AgentOrchestrator.Event;
import com.projectgee.orchestration.AgentOrchestrator.Result;
import com.projectgee.orchestration.AgentOrchestrator.Verdict;
import com.projectgee.rpc.v1.RpcFormat;
import com.projectgee.telemetry.AttemptMetrics;
import com.projectgee.telemetry.ServiceMetric;
import com.projectgee.testing.AgentContract;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/** Executes against the exact packaged JAR. No model or AWS client is needed. */
public final class PipelineTest {
    private PipelineTest() {}

    public static void main(String[] args) {
        publicContract();
        versionedContract();
        metricLogs();
        stageMetrics();
        closedLog();
        incompleteEvidence();
        handlerRecovery();
        telemetryFailure();
        schedulerFailure();
        queuedMetrics();
        System.out.println("Passed 17 DEV requests, versioned RPC, aggregate totals and exporter failures");
    }

    private static void incompleteEvidence() {
        var draft = new Draft(List.of("Maps here."), "A map?", List.of("guide"));
        for (var proof : List.of(new Verdict(true, 0, 0, List.of()),
                new Verdict(true, 1, 2, List.of("guide:1")))) {
            var result = new Result(Event.READY, draft, proof);
            require(DevProtocol.response(result, true).equals(Map.of("version", 1, "outcome", "unavailable")));
            require(DevProtocol.response(result, false).equals(Map.of("outcome", "unavailable")));
        }
    }

    private static void handlerRecovery() {
        var unreadable = new HashMap<String, Object>(Map.of("version", 1, "scenario", "map")) {
            @Override public Object get(Object key) { throw new IllegalStateException("Synthetic read failure"); }
        };
        try (var handler = new DevHandler()) {
            require(handler.handleRequest(unreadable).equals(Map.of("version", 1, "outcome", "unavailable")));
            require("ready".equals(handler.handleRequest(Map.of("scenario", "map")).get("outcome")));
            var counts = handler.totals();
            require(counts.started() == 2 && counts.unavailable() == 1 && counts.ready() == 1);
        }
    }

    private static void versionedContract() {
        try (DevHandler handler = new DevHandler(new ServiceTotals(Runnable::run, (batch, readings) -> {}))) {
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
        try (DevHandler handler = new DevHandler(new ServiceTotals(Runnable::run,
                (batch, readings) -> totals.add(ServiceTotals.encode(batch))))) {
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

    private static void metricLogs() {
        var bytes = new ByteArrayOutputStream();
        try (var out = new PrintStream(bytes, false, StandardCharsets.UTF_8);
             var handler = new DevHandler(new ServiceTotals(Runnable::run, ServiceTotals.logSink(out)))) {
            var input = Map.<String, Object>of("scenario", "map", "question", "violet paper boat");
            require("unavailable".equals(handler.handleRequest(input).get("outcome")));
            require("ready".equals(handler.handleRequest(Map.of("scenario", "map")).get("outcome")));
        }
        var lines = bytes.toString(StandardCharsets.UTF_8).lines().toList();
        require(lines.size() == 8);
        for (int i = 0; i < lines.size(); i += 2) {
            String totals = lines.get(i);
            String metrics = lines.get(i + 1);
            require(totals.startsWith("{\"version\":1,\"population\":\"service\",\"started\":"));
            require(!totals.contains("metricSet") && !totals.contains("DURATION"));
            require(metrics.matches("\\{\"metricSet\":\"GeeAgentDevServiceV1\"(,\"[A-Z0-9_]+\":[0-9]+)+\\}"));
            require(!metrics.contains("REPHRASED") && !metrics.contains("violet"));
            if (i > 0) require(metrics.contains("\"EXPORT_SENT\":1,"));
        }
        require(lines.get(1).equals("{\"metricSet\":\"GeeAgentDevServiceV1\",\"UNRESOLVED\":1,\"PEAK_UNRESOLVED\":1}"));
        require(lines.get(3).contains("\"UNRESOLVED\":0,") && lines.get(3).contains("\"UNAVAILABLE_DURATION_US\":"));
        require(!lines.get(5).contains("\"UNAVAILABLE_DURATION_US\":"));
        require(lines.get(7).contains("\"READY_DURATION_US\":"));
        require(!lines.get(3).contains("MODEL_") && !lines.get(3).contains("LOOKUP_"));
        require(!lines.get(5).contains("MODEL_") && !lines.get(5).contains("LOOKUP_"));
        require(lines.get(7).contains("\"DRAFT_MODEL_CALLS\":1,"));
        require(lines.get(7).contains("\"REVIEW_MODEL_CALLS\":1,"));
        require(lines.get(7).contains("\"MODEL_COST_MICRO_USD\":0"));
    }

    private static void stageMetrics() {
        // Fail the build if the two independent stage vocabularies ever drift apart.
        for (var stage : AgentOrchestrator.Stage.values()) AttemptMetrics.Stage.valueOf(stage.name());
        for (var result : AgentOrchestrator.StageResult.values()) AttemptMetrics.StageResult.valueOf(result.name());
        var metrics = new AttemptMetrics(AttemptMetrics.Population.SERVICE);
        var fixture = new LibraryFixture(DevProtocol.Scenario.MAP);
        try (var service = new AgentService()) {
            var first = metrics.start();
            var source = fixture.sources(first);
            var reads = new AtomicInteger();
            var retry = new Sources((selection, remaining) -> {
                if (reads.incrementAndGet() == 1) throw new AgentOrchestrator.TransientCatalogueException();
                return fixture.lookup(selection, remaining);
            }, source.labels(), source.drafter(), source.reviewer());
            require(service.run(fixture.selection(), retry, first, () -> false).outcome() == Event.READY);
            var data = metrics.serviceMetrics();
            require(reads.get() == 2 && data.get(ServiceMetric.LOOKUP_RETRIES) == 1);
            require(data.get(ServiceMetric.LOOKUP_ERRORS) == 1 && data.get(ServiceMetric.LOOKUP_SAMPLES) == 2);
            require(data.get(ServiceMetric.DRAFT_MODEL_CALLS) == 1 && data.get(ServiceMetric.REVIEW_MODEL_CALLS) == 1);
            require(data.get(ServiceMetric.MODEL_COST_MICRO_USD) == 0);

            var second = metrics.start();
            var slow = new Sources(fixture, source.labels(), (input, remaining) -> {
                second.recordModelCall(AttemptMetrics.ModelRole.DRAFT, OptionalInt.empty());
                throw new TimeoutException();
            }, (input, remaining) -> { throw new AssertionError("review after timeout"); });
            require(service.run(fixture.selection(), slow, second, () -> false).outcome() == Event.TIMED_OUT);
            data = metrics.serviceMetrics();
            require(data.get(ServiceMetric.DRAFT_TIMEOUTS) == 1 && !data.containsKey(ServiceMetric.DRAFT_ERRORS));
            require(data.get(ServiceMetric.DRAFT_MODEL_CALLS) == 2 && !data.containsKey(ServiceMetric.MODEL_COST_MICRO_USD));

            var third = metrics.start();
            var broken = new Sources(fixture, source.labels(), fixture.sources(third).drafter(),
                    (input, remaining) -> { throw new IllegalStateException("synthetic checker failure"); });
            require(service.run(fixture.selection(), broken, third, () -> false).outcome() == Event.UNAVAILABLE);
            data = metrics.serviceMetrics();
            require(data.get(ServiceMetric.CHECK_ERRORS) == 1 && !data.containsKey(ServiceMetric.CHECK_REJECTED));
            require(metrics.snapshot().started() == 3 && metrics.snapshot().observed() == 3);
        }
    }

    private static void closedLog() {
        var bytes = new ByteArrayOutputStream();
        var closed = new PrintStream(bytes, false, StandardCharsets.UTF_8);
        closed.close();
        var totals = new ServiceTotals(Runnable::run, ServiceTotals.logSink(closed));
        try (var handler = new DevHandler(totals)) {
            require("ready".equals(handler.handleRequest(Map.of("scenario", "map")).get("outcome")));
            require(totals.serviceMetrics().get(ServiceMetric.EXPORT_FAILED) == 2L);
            require(totals.serviceMetrics().get(ServiceMetric.DROPPED_OBSERVATIONS) == 2L);
            require(bytes.size() == 0);
        }
    }

    private static void telemetryFailure() {
        AtomicInteger calls = new AtomicInteger();
        try (DevHandler handler = new DevHandler(new ServiceTotals(Runnable::run, (batch, readings) -> {
            if (calls.incrementAndGet() == 2) {
                require(readings.getOrDefault(ServiceMetric.DROPPED_OBSERVATIONS, 0L) == 1);
            }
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
        }, (batch, readings) -> { throw new AssertionError("No export should be attempted"); });
        try (DevHandler handler = new DevHandler(totals)) {
            require("ready".equals(handler.handleRequest(Map.of("scenario", "map")).get("outcome")));
            require("unavailable".equals(handler.handleRequest(null).get("outcome")));
            var counts = handler.totals();
            require(attempts.get() == 4 && counts.started() == 2 && counts.observed() == 2);
            require(totals.serviceMetrics().get(ServiceMetric.SCHEDULE_REJECTED) == 4);
            require(counts.ready() == 1 && counts.unavailable() == 1);
        }
    }

    private static void queuedMetrics() {
        List<Runnable> queue = new ArrayList<>();
        List<Long> deliveries = new ArrayList<>();
        var counters = new ServiceTotals(task -> {
            if (!queue.isEmpty()) throw new java.util.concurrent.RejectedExecutionException();
            queue.add(task);
        }, (batch, readings) -> {
            require(readings.getOrDefault(ServiceMetric.SCHEDULE_REJECTED, 0L) == 33);
            require(readings.getOrDefault(ServiceMetric.UNRESOLVED, -1L) == 0);
            long samples = readings.entrySet().stream()
                    .filter(entry -> entry.getKey().name().startsWith("DURATION_"))
                    .mapToLong(Map.Entry::getValue).sum();
            require(samples == batch.observed() && samples == 17);
            require(readings.get(ServiceMetric.WORKER_STARTS) == 8 && readings.containsKey(ServiceMetric.WORKER_QUEUE_US));
            require(readings.get(ServiceMetric.LOOKUP_SAMPLES) == 8 && readings.get(ServiceMetric.LOOKUP_REJECTED) == 2);
            require(readings.get(ServiceMetric.LOOKUP_TIMEOUTS) == 1 && !readings.containsKey(ServiceMetric.LOOKUP_RETRIES));
            require(readings.get(ServiceMetric.DRAFT_SAMPLES) == 4 && readings.get(ServiceMetric.CHECK_SAMPLES) == 4);
            require(readings.get(ServiceMetric.CHECK_REJECTED) == 2 && !readings.containsKey(ServiceMetric.CHECK_ERRORS));
            require(readings.get(ServiceMetric.DRAFT_MODEL_CALLS) == 4 && readings.get(ServiceMetric.REVIEW_MODEL_CALLS) == 4);
            require(readings.get(ServiceMetric.MODEL_COST_MICRO_USD) == 0);
            deliveries.add(batch.started());
        });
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
