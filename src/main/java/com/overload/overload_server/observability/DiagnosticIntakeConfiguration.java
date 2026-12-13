package com.overload.overload_server.observability;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.session.web.http.SessionRepositoryFilter;

import java.time.Clock;
import java.util.Arrays;
import java.util.stream.Collectors;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class DiagnosticIntakeConfiguration {
    @Bean
    FilterRegistrationBean<Filter> diagnosticIntakeFilter(
            @Value("${overload.diagnostics.enabled:false}") boolean enabled,
            @Value("${overload.diagnostics.origins:}") String configuredOrigins, MeterRegistry registry) {
        var origins = Arrays.stream(configuredOrigins.split(",")).map(String::trim)
                .filter(value -> value.matches("https?://[a-zA-Z0-9.-]+(?::[0-9]{1,5})?"))
                .collect(Collectors.toUnmodifiableSet());
        var intake = new ClientDiagnostics(enabled, origins, Clock.systemUTC(), registry);
        var registration = new FilterRegistrationBean<Filter>((incoming, outgoing, chain) -> {
            var request = (HttpServletRequest) incoming;
            var response = (HttpServletResponse) outgoing;
            if (request.getRequestURI().equals(request.getContextPath() + ClientDiagnostics.PATH)) {
                intake.receive(request, response);
            } else {
                response.setStatus(404);
            }
        });
        registration.addUrlPatterns(ClientDiagnostics.PATH);
        registration.setDispatcherTypes(DispatcherType.REQUEST);
        registration.setOrder(SessionRepositoryFilter.DEFAULT_ORDER - 1);
        return registration;
    }
}
