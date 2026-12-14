package dash.mfa;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * One-time recovery codes for accounts that lost their authenticator. A code is ten characters of an unambiguous
 * alphabet (about 50 bits), shown as {@code xxxxx-xxxxx}. Only {@code salt:SHA-256(salt + code)} is stored, and a code
 * works exactly once. Platform free.
 */
public final class RecoveryCodes {
    public static final int COUNT = 10;
    private static final String ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private RecoveryCodes() {
    }

    /** Fresh codes in display form. */
    public static List<String> generate() {
        List<String> codes = new ArrayList<>();
        while (codes.size() < COUNT) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 10; i++) {
                sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
                if (i == 4) {
                    sb.append('-');
                }
            }
            if (!codes.contains(sb.toString())) {
                codes.add(sb.toString());
            }
        }
        return codes;
    }

    public static String normalize(String input) {
        return input == null ? "" : input.toLowerCase(Locale.ROOT).replaceAll("[\s-]", "");
    }

    /** True when the (normalized) input looks like a recovery code and not like a 6 digit TOTP code. */
    public static boolean looksLikeRecoveryCode(String input) {
        String n = normalize(input);
        return n.length() == 10 && n.chars().allMatch(c -> ALPHABET.indexOf(c) >= 0);
    }

    /** Storage form of a code: {@code salt:hash} (hex). */
    public static String hash(String code) {
        byte[] salt = new byte[8];
        RANDOM.nextBytes(salt);
        String saltHex = HexFormat.of().formatHex(salt);
        return saltHex + ":" + digest(saltHex, normalize(code));
    }

    /** Index of the stored entry that matches, or -1. All entries are compared (no early exit). */
    public static int match(List<String> stored, String input) {
        String n = normalize(input);
        int found = -1;
        for (int i = 0; i < stored.size(); i++) {
            String[] parts = stored.get(i).split(":", 2);
            if (parts.length != 2) {
                continue;
            }
            boolean eq = MessageDigest.isEqual(digest(parts[0], n).getBytes(StandardCharsets.US_ASCII),
                    parts[1].getBytes(StandardCharsets.US_ASCII));
            if (eq && found < 0) {
                found = i;
            }
        }
        return found;
    }

    private static String digest(String saltHex, String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((saltHex + code).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
