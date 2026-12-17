package com.fanevent.participation.dto;

import java.util.UUID;

public record EventParticipationRequest(Long eventId, Long userId, Long requestedAt, UUID requestId) {
    public boolean isValid() {
        return eventId != null && eventId > 0 && userId != null && userId > 0
                && requestedAt != null && requestId != null;
    }
}
