package com.fanevent.consumer.repository;

import com.fanevent.consumer.entity.Winner;
import com.fanevent.consumer.entity.WinnerId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WinnerRepository extends JpaRepository<Winner, WinnerId> {
    boolean existsById_EventId(long eventId);
    List<Winner> findAllById_EventId(long eventId);
    List<Winner> findAllById_EventIdAndId_UserIdIn(long eventId, Collection<Long> userIds);

    default Map<Long, Integer> ranks(long eventId) {
        return findAllById_EventId(eventId).stream()
                .collect(Collectors.toMap(Winner::userId, Winner::acceptedOrder));
    }
}
