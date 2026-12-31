package com.projectgee.businesslogic;

import com.projectgee.businesslogic.GeeAgentBusinessLogicImpl.Sources;
import com.projectgee.oracle.FactCheckerOracle.Audit;
import com.projectgee.oracle.FactCheckerOracle.Claim;
import com.projectgee.orchestration.AgentOrchestrator;
import com.projectgee.orchestration.AgentOrchestrator.Draft;
import com.projectgee.orchestration.AgentOrchestrator.Event;
import com.projectgee.orchestration.AgentOrchestrator.Passage;
import com.projectgee.orchestration.AgentOrchestrator.Selection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** Run from the standalone package with no handler, telemetry or DEV fixture on the classpath. */
public final class BusinessLogicTest {
    private BusinessLogicTest() {}

    public static void main(String[] args) throws Exception {
        promptTransport();
        publicContract();
        System.out.println("GeeAgentBusinessLogicImpl checks passed");
    }

    private static void publicContract() {
        var workers = AgentOrchestrator.newWorkers(1);
        try {
            var logic = new GeeAgentBusinessLogicImpl(workers, Duration.ofSeconds(3));
            var choice = new Selection(7, List.of(0), "plain", "test-v1");
            var passage = new Passage("guide:1", "test-v1", "Printed maps are available at the welcome desk.");
            AgentOrchestrator.Catalogue catalogue = (selection, budget) -> List.of(passage);
            var labels = new HashMap<>(Map.of(0, "a map"));
            var reviews = new AtomicInteger();
            AnswerModel.Reviewer reviewer = (input, budget) -> {
                reviews.incrementAndGet();
                require(input.originals().equals(List.of(passage)));
                return new Audit(List.of(new Claim(1, "S", "guide:1")), true, true, "X");
            };
            var supported = new Sources(catalogue, labels, (input, budget) -> {
                require(input.question().contains("a map"));
                return new Draft(List.of(passage.text()), "Could I have a map?", List.of("guide"));
            }, reviewer);
            labels.clear();
            var events = new ArrayList<Event>();
            var ready = logic.run(choice, supported, () -> false, events::add);
            require(ready.outcome() == Event.READY && ready.verdict().accepted());
            require(events.equals(List.of(Event.STARTED, Event.READY)));

            // Even an approving reviewer cannot release an unsupported sentence.
            var unsupported = new Sources(catalogue, supported.labels(), (input, budget) ->
                    new Draft(List.of("Maps are delivered by post."), "Could I have a map?", List.of("guide")),
                    reviewer);
            events.clear();
            var rejected = logic.run(choice, unsupported, () -> false, events::add);
            require(rejected.outcome() == Event.UNAVAILABLE && rejected.draft() == null && rejected.verdict() == null);
            require(events.equals(List.of(Event.STARTED, Event.UNAVAILABLE)));
            require(reviews.get() == 2);

            for (var rows : List.of(List.of(new Claim(1, "U", "guide:1")),
                    java.util.Collections.nCopies(13, new Claim(1, "S", "guide:1")))) {
                var malformed = new Sources(catalogue, supported.labels(), supported.drafter(),
                        (request, remaining) -> new Audit(rows, true, true, "X"));
                var withheld = logic.run(choice, malformed, () -> false, events::add);
                require(withheld.outcome() == Event.UNAVAILABLE && withheld.draft() == null && withheld.verdict() == null);
            }

            // Single-topic requests must stop before review even when both citations exist.
            var second = new Passage("other:1", "test-v1", "Maps are printed in colour.");
            var multiple = new Sources((selection, budget) -> List.of(passage, second), supported.labels(),
                    (input, budget) -> new Draft(List.of(passage.text()), "Could I have a map?",
                            List.of("guide", "other")), reviewer);
            require(logic.run(choice, multiple, () -> false, events::add).outcome() == Event.UNAVAILABLE);
            require(logic.run(choice, supported, () -> true, events::add).outcome() == Event.CANCELLED);
            require(reviews.get() == 2 && !workers.isShutdown());
        } finally {
            workers.shutdownNow();
        }
    }

    private static void promptTransport() throws Exception {
        var prompts = new PromptLibrary();
        var limit = Duration.ofMillis(750);
        require(!prompts.generation(true).equals(prompts.generation(false)));
        require(!prompts.verification(true).equals(prompts.verification(false)));
        AnswerModel.Drafter drafter = (input, budget) -> {
            require(input.instruction().equals(prompts.generation(true)));
            require(input.question().equals("How can someone ask for a map, a quiet seat in B.C.?"));
            require(input.style().equals(prompts.style("plain")));
            require(budget.equals(limit) && input.sources().size() == 2);
            return new Draft(List.of(input.sources().get(0).text()), "Could you explain my options?",
                    List.of("form"));
        };
        AnswerModel.Reviewer reviewer = (input, budget) -> {
            require(input.instruction().equals(prompts.verification(true)));
            require(input.originals().size() == 1 && input.originals().get(0).id().equals("form:1"));
            require(budget.equals(limit));
            return new Audit(List.of(new Claim(1, "S", "form:1")), true, true, "X");
        };
        var labels = Map.of(0, "a map", 1, "a quiet seat");
        var generator = new DraftGenerator(prompts, drafter, labels);
        var checker = new VerifiedAnswer(prompts, reviewer, labels);
        var selection = new Selection(7, List.of(0, 1), "plain", "test-v1");
        var sources = List.of(new Passage("form:1", "test-v1", "Printed maps are available at the welcome desk."),
                new Passage("guide:1", "test-v1", "Quiet seats are available during staffed hours."));
        var draft = generator.generate(selection, sources, limit);
        require(checker.verify(selection, sources, draft, limit).accepted());
        try {
            generator.generate(new Selection(7, List.of(9), "plain", "test-v1"), sources, limit);
            throw new AssertionError("Unlisted topic reached generation");
        } catch (IllegalArgumentException expected) {
            require("Unknown topic".equals(expected.getMessage()));
        }
    }

    private static void require(boolean condition) {
        if (!condition) throw new AssertionError("Synthetic pipeline contract failed");
    }
}
