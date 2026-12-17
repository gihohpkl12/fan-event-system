package com.fanevent.common.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum ErrorCode {
    INVALID_EVENT(HttpStatus.BAD_REQUEST, null),
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, null),
    NOT_OPEN(HttpStatus.CONFLICT, null),
    CLOSED(HttpStatus.CONFLICT, "시간이 지났습니다"),
    RATE_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, null),
    BULKHEAD_FULL(HttpStatus.TOO_MANY_REQUESTS, null),
    CIRCUIT_BREAKER_OPEN(HttpStatus.SERVICE_UNAVAILABLE, null),
    REDIS_UNSAFE(HttpStatus.SERVICE_UNAVAILABLE, null),
    RESULT_UNKNOWN(HttpStatus.SERVICE_UNAVAILABLE, null),
    EVENT_OPEN_UNKNOWN(HttpStatus.SERVICE_UNAVAILABLE, null);

    private final HttpStatus status;
    private final String message;
}
