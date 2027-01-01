package com.projectgee.backend;

import com.projectgee.backend.DevProtocol.Scenario;
import com.projectgee.telemetry.AttemptMetrics;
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
        boolean versioned = false;
        try {
            versioned = event != null && event.containsKey("version");
            Scenario scenario = Scenario.parse(event);
            if (scenario == Scenario.INVALID) {
                attempt.finish(AttemptMetrics.Outcome.UNAVAILABLE);
                return DevProtocol.unavailable(versioned);
            }
            var fixture = new LibraryFixture(scenario);
            return DevProtocol.response(service.run(fixture.selection(), fixture.sources(attempt),
                    attempt, () -> scenario == Scenario.CANCEL), versioned);
        } catch (RuntimeException failure) {
            attempt.finish(AttemptMetrics.Outcome.UNAVAILABLE);
            return DevProtocol.unavailable(versioned);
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
