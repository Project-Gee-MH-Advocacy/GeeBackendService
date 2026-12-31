package com.projectgee.backend;

import com.projectgee.rpc.v1.RpcFormat;
import com.projectgee.telemetry.AttemptMetrics;
import com.projectgee.telemetry.AttemptMetrics.Snapshot;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.StringJoiner;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** A single queued flush can drain many increments. The answer path never waits for a log sink. */
final class ServiceTotals implements AutoCloseable {
    private final AttemptMetrics counts = new AttemptMetrics(AttemptMetrics.Population.SERVICE);
    private final Executor exporter;
    private final AttemptMetrics.Sink sink;

    ServiceTotals() {
        this(new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1)),
                batch -> System.out.println(encode(batch)));
    }

    ServiceTotals(Executor exporter, AttemptMetrics.Sink sink) {
        this.exporter = exporter;
        this.sink = sink;
    }

    AttemptMetrics.Attempt start() {
        var attempt = counts.start();
        schedule();
        return attempt;
    }

    Snapshot snapshot() {
        return counts.snapshot();
    }

    void schedule() {
        try {
            exporter.execute(() -> counts.exportTo(sink));
        } catch (RuntimeException schedulingFailure) {
            // A full queue or a failed thread factory must never block the response.
            // A later flush can drain pending counts. Never replay a request for export.
        }
    }

    @Override public void close() {
        if (exporter instanceof ExecutorService service) service.shutdown();
    }

    static String encode(Snapshot batch) {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("version", batch.version());
        fields.put("population", batch.population().name().toLowerCase(Locale.ROOT));
        fields.put("started", batch.started());
        fields.put("ready", batch.ready());
        fields.put("unavailable", batch.unavailable());
        fields.put("cancelled", batch.cancelled());
        fields.put("timed_out", batch.timedOut());
        fields.put("interrupted", batch.interrupted());
        RpcFormat.require("totals", fields);
        // Only fixed keys, integer counts and the literal "service" can reach the sink.
        var json = new StringJoiner(",", "{", "}");
        fields.forEach((key, value) ->
                json.add("\"" + key + "\":" + (value instanceof String ? "\"" + value + "\"" : value)));
        return json.toString();
    }
}
