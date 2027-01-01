package com.projectgee.backend;

import com.projectgee.backend.DevProtocol.Scenario;
import com.projectgee.businesslogic.AnswerModel.Generation;
import com.projectgee.businesslogic.AnswerModel.Review;
import com.projectgee.businesslogic.GeeAgentBusinessLogicImpl.Sources;
import com.projectgee.factchecker.FactChecker.Audit;
import com.projectgee.factchecker.FactChecker.Claim;
import com.projectgee.orchestration.AgentOrchestrator;
import com.projectgee.orchestration.AgentOrchestrator.Draft;
import com.projectgee.orchestration.AgentOrchestrator.Passage;
import com.projectgee.orchestration.AgentOrchestrator.Selection;
import com.projectgee.telemetry.AttemptMetrics.Attempt;
import com.projectgee.telemetry.AttemptMetrics.ModelRole;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.TimeoutException;

/** An isolated, deterministic DEV model. No network access, records or live rights catalogue. */
final class LibraryFixture implements AgentOrchestrator.Catalogue {
    private static final String EDITION = "library-v1";
    private static final Map<Integer, String> TOPICS = Map.of(0, "a library map");
    private static final String PASSAGE = "Printed maps are available at the welcome desk.";
    private final Scenario scenario;

    LibraryFixture(Scenario scenario) {
        this.scenario = scenario;
    }

    Selection selection() {
        return new Selection(7, List.of(0), "next", EDITION);
    }

    Sources sources(Attempt attempt) {
        // Only this local fixture knows that both calls are free. No price comes from the event.
        return new Sources(this, TOPICS, (input, remaining) -> {
            attempt.recordModelCall(ModelRole.DRAFT, OptionalInt.of(0));
            return draft(input, remaining);
        }, (input, remaining) -> {
            attempt.recordModelCall(ModelRole.REVIEW, OptionalInt.of(0));
            return review(input, remaining);
        });
    }

    @Override
    public List<Passage> lookup(Selection selection, Duration remaining) throws Exception {
        if (scenario == Scenario.TIMEOUT) throw new TimeoutException();
        if (scenario == Scenario.INTERRUPTED) throw new InterruptedException();
        if (scenario == Scenario.MISSING) return List.of();
        return List.of(new Passage("guide:1", scenario == Scenario.STALE ? "library-v0" : EDITION, PASSAGE));
    }

    private Draft draft(Generation request, Duration remaining) {
        String sentence = scenario == Scenario.UNSUPPORTED ? "All library maps are delivered by post." : PASSAGE;
        return new Draft(List.of(sentence), "Could you explain where to find a map?", List.of("guide"));
    }

    private Audit review(Review request, Duration remaining) {
        // Deliberately approve an unsupported claim to exercise the independent fact checker.
        return new Audit(List.of(new Claim(1, "S", "guide:1")), true, scenario != Scenario.UNSAFE, "X");
    }
}
