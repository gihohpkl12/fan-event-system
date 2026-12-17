package com.fanevent.event.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import java.time.Instant;

@Entity
@Table(name = "fan_event")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FanEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "event_id")
    private Long id;
    private String name;
    private int capacity;
    private Instant startsAt;
    private Instant endsAt;
    private Instant createdAt;
    private Instant openedAt;
    @Enumerated(EnumType.STRING)
    private EventStatus status;

    public FanEvent(String name, int capacity, Instant startsAt, Instant endsAt) {
        this.name = name;
        this.capacity = capacity;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.createdAt = Instant.now();
        this.status = EventStatus.INITIALIZING;
    }

    public void markOpen() {
        status = EventStatus.OPEN;
        openedAt = Instant.now();
    }
}
