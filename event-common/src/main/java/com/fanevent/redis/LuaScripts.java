package com.fanevent.redis;

import org.springframework.core.io.ClassPathResource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

final class LuaScripts {
    private LuaScripts() {}

    static final String INITIALIZE = script("initialize");
    static final String OPEN = script("open"), SELECT = script("select"),
            TRANSITION = script("transition"), CHECK = script("check");
    static final String SELECT_SHA = sha(SELECT);

    private static String sha(String body) {
        try {
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-1")
                    .digest(body.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    static String script(String name) {
        try {
            return new ClassPathResource("lua/" + name + ".lua").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }
}
