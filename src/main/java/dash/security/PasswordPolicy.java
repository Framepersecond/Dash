package dash.security;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Minimal password rules shared by every place that creates a panel account. */
public final class PasswordPolicy {
    public static final int MIN_LENGTH = 12;
    public static final int MAX_LENGTH = 256;
    private static final int MIN_DISTINCT = 6;
    private static final Set<String> COMMON = Set.of(
            "password1234", "password12345", "passwordpassword", "123456789012", "1234567890123", "qwertyuiop12",
            "qwertzuiop12", "adminadminadmin", "administrator", "minecraft1234", "minecraftserver", "iloveminecraft",
            "letmeinletmein", "changemechangeme", "dashdashdash", "dashpassword");

    private PasswordPolicy() {
    }

    /** Null when the password is acceptable, otherwise a short, user-facing reason. */
    public static String problem(String username, String password) {
        if (password == null || password.length() < MIN_LENGTH || password.length() > MAX_LENGTH) {
            return "Password must contain " + MIN_LENGTH + "-" + MAX_LENGTH + " characters.";
        }
        Set<Integer> distinct = new HashSet<>();
        password.codePoints().forEach(distinct::add);
        if (distinct.size() < MIN_DISTINCT) {
            return "Password is too repetitive: use at least " + MIN_DISTINCT + " different characters.";
        }
        String lower = password.toLowerCase(Locale.ROOT);
        String name = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        if (!name.isEmpty() && (lower.equals(name) || lower.contains(name) && name.length() >= 6
                && lower.length() <= name.length() + 4)) {
            return "Password must not be (or only slightly extend) the user name.";
        }
        if (COMMON.contains(lower)) {
            return "Password is too common.";
        }
        return null;
    }
}
