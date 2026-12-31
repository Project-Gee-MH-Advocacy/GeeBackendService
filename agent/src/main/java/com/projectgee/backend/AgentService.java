package com.projectgee.backend;

import com.projectgee.orchestration.AgentOrchestrator;
import com.projectgee.orchestration.AgentOrchestrator.Event;
import com.projectgee.orchestration.AgentOrchestrator.Result;
import com.projectgee.orchestration.AgentOrchestrator.Selection;
import com.projectgee.telemetry.AttemptMetrics;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.function.BooleanSupplier;

/** Shared, bounded workers. Per-call model, catalogue and verification state. */
final class AgentService implements AutoCloseable {
    private final PromptLibrary prompts = new PromptLibrary();
    private final ExecutorService workers = AgentOrchestrator.newWorkers(2);

    record Sources(AgentOrchestrator.Catalogue catalogue, Map<Integer, String> labels,
                   AnswerModel.Drafter drafter, AnswerModel.Reviewer reviewer) {
        Sources {
            labels = Map.copyOf(labels);
        }
    }

    Result run(Selection choice, Sources sources, AttemptMetrics.Attempt attempt, BooleanSupplier cancelled) {
        var generator = new DraftGenerator(prompts, sources.drafter(), sources.labels());
        var checker = new VerifiedAnswer(prompts, sources.reviewer(), sources.labels());
        var orchestrator = new AgentOrchestrator(workers, sources.catalogue(), generator, checker, signal -> {
            // Count once at ingress, including requests that fail before this call.
            if (signal != Event.STARTED) attempt.finish(AttemptMetrics.Outcome.valueOf(signal.name()));
        });
        return orchestrator.run(choice, Duration.ofSeconds(3), cancelled);
    }

    @Override public void close() {
        workers.shutdownNow();
    }
}
