CREATE TABLE event_winner (
    event_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    accepted_order INTEGER NOT NULL CHECK (accepted_order > 0),
    PRIMARY KEY (event_id, user_id),
    UNIQUE (event_id, accepted_order)
);
