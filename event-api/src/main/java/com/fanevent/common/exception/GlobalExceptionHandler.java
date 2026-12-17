package com.fanevent.common.exception;

import com.fanevent.admission.service.AdmissionService;
import com.fanevent.event.controller.EventController;
import com.fanevent.participation.controller.EventParticipationController;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.HandlerMethod;
import java.util.UUID;

@Slf4j
@RestControllerAdvice(assignableTypes = {EventController.class, EventParticipationController.class})
public class GlobalExceptionHandler {
    @ExceptionHandler(ApiException.class)
    ResponseEntity<ErrorResponse> business(ApiException failure, HttpServletRequest request) {
        return response(failure.getCode(), request);
    }

    @ExceptionHandler(AdmissionService.RateLimitExceeded.class)
    ResponseEntity<ErrorResponse> rateLimited(HttpServletRequest request) {
        return response(ErrorCode.RATE_LIMIT_EXCEEDED, request);
    }

    @ExceptionHandler(AdmissionService.BulkheadFull.class)
    ResponseEntity<ErrorResponse> bulkheadFull(HttpServletRequest request) {
        return response(ErrorCode.BULKHEAD_FULL, request);
    }

    @ExceptionHandler(AdmissionService.CircuitOpen.class)
    ResponseEntity<ErrorResponse> circuitOpen(HttpServletRequest request) {
        return response(ErrorCode.CIRCUIT_BREAKER_OPEN, request);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorResponse> invalidBody(HandlerMethod handler, HttpServletRequest request) {
        return response(isCreation(handler) ? ErrorCode.INVALID_EVENT : ErrorCode.INVALID_REQUEST, request);
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<ErrorResponse> unexpected(RuntimeException failure, HandlerMethod handler,
                                            HttpServletRequest request) {
        var code = isCreation(handler) ? ErrorCode.EVENT_OPEN_UNKNOWN : ErrorCode.RESULT_UNKNOWN;
        log.error("{} requestId={} requestedAt={}", code, request.getAttribute("requestId"),
                request.getAttribute("requestedAt"), failure);
        return response(code, request);
    }

    private boolean isCreation(HandlerMethod handler) {
        return EventController.class.isAssignableFrom(handler.getBeanType());
    }

    private ResponseEntity<ErrorResponse> response(ErrorCode code, HttpServletRequest request) {
        return ResponseEntity.status(code.getStatus()).body(body(code, request));
    }

    private ErrorResponse body(ErrorCode code, HttpServletRequest request) {
        return new ErrorResponse(code.name(), code.getMessage(), (UUID) request.getAttribute("requestId"));
    }
}
