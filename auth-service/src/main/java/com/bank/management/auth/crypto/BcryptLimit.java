package com.bank.management.auth.crypto;

import java.nio.charset.StandardCharsets;

/**
 * BCrypt reads at most 72 <b>bytes</b> of a password. Spring Security refuses longer input with an
 * exception, which would become a 500. Bytes, not characters: "é" is 2 bytes in UTF-8 and some
 * emoji are 4, so a 40-character password can already be too long.
 */
public final class BcryptLimit {
    public static final int MAX_BYTES = 72;

    private BcryptLimit() {
    }

    public static boolean fits(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES;
    }
}
