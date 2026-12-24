package io.github.bartal.cards.world;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Card numbers are secret: they are hashed with a key before anything is stored, and hidden in every message to people. */
public final class CardNumbers {
    /** No bank uses numbers that start with this, so a simulated card can never be a real one. */
    static final String TEST_PREFIX = "999999";
    private final SecretKeySpec key;
    private final ThreadLocal<Mac> macs = ThreadLocal.withInitial(this::mac);

    public CardNumbers(String secret) {
        if (secret == null || secret.length() < 16) throw new IllegalArgumentException("The card secret needs at least 16 characters");
        key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    private Mac mac() {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** There are few enough card numbers to try them all against a plain hash. The key prevents that. */
    public String hash(String number) {
        return HexFormat.of().formatHex(macs.get().doFinal(number.getBytes(StandardCharsets.US_ASCII)), 0, 16);
    }

    public static String hide(String number) {
        return number.length() < 13 ? "****" : number.substring(0, 6) + "*".repeat(number.length() - 10) + number.substring(number.length() - 4);
    }

    static String number(int index) {
        String start = TEST_PREFIX + "%09d".formatted(index);
        return start + checkDigit(start);
    }

    private static int checkDigit(String start) {
        for (int digit = 0; digit < 10; digit++) if (valid(start + digit)) return digit;
        throw new IllegalStateException();
    }

    /** The Luhn check, which catches a mistyped digit. */
    public static boolean valid(String number) {
        if (number == null || number.length() < 13 || number.length() > 19) return false;
        int sum = 0;
        for (int i = 0; i < number.length(); i++) {
            int digit = number.charAt(number.length() - 1 - i) - '0';
            if (digit < 0 || digit > 9) return false;
            if (i % 2 == 1) digit = digit > 4 ? digit * 2 - 9 : digit * 2;
            sum += digit;
        }
        return sum % 10 == 0;
    }
}
