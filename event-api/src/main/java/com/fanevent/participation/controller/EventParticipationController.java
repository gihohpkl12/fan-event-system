package com.fanevent.participation.controller;

import com.fanevent.common.exception.ApiException;
import com.fanevent.common.exception.ErrorCode;
import com.fanevent.participation.dto.EventParticipationRequest;
import com.fanevent.participation.dto.EventParticipationResponse;
import com.fanevent.participation.service.EventParticipationService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("local")
@RequiredArgsConstructor
public class EventParticipationController {
    private final EventParticipationService participationService;

    @PostMapping({"/events/applications", "/events/participation"})
    public EventParticipationResponse apply(@RequestBody EventParticipationRequest request,
                                            HttpServletRequest http) {
        http.setAttribute("requestId", request.requestId());
        http.setAttribute("requestedAt", request.requestedAt());
        if (!request.isValid()) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        return participationService.apply(request.eventId(), request.userId());
    }
}
