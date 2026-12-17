package com.fanevent.redis;

import com.fanevent.recovery.service.WinnerPendingRecoveryService;
import com.fanevent.consumer.service.StreamReaderService;
import com.fanevent.reconciliation.service.WinnerReconciliationService;
import com.fanevent.consumer.repository.WinnerRepository;
import com.fanevent.consumer.service.BatchSaveService;
import io.lettuce.core.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static com.fanevent.redis.EventKeys.*;
import static com.fanevent.redis.LuaScripts.SELECT;
import static com.fanevent.redis.RedisStore.*;
import static com.fanevent.redis.RedisStore.Result.*;
import static org.junit.jupiter.api.Assertions.*;

@Tag("infra")
@org.springframework.test.context.ActiveProfiles("infra")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "event.claim-idle-ms=1")
class EventFlowTest {
    @Autowired RedisStore redis;
    @Autowired WinnerRepository db;
    @Autowired
    StreamReaderService reader;
    @Autowired WinnerPendingRecoveryService recovery;
    @Autowired RedisSessions sessions;
    @Autowired
    BatchSaveService writer;
    @Autowired WinnerReconciliationService reconciliation;
    @Autowired JdbcTemplate jdbc;
    private static final int CAPACITY = 10_000;
    private final long id = ThreadLocalRandom.current().nextLong(100000000000L, Long.MAX_VALUE);
    private boolean created;

    private void open() {
        assertTrue(db.ranks(id).isEmpty());
        jdbc.update("INSERT INTO fan_event(event_id, capacity, name, starts_at, ends_at) "
                + "VALUES (?, ?, 'test', now(), now() + interval '1 hour')", id, CAPACITY);
        created = true;
        redis.open(id, CAPACITY, 0, Long.MAX_VALUE);
    }

    @BeforeEach void isolatedStream() {
        assertTrue(STREAM.startsWith("winner:test:"));
        redis.initializeStream();
    }

    @AfterEach void cleanup() {
        if (!STREAM.startsWith("winner:test:")) return;
        sessions.use(c -> c.del(STREAM, STREAM + ":group", DUE));
        if (!created) return;
        deleteEvent(id);
        jdbc.update("DELETE FROM event_winner WHERE event_id=?", id);
        jdbc.update("DELETE FROM fan_event WHERE event_id=?", id);
    }

    private void deleteEvent(long eventId) {
        var k = keys(eventId);
        sessions.use(c -> c.del(k[0], k[1], k[3], k[4]));
    }

    @Test void mixedEventsAndReplay() {
        open();
        long second = id - 1;
        jdbc.update("INSERT INTO fan_event(event_id, capacity, name, starts_at, ends_at) "
                + "VALUES (?, 1, 'other', now(), now() + interval '1 hour')", second);
        try {
            redis.open(second, 1, 0, Long.MAX_VALUE);
            assertEquals(NEW_WINNER, redis.select(id, 7));
            assertEquals(NEW_WINNER, redis.select(second, 7));
            assertEquals(2, reader.readAndProcess());
            assertEquals(Map.of(7L, 1), db.ranks(id));
            assertEquals(Map.of(7L, 1), db.ranks(second));
            assertEquals(NEW_WINNER, redis.select(id, 8));
            assertEquals(0, reconciliation.reconcile(second));
            assertEquals(1, reader.readAndProcess());
            assertEquals(0, pending());
        } finally {
            deleteEvent(second);
            jdbc.update("DELETE FROM event_winner WHERE event_id=?", second);
            jdbc.update("DELETE FROM fan_event WHERE event_id=?", second);
        }
    }

    @Test void duplicatesAndLostResponse() throws Exception {
        assertThrows(RedisCommandExecutionException.class, () -> redis.open(id, 0, 0, Long.MAX_VALUE));
        open();
        assertThrows(RedisCommandExecutionException.class, () -> redis.open(id, CAPACITY, 0, Long.MAX_VALUE));
        var pool = Executors.newFixedThreadPool(10);
        try {
            List<Callable<Result>> calls = Collections.nCopies(100, () -> redis.select(id, Long.MAX_VALUE));
            var results = pool.invokeAll(calls);
            int fresh = 0;
            for (var future : results) {
                if (future.get() == NEW_WINNER) fresh++;
                else assertEquals(EXISTING_WINNER, future.get());
            }
            assertEquals(1, fresh);
        } finally { pool.shutdownNow(); }
        assertEquals(Map.of(Long.MAX_VALUE, 1), redis.snapshot(id));
        assertEquals(1, reader.readAndProcess());
        redis.finish(id);
        assertEquals(CLOSED, redis.select(id, 2));
        assertEquals(EXISTING_WINNER, redis.select(id, Long.MAX_VALUE));
        assertEquals(0, reconciliation.reconcile(id));
        jdbc.update("DELETE FROM event_winner WHERE event_id=?", id);
        assertEquals(1, reconciliation.reconcile(id));
    }

    @Test void smallCapacityAndTimeWindows() {
        redis.open(id, 2, 0, Long.MAX_VALUE);
        created = true;
        assertEquals(NEW_WINNER, redis.select(id, 1));
        assertEquals(NEW_WINNER, redis.select(id, 2));
        assertEquals(SOLD_OUT, redis.select(id, 3));
        assertEquals("SEALED", redis.phase(id));
    }

    @Test void expiredEventRejectsSelection() {
        redis.open(id, 2, 0, 1);
        created = true;
        assertEquals(CLOSED, redis.select(id, 1));
        assertTrue(redis.snapshot(id).isEmpty());
    }

    @Test void exactBoundary() {
        open();
        sessions.use(c -> {
            String sha = c.scriptLoad(SELECT);
            var async = c.getStatefulConnection().async();
            for (int first = 1; first < CAPACITY; first += 100) {
                List<RedisFuture<List<Object>>> replies = new ArrayList<>();
                for (int user = first; user < Math.min(first + 100, CAPACITY); user++) {
                    replies.add(async.evalsha(sha, ScriptOutputType.MULTI, keys(id),
                            Integer.toString(user), Long.toString(id)));
                }
                for (int i = 0; i < replies.size(); i++)
                    assertEquals(List.of("NEW_WINNER", Integer.toString(first+i)),
                            replies.get(i).toCompletableFuture().orTimeout(10, TimeUnit.SECONDS).join());
            }
            return null;
        });
        assertEquals(NEW_WINNER, redis.select(id, 10000));
        assertEquals(SOLD_OUT, redis.select(id, 10001));
        assertEquals(EXISTING_WINNER, redis.select(id, 1));
        assertEquals("SEALED", redis.phase(id));
        assertEquals(10000, redis.snapshot(id).get(10000L));
        for (int batch = 0; batch < 100; batch++) assertEquals(100, reader.readAndProcess());
        assertEquals(0, reconciliation.reconcile(id));
    }

    @Test void commitBeforeAckAndConflict() {
        open();
        assertEquals(NEW_WINNER, redis.select(id, 5));
        sessions.use(c -> c.xreadgroup(Consumer.from(GROUP,"interrupted"),
                XReadArgs.StreamOffset.lastConsumed(STREAM)));
        writer.save(id, Map.of(5L,1));
        recovery.poll();
        assertEquals(0L, pending());
        assertThrows(RuntimeException.class, () -> writer.save(id, Map.of(5L,3, 6L,2)));
        assertEquals(Map.of(5L,1), db.ranks(id));
        sessions.use(c -> c.xadd(STREAM,Map.of("eventId",Long.toString(id),"userId","6","rank","1")));
        assertThrows(IllegalStateException.class, () -> reader.readAndProcess());
        assertEquals(1L, pending());
        assertEquals(Map.of(5L,1), db.ranks(id));
    }

    private long pending() {
        return sessions.use(c -> c.xpending(STREAM, GROUP).getCount());
    }

    @Test void streamErrorCompensatesAndStops() {
        open();
        sessions.use(c -> {
            String max = "18446744073709551615-18446744073709551615";
            c.xadd(STREAM, new XAddArgs().id(max), Map.of("fixture","1"));
            c.xdel(STREAM, max);
            return null;
        });
        assertEquals(UNSAFE, redis.select(id, 4));
        assertTrue(redis.snapshot(id).isEmpty());
        assertEquals(UNSAFE, redis.select(id, 5));
    }
}
