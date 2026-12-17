package com.fanevent.recovery.service;

import com.fanevent.consumer.service.MessageProcessorService;
import com.fanevent.consumer.repository.WinnerStreamRepository;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/** 오랫동안 처리되지 않은 Redis Stream 메시지를 회수해 다시 처리한다. */
@Service
@Profile("!event-open")
public class WinnerPendingRecoveryService {
    private final WinnerStreamRepository stream;
    private final MessageProcessorService processor;
    private final long idleMs;
    private final long interval;
    private String cursor = "0-0";
    private long nextScan = System.nanoTime();

    WinnerPendingRecoveryService(WinnerStreamRepository stream, MessageProcessorService processor,
                    @Value("${event.claim-idle-ms:30000}") long idleMs,
                    @Value("${event.claim-interval-ms:5000}") long intervalMs) {
        if (idleMs < 1 || intervalMs < 1) throw new IllegalArgumentException("Invalid recovery timing");
        this.stream = stream;
        this.processor = processor;
        this.idleMs = idleMs;
        this.interval = TimeUnit.MILLISECONDS.toNanos(intervalMs);
    }

    public void poll() {
        if ("0-0".equals(cursor) && System.nanoTime() - nextScan < 0) return;
        var page = stream.claim(idleMs, cursor);
        cursor = page.getId();
        if ("0-0".equals(cursor)) nextScan = System.nanoTime() + interval;
        processor.process(page.getMessages());
    }
}
