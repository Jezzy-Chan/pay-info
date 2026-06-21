package com.payinfo.sync.infrastructure.resilience;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

@Component
public class RetryExecutor {

    private static final Logger LOGGER = LoggerFactory.getLogger(RetryExecutor.class);

    /**
     * Executes a retryable operation and invokes a recovery handler only after bounded attempts are exhausted.
     *
     * @param operationName safe operation name for logs
     * @param maxAttempts maximum attempts
     * @param backoff delay between attempts
     * @param retryable predicate deciding whether an exception is retryable
     * @param operation operation supplier
     * @param recovery recovery function that receives the last exception
     * @param <T> result type
     * @return operation or recovery result
     */
    public <T> T execute(
            String operationName,
            int maxAttempts,
            Duration backoff,
            Predicate<RuntimeException> retryable,
            Supplier<T> operation,
            Function<RuntimeException, T> recovery
    ) {
        Objects.requireNonNull(operationName, "operationName");
        Objects.requireNonNull(backoff, "backoff");
        Objects.requireNonNull(retryable, "retryable");
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(recovery, "recovery");
        int attempts = Math.max(1, maxAttempts);
        RuntimeException lastException = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                return operation.get();
            } catch (RuntimeException ex) {
                lastException = ex;
                if (!retryable.test(ex) || attempt == attempts) {
                    break;
                }
                sleep(operationName, backoff, attempt);
            }
        }
        LOGGER.warn("Operation {} failed after {} attempt(s), invoking recovery handler. reason={}",
                operationName, attempts, lastException == null ? "unknown" : lastException.getClass().getSimpleName());
        return recovery.apply(lastException);
    }

    private static void sleep(String operationName, Duration backoff, int attempt) {
        try {
            Thread.sleep(backoff.toMillis());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Retry interrupted for operation " + operationName + " at attempt " + attempt, ex);
        }
    }
}
