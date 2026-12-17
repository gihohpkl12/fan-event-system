package com.fanevent.consumer.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "event_winner")
public class Winner {
    @EmbeddedId
    private WinnerId id;

    @Column(name = "accepted_order", nullable = false)
    private int acceptedOrder;

    protected Winner() {}

    public long userId() { return id.userId(); }
    public int acceptedOrder() { return acceptedOrder; }
}
