package com.fanevent.consumer.service;

import com.fanevent.consumer.repository.WinnerStreamRepository;
import com.fanevent.redis.RedisStore;
import io.lettuce.core.StreamMessage;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.TreeMap;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/** 당첨 메시지를 검증하고 DB 커밋이 완료되면 Redis Stream에 처리 완료를 알린다. */
@Service
@Profile("!event-open")
@RequiredArgsConstructor
public class MessageProcessorService {
    private final WinnerStreamRepository stream;
    private final RedisStore redis;
    private final BatchSaveService batchSaveService;
    private final MeterRegistry meters;

    @jakarta.annotation.PostConstruct
    void registerTimers() {
        meters.timer("event.consumer.batch");
        meters.timer("event.consumer.commit");
    }

    public void process(List<StreamMessage<String, String>> messages) {
        Map<Long, List<StreamMessage<String, String>>> batches = new TreeMap<>();
        RuntimeException failure = null;
        for (var message : messages) {
            try {
                long eventId = Long.parseLong(message.getBody().get("eventId"));
                if (eventId <= 0) throw new IllegalArgumentException("Invalid event ID");
                batches.computeIfAbsent(eventId, ignored -> new ArrayList<>()).add(message);
            } catch (RuntimeException error) {
                failure = new IllegalStateException("Invalid stream entry " + message.getId(), error);
            }
        }
        for (var batch : batches.entrySet()) {
            try {
                persist(batch.getKey(), batch.getValue());
            } catch (RuntimeException error) {
                if (failure == null) failure = error;
                else failure.addSuppressed(error);
            }
        }
        if (failure != null) throw failure;
    }

    private void persist(long id, List<StreamMessage<String, String>> messages) {
        if ("UNSAFE".equals(redis.phase(id))) {
            // Keep these receipts pending for recovery without backing off unrelated events.
            meters.counter("event.consumer.unsafe.deferred").increment(messages.size());
            return;
        }
        if (!stream.matchesReceipts(id, messages))
            throw new IllegalStateException("Unknown or conflicting stream entry for event " + id);
        Map<Long, Integer> rows = new TreeMap<>();
        for (var message : messages) {
            var body = message.getBody();
            long user = Long.parseLong(body.get("userId"));
            int rank = Integer.parseInt(body.get("rank"));
            if (user <= 0 || rank < 1 || rows.put(user, rank) != null)
                throw new IllegalStateException("Stream conflict: " + message.getId());
        }
        long start = System.nanoTime();
        var inserted = batchSaveService.save(id, rows);
        long committed = System.currentTimeMillis();
        meters.timer("event.consumer.batch").record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
        for (var message : messages) {
            if (!inserted.contains(Long.parseLong(message.getBody().get("userId")))) continue;
            long age = committed - Long.parseLong(message.getId().split("-", 2)[0]);
            if (age >= 0) meters.timer("event.consumer.commit").record(age, TimeUnit.MILLISECONDS);
            else meters.counter("event.consumer.clock.skew").increment();
        }
        stream.acknowledge(id, messages);
    }
}
