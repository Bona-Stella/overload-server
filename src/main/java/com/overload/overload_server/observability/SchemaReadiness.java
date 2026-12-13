package com.overload.overload_server.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@Component
final class SchemaReadiness implements HealthIndicator {
    private static final long FRESHNESS = TimeUnit.SECONDS.toNanos(15);
    private static final long BUDGET = TimeUnit.SECONDS.toNanos(2);

    private final DataSource dataSource;
    private final Counter failures;
    private final boolean enabled;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("schema-readiness").factory());
    private boolean running;
    private boolean checking;
    private boolean ready;
    private long started;
    private long finished;

    SchemaReadiness(DataSource dataSource, MeterRegistry registry,
            @Value("${management.server.port:-1}") int port, @Value("${overload.observability.management-key:}") String key) {
        this.dataSource = dataSource;
        this.failures = registry.counter("overload.readiness.probe.failures");
        this.enabled = port >= 0 && key.matches("[0-9a-f]{64}");
    }

    @EventListener(ApplicationReadyEvent.class)
    synchronized void start() {
        running = enabled;
        refresh();
    }

    @Scheduled(fixedDelay = 5000)
    synchronized void refresh() {
        if (!running || checking) return;
        started = System.nanoTime();
        checking = true;
        executor.execute(this::probe);
    }

    private void probe() {
        boolean present = false;
        try (var connection = dataSource.getConnection();
             var statement = connection.prepareStatement("SELECT 1 FROM flyway_schema_history WHERE success LIMIT 1")) {
            statement.setQueryTimeout(1);
            try (var rows = statement.executeQuery()) {
                present = rows.next();
            }
        } catch (SQLException | RuntimeException ignored) {
            // Readiness details must never carry connection or database error text.
        } finally {
            synchronized (this) {
                finished = System.nanoTime();
                ready = present && finished - started <= BUDGET;
                if (!ready) failures.increment();
                checking = false;
            }
        }
    }

    @Override
    public synchronized Health health() {
        long now = System.nanoTime();
        return running && ready && now - finished < FRESHNESS && (!checking || now - started <= BUDGET)
                ? Health.up().build() : Health.down().build();
    }

    @PreDestroy
    synchronized void close() {
        running = false;
        executor.shutdownNow();
    }
}
