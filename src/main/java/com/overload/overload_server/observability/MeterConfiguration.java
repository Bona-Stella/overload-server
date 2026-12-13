package com.overload.overload_server.observability;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.binder.MeterBinder;
import io.micrometer.core.instrument.config.MeterFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class MeterConfiguration {
    @Bean
    MeterFilter boundedHttpRoutes() {
        return MeterFilter.maximumAllowableTags("http.server.requests", "uri", 256, MeterFilter.deny());
    }

    @Bean
    MeterBinder operationalLogMeters() {
        return registry -> {
            FunctionCounter.builder("overload.logs.format.discarded", OperationalJson.OVERSIZE, value -> value.sum())
                    .tag("reason", "oversize").register(registry);
            FunctionCounter.builder("overload.logs.format.discarded", OperationalJson.ENCODING_FAILURE, value -> value.sum())
                    .tag("reason", "encoding").register(registry);
            FunctionCounter.builder("overload.logs.fields.filtered", OperationalJson.FILTERED_FIELDS, value -> value.sum())
                    .register(registry);
        };
    }
}
