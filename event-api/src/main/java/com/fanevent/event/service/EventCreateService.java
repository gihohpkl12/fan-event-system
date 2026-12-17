package com.fanevent.event.service;

import com.fanevent.event.dto.EventCreateRequest;
import com.fanevent.event.entity.FanEvent;
import com.fanevent.event.repository.EventRepository;
import com.fanevent.redis.RedisStore;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 이벤트를 먼저 저장하고 Redis 초기화가 확인된 뒤 신청을 허용한다. */
@Service
@RequiredArgsConstructor
public class EventCreateService {
    private final EventRepository events;
    private final RedisStore redis;

    public FanEvent create(EventCreateRequest request) {
        var event = events.saveAndFlush(new FanEvent(request.name().strip(), request.capacity(),
                request.startsAt(), request.endsAt()));
        redis.open(event.getId(), event.getCapacity(), event.getStartsAt().toEpochMilli(),
                event.getEndsAt().toEpochMilli());
        event.markOpen();
        return events.saveAndFlush(event);
    }
}
