package com.fanevent.participation.cache;

import com.fanevent.event.cache.EventCache;
import com.fanevent.redis.RedisStore;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.*;

@Component
@Profile("local")
@RequiredArgsConstructor
@Slf4j
public class WinnerCache implements AutoCloseable {
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private final RedisStore redis;
    private final Cache<Long, EventCache.Schedule> tracked = Caffeine.newBuilder()
            .maximumSize(256).expireAfterAccess(Duration.ofMinutes(5)).build();
    private final Cache<Long, Snapshot> snapshots = Caffeine.newBuilder()
            .maximumSize(256).expireAfterAccess(Duration.ofMinutes(5)).build();
    private record Snapshot(Set<Long> users, long validated) {}

    @PostConstruct
    void start() {
        scheduler.scheduleWithFixedDelay(() -> tracked.asMap().forEach(this::refresh),
                500, 500, TimeUnit.MILLISECONDS);
    }

    public void track(long event, EventCache.Schedule schedule) {
        tracked.put(event, schedule);
    }

    private void refresh(long event, EventCache.Schedule schedule) {
        try {
            long start = System.nanoTime();
            if (!Instant.now().isBefore(schedule.endsAt()) || !"SEALED".equals(redis.phase(event))) {
                invalidate(event);
                return;
            }
            Snapshot old = snapshots.getIfPresent(event);
            var users = old == null ? Set.copyOf(redis.snapshot(event).keySet()) : old.users();
            if (users.size() != schedule.capacity() || !"SEALED".equals(redis.phase(event)))
                throw new IllegalStateException("Unverified sale");
            snapshots.asMap().compute(event, (id, current) -> current == old && tracked.getIfPresent(id) != null
                    ? new Snapshot(users, start) : current);
        } catch (RuntimeException e) {
            invalidate(event);
            log.warn("Cache unavailable for event {}", event, e);
        }
    }

    public void invalidate(long event) {
        tracked.invalidate(event);
        snapshots.invalidate(event);
    }

    public Set<Long> winners(long event) {
        Snapshot view = snapshots.getIfPresent(event);
        return view != null && System.nanoTime() - view.validated() < TimeUnit.SECONDS.toNanos(1)
                ? view.users() : null;
    }

    public void close() { scheduler.shutdownNow(); }
}
