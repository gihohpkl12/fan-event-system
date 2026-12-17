package com.fanevent.consumer.service;

import com.fanevent.consumer.entity.Winner;
import com.fanevent.consumer.repository.WinnerBatchRepository;
import com.fanevent.consumer.repository.WinnerRepository;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 당첨자를 한 트랜잭션에서 일괄 저장하고 저장된 당첨 순번을 검증한다. */
@Service
@Profile("!event-open")
@RequiredArgsConstructor
public class BatchSaveService {
    private final WinnerBatchRepository batchRepository;
    private final WinnerRepository winners;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public java.util.Set<Long> save(long eventId, Map<Long, Integer> rows) {
        if (rows.isEmpty()) return java.util.Set.of();
        var inserted = batchRepository.insert(eventId, rows);
        var stored = winners.findAllById_EventIdAndId_UserIdIn(eventId, rows.keySet());
        if (stored.size() != rows.size()) throw new IllegalStateException("Missing winners");
        for (Winner winner : stored) {
            if (!Objects.equals(rows.get(winner.userId()), winner.acceptedOrder()))
                throw new IllegalStateException("Conflicting winner rank");
        }
        return inserted;
    }
}
