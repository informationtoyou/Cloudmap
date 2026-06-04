package com.cloudmap;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

public final class PathCodec {
    private PathCodec() {
    }

    public static String encode(String relativePath) {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(relativePath.getBytes(StandardCharsets.UTF_8));
    }

    public static String decode(String encoded) {
        return new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8);
    }
}
