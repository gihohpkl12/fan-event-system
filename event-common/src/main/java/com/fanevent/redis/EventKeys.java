package com.fanevent.redis;

import java.util.List;

public record EventKeys(long eventId) {
    public static final String STREAM = System.getProperty("fan.testStream", "winner:stream");
    public static final String GROUP = "winner-persistence";
    public static final String DUE = STREAM + ":reconcile";

    public static String[] keys(long id) {
        return new EventKeys(id).luaKeys().toArray(String[]::new);
    }

    public List<String> luaKeys() {
        String prefix = "event:{" + eventId + "}:";
        return List.of(prefix + "remaining", prefix + "winners", STREAM, prefix + "status",
                prefix + "settings", DUE);
    }
}
