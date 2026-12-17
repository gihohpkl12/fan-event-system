-- Run only on the local test instance. Roll back all test rows.
BEGIN;
DO $$
BEGIN
    INSERT INTO fan_event(event_id, capacity, name, starts_at, ends_at) VALUES (-1, 10000, 'check', now(), now() + interval '1 hour');
    INSERT INTO event_winner VALUES (-1, 1, 1), (-1, 2, 10000);
    BEGIN
        INSERT INTO event_winner VALUES (-1, 1, 2);
        RAISE EXCEPTION 'duplicate winner accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO event_winner VALUES (-1, 3, 1);
        RAISE EXCEPTION 'duplicate rank accepted';
    EXCEPTION WHEN unique_violation THEN NULL;
    END;
    BEGIN
        INSERT INTO event_winner VALUES (-1, 3, 10001);
        RAISE EXCEPTION 'rank overflow accepted';
    EXCEPTION WHEN check_violation THEN NULL;
    END;
END $$;
ROLLBACK;
