package com.fanevent.participation.service;

import com.fanevent.admission.service.AdmissionService;
import com.fanevent.common.exception.ApiException;
import com.fanevent.common.exception.ErrorCode;
import com.fanevent.event.service.EventQueryService;
import com.fanevent.participation.cache.WinnerCache;
import com.fanevent.participation.dto.EventParticipationResponse;
import com.fanevent.redis.RedisStore;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/** 신청 가능한 이벤트의 당첨자 캐시를 확인하고 필요하면 Redis에 선발을 요청한다. */
@Service
@Profile("local")
@RequiredArgsConstructor
public class EventParticipationService {
    private final RedisStore redis;
    private final WinnerCache winnerCache;
    private final EventQueryService eventQueryService;
    private final AdmissionService admissionService;
    private final MeterRegistry meters;

    @jakarta.annotation.PostConstruct
    void registerTimers() {
        for (var result : RedisStore.Result.values()) meters.timer("event.decision", "result", result.name());
        meters.timer("event.decision", "result", "CACHE_WINNER");
        meters.timer("event.decision", "result", "CACHE_SOLD_OUT");
    }

    public EventParticipationResponse apply(long eventId, long userId) {
        long start = System.nanoTime();
        var cached = eventQueryService.findCachedAvailableEvent(eventId);
        admissionService.admit();

        var schedule = cached.orElseGet(() -> eventQueryService.getAvailableEvent(eventId));
        var winners = winnerCache.winners(eventId);
        if (winners != null) {
            boolean won = winners.contains(userId);
            recordDecision(start, won ? "CACHE_WINNER" : "CACHE_SOLD_OUT");
            return new EventParticipationResponse(won, userId, eventId);
        }

        var result = admissionService.execute(() -> {
            try {
                var decision = redis.select(eventId, userId);
                if (decision == RedisStore.Result.SOLD_OUT) winnerCache.track(eventId, schedule);
                return decision;
            } catch (RuntimeException failure) {
                winnerCache.invalidate(eventId);
                throw failure;
            }
        });

        recordDecision(start, result.name());
        return getResult(result, userId, eventId);
    }

    private void recordDecision(long start, String result) {
        meters.timer("event.decision", "result", result).record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
    }

    private EventParticipationResponse getResult(RedisStore.Result result, long userId, long eventId) {
        return switch (result) {
            case NEW_WINNER, EXISTING_WINNER -> new EventParticipationResponse(true, userId, eventId);
            case SOLD_OUT -> new EventParticipationResponse(false, userId, eventId);
            case NOT_OPEN -> throw new ApiException(ErrorCode.NOT_OPEN);
            case CLOSED -> throw new ApiException(ErrorCode.CLOSED);
            case UNSAFE -> throw new ApiException(ErrorCode.REDIS_UNSAFE);
            case UNKNOWN -> throw new ApiException(ErrorCode.RESULT_UNKNOWN);
        };
    }
}
