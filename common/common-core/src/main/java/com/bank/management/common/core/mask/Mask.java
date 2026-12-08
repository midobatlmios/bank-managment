package com.bank.management.common.core.mask;

/** Mask PII with these helpers before logging; never log raw email, national ID, or account number. */
public final class Mask {
    private static final char MASK_CHARACTER = '*';

    private Mask() {
    }

    public static String email(String value) {
        if (value == null) {
            return null;
        }

        int atIndex = value.lastIndexOf('@');
        if (atIndex <= 0 || atIndex == value.length() - 1) {
            return maskAll(value);
        }

        String localPart = value.substring(0, atIndex);
        String maskedLocalPart = localPart.charAt(0)
                + String.valueOf(MASK_CHARACTER).repeat(localPart.length() - 1);
        return maskedLocalPart + value.substring(atIndex);
    }

    public static String nationalId(String value) {
        return maskAllButLast(value, 2);
    }

    public static String accountNumber(String value) {
        return maskAllButLast(value, 4);
    }

    /** First name and the initial of the last name: {@code Yassine A.} */
    public static String personName(String firstName, String lastName) {
        // By code point: charAt(0) would cut some rare characters in half.
        return firstName + " " + Character.toString(Character.toUpperCase(lastName.codePointAt(0))) + ".";
    }

    private static String maskAllButLast(String value, int visibleCharacters) {
        if (value == null) {
            return null;
        }
        if (value.length() <= visibleCharacters) {
            return maskAll(value);
        }
        return String.valueOf(MASK_CHARACTER).repeat(value.length() - visibleCharacters)
                + value.substring(value.length() - visibleCharacters);
    }

    private static String maskAll(String value) {
        return String.valueOf(MASK_CHARACTER).repeat(value.length());
    }
}
