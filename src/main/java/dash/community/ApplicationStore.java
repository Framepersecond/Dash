package dash.community;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Whitelist applications: storage and the state machine {@code PENDING -> APPROVED | REJECTED} (a decision is final; a
 * rejected player applies again with a new application). A visitor gets a one-time status token when the application is
 * stored; only its SHA-256 is kept, so the token cannot be recovered from the file. Decided applications are deleted after the
 * retention period ({@link #purge}). Thread-safe, platform free. The module decides what to do with the outcome (whitelist,
 * notification); this class only keeps the records.
 */
public final class ApplicationStore {
    public enum Status {
        PENDING, APPROVED, REJECTED;

        public static Status parse(String value) {
            try {
                return valueOf(value == null ? "" : value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                return null;
            }
        }
    }

    public static final int MAX_STORED = 2000;
    public static final int MAX_ANSWERS = 5;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String SEP = "\u001f";

    /**
     * @param publicReason the text the applicant may read on the status page (empty for automatic rejections)
     * @param reason       the staff-side reason / note
     * @param mojang       {@code verified}, {@code unverified} or {@code none}
     * @param welcomePending approved and the player has not been greeted in game yet
     */
    public record Application(String id, String name, String uuid, String discord, List<String> answers, Status status, long createdAt,
            long decidedAt, String decidedBy, String reason, String publicReason, String tokenHash, String mojang, boolean welcomePending) {
    }

    public record Submitted(boolean ok, String message, String id, String token) {
    }

    public record Decision(boolean ok, String message, Application application) {
    }

    private final Path file;
    private final List<Application> items = new ArrayList<>();

    public ApplicationStore(Path file) {
        this.file = file;
        for (String line : Lines.read(file)) {
            String[] p = Lines.split(line);
            if (p == null || p.length < 14) {
                continue;
            }
            Status status = Status.parse(p[5]);
            if (status == null) {
                continue;
            }
            List<String> answers = p[4].isEmpty() ? List.of() : List.of(p[4].split(SEP, -1));
            items.add(new Application(p[0], p[1], p[2], p[3], answers, status, Lines.num(p[6], 0), Lines.num(p[7], 0), p[8], p[9], p[10], p[11], p[12], "1".equals(p[13])));
            if (items.size() >= MAX_STORED) {
                break;
            }
        }
    }

    private void save() {
        List<String> lines = new ArrayList<>();
        for (Application a : items) {
            lines.add(Lines.join(a.id(), a.name(), a.uuid(), a.discord(), String.join(SEP, a.answers()), a.status().name(), Long.toString(a.createdAt()),
                    Long.toString(a.decidedAt()), a.decidedBy(), a.reason(), a.publicReason(), a.tokenHash(), a.mojang(), a.welcomePending() ? "1" : "0"));
        }
        Lines.write(file, lines);
    }

    public static String newToken() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((token == null ? "" : token).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public synchronized boolean hasPending(String name) {
        String key = NameRules.key(name);
        return items.stream().anyMatch(a -> a.status() == Status.PENDING && NameRules.key(a.name()).equals(key));
    }

    /**
     * True when an automatic rejection (a banned name) for {@code name} is younger than {@code millis}. The module treats it like a
     * pending application for the duplicate rule, so a banned name cannot be told apart by sending the form twice.
     */
    public synchronized boolean hasRecentAutoRejection(String name, long now, long millis) {
        String key = NameRules.key(name);
        return items.stream().anyMatch(a -> a.status() == Status.REJECTED && "automatic".equals(a.decidedBy()) && now - a.createdAt() < millis
                && NameRules.key(a.name()).equals(key));
    }

    public synchronized int pendingCount() {
        return (int) items.stream().filter(a -> a.status() == Status.PENDING).count();
    }

    /**
     * Stores a new application. {@code autoRejectReason} (not null) stores it already rejected with that staff-side note and no
     * public reason (a banned name): the visitor sees the normal "received" answer. Returns the one-time token.
     */
    public synchronized Submitted submit(String name, String uuid, String discord, List<String> answers, String mojang, String autoRejectReason, int maxPending, long now) {
        if (autoRejectReason == null) {
            if (hasPending(name)) {
                return new Submitted(false, "There is already a pending application for this name.", "", "");
            }
            if (pendingCount() >= Math.max(1, maxPending)) {
                return new Submitted(false, "Too many applications are waiting right now. Please try again later.", "", "");
            }
        }
        if (items.size() >= MAX_STORED) {
            return new Submitted(false, "The application list is full. Please try again later.", "", "");
        }
        String token = newToken();
        boolean auto = autoRejectReason != null;
        List<String> clean = new ArrayList<>();
        for (String answer : answers == null ? List.<String>of() : answers) {
            if (clean.size() < MAX_ANSWERS) {
                clean.add(answer == null ? "" : answer.replace(SEP, " "));
            }
        }
        Application a = new Application(UUID.randomUUID().toString().substring(0, 8), name, uuid == null ? "" : uuid, discord == null ? "" : discord, clean,
                auto ? Status.REJECTED : Status.PENDING, now, auto ? now : 0, auto ? "automatic" : "", auto ? autoRejectReason : "", "", hash(token),
                mojang == null ? "none" : mojang, false);
        items.add(0, a);
        save();
        return new Submitted(true, "Application received.", a.id(), token);
    }

    public synchronized Optional<Application> byToken(String token) {
        if (token == null || token.length() < 16 || token.length() > 80) {
            return Optional.empty();
        }
        byte[] wanted = hash(token).getBytes(StandardCharsets.US_ASCII);
        for (Application a : items) {
            if (MessageDigest.isEqual(wanted, a.tokenHash().getBytes(StandardCharsets.US_ASCII))) {
                return Optional.of(a);
            }
        }
        return Optional.empty();
    }

    public synchronized Optional<Application> byId(String id) {
        return items.stream().filter(a -> a.id().equals(id)).findFirst();
    }

    public synchronized List<Application> all() {
        return List.copyOf(items);
    }

    /** PENDING -> APPROVED/REJECTED; any other transition is refused. */
    public synchronized Decision decide(String id, boolean approve, String by, String reason, String publicReason, boolean welcome, long now) {
        for (int i = 0; i < items.size(); i++) {
            Application a = items.get(i);
            if (!a.id().equals(id)) {
                continue;
            }
            if (a.status() != Status.PENDING) {
                return new Decision(false, "This application was already decided.", a);
            }
            Application next = new Application(a.id(), a.name(), a.uuid(), a.discord(), a.answers(), approve ? Status.APPROVED : Status.REJECTED, a.createdAt(), now,
                    by == null ? "" : by, NameRules.line(reason, 300), approve ? "" : NameRules.line(publicReason, 300), a.tokenHash(), a.mojang(), approve && welcome);
            items.set(i, next);
            save();
            return new Decision(true, approve ? "Application approved." : "Application rejected.", next);
        }
        return new Decision(false, "Application not found.", null);
    }

    public synchronized boolean delete(String id) {
        boolean removed = items.removeIf(a -> a.id().equals(id));
        if (removed) {
            save();
        }
        return removed;
    }

    /** The one-time in-game greeting for a player whose application was approved (marks it as sent). */
    public synchronized boolean takeWelcome(String name) {
        String key = NameRules.key(name);
        for (int i = 0; i < items.size(); i++) {
            Application a = items.get(i);
            if (a.welcomePending() && a.status() == Status.APPROVED && NameRules.key(a.name()).equals(key)) {
                items.set(i, new Application(a.id(), a.name(), a.uuid(), a.discord(), a.answers(), a.status(), a.createdAt(), a.decidedAt(), a.decidedBy(), a.reason(),
                        a.publicReason(), a.tokenHash(), a.mojang(), false));
                save();
                return true;
            }
        }
        return false;
    }

    /** Deletes decided applications older than {@code days} (0 = keep). Returns how many were removed. */
    public synchronized int purge(long now, int days) {
        if (days <= 0) {
            return 0;
        }
        long cutoff = now - days * 86_400_000L;
        int before = items.size();
        items.removeIf(a -> a.status() != Status.PENDING && a.decidedAt() > 0 && a.decidedAt() < cutoff);
        int removed = before - items.size();
        if (removed > 0) {
            save();
        }
        return removed;
    }
}
