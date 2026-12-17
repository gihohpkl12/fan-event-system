package com.fanevent.consumer.scheduler;

import com.fanevent.consumer.service.StreamConsumerService;
import java.util.concurrent.*;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "event.reconcile-only", havingValue = "false", matchIfMissing = true)
@Profile("consumer")
@RequiredArgsConstructor
class WinnerStreamConsumerScheduler implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(WinnerStreamConsumerScheduler.class);
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private final StreamConsumerService consumerService;
    private int failures;

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        scheduler.execute(this::consume);
    }

    private void consume() {
        long delay = 0;
        try {
            consumerService.consume();
            failures = 0;
        } catch (RuntimeException error) {
            delay = Math.min(30000, 250L << Math.min(7, failures++));
            log.error("Consumer cycle failed. Retry in {} ms", delay, error);
        }
        if (!scheduler.isShutdown()) scheduler.schedule(this::consume, delay, TimeUnit.MILLISECONDS);
    }

    @Override
    public void close() {
        scheduler.shutdown();
        try {
            if (!scheduler.awaitTermination(10, TimeUnit.SECONDS)) scheduler.shutdownNow();
        } catch (InterruptedException interrupted) {
            scheduler.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
