package com.fanevent.event.service;

import com.fanevent.common.exception.ApiException;
import com.fanevent.common.exception.ErrorCode;
import com.fanevent.event.cache.EventCache;
import com.fanevent.event.cache.EventCache.Schedule;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.util.Optional;

/** 이벤트 일정을 조회하고 신청 가능한 기간인지 확인한다. */
@Service
@RequiredArgsConstructor
public class EventQueryService {
    private final EventCache cache;

    public Optional<Schedule> findCachedAvailableEvent(long eventId) {
        return Optional.ofNullable(cache.getIfPresent(eventId)).map(this::requireAvailable);
    }

    public Schedule getAvailableEvent(long eventId) {
        return requireAvailable(cache.get(eventId));
    }

    private Schedule requireAvailable(Schedule schedule) {
        Instant now = Instant.now();
        if (schedule == null || now.isBefore(schedule.startsAt())) throw new ApiException(ErrorCode.NOT_OPEN);
        if (!now.isBefore(schedule.endsAt())) throw new ApiException(ErrorCode.CLOSED);
        return schedule;
    }
}
