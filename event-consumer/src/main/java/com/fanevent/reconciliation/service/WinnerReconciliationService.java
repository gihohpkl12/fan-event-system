package com.fanevent.reconciliation.service;

import com.fanevent.consumer.repository.WinnerStreamRepository;
import com.fanevent.redis.RedisStore;
import com.fanevent.consumer.repository.WinnerRepository;
import com.fanevent.consumer.service.BatchSaveService;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/** 선발 종료 후 Redis와 DB의 당첨자 및 순번을 대조하고 DB에 누락된 당첨자를 저장한다. */
@Service
@Profile("!event-open")
@RequiredArgsConstructor
public class WinnerReconciliationService {
    private final RedisStore redis;
    private final WinnerStreamRepository streamRepository;
    private final WinnerRepository winners;
    private final BatchSaveService writer;

    public int reconcile(long id) {
        String phase = redis.phase(id);
        if (!Set.of("SEALED","CLOSED").contains(phase)) {
            throw new IllegalStateException("Selection still open or unsafe");
        }

        requireDrained(id);
        var rows = redis.snapshot(id);
        if ("SEALED".equals(phase) && rows.size() != redis.capacity(id)) {
            throw new IllegalStateException("Incomplete sealed event");
        }

        var existing = winners.ranks(id);
        if (!rows.entrySet().containsAll(existing.entrySet())) {
            throw new IllegalStateException("Database conflicts with snapshot");
        }

        Map<Long, Integer> missing = new TreeMap<>(rows);
        missing.keySet().removeAll(existing.keySet());
        writer.save(id, missing);
        if (!winners.ranks(id).equals(rows) || !phase.equals(redis.phase(id))) {
            throw new IllegalStateException("Reconciliation failed");
        }

        requireDrained(id);

        return missing.size();
    }

    private void requireDrained(long id) {
        if (!streamRepository.drained(id)) throw new IllegalStateException("Stream not drained");
    }
}
