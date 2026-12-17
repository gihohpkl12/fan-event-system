package com.fanevent;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@Tag("infra")
@org.springframework.test.context.ActiveProfiles("infra")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class LocalInfrastructureTest {
    @Test
    void connectsToWritablePrimaryWithOneReplica(@Autowired RedisConnectionFactory redis) {
        try (var connection = redis.getConnection()) {
            var replication = connection.serverCommands().info("replication");
            assertNotNull(replication);
            assertEquals("master", replication.getProperty("role"));
            assertEquals("1", replication.getProperty("connected_slaves"));
            var persistence = connection.serverCommands().info("persistence");
            assertNotNull(persistence);
            assertEquals("1", persistence.getProperty("aof_enabled"));
        }
    }

    @Test
    void winnerSchemaIsReadable(@Autowired JdbcTemplate jdbc) {
        jdbc.queryForList("SELECT event_id, user_id, accepted_order FROM event_winner LIMIT 0");
    }
}
