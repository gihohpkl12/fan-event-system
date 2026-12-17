package com.fanevent.redis;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import io.lettuce.core.RedisNoScriptException;
import io.lettuce.core.ScriptOutputType;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import java.util.*;

import static com.fanevent.redis.EventKeys.keys;
import static com.fanevent.redis.LuaScripts.*;

@Component
public class RedisStore {

    private final RedisSessions sessions;
    private final MeterRegistry meters;
    private final boolean waitAofEnabled;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(RedisStore.class);
    private boolean redisKill;
    private long redisKillUserId;

    @Autowired
    void configureRedisKill(Environment environment,
                            @Value("${redis-kill:false}") boolean enabled,
                            @Value("${redis-kill-user-id:1}") long targetUserId) {
        redisKillUserId = targetUserId;
        redisKill = enabled && environment.acceptsProfiles(Profiles.of("local & redis-drill"));
    }

    public RedisStore(RedisSessions sessions, MeterRegistry meters,
                      @Value("${event.waitaof.enabled:true}") boolean waitAofEnabled) {
        this.sessions = sessions;
        this.meters = meters;
        this.waitAofEnabled = waitAofEnabled;
    }

    @jakarta.annotation.PostConstruct
    public void initializeStream() {
        meters.timer("event.redis.lua");
        meters.gauge("event.redis.waitaof.enabled", this, store -> store.waitAofEnabled ? 1 : 0);
        for (String outcome : List.of("confirmed", "unknown", "error")) {
            meters.timer("event.redis.waitaof", "outcome", outcome);
        }
        sessions.use(c -> c.eval(INITIALIZE, ScriptOutputType.VALUE,
                new String[]{EventKeys.STREAM, EventKeys.STREAM + ":group"}, EventKeys.GROUP));
    }

    public enum Result { NEW_WINNER, EXISTING_WINNER, SOLD_OUT, NOT_OPEN, CLOSED, UNSAFE, UNKNOWN }

    public void open(long id, int capacity, long startsAt, long endsAt) {
        sessions.use(c -> {
            c.eval(OPEN, ScriptOutputType.VALUE, keys(id), Integer.toString(capacity),
                    Long.toString(startsAt), Long.toString(endsAt), Long.toString(id));
            if (waitAofEnabled && !sessions.durable(c)) throw new IllegalStateException("Open durability unknown");
            return null;
        });
    }

    public String phase(long id) {
        return sessions.use(c -> c.eval(CHECK, ScriptOutputType.VALUE, keys(id)));
    }

    public void finish(long id) {
        sessions.use(c -> {
            c.eval(TRANSITION, ScriptOutputType.VALUE, keys(id), "CLOSED", Long.toString(id));
            if (waitAofEnabled && !sessions.durable(c)) throw new IllegalStateException("Close durability unknown");
            return null;
        });
    }

    public Result select(long id, long userId) {
        return sessions.use(c -> {
            String[] keys = keys(id);
            String[] args = redisKill && userId == redisKillUserId
                    ? new String[]{Long.toString(userId), Long.toString(id), "include-run-id"}
                    : new String[]{Long.toString(userId), Long.toString(id)};
            List<Object> reply;
            long start = System.nanoTime();
            try {
                reply = c.evalsha(SELECT_SHA, ScriptOutputType.MULTI, keys, args);
            } catch (RedisNoScriptException notLoaded) {
                reply = c.eval(SELECT, ScriptOutputType.MULTI, keys, args);
            } finally {
                meters.timer("event.redis.lua").record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
            }

            Result result = Result.valueOf((String) reply.get(0));
            if (redisKill && userId == redisKillUserId && result == Result.NEW_WINNER) {
                try {
                    sessions.shutdownIfSamePrimary((String) reply.get(reply.size() - 1));
                } catch (java.util.concurrent.RejectedExecutionException rejected) {
                    log.warn("Redis drill rejected event={} user={}", id, userId, rejected);
                }
            }

            if (result != Result.NEW_WINNER) {
                return result;
            }

            boolean full = reply.size() >= 4 && "FULL".equals(reply.get(2));
            if (full) {
                long elapsed = ((Number) reply.get(3)).longValue();
                meters.timer("event.fill").record(elapsed, TimeUnit.MILLISECONDS);
                org.slf4j.LoggerFactory.getLogger(RedisStore.class).info("event={} fillMs={}", id, elapsed);
            }

            if (waitAofEnabled) {
                start = System.nanoTime();
                String outcome = "error";
                try {
                    boolean confirmed = sessions.durable(c);
                    outcome = confirmed ? "confirmed" : "unknown";
                    if (!confirmed) return Result.UNKNOWN;
                } finally {
                    meters.timer("event.redis.waitaof", "outcome", outcome)
                            .record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
                }
            } else {
                meters.counter("event.redis.waitaof.skipped").increment();
            }
            if (full) {
                c.eval(TRANSITION, ScriptOutputType.VALUE, keys, "SEALED", Long.toString(id));
            }
            return result;
        });
    }

    public int capacity(long id) {
        String value = sessions.use(c -> c.hget(keys(id)[4], "capacity"));
        int capacity = Integer.parseInt(value);
        if (capacity < 1) throw new IllegalStateException("Invalid event capacity");
        return capacity;
    }

    public Map<Long, Integer> snapshot(long id) {
        return sessions.use(c -> {
            var keys = keys(id);
            Map<Long, Integer> rows = new HashMap<>();
            c.hgetall(keys[1]).forEach((user, rank) -> rows.put(Long.valueOf(user), Integer.valueOf(rank)));
            int n = rows.size();
            int capacity = Integer.parseInt(c.hget(keys[4], "capacity"));
            if (capacity < 1 || n > capacity || !Integer.toString(capacity - n).equals(c.get(keys[0]))
                    || new HashSet<>(rows.values()).size() != n
                    || rows.values().stream().anyMatch(r -> r < 1 || r > n))
                throw new IllegalStateException("Invalid winner snapshot");
            return rows;
        });
    }
}
