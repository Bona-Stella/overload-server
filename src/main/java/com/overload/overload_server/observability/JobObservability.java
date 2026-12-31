package com.overload.overload_server.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.MDC;
import org.slf4j.event.Level;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

@Component
public final class JobObservability {
    private static final long REPEAT_MS = 300_000;
    private static final List<String> JOB_NAMES = List.of("auth-cleanup", "workout-expiry",
            "deload-expiry", "routine-rotation", "training-review", "deload-weekly", "inquiry-retention");
    private static final ThreadLocal<Batch> BATCH = new ThreadLocal<>();
    private final Map<String, State> jobs = new HashMap<>();

    public JobObservability(MeterRegistry registry) {
        for (String job : JOB_NAMES) jobs.put(job, new State(job, registry));
    }

    private static final class Batch { RuntimeException failure; int rollbacks; }

    private static final class State {
        private final Timer succeeded;
        private final Timer failed;
        private final Counter rolledBack;
        private final Counter recovered;
        private volatile long consecutive;
        private volatile Instant lastSuccess;
        private long lastFailureLogged;

        State(String job, MeterRegistry registry) {
            succeeded = registry.timer("overload.job.execution", "job", job, "outcome", "success");
            failed = registry.timer("overload.job.execution", "job", job, "outcome", "failure");
            rolledBack = registry.counter("overload.job.rollbacks", "job", job);
            recovered = registry.counter("overload.job.recoveries", "job", job);
            Gauge.builder("overload.job.consecutive.failures", this, state -> state.consecutive)
                    .tag("job", job).register(registry);
            Gauge.builder("overload.job.last.success", this, State::lastSuccessSeconds)
                    .baseUnit("seconds").tag("job", job).register(registry);
        }

        double lastSuccessSeconds() {
            Instant last = lastSuccess;
            return last == null ? Double.NaN : last.getEpochSecond();
        }

        synchronized void result(String job, long count, long nanos, RuntimeException failure, int rollbacks) {
            long ms = TimeUnit.NANOSECONDS.toMillis(nanos);
            if (rollbacks > 0) rolledBack.increment(rollbacks);
            if (failure == null) {
                succeeded.record(nanos, TimeUnit.NANOSECONDS);
                lastSuccess = Instant.now();
                if (consecutive > 0) recovered.increment();
                if (consecutive > 0 || count > 0) {
                    OperationalLog.event(Level.INFO, "job", job, consecutive > 0 ? "job.execution.recovered" : "job.execution.completed", "SUCCEEDED")
                            .addKeyValue("durationMs", ms).addKeyValue("count", count)
                            .addKeyValue("lastSuccess", lastSuccess.toString()).addKeyValue("consecutiveFailures", consecutive)
                            .log("Job completed");
                }
                consecutive = 0;
            } else {
                failed.record(nanos, TimeUnit.NANOSECONDS);
                consecutive++;
                OperationalLog.remember(failure);
                long now = System.currentTimeMillis();
                if (consecutive == 1 || now - lastFailureLogged >= REPEAT_MS) {
                    lastFailureLogged = now;
                    var event = OperationalLog.event(Level.WARN, "job", job, "job.execution.failed", "FAILED")
                            .addKeyValue("durationMs", ms).addKeyValue("consecutiveFailures", consecutive)
                            .addKeyValue("count", count).addKeyValue("rollback", rollbacks);
                    if (lastSuccess != null) event.addKeyValue("lastSuccess", lastSuccess.toString());
                    OperationalLog.safeFailure(event, failure);
                    event.log("Job failed");
                }
            }
        }

    }

    public long run(String job, LongSupplier action) {
        State state = jobs.get(job);
        if (state == null) throw new IllegalArgumentException("Unregistered job");
        long started = System.nanoTime();
        String previous = MDC.get("jobRunId");
        var previousBatch = BATCH.get();
        var batch = new Batch();
        BATCH.set(batch);
        MDC.put("jobRunId", OperationalLog.runId());
        try {
            long count = action.getAsLong();
            state.result(job, count, System.nanoTime() - started, batch.failure, batch.rollbacks);
            return count;
        } catch (RuntimeException failure) {
            state.result(job, 0L, System.nanoTime() - started, failure, batch.rollbacks);
            throw failure;
        } finally {
            if (previous == null) MDC.remove("jobRunId"); else MDC.put("jobRunId", previous);
            if (previousBatch == null) BATCH.remove(); else BATCH.set(previousBatch);
        }
    }

    public static void rollback(String job, RuntimeException failure) {
        var batch = BATCH.get();
        if (batch == null) {
            OperationalLog.failure(job, "job.transaction.rolled_back", "JOB_TRANSACTION", failure, Level.WARN);
        } else {
            if (batch.failure == null) batch.failure = failure;
            batch.rollbacks++;
        }
    }

}
