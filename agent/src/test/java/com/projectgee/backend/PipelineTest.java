package com.projectgee.backend;

import com.projectgee.oracle.FactCheckerOracle.Audit;
import com.projectgee.oracle.FactCheckerOracle.Claim;
import com.projectgee.orchestration.AgentOrchestrator.Draft;
import com.projectgee.orchestration.AgentOrchestrator.Passage;
import com.projectgee.orchestration.AgentOrchestrator.Selection;
import com.projectgee.testing.AgentContract;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** Executes against the exact packaged JAR. No model or AWS client is needed. */
public final class PipelineTest {
    private PipelineTest() {}

    public static void main(String[] args) throws Exception {
        publicContract();
        telemetryFailure();
        schedulerFailure();
        queuedMetrics();
        promptTransport();
        System.out.println("Passed 17 DEV requests, aggregate totals, exporter failures and prompt routing");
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
