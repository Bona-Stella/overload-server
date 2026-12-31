package com.overload.overload_server.observability;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Explicit operator command: sends one marked test error to GlitchTip. It does not open the database or a port. */
public final class GlitchTipTestError {
    static final String DSN = "OVERLOAD_GLITCHTIP_DSN";

    private GlitchTipTestError() { }

    public static void main(String[] args) throws InterruptedException {
        System.exit(run(System.getenv(), Path.of("/run/secrets", DSN), System.out));
    }

    /** 0 sent, 1 not delivered, 2 not configured. */
    static int run(Map<String, String> environment, Path secret, PrintStream out) throws InterruptedException {
        String dsn = environment.getOrDefault(DSN, "");
        try {
            if (dsn.isBlank()) dsn = Files.readString(secret);
        } catch (NoSuchFileException missing) {
            dsn = "";
        } catch (IOException unreadable) {
            out.println("NOT CONFIGURED: the " + DSN + " secret file cannot be read");
            return 2;
        }
        if (dsn.isBlank()) {
            out.println("NOT CONFIGURED: the " + DSN + " secret file is missing or empty");
            return 2;
        }
        var parsed = GlitchTip.connect(dsn);
        if (parsed.isEmpty()) {
            out.println("NOT CONFIGURED: " + DSN + " is malformed");
            return 2;
        }
        var fields = new LinkedHashMap<String, Object>();
        fields.put("timestamp", Instant.now().truncatedTo(ChronoUnit.MILLIS).toString());
        fields.put("level", "ERROR");
        fields.put("environment", environment.getOrDefault("OVERLOAD_OBSERVABILITY_ENVIRONMENT", "production"));
        String release = environment.get("OVERLOAD_OBSERVABILITY_RELEASEID");
        if (OperationalLog.token(release)) fields.put("releaseId", release);
        fields.put("component", "glitchtip");
        fields.put("event", "glitchtip.test_error");
        fields.put("errorCode", "TEST_ONLY");
        var here = new Throwable().getStackTrace()[0];
        fields.put("frames", List.of(here.getClassName() + "." + here.getMethodName() + ":" + here.getLineNumber()));
        var event = GlitchTip.event(fields);
        try (var glitchTip = parsed.get()) {
            int status = glitchTip.send(event);
            if (status >= 200 && status < 300) {
                out.println("SENT: glitchtip.test_error, event " + event.get("event_id"));
                return 0;
            }
            out.println("FAILED: GlitchTip answered HTTP " + status);
        } catch (IOException unreachable) {
            // The class is enough to tell a refused connection, a timeout and a TLS problem apart.
            out.println("FAILED: could not reach GlitchTip (" + unreachable.getClass().getSimpleName() + ")");
        }
        return 1;
    }
}
