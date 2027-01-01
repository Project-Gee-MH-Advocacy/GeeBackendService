package com.projectgee.backend;

import com.projectgee.businesslogic.GeeAgentBusinessLogicImpl;
import com.projectgee.businesslogic.GeeAgentBusinessLogicImpl.Sources;
import com.projectgee.orchestration.AgentOrchestrator;
import com.projectgee.orchestration.AgentOrchestrator.Event;
import com.projectgee.orchestration.AgentOrchestrator.Result;
import com.projectgee.orchestration.AgentOrchestrator.Selection;
import com.projectgee.rpc.v1.RpcFormat;
import com.projectgee.telemetry.AttemptMetrics;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.function.BooleanSupplier;

/** Own the service's worker pool and translate terminal events into ingress counters. */
final class AgentService implements AutoCloseable {
    private static final Duration REQUEST_BUDGET = Duration.ofSeconds(3);
    private final ExecutorService workers = AgentOrchestrator.newWorkers(2);
    private final GeeAgentBusinessLogicImpl logic = new GeeAgentBusinessLogicImpl(workers, REQUEST_BUDGET);

    Result run(Selection choice, Sources sources, AttemptMetrics.Attempt attempt, BooleanSupplier cancelled) {
        RpcFormat.require("selection", Map.of("intent", choice.intent(), "topics", choice.topics(),
                "style", choice.style(), "edition", choice.edition()));
        return logic.run(choice, sources, cancelled, new AgentOrchestrator.Metrics() {
            @Override public void measure(AgentOrchestrator.Stage stage, AgentOrchestrator.StageResult result,
                                          long elapsedNanos) {
                attempt.recordStage(AttemptMetrics.Stage.valueOf(stage.name()),
                        AttemptMetrics.StageResult.valueOf(result.name()), elapsedNanos);
            }

            @Override public void emit(Event signal) {
                // Count once at ingress, including requests that fail before this call.
                if (signal != Event.STARTED) attempt.finish(AttemptMetrics.Outcome.valueOf(signal.name()));
            }
        });
    }

    @Override public void close() {
        workers.shutdownNow();
    }
}
