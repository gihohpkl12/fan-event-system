package com.fanevent.consumer.service;

import com.fanevent.consumer.repository.WinnerStreamRepository;
import com.fanevent.reconciliation.service.WinnerReconciliationService;
import com.fanevent.recovery.service.WinnerPendingRecoveryService;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/** 이벤트 상태에 따라 신규 메시지 처리, 미처리 메시지 복구, 최종 정합성 검증을 조율한다. */
@Service
@Profile("consumer")
@RequiredArgsConstructor
@Slf4j
public class StreamConsumerService {

    private final StreamReaderService reader;
    private final WinnerPendingRecoveryService recovery;
    private final WinnerStreamRepository streamRepository;
    private final WinnerReconciliationService reconciliation;
    private long nextCheck = System.nanoTime();

    public void consume() {
        try {
            reader.readAndProcess();
        } finally {
            try {
                recovery.poll();
            } finally {
                reconcileDueEvents();
            }
        }
    }

    private void reconcileDueEvents() {
        if (System.nanoTime() - nextCheck < 0) return;
        nextCheck = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        for (String value : streamRepository.dueEvents()) {
            try {
                long id = Long.parseLong(value);
                if (!streamRepository.drained(id)) continue;
                int restored = reconciliation.reconcile(id);
                streamRepository.reconciled(id);
                log.info("Event {} reconciled, restored {} winners", id, restored);
            } catch (RuntimeException error) {
                log.error("Reconciliation failed for event {}", value, error);
            }
        }
    }
}
