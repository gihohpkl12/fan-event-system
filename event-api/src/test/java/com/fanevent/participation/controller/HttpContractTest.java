package com.fanevent.participation.controller;

import com.fanevent.common.exception.GlobalExceptionHandler;
import com.fanevent.event.service.EventQueryService;
import com.fanevent.participation.service.EventParticipationService;
import com.fanevent.redis.RedisStore;
import com.fanevent.participation.cache.WinnerCache;
import com.fanevent.event.cache.EventCache;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import com.fanevent.admission.service.AdmissionService;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.Set;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class HttpContractTest {
    private final RedisStore redis = mock(RedisStore.class);
    private final WinnerCache runtime = mock(WinnerCache.class);
    private final EventParticipationController api;
    private final EventCache events = mock(EventCache.class);

    HttpContractTest() {
        var admissionService = new AdmissionService(100, 10, 5, 1000, true);
        var service = new EventParticipationService(redis, runtime, new EventQueryService(events), admissionService,
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry());
        when(events.get(1L)).thenReturn(new EventCache.Schedule(100, Instant.EPOCH, Instant.MAX));
        api = new EventParticipationController(service);
    }

    private static final String URL = "/events/applications";
    private static final String REQUEST_ID = "550e8400-e29b-41d4-a716-446655440000";

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder apply(long userId) {
        return post(URL).contentType("application/json").content("""
                {"eventId":1,"userId":%d,"requestedAt":1797235200123,"requestId":"%s"}
                """.formatted(userId, REQUEST_ID));
    }

    @Test void usesBodyAndNeverTurnsTimeoutIntoLoss() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(api).setControllerAdvice(new GlobalExceptionHandler()).build();
        mvc.perform(post(URL).contentType("application/json").content("{}")).andExpect(status().isBadRequest());
        when(runtime.winners(1L)).thenReturn(null);
        when(redis.select(1,7)).thenReturn(RedisStore.Result.UNKNOWN, RedisStore.Result.EXISTING_WINNER);
        mvc.perform(apply(7))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.success").doesNotExist())
                .andExpect(jsonPath("$.requestId").value(REQUEST_ID))
                .andExpect(jsonPath("$.code").value("RESULT_UNKNOWN"));
        mvc.perform(apply(7))
                .andExpect(status().isOk()).andExpect(jsonPath("$.userId").value(7))
                .andExpect(jsonPath("$.success").value(true));
        verify(redis,times(2)).select(1,7);
        verifyNoMoreInteractions(redis);
    }

    @Test void rejectsOutsideWindowBeforeLookingUpWinners() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(api).setControllerAdvice(new GlobalExceptionHandler()).build();
        Instant now = Instant.now();
        when(events.get(1L)).thenReturn(new EventCache.Schedule(2, now.plusSeconds(60), Instant.MAX),
                new EventCache.Schedule(2, Instant.EPOCH, now));
        mvc.perform(apply(7)).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_OPEN"));
        mvc.perform(apply(7)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("시간이 지났습니다"));
        verifyNoInteractions(redis, runtime);
    }

    @Test void cacheHandlesBothOutcomesLocally() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(api).setControllerAdvice(new GlobalExceptionHandler()).build();
        when(runtime.winners(1L)).thenReturn(Set.of(7L));
        mvc.perform(apply(7))
                .andExpect(jsonPath("$.success").value(true));
        mvc.perform(apply(8))
                .andExpect(jsonPath("$.success").value(false));
        verifyNoInteractions(redis);
    }

    @Test void distinguishesAdmissionFailuresAndUnsafeRedis() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(api).setControllerAdvice(new GlobalExceptionHandler()).build();
        when(runtime.winners(1L)).thenReturn(null);
        when(redis.select(1,7)).thenThrow(new AdmissionService.RateLimitExceeded())
                .thenThrow(new AdmissionService.BulkheadFull()).thenThrow(new AdmissionService.CircuitOpen())
                .thenReturn(RedisStore.Result.UNSAFE);
        for (String code : new String[]{"RATE_LIMIT_EXCEEDED", "BULKHEAD_FULL", "CIRCUIT_BREAKER_OPEN", "REDIS_UNSAFE"}) {
            int expected = code.equals("RATE_LIMIT_EXCEEDED") || code.equals("BULKHEAD_FULL") ? 429 : 503;
            mvc.perform(apply(7)).andExpect(status().is(expected)).andExpect(jsonPath("$.code").value(code))
                    .andExpect(jsonPath("$.success").doesNotExist()).andExpect(jsonPath("$.requestId").value(REQUEST_ID));
        }
    }
}
