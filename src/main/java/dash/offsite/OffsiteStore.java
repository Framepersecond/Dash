package dash.offsite;

import dash.mcp.McpJson;
import dash.mfa.SecretVault;
import dash.security.FilePermissions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Persistence of the offsite feature below the module data folder: {@code offsite-secrets.json} (every credential encrypted
 * with the panel's vault, key file {@code offsite.key}) and {@code offsite-state.json} (queue, upload manifest, last results;
 * no secrets). Credentials are only ever returned to code inside the service, never to pages, JSON or logs. Thread-safe.
 */
public final class OffsiteStore {
    public static final String PASSPHRASE = "passphrase";
    public static final String S3_SECRET = "s3-secret";
    public static final String DRIVE_KEY = "drive-key";
    /** The OAuth client of the owner (id and secret as JSON). */
    public static final String DRIVE_CLIENT = "drive-client";
    /** The permission of the Google account: refresh token, the client it belongs to and the address of the account (JSON). */
    public static final String DRIVE_GRANT = "drive-grant";

    private final Path dir;
    private final Object lock = new Object();
    private SecretVault vault;
    private Map<String, Object> secrets;
    private Map<String, Object> state;

    public OffsiteStore(Path dir) {
        this.dir = dir;
    }

    private Path secretsFile() {
        return dir.resolve("offsite-secrets.json");
    }

    private Path stateFile() {
        return dir.resolve("offsite-state.json");
    }

    // ------------------------------------------------------------------ secrets

    private void loadSecrets() throws IOException {
        if (secrets != null) {
            return;
        }
        Files.createDirectories(dir);
        vault = SecretVault.open(dir.resolve("offsite.key"));
        secrets = new LinkedHashMap<>();
        if (Files.isRegularFile(secretsFile())) {
            try {
                Map<String, Object> read = McpJson.parseObject(Files.readString(secretsFile(), StandardCharsets.UTF_8));
                secrets.putAll(read);
            } catch (RuntimeException ex) {
                throw new IOException("The offsite credential file is damaged.");
            }
        }
    }

    /** The decrypted credential, or null when it is not set or does not decrypt (another key file). */
    public String secret(String name) {
        synchronized (lock) {
            try {
                loadSecrets();
            } catch (IOException ex) {
                return null;
            }
            Object value = secrets.get(name);
            if (!(value instanceof String text)) {
                return null;
            }
            byte[] plain = vault.decrypt(text);
            return plain == null ? null : new String(plain, StandardCharsets.UTF_8);
        }
    }

    public boolean hasSecret(String name) {
        synchronized (lock) {
            try {
                loadSecrets();
            } catch (IOException ex) {
                return false;
            }
            return secrets.get(name) instanceof String;
        }
    }

    public void putSecret(String name, String value) throws IOException {
        synchronized (lock) {
            loadSecrets();
            secrets.put(name, vault.encrypt(value.getBytes(StandardCharsets.UTF_8)));
            saveSecrets();
        }
    }

    public void removeSecret(String name) throws IOException {
        synchronized (lock) {
            loadSecrets();
            if (secrets.remove(name) != null) {
                saveSecrets();
            }
        }
    }

    /** Public, non-secret value kept next to the credentials (installation salt, fingerprint). */
    public String meta(String name) {
        synchronized (lock) {
            try {
                loadSecrets();
            } catch (IOException ex) {
                return "";
            }
            Object v = secrets.get("meta-" + name);
            return v instanceof String s ? s : "";
        }
    }

    public void putMeta(String name, String value) throws IOException {
        synchronized (lock) {
            loadSecrets();
            secrets.put("meta-" + name, value);
            saveSecrets();
        }
    }

    /** The installation's random salt for fingerprints; created once. */
    public byte[] installSalt() throws IOException {
        synchronized (lock) {
            String stored = meta("salt");
            if (stored.isEmpty()) {
                stored = Base64.getEncoder().encodeToString(OffsiteCrypto.randomBytes(16));
                putMeta("salt", stored);
            }
            return Base64.getDecoder().decode(stored);
        }
    }

    private void saveSecrets() throws IOException {
        writeAtomic(secretsFile(), McpJson.write(secrets));
    }

    // ------------------------------------------------------------------ state

    /** A copy of the state map; mutate it and hand it back to {@link #saveState}. */
    public Map<String, Object> state() {
        synchronized (lock) {
            loadState();
            return deepCopy(state);
        }
    }

    public void saveState(Map<String, Object> next) {
        synchronized (lock) {
            state = deepCopy(next);
            try {
                writeAtomic(stateFile(), McpJson.write(state));
            } catch (IOException ex) {
                // the in-memory state stays authoritative; the next save tries again
            }
        }
    }

    private void loadState() {
        if (state != null) {
            return;
        }
        state = new LinkedHashMap<>();
        try {
            if (Files.isRegularFile(stateFile())) {
                state.putAll(McpJson.parseObject(Files.readString(stateFile(), StandardCharsets.UTF_8)));
            }
        } catch (IOException | RuntimeException ex) {
            state = new LinkedHashMap<>();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> deepCopy(Map<String, Object> source) {
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : source.entrySet()) {
            copy.put(e.getKey(), copyValue(e.getValue()));
        }
        return copy;
    }

    @SuppressWarnings("unchecked")
    private static Object copyValue(Object v) {
        if (v instanceof Map<?, ?> m) {
            return deepCopy((Map<String, Object>) m);
        }
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>();
            for (Object o : l) {
                out.add(copyValue(o));
            }
            return out;
        }
        return v;
    }

    private static void writeAtomic(Path file, String text) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, text, StandardCharsets.UTF_8);
        FilePermissions.ownerReadWrite(tmp);
        try {
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
        FilePermissions.ownerReadWrite(file);
    }
}
