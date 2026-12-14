package dash.community;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Ban appeals: storage and the state machine. Every submission is stored and every submitter gets a status token, whatever the
 * name is, so the public side cannot tell whether a name is banned. The staff side sees the truth:
 * <ul>
 *   <li>{@code OPEN}: the name was banned when the appeal was sent; staff decide: {@code UNBANNED} (ban removed) or
 *       {@code REJECTED} (with a reason and a cooldown before the next appeal);</li>
 *   <li>{@code NOT_BANNED}: the name was not banned at that moment (closed automatically);</li>
 *   <li>{@code DUPLICATE}: the name already has an open appeal (closed automatically, the text is not kept);</li>
 *   <li>{@code COOLDOWN}: the name was rejected recently (closed automatically, the text is not kept).</li>
 * </ul>
 * The ban details (reason, date, banning staff) are a snapshot taken when the appeal is sent and are shown on the staff side
 * only. Decided and automatically closed appeals are deleted after the retention period. Thread-safe, platform free.
 */
public final class AppealStore {
    public enum Status {
        OPEN, UNBANNED, REJECTED, NOT_BANNED, DUPLICATE, COOLDOWN;

        public static Status parse(String value) {
            try {
                return valueOf(value == null ? "" : value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                return null;
            }
        }
    }

    public static final int MAX_STORED = 2000;

    public record Appeal(String id, String name, String whyBanned, String whyUnban, String evidence, Status status, long createdAt, long decidedAt, String decidedBy,
            String reason, long cooldownUntil, String tokenHash, String banReason, long banCreated, String banSource) {
    }

    public record Submitted(Status status, String id, String token) {
    }

    public record Decision(boolean ok, String message, Appeal appeal) {
    }

    private final Path file;
    private final List<Appeal> items = new ArrayList<>();

    public AppealStore(Path file) {
        this.file = file;
        for (String line : Lines.read(file)) {
            String[] p = Lines.split(line);
            if (p == null || p.length < 15) {
                continue;
            }
            Status status = Status.parse(p[5]);
            if (status == null) {
                continue;
            }
            items.add(new Appeal(p[0], p[1], p[2], p[3], p[4], status, Lines.num(p[6], 0), Lines.num(p[7], 0), p[8], p[9], Lines.num(p[10], 0), p[11], p[12],
                    Lines.num(p[13], 0), p[14]));
            if (items.size() >= MAX_STORED) {
                break;
            }
        }
    }

    private void save() {
        List<String> lines = new ArrayList<>();
        for (Appeal a : items) {
            lines.add(Lines.join(a.id(), a.name(), a.whyBanned(), a.whyUnban(), a.evidence(), a.status().name(), Long.toString(a.createdAt()), Long.toString(a.decidedAt()),
                    a.decidedBy(), a.reason(), Long.toString(a.cooldownUntil()), a.tokenHash(), a.banReason(), Long.toString(a.banCreated()), a.banSource()));
        }
        Lines.write(file, lines);
    }

    public synchronized boolean hasOpen(String name) {
        String key = NameRules.key(name);
        return items.stream().anyMatch(a -> a.status() == Status.OPEN && NameRules.key(a.name()).equals(key));
    }

    /** The end of the cooldown after the newest rejection of {@code name} (0 when there is none or it is over). */
    public synchronized long cooldownUntil(String name, long now) {
        String key = NameRules.key(name);
        long until = 0;
        for (Appeal a : items) {
            if (a.status() == Status.REJECTED && a.cooldownUntil() > now && NameRules.key(a.name()).equals(key)) {
                until = Math.max(until, a.cooldownUntil());
            }
        }
        return until;
    }

    public synchronized int openCount() {
        return (int) items.stream().filter(a -> a.status() == Status.OPEN).count();
    }

    /**
     * Stores a submission. The outcome status is decided here, in a fixed order: duplicate open appeal, cooldown, not banned,
     * else open. For the three automatic outcomes the free text is not kept. The returned token is the only way for the
     * visitor to read the status and is never stored in clear.
     */
    public synchronized Submitted submit(String name, String whyBanned, String whyUnban, String evidence, CommunityPlatform.Ban ban, long now) {
        Status status;
        if (hasOpen(name)) {
            status = Status.DUPLICATE;
        } else if (cooldownUntil(name, now) > 0) {
            status = Status.COOLDOWN;
        } else if (ban == null) {
            status = Status.NOT_BANNED;
        } else {
            status = Status.OPEN;
        }
        boolean keep = status == Status.OPEN;
        String token = ApplicationStore.newToken();
        if (items.size() >= MAX_STORED) {
            // the table is full: drop the oldest closed record so the newest visitor is still served
            for (int i = items.size() - 1; i >= 0; i--) {
                if (items.get(i).status() != Status.OPEN) {
                    items.remove(i);
                    break;
                }
            }
        }
        Appeal a = new Appeal(UUID.randomUUID().toString().substring(0, 8), name, keep ? whyBanned : "", keep ? whyUnban : "", keep ? evidence : "", status, now,
                status == Status.OPEN ? 0 : now, status == Status.OPEN ? "" : "automatic", status == Status.OPEN ? "" : autoNote(status), 0,
                ApplicationStore.hash(token), ban == null ? "" : ban.reason(), ban == null ? 0 : ban.createdMillis(), ban == null ? "" : ban.source());
        items.add(0, a);
        save();
        return new Submitted(status, a.id(), token);
    }

    private static String autoNote(Status status) {
        return switch (status) {
            case NOT_BANNED -> "The name was not banned when the appeal was sent.";
            case DUPLICATE -> "There was already an open appeal for this name.";
            case COOLDOWN -> "The name was rejected recently and is in the cooldown.";
            default -> "";
        };
    }

    public synchronized Optional<Appeal> byToken(String token) {
        if (token == null || token.length() < 16 || token.length() > 80) {
            return Optional.empty();
        }
        byte[] wanted = ApplicationStore.hash(token).getBytes(StandardCharsets.US_ASCII);
        for (Appeal a : items) {
            if (MessageDigest.isEqual(wanted, a.tokenHash().getBytes(StandardCharsets.US_ASCII))) {
                return Optional.of(a);
            }
        }
        return Optional.empty();
    }

    public synchronized Optional<Appeal> byId(String id) {
        return items.stream().filter(a -> a.id().equals(id)).findFirst();
    }

    public synchronized List<Appeal> all() {
        return List.copyOf(items);
    }

    /** OPEN -> UNBANNED or REJECTED (with the cooldown in days); nothing else can be decided. */
    public synchronized Decision decide(String id, boolean unban, String by, String reason, int cooldownDays, long now) {
        for (int i = 0; i < items.size(); i++) {
            Appeal a = items.get(i);
            if (!a.id().equals(id)) {
                continue;
            }
            if (a.status() != Status.OPEN) {
                return new Decision(false, "This appeal was already decided or closed.", a);
            }
            Appeal next = new Appeal(a.id(), a.name(), a.whyBanned(), a.whyUnban(), a.evidence(), unban ? Status.UNBANNED : Status.REJECTED, a.createdAt(), now,
                    by == null ? "" : by, NameRules.line(reason, 300), unban ? 0 : now + Math.max(0, cooldownDays) * 86_400_000L, a.tokenHash(), a.banReason(), a.banCreated(), a.banSource());
            items.set(i, next);
            save();
            return new Decision(true, unban ? "The appeal was accepted." : "The appeal was rejected.", next);
        }
        return new Decision(false, "Appeal not found.", null);
    }

    public synchronized boolean delete(String id) {
        boolean removed = items.removeIf(a -> a.id().equals(id));
        if (removed) {
            save();
        }
        return removed;
    }

    /** Deletes closed appeals older than {@code days} (0 = keep). Open appeals and running cooldowns stay. */
    public synchronized int purge(long now, int days) {
        if (days <= 0) {
            return 0;
        }
        long cutoff = now - days * 86_400_000L;
        int before = items.size();
        items.removeIf(a -> a.status() != Status.OPEN && a.decidedAt() > 0 && a.decidedAt() < cutoff && a.cooldownUntil() < now);
        int removed = before - items.size();
        if (removed > 0) {
            save();
        }
        return removed;
    }
}
