package com.fanevent.redis;

import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.sync.RedisCommands;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RedisStoreWaitAofTest {
    private final RedisSessions sessions = mock(RedisSessions.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final RedisCommands<String, String> commands = mock(RedisCommands.class);

    RedisStoreWaitAofTest() {
        when(sessions.use(any())).thenAnswer(inv -> inv
                .<Function<RedisCommands<String, String>, Object>>getArgument(0).apply(commands));
        doReturn(List.of("NEW_WINNER", "1", "FULL", 10L)).when(commands)
                .evalsha(LuaScripts.SELECT_SHA, ScriptOutputType.MULTI, EventKeys.keys(1), "2", "1");
    }

    @Test void disabledSkipsWaitAofAndStillSeals() {
        var store = new RedisStore(sessions, meters, false);
        assertEquals(RedisStore.Result.NEW_WINNER, store.select(1, 2));
        verify(sessions, never()).durable(commands);
        verify(commands).eval(LuaScripts.TRANSITION, ScriptOutputType.VALUE, EventKeys.keys(1), "SEALED", "1");
        assertEquals(1, meters.counter("event.redis.waitaof.skipped").count());
        store.open(1, 1, 2, 3);
        store.finish(1);
        verify(sessions, never()).durable(commands);
    }

    @Test void enabledRequiresConfirmation() {
        var store = new RedisStore(sessions, meters, true);
        when(sessions.durable(commands)).thenReturn(false, true);
        assertEquals(RedisStore.Result.UNKNOWN, store.select(1, 2));
        assertEquals(RedisStore.Result.NEW_WINNER, store.select(1, 2));
        verify(sessions, times(2)).durable(commands);
        assertEquals(1, meters.timer("event.redis.waitaof", "outcome", "confirmed").count());
        assertEquals(1, meters.timer("event.redis.waitaof", "outcome", "unknown").count());
    }
}
