package com.bank.management.auth.staff;

import java.security.SecureRandom;
import org.springframework.stereotype.Component;

/**
 * Makes the temporary password of a new staff member (DESIGN §7).
 *
 * <p>Why the server makes it, not the admin: an admin-typed password tends to be the same weak
 * one every time ("Welcome2026!"), and the admin would know a colleague's password. A random one
 * is shown once, handed over, and must be replaced at the first login anyway.
 *
 * <p>16 characters from an alphabet without look-alikes (no 0/O, 1/l/I), always with an
 * upper-case letter, a lower-case letter and a digit, so it passes the §7 password rules.
 */
@Component
public class TemporaryPasswords {
    private static final String UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final String LOWER = "abcdefghijkmnpqrstuvwxyz";
    private static final String DIGITS = "23456789";
    private static final String ALL = UPPER + LOWER + DIGITS;
    private static final int LENGTH = 16;

    private final SecureRandom random = new SecureRandom();

    public String generate() {
        char[] password = new char[LENGTH];
        password[0] = pick(UPPER);
        password[1] = pick(LOWER);
        password[2] = pick(DIGITS);
        for (int i = 3; i < LENGTH; i++) {
            password[i] = pick(ALL);
        }
        // Shuffle, so the guaranteed characters aren't always in the first three places.
        for (int i = LENGTH - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            char swap = password[i];
            password[i] = password[j];
            password[j] = swap;
        }
        return new String(password);
    }

    private char pick(String alphabet) {
        return alphabet.charAt(random.nextInt(alphabet.length()));
    }
}
