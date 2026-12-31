package com.overload.overload_server.observability;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.event.Level;
import org.slf4j.spi.LoggingEventBuilder;

import javax.net.ssl.SSLHandshakeException;
import java.lang.ref.WeakReference;
import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

public final class OperationalLog {
    private static final Logger LOG = LoggerFactory.getLogger("overload.operations");
    private static final Pattern ID = Pattern.compile("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}");
    private static final Pattern TOKEN = Pattern.compile("[a-zA-Z0-9_.-]{1,100}");
    private static final Set<String> SQL_STATES = Set.of("23502", "23503", "23505", "23514", "40001", "40P01",
            "55P03", "57014", "57P01", "57P02", "57P03", "53300");

    /** Root cause this thread recorded last. Tomcat and the Spring scheduler log the same failure again afterwards. */
    private static final ThreadLocal<WeakReference<Throwable>> RECORDED = new ThreadLocal<>();

    private OperationalLog() { }

    public static boolean id(String value) { return value != null && ID.matcher(value).matches(); }
    public static boolean token(String value) { return value != null && TOKEN.matcher(value).matches(); }

    public static LoggingEventBuilder event(Level level, String category, String component, String event, String outcome) {
        return event(LOG, level, category, component, event, outcome);
    }

    public static LoggingEventBuilder event(Logger logger, Level level, String category, String component, String event, String outcome) {
        var builder = logger.atLevel(level).addKeyValue("category", category).addKeyValue("component", component)
                .addKeyValue("event", event).addKeyValue("outcome", outcome);
        for (String key : new String[]{"requestId", "proxyRequestId", "jobRunId"}) {
            String value = MDC.get(key);
            if (id(value)) builder.addKeyValue(key, value);
        }
        return builder;
    }

    public static void failure(String component, String event, String code, Throwable error) {
        failure(component, event, code, error, Level.ERROR);
    }

    public static void failure(String component, String event, String code, Throwable error, Level level) {
        var builder = event(level, "error", component, event, "FAILED");
        if (token(code)) builder.addKeyValue("errorCode", code);
        safeFailure(builder, error);
        builder.log("Operation failed");
    }

    public static void safeFailure(LoggingEventBuilder builder, Throwable failure) {
        if (failure == null) return;
        remember(failure);
        var types = new ArrayList<String>();
        var visited = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        var todo = new ArrayDeque<Throwable>();
        todo.add(failure);
        String classification = null;
        String sqlState = null;
        while (!todo.isEmpty() && visited.size() < 8) {
            Throwable cause = todo.removeFirst();
            if (!visited.add(cause)) continue;
            String type = cause.getClass().getSimpleName();
            if (token(type)) types.add(type);
            if (cause instanceof SQLException sql && sql.getSQLState() != null) {
                String state = sql.getSQLState();
                String candidate = switch (state) {
                    case "23502", "23503", "23505", "23514" -> "DB_CONSTRAINT";
                    case "40001" -> "DB_SERIALIZATION";
                    case "40P01" -> "DB_DEADLOCK";
                    case "55P03" -> "DB_LOCK";
                    case "57014" -> "DB_QUERY_CANCELLED";
                    case "57P01", "57P02", "57P03" -> "DB_UNAVAILABLE";
                    case "53300" -> "DB_CONNECTION_LIMIT";
                    default -> state.startsWith("08") ? "DB_CONNECTION" : state.startsWith("42") ? "DB_SQL_OR_MAPPING" : null;
                };
                if (candidate != null && sqlState == null) {
                    classification = candidate;
                    sqlState = SQL_STATES.contains(state) ? state : state.substring(0, 2);
                }
            }
            if (classification == null) {
                classification = cause instanceof SQLTimeoutException || cause instanceof org.springframework.dao.QueryTimeoutException
                        ? "DB_QUERY_TIMEOUT" : cause instanceof org.springframework.transaction.CannotCreateTransactionException
                        ? "DB_TRANSACTION_START" : cause instanceof SSLHandshakeException ? "TLS_HANDSHAKE"
                        : cause instanceof HttpTimeoutException ? "UPSTREAM_TIMEOUT"
                        : cause instanceof ConnectException ? "CONNECTION_FAILURE"
                        : cause instanceof org.springframework.dao.DataAccessResourceFailureException ? "DB_UNAVAILABLE" : null;
            }
            if (cause.getCause() != null) todo.addFirst(cause.getCause());
            for (Throwable suppressed : cause.getSuppressed()) {
                if (todo.size() >= 8) break;
                todo.addLast(suppressed);
            }
        }
        if (!types.isEmpty()) builder.addKeyValue("exceptionType", types.getFirst()).addKeyValue("causeTypes", types);
        if (classification != null) builder.addKeyValue("causeCategory", classification);
        if (sqlState != null) builder.addKeyValue("sqlState", sqlState);
        var frames = new ArrayList<String>();
        for (StackTraceElement frame : failure.getStackTrace()) {
            if (frames.size() == 4) break;
            if (!frame.getClassName().startsWith("com.overload.") || !token(frame.getClassName())
                    || !token(frame.getMethodName())) continue;
            frames.add(frame.getClassName() + "." + frame.getMethodName() + ":" + frame.getLineNumber());
        }
        if (!frames.isEmpty()) builder.addKeyValue("frames", frames);
    }

    static void remember(Throwable failure) { RECORDED.set(new WeakReference<>(root(failure))); }

    static boolean recorded(Throwable failure) {
        var last = RECORDED.get();
        return last != null && last.get() == root(failure);
    }

    private static Throwable root(Throwable failure) {
        for (int depth = 0; depth < 16 && failure.getCause() != null; depth++) failure = failure.getCause();
        return failure;
    }

    public static String runId() { return UUID.randomUUID().toString(); }
}
