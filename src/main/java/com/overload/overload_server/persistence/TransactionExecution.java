package com.overload.overload_server.persistence;

import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.slf4j.event.Level;
import com.overload.overload_server.observability.OperationalLog;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.function.Function;

/** Executes an existing template without losing an application failure if rollback also fails. */
public final class TransactionExecution {
    private TransactionExecution() { }

    public static <T> T observe(String component, String operation, TransactionTemplate template, Supplier<T> action) {
        return observe(component, operation, template, action, unused -> "COMPLETED");
    }

    public static <T> T observe(String component, String operation, TransactionTemplate template, Supplier<T> action,
            Function<T, String> resultKind) {
        return execute(template, () -> {
            var result = new AtomicReference<T>();
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCompletion(int status) {
                        String outcome = switch (status) {
                            case STATUS_COMMITTED -> "COMMITTED";
                            case STATUS_ROLLED_BACK -> "ROLLED_BACK";
                            default -> "UNKNOWN";
                        };
                        var event = OperationalLog.event(status == STATUS_UNKNOWN ? Level.WARN : Level.INFO, "application", component,
                                operation + ".transaction.completed", outcome);
                        if (status == STATUS_COMMITTED && result.get() != null) {
                            event.addKeyValue("writeResult", resultKind.apply(result.get()));
                        }
                        event.log("Write transaction completed");
                    }
                });
            }
            T value = action.get();
            result.set(value);
            return value;
        });
    }

    public static <T> T execute(TransactionTemplate template, Supplier<T> action) {
        var original = new AtomicReference<RuntimeException>();
        try {
            return template.execute(status -> {
                try { return action.get(); }
                catch (RuntimeException failure) { original.set(failure); throw failure; }
            });
        } catch (RuntimeException failure) {
            if (original.get() != null && original.get() != failure) failure.addSuppressed(original.get());
            throw failure;
        }
    }
}
