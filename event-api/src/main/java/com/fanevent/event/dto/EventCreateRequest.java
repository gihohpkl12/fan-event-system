package com.fanevent.event.dto;

import java.time.Instant;

public record EventCreateRequest(String name, Integer capacity, Instant startsAt, Instant endsAt) {
    private static final Instant MAX_END = Instant.parse("9999-12-31T23:59:59.999Z");

    public boolean isValid() {
        return name != null && !name.isBlank() && name.length() <= 200
                && capacity != null && capacity > 0
                && startsAt != null && endsAt != null
                && !startsAt.isBefore(Instant.EPOCH) && !endsAt.isAfter(MAX_END)
                && startsAt.getNano() % 1_000_000 == 0 && endsAt.getNano() % 1_000_000 == 0
                && startsAt.isBefore(endsAt) && endsAt.isAfter(Instant.now());
    }
}
