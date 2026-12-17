package com.fanevent.event.cache;

import com.fanevent.event.entity.EventStatus;
import com.fanevent.event.repository.EventRepository;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import java.time.Duration;
import java.time.Instant;

@Component
@RequiredArgsConstructor
public class EventCache {
    private final EventRepository events;
    private final Cache<Long, Schedule> schedules = Caffeine.newBuilder()
            .maximumSize(4096).expireAfterAccess(Duration.ofHours(1)).build();

    public record Schedule(int capacity, Instant startsAt, Instant endsAt) {}

    public Schedule getIfPresent(long id) {
        return schedules.getIfPresent(id);
    }

    public Schedule get(long id) {
        return schedules.get(id, key -> events.findById(key)
                .filter(event -> event.getStatus() == EventStatus.OPEN)
                .map(event -> new Schedule(event.getCapacity(), event.getStartsAt(), event.getEndsAt()))
                .orElse(null));
    }
}
