package com.fanevent.event.cache;

import com.fanevent.event.entity.FanEvent;
import com.fanevent.event.repository.EventRepository;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EventCacheTest {
    private final EventRepository events = mock(EventRepository.class);
    private final EventCache cache = new EventCache(events);

    @Test void loadsAnOpenEventOnceAndKeepsEventsSeparate() {
        var first = new FanEvent("first", 2, Instant.EPOCH, Instant.MAX);
        var second = new FanEvent("second", 5, Instant.EPOCH, Instant.MAX);
        first.markOpen();
        second.markOpen();
        when(events.findById(1L)).thenReturn(Optional.of(first));
        when(events.findById(2L)).thenReturn(Optional.of(second));

        assertEquals(2, cache.get(1).capacity());
        assertEquals(5, cache.get(2).capacity());
        assertEquals(2, cache.get(1).capacity());
        verify(events).findById(1L);
        verify(events).findById(2L);
    }

    @Test void initializingEventIsNotCached() {
        var event = new FanEvent("pending", 3, Instant.EPOCH, Instant.MAX);
        when(events.findById(1L)).thenReturn(Optional.of(event));
        assertNull(cache.get(1));
        event.markOpen();
        assertEquals(3, cache.get(1).capacity());
        verify(events, times(2)).findById(1L);
    }
}
