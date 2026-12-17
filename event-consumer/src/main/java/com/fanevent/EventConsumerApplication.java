package com.fanevent;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class EventConsumerApplication {
    public static void main(String[] args) {
        var context = SpringApplication.run(EventConsumerApplication.class, args);
        var environment = context.getEnvironment();
        if (environment.getProperty("event.reconcile-only", Boolean.class, false)) {
            context.close();
        }
    }
}
