package com.fanevent.redis;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class EventKeysTest {
    @Test
    void preservesLuaArgumentOrderAndHashTag() {
        assertEquals(List.of("event:{123}:remaining", "event:{123}:winners",
                "winner:stream", "event:{123}:status", "event:{123}:settings", "winner:stream:reconcile"), new EventKeys(123).luaKeys());
    }

    @Test
    void keepsFullPrecisionForLargeIds() {
        assertEquals("event:{9223372036854775807}:remaining",
                new EventKeys(Long.MAX_VALUE).luaKeys().get(0));
    }
}
