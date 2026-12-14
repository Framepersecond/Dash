package dash.api;

import dash.bridge.BridgeSecurity;
import dash.security.FilePermissions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Issues, stores and verifies API keys (legacy read-only) and API tokens (panel users, with scopes).
 *
 * <h2>Key shape (legacy)</h2>
 * <pre>dash_ak_&lt;id&gt;.&lt;secret&gt;</pre>
 * The id half is public and indexes the store; the secret half is 256 bits from {@link SecureRandom}.
 *
 * <h2>Token shape (API tokens)</h2>
 * <pre>dash_pat_&lt;32 random bytes, base64url&gt;</pre>
 * Tokens created by panel users carry no separate id half: they are found by {@code SHA-256(token)} (256 bits of
 * entropy make an unsalted hash unguessable). The public {@code id} of a token is an independent random value used
 * for management only.
 *
 * <h2>What is persisted</h2>
 * Only {@code SHA-256(secret)}. The plaintext is handed back exactly once, by {@link #issue} /
 * {@link #issueToken} / {@link #rotate}, and cannot be recovered from the file. The file itself is written with
 * owner-only permissions and replaced atomically.
 */
public final class ApiKeyStore {

    /** Prefix that makes a leaked key recognisable in logs and secret scanners. */
    public static final String TOKEN_PREFIX = "dash_ak_";

    /** Prefix of the API tokens panel users create. */
    public static final String PAT_PREFIX = "dash_pat_";

    /** Active tokens per owner. */
    public static final int MAX_TOKENS_PER_OWNER = 25;
    public static final int DEFAULT_TTL_DAYS = 90;
    public static final int MAX_TTL_DAYS = 365;

    private static final String HEADER = "# Dash API keys and tokens (v2). "
            + "Secrets are stored as SHA-256 hashes and cannot be recovered.";
    private static final int ID_BYTES = 9;
    private static final int SECRET_BYTES = 32;
    private static final int MAX_KEYS = 1024;
    private static final int MAX_LABEL_LENGTH = 96;
    private static final long TOUCH_PERSIST_INTERVAL_MILLIS = 30_000L;
    private static final int COLUMNS = 14;

    private static final Map<Path, ApiKeyStore> SHARED = new ConcurrentHashMap<>();

    private final Path file;
    private final SecureRandom random = new SecureRandom();
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private final Map<String, ApiKey> keysById = new LinkedHashMap<>();
    private volatile long lastPersistAt = System.currentTimeMillis();
    private volatile boolean dirty;

    public ApiKeyStore(Path file) {
        this.file = file;
        load();
    }

    /**
     * The one store instance for a file. The store serialises its own writes, so the HTTP handler and the settings
     * page must share an instance: two instances over the same file could interleave and lose a token.
     */
    public static ApiKeyStore forFile(Path file) {
        return SHARED.computeIfAbsent(file.toAbsolutePath().normalize(), ApiKeyStore::new);
    }

    /** The plaintext token, available only at the moment of issue. */
    public record IssuedKey(ApiKey key, String token) {
    }

    /** What the creator of a token asked for; validated by {@link ApiTokenPolicy} before it gets here. */
    public record TokenRequest(String owner, String name, Set<ApiScope> scopes, int ttlDays,
            List<String> allowedSources, int rateLimitPerMinute) {
    }

    /**
     * Creates a legacy read-only key.
     *
     * @param label   free-text description; trimmed and length-capped
     * @param scopes  what the key may read; an empty set yields an unusable key,
     *                so callers should reject that before calling
     * @param ttlDays days until expiry, or {@code 0} for a non-expiring key
     * @return the stored key plus the one-time plaintext token
     */
    public IssuedKey issue(String label, Set<ApiScope> scopes, int ttlDays) throws IOException {
        if (scopes == null || scopes.isEmpty()) {
            throw new IllegalArgumentException("at least one scope is required");
        }
        lock.writeLock().lock();
        try {
            if (keysById.size() >= MAX_KEYS) {
                throw new IllegalStateException("API key limit reached (" + MAX_KEYS + ")");
            }
            String id = freshId();
            String secret = randomToken(SECRET_BYTES);
            long now = System.currentTimeMillis();
            long expiresAt = ttlDays > 0 ? now + (long) ttlDays * 86_400_000L : 0L;

            ApiKey key = new ApiKey(id, BridgeSecurity.sha256Hex(secret), sanitizeLabel(label),
                    scopes, now, expiresAt, false, 0L);
            keysById.put(id, key);
            persist();
            return new IssuedKey(key, TOKEN_PREFIX + id + "." + secret);
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** Creates an API token ({@code dash_pat_}) for a panel user. */
    public IssuedKey issueToken(TokenRequest request) throws IOException {
        if (request.owner() == null || request.owner().isBlank()) {
            throw new IllegalArgumentException("a token needs an owner");
        }
        if (request.scopes() == null || request.scopes().isEmpty()) {
            throw new IllegalArgumentException("at least one scope is required");
        }
        lock.writeLock().lock();
        try {
            if (keysById.size() >= MAX_KEYS) {
                throw new IllegalStateException("API key limit reached (" + MAX_KEYS + ")");
            }
            long now = System.currentTimeMillis();
            if (activeCountFor(request.owner(), now) >= MAX_TOKENS_PER_OWNER) {
                throw new IllegalStateException("Token limit reached (" + MAX_TOKENS_PER_OWNER
                        + " active tokens per user).");
            }
            String id = freshId();
            String token = PAT_PREFIX + randomToken(SECRET_BYTES);
            long expiresAt = request.ttlDays() > 0 ? now + (long) request.ttlDays() * 86_400_000L : 0L;
            ApiKey key = new ApiKey(id, BridgeSecurity.sha256Hex(token), sanitizeLabel(request.name()),
                    request.scopes(), now, expiresAt, false, 0L, request.owner(), displayPrefix(token),
                    request.allowedSources(), request.rateLimitPerMinute(), "", 0L);
            keysById.put(id, key);
            persist();
            return new IssuedKey(key, token);
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Gives a token a new secret. The id, name, scopes, owner, address list and rate limit stay; the old secret
     * stops working at once; an expiring token gets the same lifetime again.
     */
    public Optional<IssuedKey> rotate(String keyId) throws IOException {
        lock.writeLock().lock();
        try {
            ApiKey existing = keysById.get(keyId);
            if (existing == null || !existing.isToken() || existing.revoked()) {
                return Optional.empty();
            }
            long now = System.currentTimeMillis();
            long lifetime = existing.expiresAtEpochMillis() > 0
                    ? Math.max(86_400_000L, existing.expiresAtEpochMillis() - existing.createdAtEpochMillis()) : 0L;
            String token = PAT_PREFIX + randomToken(SECRET_BYTES);
            ApiKey rotated = existing.rotatedCopy(BridgeSecurity.sha256Hex(token), displayPrefix(token),
                    lifetime > 0 ? now + lifetime : 0L, now);
            keysById.put(keyId, rotated);
            persist();
            return Optional.of(new IssuedKey(rotated, token));
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Verifies a bearer token (legacy key or API token).
     *
     * <p>Returns empty for every failure mode -- malformed token, unknown id,
     * wrong secret, revoked, expired -- so a caller cannot distinguish them and
     * use the API as an oracle for which key ids exist.
     *
     * @param authorizationHeader raw {@code Authorization} header value
     */
    public Optional<ApiKey> authenticate(String authorizationHeader) {
        String token = BridgeSecurity.extractBearerToken(authorizationHeader);
        if (token != null && token.startsWith(PAT_PREFIX)) {
            return authenticateToken(token);
        }
        if (token == null || !token.startsWith(TOKEN_PREFIX)) {
            return Optional.empty();
        }
        String body = token.substring(TOKEN_PREFIX.length());
        int separator = body.indexOf('.');
        if (separator <= 0 || separator >= body.length() - 1) {
            return Optional.empty();
        }
        String id = body.substring(0, separator);
        String secret = body.substring(separator + 1);

        ApiKey candidate;
        lock.readLock().lock();
        try {
            candidate = keysById.get(id);
        } finally {
            lock.readLock().unlock();
        }
        if (candidate == null || candidate.isToken()) {
            // Still hash, so an unknown id costs the same as a known one.
            BridgeSecurity.sha256Hex(secret);
            return Optional.empty();
        }

        String providedHash = BridgeSecurity.sha256Hex(secret);
        if (!BridgeSecurity.equalsConstantTime(providedHash, candidate.secretHashHex())) {
            return Optional.empty();
        }
        if (!candidate.isUsable(System.currentTimeMillis())) {
            return Optional.empty();
        }
        return Optional.of(candidate);
    }

    private Optional<ApiKey> authenticateToken(String token) {
        if (token.length() > 128 || !token.matches("dash_pat_[A-Za-z0-9_-]{43}")) {
            BridgeSecurity.sha256Hex(token);
            return Optional.empty();
        }
        String provided = BridgeSecurity.sha256Hex(token);
        ApiKey match = null;
        lock.readLock().lock();
        try {
            // No early exit: the time does not depend on which entry (if any) matched.
            for (ApiKey candidate : keysById.values()) {
                if (candidate.isToken() && BridgeSecurity.equalsConstantTime(provided, candidate.secretHashHex())) {
                    match = candidate;
                }
            }
        } finally {
            lock.readLock().unlock();
        }
        if (match == null || !match.isUsable(System.currentTimeMillis())) {
            return Optional.empty();
        }
        return Optional.of(match);
    }

    /** Records a successful use. Failures here never block the request. */
    public void touch(String keyId) {
        touch(keyId, null);
    }

    /** Records a successful use and the source address; the file is rewritten at most every 30 seconds for this. */
    public void touch(String keyId, String ip) {
        lock.writeLock().lock();
        try {
            ApiKey existing = keysById.get(keyId);
            if (existing == null) {
                return;
            }
            long now = System.currentTimeMillis();
            keysById.put(keyId, existing.withLastUsed(now, ip));
            dirty = true;
            if (now - lastPersistAt >= TOUCH_PERSIST_INTERVAL_MILLIS) {
                persist();
            }
        } catch (IOException ignored) {
            // Usage tracking is best-effort; never fail a read because of it.
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** Writes pending usage data (last used) to disk. */
    public void flush() {
        if (!dirty) {
            return;
        }
        lock.writeLock().lock();
        try {
            persist();
        } catch (IOException ignored) {
            // best effort
        } finally {
            lock.writeLock().unlock();
        }
    }

    public boolean revoke(String keyId) throws IOException {
        lock.writeLock().lock();
        try {
            ApiKey existing = keysById.get(keyId);
            if (existing == null || existing.revoked()) {
                return false;
            }
            keysById.put(keyId, existing.revokedCopy(System.currentTimeMillis()));
            persist();
            return true;
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** Revokes every active token of an owner (the owner was deleted); returns how many. */
    public int revokeOwnedBy(String owner) throws IOException {
        lock.writeLock().lock();
        try {
            int count = 0;
            long now = System.currentTimeMillis();
            for (Map.Entry<String, ApiKey> entry : keysById.entrySet()) {
                ApiKey key = entry.getValue();
                if (key.isToken() && !key.revoked() && key.owner().equalsIgnoreCase(owner)) {
                    entry.setValue(key.revokedCopy(now));
                    count++;
                }
            }
            if (count > 0) {
                persist();
            }
            return count;
        } finally {
            lock.writeLock().unlock();
        }
    }

    public boolean delete(String keyId) throws IOException {
        lock.writeLock().lock();
        try {
            if (keysById.remove(keyId) == null) {
                return false;
            }
            persist();
            return true;
        } finally {
            lock.writeLock().unlock();
        }
    }

    public Optional<ApiKey> find(String keyId) {
        lock.readLock().lock();
        try {
            return Optional.ofNullable(keysById.get(keyId));
        } finally {
            lock.readLock().unlock();
        }
    }

    /** @return every stored key, newest first. Contains hashes, never secrets. */
    public List<ApiKey> list() {
        lock.readLock().lock();
        try {
            List<ApiKey> all = new ArrayList<>(keysById.values());
            all.sort((a, b) -> Long.compare(b.createdAtEpochMillis(), a.createdAtEpochMillis()));
            return List.copyOf(all);
        } finally {
            lock.readLock().unlock();
        }
    }

    /** Every token (not legacy key) of one owner, newest first. */
    public List<ApiKey> listFor(String owner) {
        List<ApiKey> out = new ArrayList<>();
        for (ApiKey key : list()) {
            if (key.isToken() && key.owner().equalsIgnoreCase(owner)) {
                out.add(key);
            }
        }
        return out;
    }

    /** Distinct owners that still have a usable token, for the periodic "owner still exists" sweep. */
    public Set<String> activeOwners() {
        long now = System.currentTimeMillis();
        lock.readLock().lock();
        try {
            Set<String> owners = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (ApiKey key : keysById.values()) {
                if (key.isToken() && key.isUsable(now)) {
                    owners.add(key.owner());
                }
            }
            return owners;
        } finally {
            lock.readLock().unlock();
        }
    }

    public int activeCount() {
        long now = System.currentTimeMillis();
        lock.readLock().lock();
        try {
            return (int) keysById.values().stream().filter(key -> key.isUsable(now)).count();
        } finally {
            lock.readLock().unlock();
        }
    }

    public int activeCountFor(String owner) {
        lock.readLock().lock();
        try {
            return activeCountFor(owner, System.currentTimeMillis());
        } finally {
            lock.readLock().unlock();
        }
    }

    private int activeCountFor(String owner, long now) {
        int count = 0;
        for (ApiKey key : keysById.values()) {
            if (key.isToken() && key.owner().equalsIgnoreCase(owner) && key.isUsable(now)) {
                count++;
            }
        }
        return count;
    }

    // ------------------------------------------------------------------
    // Persistence
    //
    // A tab-separated line per key rather than JSON: every field except the
    // label and owner is base64url, hex, an enum id or a number, so the format has no
    // parser edge cases to get wrong. Label and owner are escaped. Columns 8..13
    // (owner, prefix, sources, rate limit, last ip, revoked at) were added in v2;
    // v1 rows with eight columns still load as legacy keys.
    // ------------------------------------------------------------------

    private void load() {
        lock.writeLock().lock();
        try {
            keysById.clear();
            if (!Files.isRegularFile(file)) {
                return;
            }
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] parts = line.split("\t", -1);
                if (parts.length < 8) {
                    continue;
                }
                try {
                    boolean extended = parts.length >= COLUMNS;
                    keysById.put(parts[0], new ApiKey(
                            parts[0],
                            BridgeSecurity.normalizeHex(parts[1]),
                            unescape(parts[7]),
                            ApiScope.parse(parts[2]),
                            Long.parseLong(parts[3]),
                            Long.parseLong(parts[4]),
                            Boolean.parseBoolean(parts[5]),
                            Long.parseLong(parts[6]),
                            extended ? unescape(parts[8]) : "",
                            extended ? parts[9] : "",
                            extended && !parts[10].isEmpty() ? Arrays.asList(parts[10].split(",")) : List.of(),
                            extended ? Integer.parseInt(parts[11]) : 0,
                            extended ? parts[12] : "",
                            extended ? Long.parseLong(parts[13]) : 0L));
                } catch (RuntimeException ignored) {
                    // Skip an unreadable row rather than refusing to start.
                }
            }
        } catch (IOException ignored) {
            // An unreadable store means no keys, which fails closed.
        } finally {
            lock.writeLock().unlock();
        }
    }

    private void persist() throws IOException {
        StringBuilder sb = new StringBuilder(HEADER).append('\n');
        for (ApiKey key : keysById.values()) {
            sb.append(key.id()).append('\t')
              .append(key.secretHashHex()).append('\t')
              .append(ApiScope.join(key.scopes())).append('\t')
              .append(key.createdAtEpochMillis()).append('\t')
              .append(key.expiresAtEpochMillis()).append('\t')
              .append(key.revoked()).append('\t')
              .append(key.lastUsedAtEpochMillis()).append('\t')
              .append(escape(key.label())).append('\t')
              .append(escape(key.owner())).append('\t')
              .append(key.displayPrefix()).append('\t')
              .append(String.join(",", key.allowedSources())).append('\t')
              .append(key.rateLimitPerMinute()).append('\t')
              .append(key.lastUsedIp()).append('\t')
              .append(key.revokedAtEpochMillis()).append('\n');
        }
        Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, sb.toString(), StandardCharsets.UTF_8);
        FilePermissions.ownerReadWrite(temp);
        try {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicUnsupported) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
        FilePermissions.ownerReadWrite(file);
        lastPersistAt = System.currentTimeMillis();
        dirty = false;
    }

    private String freshId() {
        String id = randomToken(ID_BYTES);
        while (keysById.containsKey(id)) {
            id = randomToken(ID_BYTES);
        }
        return id;
    }

    private String randomToken(int bytes) {
        byte[] buffer = new byte[bytes];
        random.nextBytes(buffer);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buffer);
    }

    private static String displayPrefix(String token) {
        return token.substring(0, Math.min(token.length(), PAT_PREFIX.length() + 4));
    }

    static String sanitizeLabel(String label) {
        if (label == null || label.isBlank()) {
            return "unnamed";
        }
        String cleaned = label.trim().replaceAll("[\\p{Cntrl}]", " ");
        if (cleaned.length() > MAX_LABEL_LENGTH) {
            cleaned = cleaned.substring(0, MAX_LABEL_LENGTH);
        }
        return cleaned.isBlank() ? "unnamed" : cleaned;
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n");
    }

    private static String unescape(String value) {
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '\\' || i + 1 >= value.length()) {
                sb.append(c);
                continue;
            }
            char next = value.charAt(++i);
            switch (next) {
                case 't' -> sb.append('\t');
                case 'n' -> sb.append('\n');
                case '\\' -> sb.append('\\');
                default -> sb.append(next);
            }
        }
        return sb.toString();
    }

    /** Token name plus id for audit lines, e.g. {@code "CI deploy" (aB3x)}; the name has no control characters. */
    public static String auditLabel(ApiKey key) {
        return key == null ? "unknown" : "\"" + sanitizeLabel(key.label()).replace('"', '\'') + "\" (" + key.id() + ")";
    }

    /** @return a short, non-secret identifier safe to write into audit logs. */
    public static String auditName(ApiKey key) {
        return key == null ? "unknown" : key.id().toLowerCase(Locale.ROOT);
    }
}
