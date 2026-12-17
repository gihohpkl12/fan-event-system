package com.fanevent.admission.service;

import com.fanevent.redis.RedisStore;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.function.Supplier;

/** 신청 요청량과 Redis 동시 호출 수를 제한하고, 장애가 반복되면 호출을 일시 차단한다. */
@Service
public class AdmissionService {
    public static class RateLimitExceeded extends RuntimeException {}
    public static class BulkheadFull extends RuntimeException {}
    public static class CircuitOpen extends RuntimeException {}

    private final boolean enabled;
    private final RateLimiter rateLimiter;
    private final Bulkhead bulkhead;
    private final CircuitBreaker circuitBreaker;

    public AdmissionService(@Value("${event.rate}") int rate,
                            @Value("${event.parallelism}") int parallelism,
                            @Value("${event.failure-threshold}") int threshold,
                            @Value("${event.cooldown-ms}") long cooldownMs,
                            @Value("${event.admission.enabled:true}") boolean enabled) {
        this.enabled = enabled;
        if (rate < 1 || parallelism < 1 || threshold < 1 || cooldownMs < 1) {
            throw new IllegalArgumentException("Invalid request limits");
        }

        rateLimiter = RateLimiter.of("event-api", RateLimiterConfig.custom()
                .limitForPeriod(rate)
                .limitRefreshPeriod(Duration.ofSeconds(1))
                .timeoutDuration(Duration.ZERO)
                .build());

        bulkhead = Bulkhead.of("redis-select", BulkheadConfig.custom()
                .maxConcurrentCalls(parallelism)
                .maxWaitDuration(Duration.ZERO)
                .build());

        circuitBreaker = CircuitBreaker.of("redis-select", CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(threshold)
                .minimumNumberOfCalls(threshold)
                .failureRateThreshold(100)
                .waitDurationInOpenState(Duration.ofMillis(cooldownMs))
                .permittedNumberOfCallsInHalfOpenState(1)
                .recordResult(result -> result == RedisStore.Result.UNKNOWN
                        || result == RedisStore.Result.UNSAFE)
                .build());
    }

    public void admit() {
        if (enabled && !rateLimiter.acquirePermission()) throw new RateLimitExceeded();
    }

    public RedisStore.Result execute(Supplier<RedisStore.Result> call) {
        if (!enabled) {
            return call.get();
        }

        try {
            return bulkhead.executeSupplier(() -> circuitBreaker.executeSupplier(call));
        } catch (BulkheadFullException e) {
            throw new BulkheadFull();
        } catch (CallNotPermittedException e) {
            throw new CircuitOpen();
        }
    }
}
