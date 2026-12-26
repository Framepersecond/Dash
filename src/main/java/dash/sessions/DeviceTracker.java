package dash.sessions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Remembers, per user, the devices (hash of browser family + system family + coarse address) that signed in before,
 * and raises an alert when a known user signs in from one it has not seen. The first device of an account is learned
 * silently. Alerts are kept per recipient (the user, and the main admin for admin accounts) until they are read.
 * Only hashes and short labels are stored; the file is owner-only where the file system supports it. Platform free.
 */
public final class DeviceTracker {
    public static final int MAX_DEVICES = 30;
    public static final int MAX_ALERTS = 30;

    /** What the panel knows about accounts. */
    public interface Directory {
        boolean isAdmin(String user);

        /** The main admin, or empty. */
        String mainAdmin();
    }

    @FunctionalInterface
    public interface Audit {
        void log(String action, String detail, String actor, String ip);
    }

    @FunctionalInterface
    public interface Notifier {
        void securityEvent(String title, String message);
    }

    /** {@code NEW_COUNTRY}: a known device, but the sign-in came from a country this account never used before. */
    public enum Outcome { FIRST_DEVICE, KNOWN, NEW_DEVICE, NEW_COUNTRY }

    public record Device(String hash, String label, long first, long last, String network) {
    }

    /**
     * {@code kind}: device (your account), admin-device (an admin account), country / admin-country (a known device from a
     * new country), revoked (a session was ended for you). {@code country} is a two-letter code or "".
     */
    public record Alert(String recipient, long time, String kind, String subject, String label, String ip, boolean seen, String country) {
        public Alert {
            country = country == null ? "" : country;
        }

        public Alert(String recipient, long time, String kind, String subject, String label, String ip, boolean seen) {
            this(recipient, time, kind, subject, label, ip, seen, "");
        }
    }

    public static final int MAX_COUNTRIES = 30;

    private final Path file;
    private final Directory directory;
    private final Audit audit;
    private final Notifier notifier;
    private final LongSupplier clock;
    private final Object lock = new Object();
    private final Map<String, Map<String, Device>> devices = new LinkedHashMap<>();
    private final List<Alert> alerts = new ArrayList<>();
    /** user (lower case) -> country code -> last sign-in from there. */
    private final Map<String, Map<String, Long>> countries = new LinkedHashMap<>();
    private volatile Supplier<LoginAlerts.Settings> policy = () -> LoginAlerts.Settings.DEFAULTS;
    private volatile Consumer<String> ops = line -> { };

    public DeviceTracker(Path file, Directory directory, Audit audit, Notifier notifier) {
        this(file, directory, audit, notifier, System::currentTimeMillis);
    }

    public DeviceTracker(Path file, Directory directory, Audit audit, Notifier notifier, LongSupplier clock) {
        this.file = file;
        this.directory = directory;
        this.audit = audit == null ? (a, d, u, i) -> { } : audit;
        this.notifier = notifier == null ? (t, m) -> { } : notifier;
        this.clock = clock;
        load();
    }

    /**
     * Where alerts go besides the panel: {@code policy} is read on every sign-in (Discord on/off, in-game on/off, country
     * header on/off), {@code ops} sends one chat line to the operators in game (null: no game).
     */
    public void configureAlerts(Supplier<LoginAlerts.Settings> policy, Consumer<String> ops) {
        this.policy = policy == null ? () -> LoginAlerts.Settings.DEFAULTS : policy;
        this.ops = ops == null ? line -> { } : ops;
    }

    private LoginAlerts.Settings settings() {
        try {
            LoginAlerts.Settings s = policy.get();
            return s == null ? LoginAlerts.Settings.DEFAULTS : s;
        } catch (RuntimeException ex) {
            return LoginAlerts.Settings.DEFAULTS;
        }
    }

    /** Called for every new session. Never throws. */
    public Outcome observe(String user, String userAgent, String ip) {
        return observe(user, userAgent, ip, "");
    }

    /**
     * Called for every new session; {@code country} is the two-letter code from {@link LoginCountry} or "". The first
     * country of an account is learned silently (also for accounts that signed in before countries were known). Never throws.
     */
    public Outcome observe(String user, String userAgent, String ip, String country) {
        if (user == null || user.isBlank()) {
            return Outcome.KNOWN;
        }
        LoginAlerts.Settings settings = settings();
        String cc = settings.country() ? LoginCountry.clean(country) : "";
        String key = user.toLowerCase(Locale.ROOT);
        DeviceInfo info = DeviceInfo.parse(userAgent);
        String hash = DeviceInfo.fingerprint(user, userAgent, ip);
        String network = DeviceInfo.coarseIp(ip);
        long now = clock.getAsLong();
        Outcome outcome;
        boolean newCountry = false;
        boolean admin = false;
        String mainAdmin = "";
        synchronized (lock) {
            Map<String, Device> known = devices.computeIfAbsent(key, k -> new LinkedHashMap<>());
            Device existing = known.get(hash);
            if (existing != null) {
                known.put(hash, new Device(hash, existing.label(), existing.first(), now, network));
                outcome = Outcome.KNOWN;
            } else {
                outcome = known.isEmpty() ? Outcome.FIRST_DEVICE : Outcome.NEW_DEVICE;
                known.put(hash, new Device(hash, info.label(), now, now, network));
                while (known.size() > MAX_DEVICES) {
                    known.remove(known.keySet().iterator().next());
                }
            }
            if (!cc.isEmpty()) {
                Map<String, Long> seen = countries.computeIfAbsent(key, k -> new LinkedHashMap<>());
                newCountry = !seen.isEmpty() && !seen.containsKey(cc) && outcome != Outcome.FIRST_DEVICE;
                seen.remove(cc);
                seen.put(cc, now);
                while (seen.size() > MAX_COUNTRIES) {
                    seen.remove(seen.keySet().iterator().next());
                }
            }
            if (outcome == Outcome.KNOWN && newCountry) {
                outcome = Outcome.NEW_COUNTRY;
            }
            if (outcome == Outcome.NEW_DEVICE || outcome == Outcome.NEW_COUNTRY) {
                String kind = outcome == Outcome.NEW_DEVICE ? "device" : "country";
                addAlert(new Alert(user, now, kind, user, info.label(), ip == null ? "" : ip, false, cc));
                try {
                    admin = directory != null && directory.isAdmin(user);
                    mainAdmin = directory == null || directory.mainAdmin() == null ? "" : directory.mainAdmin();
                } catch (RuntimeException ignored) {
                    admin = false;
                }
                if (admin && !mainAdmin.isBlank() && !mainAdmin.equalsIgnoreCase(user)) {
                    addAlert(new Alert(mainAdmin, now, "admin-" + kind, user, info.label(), ip == null ? "" : ip, false, cc));
                }
            }
            save();
        }
        String where = " network=" + network + (cc.isEmpty() ? "" : " country=" + cc);
        if (outcome == Outcome.FIRST_DEVICE) {
            safeAudit("DEVICE_FIRST", "user=" + user + " device=" + info.label() + where, user, ip);
        } else if (outcome == Outcome.NEW_DEVICE || outcome == Outcome.NEW_COUNTRY) {
            safeAudit(outcome == Outcome.NEW_DEVICE ? "NEW_DEVICE" : "NEW_COUNTRY", "user=" + user + " device=" + info.label() + where
                    + (newCountry && outcome == Outcome.NEW_DEVICE ? " new_country=true" : "") + (admin ? " admin=true" : ""), user, ip);
            LoginAlerts.Event event = new LoginAlerts.Event(user, admin, outcome == Outcome.NEW_DEVICE, newCountry, info.label(), cc, ip);
            if (settings.discord()) {
                try {
                    notifier.securityEvent(LoginAlerts.title(event), LoginAlerts.text(event));
                } catch (RuntimeException ignored) {
                    // best effort
                }
            }
            if (settings.ingame()) {
                try {
                    ops.accept(LoginAlerts.title(event) + ": " + LoginAlerts.text(event));
                } catch (RuntimeException ignored) {
                    // best effort
                }
            }
        }
        return outcome;
    }

    /** Countries this account signed in from (codes, oldest first). */
    public List<String> countries(String user) {
        synchronized (lock) {
            Map<String, Long> seen = countries.get(user == null ? "" : user.toLowerCase(Locale.ROOT));
            return seen == null ? List.of() : new ArrayList<>(seen.keySet());
        }
    }

    /** A note for a user, shown with the alerts (for example "a session of yours was ended by an admin"). */
    public void note(String recipient, String kind, String subject, String label, String ip) {
        if (recipient == null || recipient.isBlank()) {
            return;
        }
        synchronized (lock) {
            addAlert(new Alert(recipient, clock.getAsLong(), kind, subject == null ? "" : subject, label == null ? "" : label,
                    ip == null ? "" : ip, false));
            save();
        }
    }

    /**
     * A security note about an account itself (not a sign-in): kept in the alerts of {@code recipient} and, like a new
     * device, reported to Discord and to operators in game when those are switched on. {@code message} is English.
     */
    public void securityNote(String recipient, String kind, String subject, String ip, String title, String message) {
        note(recipient, kind, subject, "", ip);
        LoginAlerts.Settings settings = settings();
        try {
            if (settings.discord()) {
                notifier.securityEvent(title, message);
            }
            if (settings.ingame()) {
                ops.accept(title + ": " + message);
            }
        } catch (RuntimeException ignored) {
            // best effort
        }
    }

    public List<Alert> alerts(String recipient) {
        synchronized (lock) {
            List<Alert> out = new ArrayList<>();
            for (int i = alerts.size() - 1; i >= 0; i--) {
                if (alerts.get(i).recipient().equalsIgnoreCase(recipient)) {
                    out.add(alerts.get(i));
                }
            }
            return out;
        }
    }

    public int unseen(String recipient) {
        if (recipient == null || recipient.isBlank()) {
            return 0;
        }
        synchronized (lock) {
            int count = 0;
            for (Alert a : alerts) {
                if (!a.seen() && a.recipient().equalsIgnoreCase(recipient)) {
                    count++;
                }
            }
            return count;
        }
    }

    public void markSeen(String recipient) {
        synchronized (lock) {
            boolean changed = false;
            for (int i = 0; i < alerts.size(); i++) {
                Alert a = alerts.get(i);
                if (!a.seen() && a.recipient().equalsIgnoreCase(recipient)) {
                    alerts.set(i, new Alert(a.recipient(), a.time(), a.kind(), a.subject(), a.label(), a.ip(), true, a.country()));
                    changed = true;
                }
            }
            if (changed) {
                save();
            }
        }
    }

    public List<Device> devices(String user) {
        synchronized (lock) {
            Map<String, Device> known = devices.get(user == null ? "" : user.toLowerCase(Locale.ROOT));
            return known == null ? List.of() : new ArrayList<>(known.values());
        }
    }

    /** The account was deleted. */
    public void forgetUser(String user) {
        if (user == null) {
            return;
        }
        synchronized (lock) {
            boolean changed = devices.remove(user.toLowerCase(Locale.ROOT)) != null;
            changed |= countries.remove(user.toLowerCase(Locale.ROOT)) != null;
            changed |= alerts.removeIf(a -> a.recipient().equalsIgnoreCase(user)
                    || (a.kind().startsWith("admin-") && a.subject().equalsIgnoreCase(user)));
            if (changed) {
                save();
            }
        }
    }

    // ------------------------------------------------------------------ persistence

    private void addAlert(Alert alert) {
        alerts.add(alert);
        int own = 0;
        for (int i = alerts.size() - 1; i >= 0; i--) {
            if (alerts.get(i).recipient().equalsIgnoreCase(alert.recipient()) && ++own > MAX_ALERTS) {
                alerts.remove(i);
            }
        }
    }

    private void safeAudit(String action, String detail, String actor, String ip) {
        try {
            audit.log(action, detail, actor, ip);
        } catch (RuntimeException ignored) {
            // audit is best effort here
        }
    }

    private static String enc(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
    }

    private static String dec(String text) {
        return new String(Base64.getUrlDecoder().decode(text), StandardCharsets.UTF_8);
    }

    private void save() {
        if (file == null) {
            return;
        }
        StringBuilder out = new StringBuilder();
        devices.forEach((user, known) -> known.values().forEach(d -> out.append("d\t").append(enc(user)).append('\t').append(d.hash())
                .append('\t').append(enc(d.label())).append('\t').append(d.first()).append('\t').append(d.last()).append('\t')
                .append(enc(d.network())).append('\n')));
        for (Alert a : alerts) {
            out.append("a\t").append(enc(a.recipient())).append('\t').append(a.time()).append('\t').append(enc(a.kind())).append('\t')
                    .append(enc(a.subject())).append('\t').append(enc(a.label())).append('\t').append(enc(a.ip())).append('\t')
                    .append(a.seen() ? "1" : "0").append('\t').append(enc(a.country())).append('\n');
        }
        countries.forEach((user, seen) -> seen.forEach((cc, last) -> out.append("c\t").append(enc(user)).append('\t').append(cc)
                .append('\t').append(last).append('\n')));
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, out, StandardCharsets.UTF_8);
            try {
                Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException | IOException ignored) {
                // not a POSIX file system
            }
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ignored) {
            // the next change tries again
        }
    }

    private void load() {
        if (file == null || !Files.isRegularFile(file)) {
            return;
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String[] p = line.split("\t", -1);
                try {
                    if (p[0].equals("d") && p.length == 7) {
                        devices.computeIfAbsent(dec(p[1]), k -> new LinkedHashMap<>())
                                .put(p[2], new Device(p[2], dec(p[3]), Long.parseLong(p[4]), Long.parseLong(p[5]), dec(p[6])));
                    } else if (p[0].equals("a") && (p.length == 8 || p.length == 9)) {
                        alerts.add(new Alert(dec(p[1]), Long.parseLong(p[2]), dec(p[3]), dec(p[4]), dec(p[5]), dec(p[6]), p[7].equals("1"),
                                p.length == 9 ? LoginCountry.clean(dec(p[8])) : ""));
                    } else if (p[0].equals("c") && p.length == 4 && !LoginCountry.clean(p[2]).isEmpty()) {
                        countries.computeIfAbsent(dec(p[1]), k -> new LinkedHashMap<>()).put(LoginCountry.clean(p[2]), Long.parseLong(p[3]));
                    }
                } catch (RuntimeException ignored) {
                    // a damaged line is dropped
                }
            }
        } catch (IOException ignored) {
            // start empty
        }
    }
}
