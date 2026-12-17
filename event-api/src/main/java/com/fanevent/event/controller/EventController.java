package com.fanevent.event.controller;

import com.fanevent.common.exception.ApiException;
import com.fanevent.common.exception.ErrorCode;
import com.fanevent.event.dto.EventCreateRequest;
import com.fanevent.event.dto.EventCreateResponse;
import com.fanevent.event.service.EventCreateService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("local")
@RequiredArgsConstructor
public class EventController {
    private final EventCreateService eventCreateService;

    @PostMapping("/events")
    @ResponseStatus(HttpStatus.CREATED)
    public EventCreateResponse create(@RequestBody EventCreateRequest request) {
        if (!request.isValid()) {
            throw new ApiException(ErrorCode.INVALID_EVENT);
        }
        return EventCreateResponse.from(eventCreateService.create(request));
    }
}
