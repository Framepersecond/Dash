package dash.mfa;

import dash.security.FilePermissions;
import dash.security.LoginRateLimiter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.LongSupplier;

/**
 * Two-factor state and logic for every panel user: TOTP, recovery codes, passkeys, the policy, login tickets and
 * one-time WebAuthn challenges. Platform free (no Bukkit, no panel classes); the panel talks to it through
 * {@link TwoFactorHttp} and the page module.
 *
 * <p>Storage: one file ({@code twofa.dat}) in the panel data folder, encrypted as a whole with {@link SecretVault}
 * (key in {@code twofa.key}). Nothing secret is ever returned except the one-time enrolment secret and the freshly
 * generated recovery codes, which the caller shows once.
 *
 * <p>Fail-closed: when the store exists but cannot be decrypted ({@link #usable()} is false), password logins are
 * refused by the panel until an operator resets it from the console. Silently treating everybody as "no 2FA" would be a
 * bypass.
 */
public final class TwoFactorService {
    /** Audit sink: action, detail, actor, ip. */
    public interface Audit {
        void log(String action, String detail, String actor, String ip);
    }

    /** What the panel knows about its accounts (for the policy and the overview). */
    public interface Directory {
        List<String> roles();

        List<String> users();

        String roleOf(String user);

        boolean bridgeUser(String user);

        boolean mainAdmin(String user);

        /** The account has a local password (SSO-only accounts do not and cannot confirm with one). */
        default boolean hasPassword(String user) {
            return true;
        }
    }

    private static final Directory NO_DIRECTORY = new Directory() {
        @Override
        public List<String> roles() {
            return List.of();
        }

        @Override
        public List<String> users() {
            return List.of();
        }

        @Override
        public String roleOf(String user) {
            return "";
        }

        @Override
        public boolean bridgeUser(String user) {
            return false;
        }

        @Override
        public boolean mainAdmin(String user) {
            return false;
        }
    };

    public static final int MAX_PASSKEYS = 10;
    public static final long TICKET_TTL_MS = 5 * 60_000L;
    public static final long CHALLENGE_TTL_MS = 3 * 60_000L;
    public static final int TICKET_MAX_ATTEMPTS = 5;
    private static final int MAX_PENDING = 2048;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Map<Path, TwoFactorService> SHARED = new ConcurrentHashMap<>();

    // ------------------------------------------------------------------ public value types

    public record PasskeyInfo(String id, String name, long created, long lastUsed, int alg, long signCount) {
    }

    public record TotpEnrolment(String secretBase32, String uri) {
    }

    public enum Status { OK, WRONG, LOCKED, EXPIRED }

    /** Result of the second step of a login. {@code recoveryLeft} is only meaningful after a recovery code. */
    public record Outcome(Status status, String user, boolean usedRecoveryCode, int recoveryLeft) {
    }

    /** A registered passkey plus the recovery codes generated with it (null when the account already had codes). */
    public record Registration(PasskeyInfo passkey, List<String> newRecoveryCodes) {
    }

    public record PasskeyRequest(String challenge, List<String> credentialIds, byte[] userHandle) {
    }

    // ------------------------------------------------------------------ state

    private static final class Passkey {
        String id;
        String name;
        byte[] cose;
        int alg;
        long signCount;
        long created;
        long lastUsed;

        PasskeyInfo info() {
            return new PasskeyInfo(id, name, created, lastUsed, alg, signCount);
        }
    }

    private static final class UserState {
        String totpSecret = "";
        long lastStep = -1;
        long enrolledAt;
        String pendingSecret = "";
        long pendingAt;
        String handle = "";
        final List<String> recovery = new ArrayList<>();
        final List<Passkey> passkeys = new ArrayList<>();

        boolean hasTotp() {
            return !totpSecret.isEmpty();
        }

        boolean empty() {
            return !hasTotp() && pendingSecret.isEmpty() && passkeys.isEmpty() && recovery.isEmpty();
        }
    }

    private enum Purpose { REGISTER, LOGIN, TICKET }

    private record Challenge(Purpose purpose, String user, String ticket, long expires) {
    }

    private static final class Ticket {
        final String user;
        final long expires;
        int attempts;

        Ticket(String user, long expires) {
            this.user = user;
            this.expires = expires;
        }
    }

    private final Object lock = new Object();
    private final Path dir;
    private final Path file;
    private final LongSupplier clock;
    private final SecretVault vault;
    private final String loadError;
    private final Map<String, UserState> users = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private TwoFactorPolicy policy = TwoFactorPolicy.OFF;
    private String ownerSecret = "";
    private final Map<String, Challenge> challenges = new LinkedHashMap<>();
    private final Map<String, Ticket> tickets = new LinkedHashMap<>();
    private final LoginRateLimiter userLimiter = new LoginRateLimiter(8, Duration.ofMinutes(10), Duration.ofMinutes(10));
    private final LoginRateLimiter passwordLimiter = new LoginRateLimiter(5, Duration.ofMinutes(10), Duration.ofMinutes(10));
    private final LoginRateLimiter ipLimiter = new LoginRateLimiter(30, Duration.ofMinutes(10), Duration.ofMinutes(10));
    private volatile Audit audit = (action, detail, actor, ip) -> { };
    private volatile java.util.function.Consumer<String> onReset;
    private volatile BiPredicate<String, String> passwordCheck = (user, password) -> false;

    private TwoFactorService(Path dir, LongSupplier clock, SecretVault vault, String loadError) {
        this.dir = dir;
        this.file = dir.resolve("twofa.dat");
        this.clock = clock;
        this.vault = vault;
        this.loadError = loadError;
    }

    /** The one instance per data folder (panel handlers and the page module share it). */
    public static TwoFactorService forDir(Path dataDir) {
        return SHARED.computeIfAbsent(dataDir.toAbsolutePath().normalize(), key -> open(key, System::currentTimeMillis));
    }

    /** Forgets the shared instance of a folder (tests). */
    public static void forget(Path dataDir) {
        SHARED.remove(dataDir.toAbsolutePath().normalize());
    }

    public static TwoFactorService open(Path dataDir, LongSupplier clock) {
        SecretVault vault = null;
        String error = null;
        try {
            Files.createDirectories(dataDir);
            vault = SecretVault.open(dataDir.resolve("twofa.key"));
        } catch (IOException | RuntimeException ex) {
            error = "key unavailable: " + ex.getMessage();
        }
        TwoFactorService service = new TwoFactorService(dataDir, clock, vault, error);
        if (error == null) {
            service.load();
        }
        return service;
    }

    public void setDirectory(Directory directory) {
        this.directory = directory == null ? NO_DIRECTORY : directory;
    }

    public Directory directory() {
        return directory;
    }

    private volatile Directory directory = NO_DIRECTORY;

    /** Called with the user name after an admin or console reset removed a user's factors (the panel ends that user's sessions). */
    public void setOnReset(java.util.function.Consumer<String> listener) {
        this.onReset = listener;
    }

    public void setAudit(Audit sink) {
        this.audit = sink == null ? (a, d, u, i) -> { } : sink;
    }

    /** Verifies a panel password (used to confirm removing a method). */
    public void setPasswordCheck(BiPredicate<String, String> check) {
        this.passwordCheck = check == null ? (u, p) -> false : check;
    }

    public boolean checkPassword(String user, String password) {
        return password != null && passwordCheck.test(user, password);
    }

    /**
     * Re-confirmation of the password before a security setting changes (start of an enrolment, adding a passkey,
     * removing a factor), so a stolen session cookie alone cannot add or remove a factor. Wrong passwords are
     * rate limited per user and audited. Accounts without a local password (SSO only) are let through: the session
     * is all they have.
     */
    public boolean confirmPassword(String user, String password, String ip) {
        if (!directory.hasPassword(user)) {
            return true;
        }
        return confirmOwnPassword(user, password, ip);
    }

    /** Like {@link #confirmPassword}, but without a way around it: an account without a password can never confirm. */
    public boolean confirmOwnPassword(String user, String password, String ip) {
        if (user == null || user.isBlank()) {
            return false;
        }
        String key = "pw|" + user;
        if (!passwordLimiter.isAllowed(key)) {
            audit.log("2FA_PASSWORD_CONFIRM_LOCKED", "user=" + user, user, ip);
            return false;
        }
        if (checkPassword(user, password)) {
            passwordLimiter.recordSuccess(key);
            return true;
        }
        passwordLimiter.recordFailure(key);
        audit.log("2FA_PASSWORD_CONFIRM_FAILED", "user=" + user, user, ip);
        return false;
    }

    /** True while password confirmations of this user are locked out (to show the right message). */
    public boolean passwordLocked(String user) {
        return !passwordLimiter.isAllowed("pw|" + user);
    }

    /** False when the store file could not be read: the panel must then refuse password logins. */
    public boolean usable() {
        return loadError == null && !loadFailed;
    }

    public String loadProblem() {
        return loadError != null ? loadError : loadFailed ? "the 2FA store cannot be decrypted" : null;
    }

    private volatile boolean loadFailed;

    // ------------------------------------------------------------------ persistence

    private void load() {
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            byte[] plain = vault.decrypt(Files.readString(file, StandardCharsets.US_ASCII).trim());
            if (plain == null) {
                loadFailed = true;
                return;
            }
            parse(new String(plain, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException ex) {
            loadFailed = true;
            users.clear();
        }
    }

    private static String enc(String s) {
        return WebAuthn.b64u(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String dec(String s) {
        return new String(WebAuthn.unb64u(s), StandardCharsets.UTF_8);
    }

    private void parse(String text) {
        UserState current = null;
        for (String line : text.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            String[] f = line.split("\t", -1);
            switch (f[0]) {
                case "policy" -> {
                    Set<String> roles = new java.util.TreeSet<>();
                    for (String r : f[2].split(",")) {
                        if (!r.isBlank()) {
                            roles.add(r);
                        }
                    }
                    policy = new TwoFactorPolicy(TwoFactorPolicy.Mode.valueOf(f[1]), roles, Long.parseLong(f[3]),
                            Boolean.parseBoolean(f[4]));
                }
                case "owner" -> ownerSecret = f[1];
                case "user" -> {
                    current = new UserState();
                    users.put(dec(f[1]), current);
                }
                case "totp" -> {
                    current.totpSecret = f[1];
                    current.lastStep = Long.parseLong(f[2]);
                    current.enrolledAt = Long.parseLong(f[3]);
                }
                case "pending" -> {
                    current.pendingSecret = f[1];
                    current.pendingAt = Long.parseLong(f[2]);
                }
                case "handle" -> current.handle = f[1];
                case "rc" -> current.recovery.add(f[1]);
                case "pk" -> {
                    Passkey p = new Passkey();
                    p.id = f[1];
                    p.name = dec(f[2]);
                    p.cose = WebAuthn.unb64u(f[3]);
                    p.alg = Integer.parseInt(f[4]);
                    p.signCount = Long.parseLong(f[5]);
                    p.created = Long.parseLong(f[6]);
                    p.lastUsed = Long.parseLong(f[7]);
                    current.passkeys.add(p);
                }
                default -> { }
            }
        }
    }

    /** Caller holds the lock. */
    private void save() {
        StringBuilder sb = new StringBuilder();
        sb.append("policy\t").append(policy.mode()).append('\t').append(String.join(",", policy.roles())).append('\t')
                .append(policy.graceUntil()).append('\t').append(policy.exemptBridgeUsers()).append('\n');
        if (!ownerSecret.isEmpty()) {
            sb.append("owner\t").append(ownerSecret).append('\n');
        }
        for (Map.Entry<String, UserState> e : users.entrySet()) {
            UserState u = e.getValue();
            if (u.empty()) {
                continue;
            }
            sb.append("user\t").append(enc(e.getKey())).append('\n');
            if (!u.handle.isEmpty()) {
                sb.append("handle\t").append(u.handle).append('\n');
            }
            if (u.hasTotp()) {
                sb.append("totp\t").append(u.totpSecret).append('\t').append(u.lastStep).append('\t').append(u.enrolledAt).append('\n');
            }
            if (!u.pendingSecret.isEmpty()) {
                sb.append("pending\t").append(u.pendingSecret).append('\t').append(u.pendingAt).append('\n');
            }
            for (String rc : u.recovery) {
                sb.append("rc\t").append(rc).append('\n');
            }
            for (Passkey p : u.passkeys) {
                sb.append("pk\t").append(p.id).append('\t').append(enc(p.name)).append('\t').append(WebAuthn.b64u(p.cose)).append('\t')
                        .append(p.alg).append('\t').append(p.signCount).append('\t').append(p.created).append('\t')
                        .append(p.lastUsed).append('\n');
            }
        }
        try {
            Files.createDirectories(dir);
            Path tmp = file.resolveSibling("twofa.dat.tmp");
            Files.writeString(tmp, vault.encrypt(sb.toString().getBytes(StandardCharsets.UTF_8)) + "\n", StandardCharsets.US_ASCII);
            FilePermissions.ownerReadWrite(tmp);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            FilePermissions.ownerReadWrite(file);
        } catch (IOException ex) {
            throw new IllegalStateException("2FA store could not be written: " + ex.getMessage(), ex);
        }
    }

    /**
     * Console recovery: moves an unreadable or unwanted store aside and starts empty. The key file is kept, so an old
     * copy can be put back. Returns the name of the moved file.
     */
    public static String resetStore(Path dataDir) throws IOException {
        Path file = dataDir.resolve("twofa.dat");
        forget(dataDir);
        if (!Files.isRegularFile(file)) {
            return null;
        }
        String name = "twofa.dat.reset-" + System.currentTimeMillis();
        Files.move(file, dataDir.resolve(name));
        return name;
    }

    // ------------------------------------------------------------------ queries

    private UserState state(String user) {
        return users.get(user == null ? "" : user);
    }

    private UserState stateForWrite(String user) {
        return users.computeIfAbsent(user, key -> new UserState());
    }

    public boolean hasTotp(String user) {
        synchronized (lock) {
            UserState u = state(user);
            return u != null && u.hasTotp();
        }
    }

    public int passkeyCount(String user) {
        synchronized (lock) {
            UserState u = state(user);
            return u == null ? 0 : u.passkeys.size();
        }
    }

    public int recoveryRemaining(String user) {
        synchronized (lock) {
            UserState u = state(user);
            return u == null ? 0 : u.recovery.size();
        }
    }

    /** A second factor is set up (TOTP or at least one passkey). */
    public boolean hasAnyMethod(String user) {
        synchronized (lock) {
            UserState u = state(user);
            return u != null && (u.hasTotp() || !u.passkeys.isEmpty());
        }
    }

    public List<PasskeyInfo> passkeys(String user) {
        synchronized (lock) {
            UserState u = state(user);
            List<PasskeyInfo> out = new ArrayList<>();
            if (u != null) {
                u.passkeys.forEach(p -> out.add(p.info()));
            }
            return out;
        }
    }

    public boolean anyPasskey() {
        synchronized (lock) {
            for (UserState u : users.values()) {
                if (!u.passkeys.isEmpty()) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Console recovery on a running service: moves the store file aside and starts empty (policy off, no factors, a new
     * owner code is created on demand). Returns the name of the moved file or null when there was none.
     */
    public String resetAll(String actor) throws IOException {
        String moved = null;
        synchronized (lock) {
            if (Files.isRegularFile(file)) {
                moved = "twofa.dat.reset-" + clock.getAsLong();
                Files.move(file, dir.resolve(moved));
            }
            users.clear();
            tickets.clear();
            challenges.clear();
            policy = TwoFactorPolicy.OFF;
            ownerSecret = "";
            loadFailed = false;
        }
        audit.log("2FA_RESET_ALL", "moved=" + moved, actor, null);
        return moved;
    }

    /** Names of all users with any second factor (for the policy overview). */
    public List<String> usersWithMethod() {
        synchronized (lock) {
            List<String> out = new ArrayList<>();
            users.forEach((name, u) -> {
                if (u.hasTotp() || !u.passkeys.isEmpty()) {
                    out.add(name);
                }
            });
            return out;
        }
    }

    // ------------------------------------------------------------------ policy

    public TwoFactorPolicy policy() {
        synchronized (lock) {
            return policy;
        }
    }

    public void setPolicy(TwoFactorPolicy newPolicy, String actor, String ip) {
        synchronized (lock) {
            policy = newPolicy;
            save();
        }
        audit.log("2FA_POLICY_CHANGED", "mode=" + newPolicy.mode() + " roles=" + String.join(",", newPolicy.roles())
                + " graceUntil=" + newPolicy.graceUntil() + " exemptBridge=" + newPolicy.exemptBridgeUsers(), actor, ip);
    }

    public TwoFactorPolicy.Standing standing(String user, String role, boolean bridgeUser) {
        synchronized (lock) {
            UserState u = state(user);
            boolean has = u != null && (u.hasTotp() || !u.passkeys.isEmpty());
            return policy.standing(role, bridgeUser, has, clock.getAsLong());
        }
    }

    // ------------------------------------------------------------------ TOTP enrolment

    /** Starts (or restarts) an enrolment: a fresh secret that only counts once a code of it was confirmed. */
    public TotpEnrolment beginTotp(String user, String issuer) {
        synchronized (lock) {
            UserState u = stateForWrite(user);
            byte[] raw = Totp.newSecret();
            u.pendingSecret = Base32.encode(raw);
            u.pendingAt = clock.getAsLong();
            save();
            return new TotpEnrolment(u.pendingSecret, Totp.otpauthUri(issuer, user, raw));
        }
    }

    /** The pending enrolment (to show the QR code again after a wrong code), or null. */
    public TotpEnrolment pendingTotp(String user, String issuer) {
        synchronized (lock) {
            UserState u = state(user);
            if (u == null || u.pendingSecret.isEmpty() || clock.getAsLong() - u.pendingAt > 15 * 60_000L) {
                return null;
            }
            return new TotpEnrolment(u.pendingSecret, Totp.otpauthUri(issuer, user, Base32.decode(u.pendingSecret)));
        }
    }

    /** @return the ten recovery codes (shown once) when the code was right, otherwise null */
    public List<String> confirmTotp(String user, String code, String ip) {
        List<String> codes;
        synchronized (lock) {
            String limiterKey = "totp|" + user;
            if (!userLimiter.isAllowed(limiterKey)) {
                return null;
            }
            UserState u = state(user);
            if (u == null || u.pendingSecret.isEmpty() || clock.getAsLong() - u.pendingAt > 15 * 60_000L) {
                return null;
            }
            long step = Totp.verify(Base32.decode(u.pendingSecret), code, clock.getAsLong(), -1);
            if (step < 0) {
                userLimiter.recordFailure(limiterKey);
                return null;
            }
            userLimiter.recordSuccess(limiterKey);
            u.totpSecret = u.pendingSecret;
            u.pendingSecret = "";
            u.lastStep = step;
            u.enrolledAt = clock.getAsLong();
            codes = RecoveryCodes.generate();
            u.recovery.clear();
            codes.forEach(c -> u.recovery.add(RecoveryCodes.hash(c)));
            save();
        }
        audit.log("2FA_TOTP_ENABLED", "user=" + user, user, ip);
        return codes;
    }

    public void cancelTotp(String user) {
        synchronized (lock) {
            UserState u = state(user);
            if (u != null && !u.pendingSecret.isEmpty()) {
                u.pendingSecret = "";
                save();
            }
        }
    }

    /** Removes TOTP and the recovery codes (the caller checked the password and the policy). */
    public boolean disableTotp(String user, String actor, String ip) {
        synchronized (lock) {
            UserState u = state(user);
            if (u == null || !u.hasTotp()) {
                return false;
            }
            u.totpSecret = "";
            u.lastStep = -1;
            u.recovery.clear();
            save();
        }
        audit.log("2FA_TOTP_DISABLED", "user=" + user, actor, ip);
        return true;
    }

    public List<String> regenerateRecovery(String user, String actor, String ip) {
        List<String> codes;
        synchronized (lock) {
            UserState u = state(user);
            if (u == null || (!u.hasTotp() && u.passkeys.isEmpty())) {
                return null;
            }
            codes = RecoveryCodes.generate();
            u.recovery.clear();
            codes.forEach(c -> u.recovery.add(RecoveryCodes.hash(c)));
            save();
        }
        audit.log("2FA_RECOVERY_REGENERATED", "user=" + user, actor, ip);
        return codes;
    }

    /** Main admin or console: forgets every second factor of a user (lost phone). */
    public boolean adminReset(String user, String actor, String ip) {
        synchronized (lock) {
            UserState u = state(user);
            if (u == null || u.empty()) {
                return false;
            }
            users.remove(user);
            tickets.values().removeIf(t -> t.user.equalsIgnoreCase(user));
            // The reset also lifts a lock-out of this account (the usual reason for a reset).
            for (String prefix : new String[] {"code|", "totp|", "peek|"}) {
                userLimiter.recordSuccess(prefix + user);
            }
            passwordLimiter.recordSuccess("pw|" + user);
            save();
        }
        audit.log("2FA_RESET", "user=" + user, actor, ip);
        java.util.function.Consumer<String> listener = onReset;
        if (listener != null) {
            try {
                listener.accept(user);
            } catch (RuntimeException ignored) {
                // the reset itself is done
            }
        }
        return true;
    }

    /** The account was deleted. */
    public void forgetUser(String user) {
        synchronized (lock) {
            if (users.remove(user) != null) {
                save();
            }
            tickets.values().removeIf(t -> t.user.equalsIgnoreCase(user));
        }
    }

    // ------------------------------------------------------------------ login (second step)

    /** After a correct password: a one-time ticket for the second step, or null when the user has no second factor. */
    public String beginLogin(String user) {
        synchronized (lock) {
            UserState u = state(user);
            if (u == null || (!u.hasTotp() && u.passkeys.isEmpty())) {
                return null;
            }
            sweep();
            String token = WebAuthn.b64u(randomBytes(32));
            tickets.put(token, new Ticket(canonicalName(user), clock.getAsLong() + TICKET_TTL_MS));
            return token;
        }
    }

    private String canonicalName(String user) {
        for (String name : users.keySet()) {
            if (name.equalsIgnoreCase(user)) {
                return name;
            }
        }
        return user;
    }

    /** User behind a still valid ticket (for the page that asks for the code), or null. */
    public String ticketUser(String ticket) {
        synchronized (lock) {
            Ticket t = ticket == null ? null : tickets.get(ticket);
            return t == null || t.expires < clock.getAsLong() ? null : t.user;
        }
    }

    public boolean ticketHasTotp(String ticket) {
        String user = ticketUser(ticket);
        return user != null && hasTotp(user);
    }

    public boolean ticketHasPasskey(String ticket) {
        String user = ticketUser(ticket);
        return user != null && passkeyCount(user) > 0;
    }

    /** TOTP or recovery code for a ticket. A wrong answer counts against the ticket, the user and the address. */
    public Outcome submitCode(String ticket, String input, String ip) {
        String user;
        Outcome outcome;
        synchronized (lock) {
            sweep();
            Ticket t = ticket == null ? null : tickets.get(ticket);
            if (t == null || t.expires < clock.getAsLong()) {
                tickets.remove(ticket);
                return new Outcome(Status.EXPIRED, null, false, 0);
            }
            user = t.user;
            String userKey = "code|" + user;
            String ipKey = "ip|" + (ip == null ? "" : ip);
            if (!userLimiter.isAllowed(userKey) || !ipLimiter.isAllowed(ipKey)) {
                audit.log("2FA_RATE_LIMITED", "user=" + user, user, ip);
                return new Outcome(Status.LOCKED, user, false, 0);
            }
            UserState u = state(user);
            boolean ok = false;
            boolean recoveryUsed = false;
            if (u != null) {
                if (u.hasTotp() && !RecoveryCodes.looksLikeRecoveryCode(input)) {
                    long step = Totp.verify(Base32.decode(u.totpSecret), input, clock.getAsLong(), u.lastStep);
                    if (step >= 0) {
                        u.lastStep = step;
                        ok = true;
                    }
                } else if (RecoveryCodes.looksLikeRecoveryCode(input)) {
                    int index = RecoveryCodes.match(u.recovery, input);
                    if (index >= 0) {
                        u.recovery.remove(index);
                        ok = true;
                        recoveryUsed = true;
                    }
                }
            }
            if (!ok) {
                t.attempts++;
                userLimiter.recordFailure(userKey);
                ipLimiter.recordFailure(ipKey);
                if (t.attempts >= TICKET_MAX_ATTEMPTS) {
                    tickets.remove(ticket);
                }
                outcome = new Outcome(Status.WRONG, user, false, 0);
            } else {
                tickets.remove(ticket);
                userLimiter.recordSuccess(userKey);
                save();
                outcome = new Outcome(Status.OK, user, recoveryUsed, u.recovery.size());
            }
        }
        if (outcome.status() == Status.WRONG) {
            audit.log("2FA_FAILED", "user=" + user + " method=code", user, ip);
        } else if (outcome.usedRecoveryCode()) {
            audit.log("2FA_RECOVERY_USED", "user=" + user + " remaining=" + outcome.recoveryLeft(), user, ip);
        }
        return outcome;
    }

    // ------------------------------------------------------------------ passkeys

    /** A one-time challenge for the passkey step of a ticket (user must have a passkey). */
    public PasskeyRequest ticketPasskeyRequest(String ticket) {
        synchronized (lock) {
            Ticket t = ticket == null ? null : tickets.get(ticket);
            UserState u = t == null || t.expires < clock.getAsLong() ? null : state(t.user);
            if (u == null || u.passkeys.isEmpty()) {
                return null;
            }
            String challenge = putChallenge(new Challenge(Purpose.TICKET, t.user, ticket, clock.getAsLong() + CHALLENGE_TTL_MS));
            List<String> ids = new ArrayList<>();
            u.passkeys.forEach(p -> ids.add(p.id));
            return new PasskeyRequest(challenge, ids, null);
        }
    }

    /** Passkey as the second factor after the password (user presence is enough). */
    public Outcome submitTicketPasskey(String ticket, String credentialId, byte[] clientData, byte[] authData,
            byte[] signature, Set<String> origins, String rpId, String ip) {
        String user;
        synchronized (lock) {
            Ticket t = ticket == null ? null : tickets.get(ticket);
            if (t == null || t.expires < clock.getAsLong()) {
                return new Outcome(Status.EXPIRED, null, false, 0);
            }
            user = t.user;
            String ipKey = "ip|" + (ip == null ? "" : ip);
            String userKey = "code|" + user;
            if (!userLimiter.isAllowed(userKey) || !ipLimiter.isAllowed(ipKey)) {
                return new Outcome(Status.LOCKED, user, false, 0);
            }
            Challenge ch = takeChallenge(clientData);
            UserState u = state(user);
            Passkey key = ch != null && ch.purpose() == Purpose.TICKET && ticket.equals(ch.ticket()) && u != null
                    ? findKey(u, credentialId) : null;
            String failure = null;
            if (key == null) {
                failure = "unknown challenge or credential";
            } else {
                try {
                    WebAuthn.Asserted a = WebAuthn.verifyAssertion(new WebAuthn.Credential(key.id, key.cose, key.alg, key.signCount),
                            clientData, authData, signature, challengeOf(clientData), origins, rpId, false);
                    key.signCount = a.signCount();
                    key.lastUsed = clock.getAsLong();
                    tickets.remove(ticket);
                    userLimiter.recordSuccess(userKey);
                    save();
                    return new Outcome(Status.OK, user, false, u.recovery.size());
                } catch (WebAuthn.VerifyException ex) {
                    failure = ex.getMessage();
                }
            }
            t.attempts++;
            userLimiter.recordFailure(userKey);
            ipLimiter.recordFailure(ipKey);
            if (t.attempts >= TICKET_MAX_ATTEMPTS) {
                tickets.remove(ticket);
            }
            audit.log("2FA_FAILED", "user=" + user + " method=passkey reason=" + failure, user, ip);
            return new Outcome(Status.WRONG, user, false, 0);
        }
    }

    /** A one-time challenge for a passkey login without password (usernameless). */
    public PasskeyRequest loginRequest() {
        synchronized (lock) {
            sweep();
            String challenge = putChallenge(new Challenge(Purpose.LOGIN, null, null, clock.getAsLong() + CHALLENGE_TTL_MS));
            return new PasskeyRequest(challenge, List.of(), null);
        }
    }

    /**
     * Passkey login replacing password and TOTP. The assertion must carry the user-verified flag (PIN or biometrics),
     * because possession alone would be a single factor.
     */
    public Outcome loginWithPasskey(String credentialId, byte[] clientData, byte[] authData, byte[] signature,
            byte[] userHandle, Set<String> origins, String rpId, String ip) {
        String failure;
        String user = null;
        synchronized (lock) {
            String ipKey = "ip|" + (ip == null ? "" : ip);
            if (!ipLimiter.isAllowed(ipKey)) {
                return new Outcome(Status.LOCKED, null, false, 0);
            }
            Challenge ch = takeChallenge(clientData);
            if (ch == null || ch.purpose() != Purpose.LOGIN) {
                failure = "unknown or used challenge";
            } else {
                Map.Entry<String, UserState> owner = null;
                Passkey key = null;
                for (Map.Entry<String, UserState> e : users.entrySet()) {
                    Passkey k = findKey(e.getValue(), credentialId);
                    if (k != null) {
                        owner = e;
                        key = k;
                        break;
                    }
                }
                if (key == null) {
                    failure = "unknown credential";
                } else if (userHandle != null && userHandle.length > 0
                        && !java.security.MessageDigest.isEqual(userHandle, WebAuthn.unb64u(owner.getValue().handle))) {
                    failure = "user handle mismatch";
                    user = owner.getKey();
                } else {
                    user = owner.getKey();
                    String userKey = "code|" + user;
                    if (!userLimiter.isAllowed(userKey)) {
                        audit.log("2FA_RATE_LIMITED", "user=" + user + " method=passkey", user, ip);
                        return new Outcome(Status.LOCKED, user, false, 0);
                    }
                    try {
                        WebAuthn.Asserted a = WebAuthn.verifyAssertion(new WebAuthn.Credential(key.id, key.cose, key.alg, key.signCount),
                                clientData, authData, signature, challengeOf(clientData), origins, rpId, true);
                        key.signCount = a.signCount();
                        key.lastUsed = clock.getAsLong();
                        userLimiter.recordSuccess(userKey);
                        save();
                        return new Outcome(Status.OK, user, false, owner.getValue().recovery.size());
                    } catch (WebAuthn.VerifyException ex) {
                        failure = ex.getMessage();
                        userLimiter.recordFailure(userKey);
                    }
                }
            }
            ipLimiter.recordFailure(ipKey);
        }
        audit.log("PASSKEY_LOGIN_FAILED", (user == null ? "" : "user=" + user + " ") + "reason=" + failure, user == null ? "" : user, ip);
        return new Outcome(Status.WRONG, user, false, 0);
    }

    /** Registration options: challenge, the user handle and the already registered ids (to refuse duplicates). */
    public PasskeyRequest registrationRequest(String user) {
        synchronized (lock) {
            sweep();
            UserState u = stateForWrite(user);
            if (u.passkeys.size() >= MAX_PASSKEYS) {
                return null;
            }
            if (u.handle.isEmpty()) {
                u.handle = WebAuthn.b64u(randomBytes(32));
                save();
            }
            String challenge = putChallenge(new Challenge(Purpose.REGISTER, user, null, clock.getAsLong() + CHALLENGE_TTL_MS));
            List<String> ids = new ArrayList<>();
            u.passkeys.forEach(p -> ids.add(p.id));
            return new PasskeyRequest(challenge, ids, WebAuthn.unb64u(u.handle));
        }
    }

    /** @throws WebAuthn.VerifyException when anything about the registration is wrong (the challenge is used up either way) */
    public Registration finishRegistration(String user, String name, byte[] clientData, byte[] attestationObject,
            Set<String> origins, String rpId, String ip) throws WebAuthn.VerifyException {
        PasskeyInfo info;
        List<String> codes = null;
        synchronized (lock) {
            Challenge ch = takeChallenge(clientData);
            UserState u = state(user);
            if (ch == null || ch.purpose() != Purpose.REGISTER || !user.equalsIgnoreCase(ch.user()) || u == null) {
                throw new WebAuthn.VerifyException("unknown or used challenge");
            }
            if (u.passkeys.size() >= MAX_PASSKEYS) {
                throw new WebAuthn.VerifyException("too many passkeys");
            }
            WebAuthn.Registered reg = WebAuthn.verifyRegistration(clientData, attestationObject, challengeOf(clientData),
                    origins, rpId, true);
            for (UserState other : users.values()) {
                if (findKey(other, reg.credentialId()) != null) {
                    throw new WebAuthn.VerifyException("credential already registered");
                }
            }
            Passkey p = new Passkey();
            p.id = reg.credentialId();
            p.name = cleanName(name);
            p.cose = reg.coseKey();
            p.alg = reg.alg();
            p.signCount = reg.signCount();
            p.created = clock.getAsLong();
            p.lastUsed = 0;
            u.passkeys.add(p);
            if (u.recovery.isEmpty()) {
                // A passkey-only account also gets recovery codes; the caller shows them once.
                codes = RecoveryCodes.generate();
                List<String> fresh = codes;
                fresh.forEach(c -> u.recovery.add(RecoveryCodes.hash(c)));
            }
            save();
            info = p.info();
        }
        audit.log("2FA_PASSKEY_ADDED", "user=" + user + " name=" + info.name() + " alg=" + info.alg(), user, ip);
        return new Registration(info, codes);
    }

    public boolean removePasskey(String user, String credentialId, String actor, String ip) {
        String name;
        synchronized (lock) {
            UserState u = state(user);
            Passkey key = u == null ? null : findKey(u, credentialId);
            if (key == null) {
                return false;
            }
            u.passkeys.remove(key);
            name = key.name;
            save();
        }
        audit.log("2FA_PASSKEY_REMOVED", "user=" + user + " name=" + name, actor, ip);
        return true;
    }

    public boolean renamePasskey(String user, String credentialId, String name) {
        synchronized (lock) {
            UserState u = state(user);
            Passkey key = u == null ? null : findKey(u, credentialId);
            if (key == null) {
                return false;
            }
            key.name = cleanName(name);
            save();
            return true;
        }
    }

    /** Audit entry for a failure the HTTP layer saw (the reason stays in the log, never in the response). */
    public void auditFailure(String action, String detail, String actor, String ip) {
        audit.log(action, detail, actor, ip);
    }

    /** Number of challenges and tickets waiting (tests: nothing may leak). */
    public int pendingCount() {
        synchronized (lock) {
            return challenges.size() + tickets.size();
        }
    }

    // ------------------------------------------------------------------ owner code (legacy registration code)

    /** Secret of the owner registration code, kept encrypted here instead of in the users file. Null when not set. */
    public String ownerSecret() {
        synchronized (lock) {
            return ownerSecret.isEmpty() ? null : ownerSecret;
        }
    }

    public void setOwnerSecret(String base64Secret) {
        synchronized (lock) {
            ownerSecret = base64Secret == null ? "" : base64Secret;
            save();
        }
    }

    /** True when {@code code} is a valid current TOTP code of this user's enrolled secret (not consumed, no replay state). */
    public boolean peekTotp(String user, String code) {
        synchronized (lock) {
            UserState u = state(user);
            if (u == null || !u.hasTotp()) {
                return false;
            }
            String key = "peek|" + user;
            if (!userLimiter.isAllowed(key)) {
                return false;
            }
            boolean ok = Totp.verify(Base32.decode(u.totpSecret), code, clock.getAsLong(), -1) >= 0;
            if (!ok) {
                userLimiter.recordFailure(key);
            }
            return ok;
        }
    }

    // ------------------------------------------------------------------ helpers

    private static byte[] randomBytes(int n) {
        byte[] b = new byte[n];
        RANDOM.nextBytes(b);
        return b;
    }

    private static String cleanName(String name) {
        String n = name == null ? "" : name.replaceAll("[\\p{Cntrl}<>\"'&]", "").trim();
        if (n.length() > 40) {
            n = n.substring(0, 40).trim();
        }
        return n.isEmpty() ? "Passkey" : n;
    }

    private static Passkey findKey(UserState u, String id) {
        if (id == null) {
            return null;
        }
        for (Passkey p : u.passkeys) {
            if (java.security.MessageDigest.isEqual(p.id.getBytes(StandardCharsets.UTF_8), id.getBytes(StandardCharsets.UTF_8))) {
                return p;
            }
        }
        return null;
    }

    /** Caller holds the lock. */
    private String putChallenge(Challenge c) {
        String key = WebAuthn.b64u(randomBytes(32));
        if (challenges.size() >= MAX_PENDING) {
            Map.Entry<String, Challenge> eldest = challenges.entrySet().iterator().next();
            challenges.remove(eldest.getKey());
        }
        challenges.put(key, c);
        return key;
    }

    private static String challengeOf(byte[] clientData) {
        try {
            return MiniJson.string(MiniJson.parseObject(new String(clientData, StandardCharsets.UTF_8)), "challenge");
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /** Removes and returns the challenge the client data refers to (one use only, expired ones are not returned). */
    private Challenge takeChallenge(byte[] clientData) {
        String key = challengeOf(clientData);
        if (key == null) {
            return null;
        }
        Challenge c = challenges.remove(key);
        return c == null || c.expires() < clock.getAsLong() ? null : c;
    }

    private void sweep() {
        long now = clock.getAsLong();
        challenges.values().removeIf(c -> c.expires() < now);
        tickets.values().removeIf(t -> t.expires < now);
        while (tickets.size() > MAX_PENDING) {
            tickets.remove(tickets.keySet().iterator().next());
        }
    }
}
