package com.projectgee.backend;

import com.projectgee.backend.DevProtocol.Scenario;
import com.projectgee.orchestration.AgentOrchestrator.Selection;
import com.projectgee.telemetry.AttemptMetrics;
import java.util.List;
import java.util.Map;

/** IAM-invoked Lambda for synthetic scenarios. No patient or free-text interface. */
public final class DevHandler implements AutoCloseable {
    private final AgentService service = new AgentService();
    private final ServiceTotals totals;

    public DevHandler() {
        this(new ServiceTotals());
    }

    DevHandler(ServiceTotals totals) {
        this.totals = totals;
    }

    /** Count before input validation. A failed export cannot retry an answer. */
    public Map<String, Object> handleRequest(Map<String, Object> event) {
        var attempt = totals.start();
        try {
            Scenario scenario = Scenario.parse(event);
            if (scenario == Scenario.INVALID) {
                attempt.finish(AttemptMetrics.Outcome.UNAVAILABLE);
                return DevProtocol.unavailable();
            }
            var fixture = new LibraryFixture(scenario);
            var choice = new Selection(7, List.of(0), "next", LibraryFixture.EDITION);
            return DevProtocol.response(service.run(choice, fixture, LibraryFixture.TOPICS, fixture,
                    attempt, () -> scenario == Scenario.CANCEL));
        } catch (RuntimeException failure) {
            attempt.finish(AttemptMetrics.Outcome.UNAVAILABLE);
            return DevProtocol.unavailable();
        } finally {
            totals.schedule();
        }
    }

    AttemptMetrics.Snapshot totals() {
        return totals.snapshot();
    }

    @Override public void close() {
        service.close();
        totals.close();
    }
}
