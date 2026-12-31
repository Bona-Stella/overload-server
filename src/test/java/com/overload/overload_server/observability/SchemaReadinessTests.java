package com.overload.overload_server.observability;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Status;

import javax.sql.DataSource;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SchemaReadinessTests {
    private static final String KEY = "a".repeat(64);

    @Test
    void keepsCheckingWithoutTheSharedJobSchedulerEvenAfterAnUnexpectedError() throws Exception {
        var history = new AtomicReference<BooleanSupplier>(() -> true);
        var dataSource = mock(DataSource.class, RETURNS_DEEP_STUBS);
        when(dataSource.getConnection().prepareStatement(anyString()).executeQuery().next())
                .thenAnswer(call -> history.get().getAsBoolean());
        var readiness = new SchemaReadiness(dataSource, new SimpleMeterRegistry(), 0, KEY, 5);
        try {
            assertThat(readiness.health().getStatus()).isEqualTo(Status.DOWN);
            readiness.start();
            await(readiness, Status.UP);
            history.set(() -> { throw new LinkageError("fixture"); });
            await(readiness, Status.DOWN);
            history.set(() -> true);
            await(readiness, Status.UP);
        } finally {
            readiness.close();
        }
        assertThat(readiness.health().getStatus()).isEqualTo(Status.DOWN);
    }

    private static void await(SchemaReadiness readiness, Status expected) throws InterruptedException {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (!readiness.health().getStatus().equals(expected) && System.nanoTime() < deadline) Thread.sleep(5);
        assertThat(readiness.health().getStatus()).isEqualTo(expected);
    }
}
