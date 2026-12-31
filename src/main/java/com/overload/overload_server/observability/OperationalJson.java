package com.overload.overload_server.observability;

import ch.qos.logback.classic.spi.ILoggingEvent;
import org.springframework.boot.logging.structured.StructuredLogFormatter;
import tools.jackson.databind.ObjectMapper;

import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;

/** Formats only the fields explicitly added at operational logging boundaries. */
public final class OperationalJson implements StructuredLogFormatter<ILoggingEvent> {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter UTC = new DateTimeFormatterBuilder().appendInstant(3).toFormatter();
    private static final int MAX_LINE = 4096;
    static final LongAdder OVERSIZE = new LongAdder();
    static final LongAdder ENCODING_FAILURE = new LongAdder();
    static final LongAdder FILTERED_FIELDS = new LongAdder();
    private static final Set<String> FIELDS = Set.of("category", "component", "event", "outcome", "requestId",
            "proxyRequestId", "jobRunId", "method", "route", "status", "durationMs", "startedAt", "dispatcher",
            "representative", "appVersion", "errorCode", "exceptionType", "causeTypes", "causeCategory",
            "sqlState", "frames", "diagnosticId", "clientOccurredAt", "clientBuildVersion", "clientReleaseId",
            "execution", "clientRequestId", "clientProxyRequestId", "clientStatus", "clientDurationMs", "count", "rollback", "consecutiveFailures",
            "lastSuccess", "writeResult", "providerStatus");
    private static final Set<String> CONTEXT = Set.of("environment", "buildVersion", "buildId", "releaseId", "instanceId");

    @Override
    public String format(ILoggingEvent log) {
        try {
            var fields = fields(log, FILTERED_FIELDS);
            String line = JSON.writeValueAsString(fields);
            if (line.length() <= MAX_LINE) return line + "\n";
            OVERSIZE.increment();
        } catch (RuntimeException ignored) {
            // An invalid diagnostic cannot affect the original request.
            ENCODING_FAILURE.increment();
        }
        return "";
    }

    /** The only content that may leave the server process: no message, no exception text, no unlisted field. */
    static Map<String, Object> fields(ILoggingEvent log, LongAdder filtered) {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("schemaVersion", 1);
        fields.put("timestamp", UTC.format(log.getInstant()));
        fields.put("level", log.getLevel().toString());
        fields.put("service", "overload-server");
        var properties = log.getLoggerContextVO().getPropertyMap();
        for (String name : CONTEXT) {
            String value = properties.get(name);
            if (OperationalLog.token(value)) fields.put(name, value);
        }
        if (log.getKeyValuePairs() != null) {
            log.getKeyValuePairs().forEach(pair -> {
                if (pair.value != null) {
                    if (FIELDS.contains(pair.key)) fields.put(pair.key, pair.value);
                    else filtered.increment();
                }
            });
        }
        if (!fields.containsKey("event")) {
            fields.put("event", "framework.warning");
            fields.put("category", "infrastructure");
            fields.put("component", "framework");
            if (OperationalLog.token(log.getLoggerName())) fields.put("logger", log.getLoggerName());
            var error = log.getThrowableProxy();
            if (error != null && OperationalLog.token(error.getClassName())) fields.put("exceptionType", error.getClassName());
            String id = log.getMDCPropertyMap().get("requestId");
            if (OperationalLog.id(id)) fields.put("requestId", id);
        }
        return fields;
    }
}
