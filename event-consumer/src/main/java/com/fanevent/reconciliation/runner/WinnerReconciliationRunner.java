package com.fanevent.reconciliation.runner;

import com.fanevent.reconciliation.service.WinnerReconciliationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("consumer")
@ConditionalOnProperty(name = "event.reconcile-only", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
class WinnerReconciliationRunner implements ApplicationRunner {
    private final WinnerReconciliationService reconciliation;
    @Value("${event.reconcile-id}")
    private final long eventId;

    @Override
    public void run(ApplicationArguments args) {
        log.info("Restored rows: {}", reconciliation.reconcile(eventId));
    }
}
