package com.projectgee.businesslogic;

import com.projectgee.orchestration.AgentOrchestrator;
import com.projectgee.orchestration.AgentOrchestrator.Catalogue;
import com.projectgee.orchestration.AgentOrchestrator.Metrics;
import com.projectgee.orchestration.AgentOrchestrator.Result;
import com.projectgee.orchestration.AgentOrchestrator.Selection;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.function.BooleanSupplier;

/** Judge one selection against the caller's current catalogue and the pinned prompts. */
public final class GeeAgentBusinessLogicImpl {
    private final PromptLibrary prompts = new PromptLibrary();
    private final ExecutorService workers;
    private final Duration budget;

    /** The caller owns the bounded executor. The budget includes queue time and every model call. */
    public GeeAgentBusinessLogicImpl(ExecutorService workers, Duration budget) {
        this.workers = Objects.requireNonNull(workers);
        this.budget = Objects.requireNonNull(budget);
    }

    /** Trusted topic labels and separate generation and review capabilities for one request. */
    public record Sources(Catalogue catalogue, Map<Integer, String> labels,
                          AnswerModel.Drafter drafter, AnswerModel.Reviewer reviewer) {
        public Sources {
            Objects.requireNonNull(catalogue);
            labels = Map.copyOf(labels);
            Objects.requireNonNull(drafter);
            Objects.requireNonNull(reviewer);
        }

        @Override public String toString() { return "Sources[redacted]"; }
    }

    /**
     * Run one confirmed selection. Only READY carries a draft and evidence.
     * Supply a nonblocking cancellation signal and a nonblocking event observer.
     */
    public Result run(Selection choice, Sources sources, BooleanSupplier cancelled, Metrics observer) {
        var generator = new DraftGenerator(prompts, sources.drafter(), sources.labels());
        var checker = new VerifiedAnswer(prompts, sources.reviewer(), sources.labels());
        var orchestrator = new AgentOrchestrator(workers, sources.catalogue(), generator, checker, observer);
        return orchestrator.run(choice, budget, cancelled);
    }
}
