package com.fanevent.consumer.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;

@Embeddable
public record WinnerId(
        @Column(name = "event_id") long eventId,
        @Column(name = "user_id") long userId
) implements Serializable {}
