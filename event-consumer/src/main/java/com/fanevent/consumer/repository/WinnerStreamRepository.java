package com.fanevent.consumer.repository;

import com.fanevent.redis.RedisSessions;
import io.lettuce.core.Consumer;
import io.lettuce.core.StreamMessage;
import io.lettuce.core.XAutoClaimArgs;
import io.lettuce.core.XReadArgs;
import io.lettuce.core.models.stream.ClaimedMessages;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;
import com.fanevent.redis.EventKeys;
import io.lettuce.core.ScriptOutputType;
import static com.fanevent.redis.EventKeys.STREAM;

@Repository
@Profile("!event-open")
public class WinnerStreamRepository {
    public static final String GROUP = EventKeys.GROUP;

    private final RedisSessions redis;
    private final Consumer<String> consumer = Consumer.from(GROUP, UUID.randomUUID().toString());
    private final int batchSize;
    private final long waitNanos;

    WinnerStreamRepository(RedisSessions redis, @Value("${event.batch-size:100}") int batchSize,
                 @Value("${event.batch-wait-ms:50}") long waitMs) {
        if (batchSize < 1 || batchSize > 10000 || waitMs < 1)
            throw new IllegalArgumentException("Invalid consumer batch settings");
        this.redis = redis;
        this.batchSize = batchSize;
        this.waitNanos = TimeUnit.MILLISECONDS.toNanos(waitMs);
    }

    public List<StreamMessage<String, String>> read() {
        return redis.use(c -> {
            var offset = XReadArgs.StreamOffset.lastConsumed(STREAM);
            var batch = new ArrayList<>(c.xreadgroup(consumer, XReadArgs.Builder.block(250).count(batchSize), offset));
            if (batch.isEmpty()) return batch;
            long deadline = System.nanoTime() + waitNanos;
            while (batch.size() < batchSize) {
                long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (remaining < 1) break;
                var args = XReadArgs.Builder.block(Math.min(250, remaining)).count(batchSize - batch.size());
                batch.addAll(c.xreadgroup(consumer, args, offset));
            }
            return batch;
        });
    }

    public ClaimedMessages<String, String> claim(long idleMs, String cursor) {
        var args = new XAutoClaimArgs<String>().consumer(consumer)
                .minIdleTime(idleMs).count(batchSize).startId(cursor);
        return redis.use(c -> c.xautoclaim(STREAM, args));
    }

    public boolean matchesReceipts(long id, List<StreamMessage<String, String>> messages) {
        String[] fields = messages.stream().map(m -> "pending:" + m.getId()).toArray(String[]::new);
        var receipts = redis.use(c -> c.hmget(EventKeys.keys(id)[4], fields));
        for (int i = 0; i < messages.size(); i++) {
            var body = messages.get(i).getBody();
            String expected = body.get("userId") + ":" + body.get("rank");
            if (!expected.equals(receipts.get(i).getValueOrElse(null))) return false;
        }
        return true;
    }

    private static final String ACK = """
            local count = 0
            for i = 2, #ARGV do
                local field = 'pending:' .. ARGV[i]
                if redis.call('HEXISTS', KEYS[2], field) == 1
                    and redis.call('XACK', KEYS[1], ARGV[1], ARGV[i]) == 1 then
                    redis.call('HINCRBY', KEYS[2], 'acked', 1)
                    redis.call('HDEL', KEYS[2], field)
                    count = count + 1
                end
            end
            return count
            """;

    public void acknowledge(long id, List<StreamMessage<String, String>> messages) {
        var args = new ArrayList<String>();
        args.add(GROUP);
        messages.forEach(m -> args.add(m.getId()));
        long count = redis.use(c -> c.eval(ACK, ScriptOutputType.INTEGER,
                new String[]{STREAM, EventKeys.keys(id)[4]}, args.toArray(String[]::new)));
        if (count != messages.size()) throw new IllegalStateException("Incomplete ACK for event " + id);
    }

    public boolean drained(long id) {
        return redis.use(c -> {
            var keys = EventKeys.keys(id);
            var counts = c.hmget(keys[4], "published", "acked");
            long published = Long.parseLong(counts.get(0).getValue());
            return published == Long.parseLong(counts.get(1).getValue()) && published == c.hlen(keys[1]);
        });
    }

    private static final String DUE_EVENTS = """
            local t = redis.call('TIME')
            local now = t[1] * 1000 + math.floor(t[2] / 1000)
            local ids = redis.call('ZRANGEBYSCORE', KEYS[1], '-inf', now, 'LIMIT', 0, 16)
            for _, id in ipairs(ids) do redis.call('ZADD', KEYS[1], now + 5000, id) end
            return ids
            """;

    public List<String> dueEvents() {
        return redis.use(c -> c.eval(DUE_EVENTS, ScriptOutputType.MULTI, new String[]{EventKeys.DUE}));
    }

    public void reconciled(long id) {
        redis.use(c -> c.zrem(EventKeys.DUE, Long.toString(id)));
    }
}
