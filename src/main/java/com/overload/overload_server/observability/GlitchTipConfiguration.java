package com.overload.overload_server.observability;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.slf4j.event.Level;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

@Configuration(proxyBeanMethods = false)
class GlitchTipConfiguration {
    @Bean
    ApplicationListener<ApplicationStartedEvent> malformedGlitchTipDsn(@Value("${overload.observability.glitchtip-dsn:}") String dsn) {
        return started -> {
            if (dsn.isBlank()) return;
            var parsed = GlitchTip.connect(dsn);
            parsed.ifPresent(GlitchTip::close);
            if (parsed.isEmpty()) OperationalLog.event(Level.WARN, "infrastructure", "glitchtip",
                    "glitchtip.configuration.invalid", "DISABLED").log("GlitchTip is off");
        };
    }

    @Bean
    MeterBinder glitchTipMeters() {
        return registry -> Map.of("sent", GlitchTipAppender.SENT, "failed", GlitchTipAppender.FAILED,
                "dropped", GlitchTipAppender.DROPPED).forEach((result, count) ->
                FunctionCounter.builder("overload.glitchtip.events", count, value -> value.sum())
                        .tag("result", result).register(registry));
    }
}
