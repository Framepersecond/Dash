package dash.update;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Version ordering for plugin versions that follow no standard: {@code 1.2.3}, {@code v2.0}, {@code 1.0.0-beta.2},
 * {@code 5.0.0-SNAPSHOT}, {@code 1.21.3-R0.1}, {@code 2024.10.5}, {@code 3.4_hotfix}, {@code b123}, {@code latest}.
 *
 * <p>A version is split into a numeric <em>release</em> part (leading numbers separated by dots or underscores, missing
 * trailing zeros do not matter: {@code 1.0 == 1.0.0}) and a <em>qualifier</em> (everything after it, build metadata after
 * {@code +} is ignored). Qualifier words rank like Maven: dev/snapshot < alpha < beta < milestone < rc < (nothing = release)
 * < patch/hotfix; an unknown word ranks just above a release so a custom suffix never looks older than the plain version.
 * Texts without any number fall back to a natural-order text comparison, so the order is always total and consistent.
 * Platform free.
 */
public final class VersionOrder {
    private VersionOrder() {
    }

    /** A parsed version. */
    public record Parsed(List<BigInteger> release, List<Object> qualifier, boolean hasNumber, String original) {
        public boolean isPrerelease() {
            return !qualifier.isEmpty() && rank(qualifier) < RELEASE_RANK;
        }
    }

    private static final int RELEASE_RANK = 50;

    public static Parsed parse(String raw) {
        String text = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        String original = raw == null ? "" : raw.trim();
        int plus = text.indexOf('+');
        if (plus >= 0) {
            text = text.substring(0, plus);
        }
        // "v1.2", "ver1.2", "version 1.2", "release-1.2": drop a leading word when a number follows.
        text = text.replaceFirst("^(?:version|ver|release|rel|v)[\\s_-]*(?=\\d)", "");
        List<BigInteger> release = new ArrayList<>();
        int i = 0;
        while (i < text.length() && Character.isDigit(text.charAt(i))) {
            int start = i;
            while (i < text.length() && Character.isDigit(text.charAt(i))) {
                i++;
            }
            release.add(new BigInteger(text.substring(start, Math.min(i, start + 40))));
            if (i + 1 < text.length() && (text.charAt(i) == '.' || text.charAt(i) == '_') && Character.isDigit(text.charAt(i + 1))) {
                i++;
            } else {
                break;
            }
        }
        List<Object> qualifier = tokens(text.substring(i));
        boolean hasNumber = !release.isEmpty();
        if (!hasNumber) {
            // No leading number ("b123", "latest", "git-Paper-81"): everything is the qualifier, compared naturally.
            qualifier = tokens(text);
            return new Parsed(release, qualifier, containsNumber(qualifier), original);
        }
        // A plain "-" or "." after the release with only a bare word like "final"/"release" is a release.
        while (!release.isEmpty() && release.get(release.size() - 1).signum() == 0 && release.size() > 1) {
            release.remove(release.size() - 1);
        }
        return new Parsed(release, qualifier, true, original);
    }

    private static boolean containsNumber(List<Object> tokens) {
        for (Object token : tokens) {
            if (token instanceof BigInteger) {
                return true;
            }
        }
        return false;
    }

    /** Splits a qualifier into numbers and words ({@code beta.2} gives beta, 2). */
    private static List<Object> tokens(String text) {
        List<Object> out = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (Character.isDigit(c)) {
                int start = i;
                while (i < text.length() && Character.isDigit(text.charAt(i))) {
                    i++;
                }
                out.add(new BigInteger(text.substring(start, Math.min(i, start + 40))));
            } else if (Character.isLetter(c)) {
                int start = i;
                while (i < text.length() && Character.isLetter(text.charAt(i))) {
                    i++;
                }
                out.add(text.substring(start, i));
            } else {
                i++;
            }
        }
        return out;
    }

    private static int wordRank(String word) {
        return switch (word) {
            case "dev", "snapshot", "nightly" -> 10;
            case "alpha", "a", "preview" -> 20;
            case "beta", "b" -> 30;
            case "milestone", "m" -> 35;
            case "pre" -> 40;
            case "rc", "cr", "candidate" -> 45;
            case "final", "ga", "release", "stable", "r" -> RELEASE_RANK;
            case "sp", "patch", "hotfix", "fix", "post" -> 60;
            default -> 55;
        };
    }

    /** Rank of the first word of a qualifier: below {@link #RELEASE_RANK} = pre-release. */
    private static int rank(List<Object> qualifier) {
        for (Object token : qualifier) {
            if (token instanceof String word) {
                return wordRank(word);
            }
        }
        return RELEASE_RANK + 1; // only numbers after the release ("1.0-2"): a later build of the release
    }

    public static int compare(String left, String right) {
        Parsed a = parse(left);
        Parsed b = parse(right);
        if (!a.hasNumber() && !b.hasNumber()) {
            return compareTokens(a.qualifier(), b.qualifier());
        }
        if (!a.hasNumber() || !b.hasNumber()) {
            // A number-less text ("latest") and a real version: the real version wins, deterministically.
            return a.hasNumber() ? 1 : -1;
        }
        int size = Math.max(a.release().size(), b.release().size());
        for (int i = 0; i < size; i++) {
            BigInteger x = i < a.release().size() ? a.release().get(i) : BigInteger.ZERO;
            BigInteger y = i < b.release().size() ? b.release().get(i) : BigInteger.ZERO;
            int c = x.compareTo(y);
            if (c != 0) {
                return c;
            }
        }
        boolean qa = a.qualifier().isEmpty();
        boolean qb = b.qualifier().isEmpty();
        if (qa && qb) {
            return 0;
        }
        int ra = qa ? RELEASE_RANK : rank(a.qualifier());
        int rb = qb ? RELEASE_RANK : rank(b.qualifier());
        if (ra != rb) {
            return Integer.compare(ra, rb);
        }
        if (qa || qb) {
            return 0; // "1.0" and "1.0-final"
        }
        return compareTokens(a.qualifier(), b.qualifier());
    }

    private static int compareTokens(List<Object> a, List<Object> b) {
        int size = Math.max(a.size(), b.size());
        for (int i = 0; i < size; i++) {
            if (i >= a.size()) {
                return b.get(i) instanceof BigInteger n && n.signum() == 0 ? 0 : -1;
            }
            if (i >= b.size()) {
                return a.get(i) instanceof BigInteger n && n.signum() == 0 ? 0 : 1;
            }
            Object x = a.get(i);
            Object y = b.get(i);
            int c;
            if (x instanceof BigInteger nx && y instanceof BigInteger ny) {
                c = nx.compareTo(ny);
            } else if (x instanceof String sx && y instanceof String sy) {
                int rx = wordRank(sx);
                int ry = wordRank(sy);
                c = rx != ry ? Integer.compare(rx, ry) : sx.compareTo(sy);
            } else {
                c = x instanceof BigInteger ? 1 : -1; // numbers sort above words at the same position
            }
            if (c != 0) {
                return c;
            }
        }
        return 0;
    }

    /** True when {@code to} is a newer version than {@code from}. */
    public static boolean isNewer(String from, String to) {
        return compare(to, from) > 0;
    }

    /**
     * A patch update: both are plain releases with the same major and minor number and the second has a higher patch
     * number (1.4.2 to 1.4.3). Pre-releases and anything that does not parse as a release never count.
     */
    public static boolean isPatchUpdate(String from, String to) {
        Parsed a = parse(from);
        Parsed b = parse(to);
        if (!a.hasNumber() || !b.hasNumber() || a.isPrerelease() || b.isPrerelease()
                || !a.qualifier().isEmpty() || !b.qualifier().isEmpty()) {
            return false;
        }
        BigInteger a0 = at(a, 0);
        BigInteger b0 = at(b, 0);
        BigInteger a1 = at(a, 1);
        BigInteger b1 = at(b, 1);
        return a0.equals(b0) && a1.equals(b1) && compare(from, to) < 0;
    }

    private static BigInteger at(Parsed p, int index) {
        return index < p.release().size() ? p.release().get(index) : BigInteger.ZERO;
    }

    /** "release", "beta" or "alpha" in Modrinth terms, guessed from a version text (used for GitHub tags). */
    public static String guessType(String version) {
        Parsed p = parse(version);
        if (!p.isPrerelease()) {
            return "release";
        }
        int rank = rank(p.qualifier());
        return rank <= 25 ? "alpha" : "beta";
    }
}
