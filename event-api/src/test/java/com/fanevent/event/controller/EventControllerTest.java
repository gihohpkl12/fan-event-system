package com.fanevent.event.controller;

import com.fanevent.common.exception.GlobalExceptionHandler;
import com.fanevent.event.service.EventCreateService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class EventControllerTest {
    @Test void distinguishesInvalidInputFromUncertainInitialization() throws Exception {
        var service = mock(EventCreateService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new EventController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        mvc.perform(post("/events").contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_EVENT"));
        verifyNoInteractions(service);
        when(service.create(any())).thenThrow(new IllegalStateException("Open durability unknown"));
        mvc.perform(post("/events").contentType("application/json").content("""
                {"name":"test","capacity":2,"startsAt":"2026-01-01T00:00:00Z","endsAt":"2099-01-01T00:00:00Z"}
                """))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("EVENT_OPEN_UNKNOWN"));
    }
}
