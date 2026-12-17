package com.fanevent.consumer.repository;

import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!event-open")
@RequiredArgsConstructor
public class WinnerBatchRepository {
    private static final String INSERT = """
            INSERT INTO event_winner(event_id, user_id, accepted_order)
            VALUES (?, ?, ?) ON CONFLICT (event_id, user_id) DO NOTHING
            """;

    private final JdbcTemplate jdbc;

    public java.util.Set<Long> insert(long eventId, Map<Long, Integer> rows) {
        var entries = java.util.List.copyOf(rows.entrySet());
        var counts = jdbc.batchUpdate(INSERT, entries, 100, (ps, row) -> {
            ps.setLong(1, eventId);
            ps.setLong(2, row.getKey());
            ps.setInt(3, row.getValue());
        });
        var inserted = new java.util.HashSet<Long>();
        int index = 0;
        for (int[] batch : counts) {
            for (int count : batch) {
                if (count == 1) inserted.add(entries.get(index).getKey());
                index++;
            }
        }
        return inserted;
    }
}
