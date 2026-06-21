package com.payinfo.sync.infrastructure.messaging.rocketmq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payinfo.sync.application.message.PaymentBillProcessMessage;
import com.payinfo.sync.application.port.outbound.PaymentBillProcessMessagePort;
import com.payinfo.sync.application.service.PaymentBillNotReadyException;
import com.payinfo.sync.application.service.PaymentBillOptimisticLockConflictException;
import com.payinfo.sync.application.service.PaymentBillProcessingService;
import com.payinfo.sync.application.tenant.TenantContext;
import com.payinfo.sync.domain.model.tenant.TenantId;
import com.payinfo.sync.infrastructure.config.PaymentBillProperties;
import org.apache.rocketmq.client.apis.ClientException;
import org.apache.rocketmq.client.apis.consumer.SimpleConsumer;
import org.apache.rocketmq.client.apis.message.MessageView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@Component
@ConditionalOnBean(SimpleConsumer.class)
public class RocketMqPaymentBillPopConsumer implements SmartLifecycle {

    private static final Logger LOGGER = LoggerFactory.getLogger(RocketMqPaymentBillPopConsumer.class);
    private static final Duration ERROR_SLEEP = Duration.ofSeconds(1);

    private final SimpleConsumer simpleConsumer;
    private final PaymentBillProcessMessagePort messagePort;
    private final PaymentBillProcessingService processingService;
    private final PaymentBillProperties properties;
    private final ObjectMapper objectMapper;
    private final AtomicBoolean running = new AtomicBoolean();
    private ExecutorService executorService;

    public RocketMqPaymentBillPopConsumer(
            SimpleConsumer simpleConsumer,
            PaymentBillProcessMessagePort messagePort,
            PaymentBillProcessingService processingService,
            PaymentBillProperties properties,
            ObjectMapper objectMapper
    ) {
        this.simpleConsumer = simpleConsumer;
        this.messagePort = messagePort;
        this.processingService = processingService;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        int workerThreads = Math.max(1, properties.getRocketmq().getWorkerThreads());
        executorService = Executors.newFixedThreadPool(workerThreads, new ConsumerThreadFactory());
        for (int i = 0; i < workerThreads; i++) {
            executorService.execute(this::consumeLoop);
        }
        LOGGER.info("RocketMQ payment bill Pop consumer started. workers={}, qosPrefetch=1", workerThreads);
    }

    @Override
    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        if (executorService != null) {
            executorService.shutdownNow();
            try {
                if (!executorService.awaitTermination(5, TimeUnit.SECONDS)) {
                    LOGGER.warn("RocketMQ payment bill Pop consumer workers did not stop within timeout.");
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public void stop(Runnable callback) {
        stop();
        callback.run();
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 100;
    }

    private void consumeLoop() {
        while (running.get() && !Thread.currentThread().isInterrupted()) {
            try {
                // Pop mode keeps receive batch at one to avoid local prefetch amplifying tenant hot spots.
                List<MessageView> messages = simpleConsumer.receive(
                        1,
                        properties.getRocketmq().getInvisibleDuration()
                );
                for (MessageView messageView : messages) {
                    handle(messageView);
                }
            } catch (ClientException ex) {
                LOGGER.warn("RocketMQ payment bill receive failed, will retry. message={}", ex.getMessage());
                sleepQuietly(ERROR_SLEEP);
            } catch (RuntimeException ex) {
                LOGGER.warn("RocketMQ payment bill consumer loop recovered from runtime error. message={}",
                        ex.getMessage(), ex);
                sleepQuietly(ERROR_SLEEP);
            }
        }
    }

    private void handle(MessageView messageView) {
        PaymentBillProcessMessage message = deserialize(messageView);
        if (message == null) {
            ack(messageView);
            return;
        }
        try (TenantContext.Scope ignored = TenantContext.bind(TenantId.of(message.tenantId()))) {
            processingService.process(message);
            ack(messageView);
        } catch (PaymentBillOptimisticLockConflictException ex) {
            Duration delay = retryDelay(message, messageView);
            // ACK the contended delivery and re-publish a delayed retry for a later CAS read-check-write pass.
            messagePort.publishDelayedRetry(message.nextAttempt(), delay);
            ack(messageView);
            LOGGER.info("Payment bill CAS conflict delayed retry scheduled. tenant={}, sourceAccount={}, channel={}, gatewayTradeNo={}, delay={}",
                    message.tenantId(), message.sourceAccount(), message.channel(), message.gatewayTradeNo(), delay);
        } catch (PaymentBillNotReadyException ex) {
            Duration delay = retryDelay(message, messageView);
            changeInvisibleDuration(messageView, delay);
        } catch (RuntimeException ex) {
            Duration delay = retryDelay(message, messageView);
            LOGGER.warn("Payment bill processing failed, message invisible duration extended. tenant={}, sourceAccount={}, channel={}, gatewayTradeNo={}, delay={}, error={}",
                    message.tenantId(), message.sourceAccount(), message.channel(), message.gatewayTradeNo(), delay, ex.getMessage(), ex);
            changeInvisibleDuration(messageView, delay);
        }
    }

    private PaymentBillProcessMessage deserialize(MessageView messageView) {
        byte[] body = bodyBytes(messageView);
        try {
            return objectMapper.readValue(body, PaymentBillProcessMessage.class);
        } catch (IOException ex) {
            LOGGER.error("Malformed RocketMQ payment bill message will be ACKed. messageId={}, body={}",
                    messageView.getMessageId(), new String(body, StandardCharsets.UTF_8), ex);
            return null;
        }
    }

    private static byte[] bodyBytes(MessageView messageView) {
        ByteBuffer buffer = messageView.getBody().asReadOnlyBuffer();
        byte[] body = new byte[buffer.remaining()];
        buffer.get(body);
        return body;
    }

    private Duration retryDelay(PaymentBillProcessMessage message, MessageView messageView) {
        int attempt = Math.max(Math.max(0, message.attempt()), Math.max(0, messageView.getDeliveryAttempt()));
        long seconds = 1L << Math.min(attempt, 10);
        Duration candidate = Duration.ofSeconds(Math.max(1L, seconds));
        Duration maxRetryDelay = properties.getRocketmq().getMaxRetryDelay();
        if (maxRetryDelay == null || maxRetryDelay.compareTo(Duration.ofSeconds(1)) < 0) {
            return candidate;
        }
        return candidate.compareTo(maxRetryDelay) > 0 ? maxRetryDelay : candidate;
    }

    private void ack(MessageView messageView) {
        try {
            simpleConsumer.ack(messageView);
        } catch (ClientException ex) {
            throw new IllegalStateException("RocketMQ payment bill message ACK failed.", ex);
        }
    }

    private void changeInvisibleDuration(MessageView messageView, Duration delay) {
        try {
            simpleConsumer.changeInvisibleDuration(messageView, delay);
        } catch (ClientException ex) {
            throw new IllegalStateException("RocketMQ payment bill invisible duration change failed.", ex);
        }
    }

    private static void sleepQuietly(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class ConsumerThreadFactory implements ThreadFactory {

        private final AtomicInteger sequence = new AtomicInteger();

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "payment-bill-pop-" + sequence.incrementAndGet());
            thread.setDaemon(false);
            return thread;
        }
    }
}
