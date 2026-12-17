package com.fanevent.event.dto;

import com.fanevent.event.entity.EventStatus;
import com.fanevent.event.entity.FanEvent;
import java.time.Instant;

public record EventCreateResponse(long eventId, String name, int capacity, Instant startsAt,
                                  Instant endsAt, EventStatus status) {
    public static EventCreateResponse from(FanEvent event) {
        return new EventCreateResponse(event.getId(), event.getName(), event.getCapacity(),
                event.getStartsAt(), event.getEndsAt(), event.getStatus());
    }
}
