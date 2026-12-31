package com.overload.overload_server.observability;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.core.UnsynchronizedAppenderBase;
import com.overload.overload_server.http.RequestIdFilter;

import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.LongAdder;

/**
 * Copies server failures to GlitchTip. The caller only selects and queues; one daemon thread sends without retrying.
 * A record that cannot be queued or sent is counted and dropped, because the log file already holds it.
 */
public final class GlitchTipAppender extends UnsynchronizedAppenderBase<ILoggingEvent> {
    static final LongAdder SENT = new LongAdder();
    static final LongAdder FAILED = new LongAdder();
    static final LongAdder DROPPED = new LongAdder();
    static final int PER_CAUSE = 5;
    static final int PER_MINUTE = 60;
    static final int QUEUE = 100;
    private static final long CLOSE_MS = 1_000;
    /** Repeats a database error without its cause, also for conflicts answered with 409. The caller logs real failures. */
    private static final String SQL_ERRORS = "org.hibernate.orm.jdbc.error";
    private static final Map<String, Object> END = Map.of();

    private final BlockingQueue<Map<String, Object>> queue = new ArrayBlockingQueue<>(QUEUE);
    private final Map<String, Integer> sentByCause = new HashMap<>();
    private final Map<String, Integer> reportedRequests = new LinkedHashMap<>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Integer> eldest) { return size() > 512; }
    };
    private long minute;
    private int sentThisMinute;
    private String dsn;
    private GlitchTip glitchTip;
    private Thread worker;

    public void setDsn(String dsn) { this.dsn = dsn; }

    /** Without a usable DSN the appender starts and ignores everything. GlitchTipConfiguration reports a malformed one. */
    @Override
    public void start() {
        glitchTip = dsn == null || dsn.isBlank() ? null : GlitchTip.connect(dsn).orElse(null);
        if (glitchTip != null) {
            worker = Thread.ofPlatform().daemon().name("glitchtip").start(this::sendQueued);
        }
        super.start();
    }

    @Override
    public void stop() {
        if (!isStarted()) return;
        super.stop();
        if (worker == null) return;
        queue.offer(END);
        try {
            worker.join(CLOSE_MS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        worker.interrupt();
        glitchTip.close();
    }

    @Override
    protected void append(ILoggingEvent log) {
        if (worker == null) return;
        try {
            boolean access = log.getLoggerName().equals(RequestIdFilter.class.getName());
            if (!access && !log.getLevel().isGreaterOrEqual(Level.WARN) || log.getLoggerName().equals(SQL_ERRORS)) return;
            var fields = OperationalJson.fields(log, new LongAdder());
            int weight = weight(log, fields, access);
            if (weight == 0 || !first(fields.get("requestId"), weight)) return;
            if (access) fields.put("level", "ERROR");
            if (!withinLimit(GlitchTip.group(fields)) || !queue.offer(fields)) DROPPED.increment();
        } catch (RuntimeException ignored) {
            DROPPED.increment(); // Reporting cannot affect the original request.
        }
    }

    /** 0 means not a server failure, or one that was already recorded. */
    private static int weight(ILoggingEvent log, Map<String, Object> fields, boolean access) {
        // Covers a 500 that Spring answers itself without a failure record.
        if (access) return Integer.valueOf(500).equals(fields.get("status")) && Boolean.TRUE.equals(fields.get("representative")) ? 1 : 0;
        boolean error = log.getLevel().isGreaterOrEqual(Level.ERROR);
        if (GlitchTip.FRAMEWORK_EVENT.equals(fields.get("event"))) {
            boolean recorded = log.getThrowableProxy() instanceof ThrowableProxy proxy && OperationalLog.recorded(proxy.getThrowable());
            return error && !recorded ? 2 : 0;
        }
        return error ? 4 : "FAILED".equals(fields.get("outcome")) ? 3 : 0;
    }

    /** One report per request, unless a more serious record follows. */
    private boolean first(Object requestId, int weight) {
        if (requestId == null) return true;
        synchronized (reportedRequests) {
            if (reportedRequests.getOrDefault(requestId.toString(), 0) >= weight) return false;
            reportedRequests.put(requestId.toString(), weight);
            return true;
        }
    }

    private boolean withinLimit(String cause) {
        synchronized (sentByCause) {
            long now = System.nanoTime() / 60_000_000_000L;
            if (now != minute) {
                minute = now;
                sentThisMinute = 0;
                sentByCause.clear();
            }
            if (sentThisMinute >= PER_MINUTE || sentByCause.getOrDefault(cause, 0) >= PER_CAUSE) return false;
            sentThisMinute++;
            sentByCause.merge(cause, 1, Integer::sum);
            return true;
        }
    }

    private void sendQueued() {
        try {
            for (var fields = queue.take(); fields != END; fields = queue.take()) {
                try {
                    int status = glitchTip.send(GlitchTip.event(fields));
                    (status >= 200 && status < 300 ? SENT : FAILED).increment();
                } catch (IOException | RuntimeException unavailable) {
                    FAILED.increment(); // Never logged: a failed report must not create another one.
                }
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
    }
}
