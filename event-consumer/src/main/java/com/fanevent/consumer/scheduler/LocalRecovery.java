package com.fanevent.consumer.scheduler;

import com.fanevent.consumer.repository.WinnerRepository;
import com.fanevent.consumer.repository.WinnerStreamRepository;
import com.fanevent.redis.EventKeys;
import com.fanevent.redis.RedisSessions;
import com.fanevent.redis.RedisStore;
import io.lettuce.core.ScriptOutputType;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("local-recovery")
@EnableScheduling
@RequiredArgsConstructor
class LocalRecovery {
    private final RedisSessions sessions;
    private final RedisStore store;
    private final WinnerStreamRepository stream;
    private final WinnerRepository winners;

    private static final String RESUME = """
            local run = redis.call('INFO','server'):match('run_id:(%w+)')
            if not run or redis.call('GET',KEYS[4]) ~= 'RECOVERING:'..run
                or redis.call('HGET','winner:recovery',ARGV[1]) ~= ARGV[2]
                or not ARGV[2]:find(':'..run..'$')
                or not redis.call('INFO','replication'):find('role:master')
                or not redis.call('INFO','replication'):find('connected_slaves:1%f[%D]')
                or redis.call('HGET',KEYS[5],'acked') ~= ARGV[3]
                or redis.call('HGET',KEYS[5],'published') ~= ARGV[3]
                or redis.call('HLEN',KEYS[2]) ~= tonumber(ARGV[3]) then return 0 end
            redis.call('SET',KEYS[4],ARGV[2])
            redis.call('HDEL','winner:recovery',ARGV[1])
            return 1
            """;

    @Scheduled(fixedDelay = 1000)
    void verify() {
        var pending = sessions.use(c -> c.hgetall("winner:recovery"));
        pending.forEach((event, state) -> {
            long id = Long.parseLong(event);
            if (!stream.drained(id)) return;
            var rows = store.snapshot(id);
            if (!rows.equals(winners.ranks(id))) return;
            sessions.use(c -> {
                // A write on this connection puts the replication check after the audit and ACKs.
                c.set("winner:recovery:probe", state);
                if (c.waitForReplication(1, 2000) < 1) return 0L;
                return c.<Long>eval(RESUME, ScriptOutputType.INTEGER, EventKeys.keys(id),
                        event, state, Integer.toString(rows.size()));
            });
        });
    }
}
