package com.fanevent.event.repository;

import com.fanevent.event.entity.FanEvent;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EventRepository extends JpaRepository<FanEvent, Long> {}
