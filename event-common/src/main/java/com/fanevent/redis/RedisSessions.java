package com.fanevent.redis;

import io.lettuce.core.*;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.codec.StringCodec;
import io.lettuce.core.output.ArrayOutput;
import io.lettuce.core.protocol.CommandArgs;
import io.lettuce.core.protocol.ProtocolKeyword;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.function.Function;

@Component
public class RedisSessions implements AutoCloseable {
    private final Timer connect;
    private final RedisClient client;
    private final ArrayBlockingQueue<StatefulRedisConnection<String, String>> idle;
    private final long waitMs;
    enum Command implements ProtocolKeyword {
        WAITAOF;
        public byte[] getBytes() { return name().getBytes(StandardCharsets.US_ASCII); }
    }

    RedisSessions(MeterRegistry meters, @Value("${spring.data.redis.host}") String host,
               @Value("${spring.data.redis.port}") int port,
               @Value("${event.sentinel.host:}") String sentinel,
               @Value("${spring.data.redis.password}") String password,
               @Value("${event.parallelism:32}") int limit,
               @Value("${event.wait-ms:2000}") long waitMs) {
        if (waitMs <= 0) throw new IllegalArgumentException("Invalid WAITAOF timeout");
        this.waitMs = waitMs;
        connect = meters.timer("event.redis.connect");
        idle = new ArrayBlockingQueue<>(limit);
        var builder = sentinel.isBlank() ? RedisURI.Builder.redis(host, port)
                : RedisURI.Builder.sentinel(sentinel, 26379, "fan-event", password);
        var uri = builder.withPassword(password.toCharArray())
                .withTimeout(Duration.ofMillis(waitMs + 1000)).build();
        client = RedisClient.create(uri);
        client.setOptions(ClientOptions.builder().autoReconnect(false).build());
    }

    public <T> T use(Function<RedisCommands<String, String>,T> action) {
        var conn = idle.poll();
        if (conn != null && !conn.isOpen()) {
            conn.close();
            conn = null;
        }
        if (conn == null) conn = connect.record(() -> client.connect());
        try {
            T value = action.apply(conn.sync());
            if (!idle.offer(conn)) conn.close();
            return value;
        } catch (RuntimeException e) {
            conn.close();
            throw e;
        }
    }

    @Async
    public void shutdownIfSamePrimary(String runId) {
        // Dedicated connection with autoReconnect disabled. Never retry SHUTDOWN on another node.
        var log = org.slf4j.LoggerFactory.getLogger(RedisSessions.class);
        try (var connection = client.connect()) {
            var commands = connection.sync();
            if (commands.info("server").lines().noneMatch(("run_id:" + runId)::equals)
                    || commands.info("replication").lines().noneMatch("role:master"::equals)) {
                log.warn("Skipping Redis drill because the primary changed");
                return;
            }
            log.warn("Redis drill sending SHUTDOWN to runId={}", runId);
            commands.shutdown(new ShutdownArgs());
        } catch (RuntimeException failure) {
            log.warn("Redis drill shutdown unconfirmed runId={}", runId, failure);
        }
    }

    boolean durable(RedisCommands<String, String> c) {
        var codec = StringCodec.UTF8;
        var result = c.dispatch(Command.WAITAOF, new ArrayOutput<>(codec),
                new CommandArgs<>(codec).add(1).add(1).add(waitMs));
        return result.equals(List.of(1L, 1L));
    }

    public void close() { client.shutdown(); }
}
