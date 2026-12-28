package dash;

import dash.security.FilePermissions;
import dash.security.PasswordHasher;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public class WebAuth implements dash.neolink.OwnerLinkStore {
    /** One lock for every instance: they all work on the same file, and a stale copy must never overwrite a newer one. */
    private static final Object FILE_LOCK = new Object();
    private static final long BRIDGE_APPROVAL_TTL_MS = java.time.Duration.ofMinutes(15).toMillis();

    private final File userFile;
    private volatile YamlConfiguration config;

    public WebAuth(JavaPlugin plugin) {
        this(plugin.getDataFolder());
    }

    public WebAuth(File dataFolder) {
        this.userFile = new File(dataFolder, "web-users.yml");
        reload();
    }

    public void reload() {
        synchronized (FILE_LOCK) {
            reloadLocked();
        }
    }

    private void reloadLocked() {
        if (!userFile.exists()) {
            try {
                userFile.getParentFile().mkdirs();
                userFile.createNewFile();
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
        config = YamlConfiguration.loadConfiguration(userFile);
        ensureDefaultRoles();
        ensureMainAdmin();
        normalizeBridgeFlagsOnLoad();
        dropVoidOwnerLink();
        save();
    }

    public boolean isRegistered() {
        if (config.contains("admin.hash") && config.contains("admin.salt")) {
            return true;
        }
        return config.isConfigurationSection("users") && !config.getConfigurationSection("users").getKeys(false).isEmpty();
    }

    public boolean isSetupRequired() {
        return !hasFullAdminAccount();
    }

    public boolean hasFullAdminAccount() {
        if (config.contains("admin.hash") && config.contains("admin.salt")) {
            return true;
        }
        if (!config.isConfigurationSection("users")) {
            return false;
        }
        List<dash.security.PanelClaim.Account> accounts = new ArrayList<>();
        for (String username : config.getConfigurationSection("users").getKeys(false)) {
            accounts.add(new dash.security.PanelClaim.Account(username,
                    config.getBoolean("users." + username + ".is_bridge_user", false),
                    userHasPermission(username, "dash.web.users.manage") && userHasPermission(username, "dash.web.settings.write")));
        }
        return dash.security.PanelClaim.claimed(config.getString("main-admin", ""),
                config.getString("main-admin-transferred-to", ""), accounts);
    }

    public boolean register(String username, String password) {
        return registerUser(username, password, null, null, "ADMIN", List.of());
    }

    public boolean registerWithCode(String code, String username, String password) {
        if (!validNewCredentials(username, password) || userExists(username) || nameTaken(username)) return false;
        RegistrationManager regManager = Dash.getRegistrationManager();
        RegistrationManager.RegistrationCode regCode = regManager.validateAndConsume(code);

        if (regCode == null) {
            return false;
        }

        String role = regCode.role() != null ? regCode.role() : (isSetupRequired() ? "ADMIN" : "MODERATOR");
        return registerUser(username, password, regCode.playerName(), regCode.playerUuid(), role, regCode.permissions());
    }

    public boolean registerFirstAdminWithCode(String code, String username, String password) {
        if (!isSetupRequired()) {
            return false;
        }
        if (!validNewCredentials(username, password) || userExists(username)) return false;

        RegistrationManager regManager = Dash.getRegistrationManager();
        RegistrationManager.RegistrationCode regCode = regManager.validateAndConsume(code);
        if (regCode == null || !dash.security.PanelClaim.codeMayClaim(regCode.role())) {
            return false;
        }

        boolean saved = registerUser(username, password, regCode.playerName(), regCode.playerUuid(), "ADMIN", List.of());
        if (saved) {
            config.set("main-admin", username);
            config.set(dash.neolink.OwnerLink.KEY, null); // a new owner starts without a NeoDash link
            save();
            WebActionLogger.log("SETUP_COMPLETE", "First admin '" + username + "' linked to " + regCode.playerName());
        }
        return saved;
    }

    public boolean registerInvitedUser(String code, String username, String password) {
        if (!validNewCredentials(username, password) || userExists(username) || nameTaken(username)) return false;
        RegistrationManager regManager = Dash.getRegistrationManager();
        RegistrationManager.RegistrationCode regCode = regManager.validateAndConsume(code);
        if (regCode == null) {
            return false;
        }

        String role = regCode.role() != null ? regCode.role() : "MODERATOR";
        return registerUser(username, password, regCode.playerName(), regCode.playerUuid(), role, regCode.permissions());
    }

    public boolean registerApprovedPending(RegistrationApprovalManager.PendingRegistration pending) {
        if (pending == null) {
            return false;
        }
        return registerUserHash(
                pending.username(),
                pending.passwordHash(),
                pending.passwordSalt(),
                pending.linkedPlayer(),
                pending.linkedUuid(),
                pending.role(),
                pending.permissions());
    }

    public BridgeSsoResult getOrCreateBridgeUserForSso(String username) {
        synchronized (FILE_LOCK) {
            return getOrCreateBridgeUserForSsoLocked(username);
        }
    }

    private BridgeSsoResult getOrCreateBridgeUserForSsoLocked(String username) {
        if (username == null || username.isBlank()) {
            return new BridgeSsoResult(false, false, null, null);
        }

        refreshConfigView();
        if (isSetupRequired()) {
            return new BridgeSsoResult(false, false, null, null); // nobody signs in before the owner claimed the panel
        }
        String normalizedUsername = username.trim();
        if (linkedOwnerForSso(normalizedUsername) != null) {
            // This NeoDash user belongs to the main admin (explicit link): the sign-on handles it, no second account.
            return new BridgeSsoResult(false, false, null, null);
        }

        // Local owner/admin accounts must never be treated as bridge-pending users.
        if (isMainAdminInternal(normalizedUsername) || isLegacyAdminInternal(normalizedUsername)) {
            clearBridgeFlags(normalizedUsername);
            return new BridgeSsoResult(false, true, normalizedUsername, null);
        }

        if (!userExists(normalizedUsername)) {
            String approvalToken = UUID.randomUUID().toString();
            boolean created = registerBridgePendingUser(normalizedUsername, approvalToken);
            if (created) {
                // Re-read file-backed config and verify the pending bridge user really exists on disk.
                refreshConfigView();
                String userPath = "users." + normalizedUsername;
                boolean persisted = config.contains(userPath + ".hash")
                        && config.getBoolean(userPath + ".is_bridge_user", false)
                        && !config.getBoolean(userPath + ".bridge_approved", true);
                if (persisted) {
                    return new BridgeSsoResult(true, false, normalizedUsername, approvalToken);
                }
                return new BridgeSsoResult(false, false, normalizedUsername, null);
            }
            return new BridgeSsoResult(created, false, normalizedUsername, approvalToken);
        }

        String userPath = "users." + normalizedUsername;
        boolean isBridgeUser = config.getBoolean(userPath + ".is_bridge_user", false);
        if (!isBridgeUser) {
            return new BridgeSsoResult(false, true, normalizedUsername, null);
        }

        boolean approved = config.getBoolean(userPath + ".bridge_approved", false);
        String token = config.getString(userPath + ".approval_token", "");
        if (!approved && (token == null || token.isBlank())) {
            token = UUID.randomUUID().toString();
            config.set(userPath + ".approval_token", token);
            config.set(userPath + ".bridge_created_at", System.currentTimeMillis());
            save();
        }
        return new BridgeSsoResult(false, approved, normalizedUsername, token);
    }

    /**
     * Approves a bridge (SSO) user that NeoDash vouched for with a role-bound signature made with the shared bridge
     * secret. Whoever holds that secret already controls this server through the bridge API, so this adds no new
     * power; it only spares people the "waiting for approval" dead end. A role a local main admin set by hand wins.
     */
    public AuthResult approveBridgeUserFromNeoDash(String username, String role) {
        synchronized (FILE_LOCK) {
            return approveBridgeUserFromNeoDashLocked(username, role);
        }
    }

    private AuthResult approveBridgeUserFromNeoDashLocked(String username, String role) {
        refreshConfigView();
        if (isSetupRequired()) {
            return new AuthResult(false, "setup_required");
        }
        if (username == null || !userExists(username)) {
            return new AuthResult(false, "user_not_found");
        }
        String userPath = "users." + username;
        if (!config.getBoolean(userPath + ".is_bridge_user", false)) {
            return new AuthResult(false, "not_bridge_user");
        }
        boolean approved = config.getBoolean(userPath + ".bridge_approved", false);
        String approvedBy = config.getString(userPath + ".approved_by", "");
        if (approved && !"NeoDash".equals(approvedBy)) {
            return new AuthResult(true, "ok");
        }
        String normalizedRole = normalizeRole(role);
        if (!roleExists(normalizedRole) || "MAIN_ADMIN".equals(normalizedRole)) {
            normalizedRole = "MODERATOR";
        }
        config.set(userPath + ".role", normalizedRole);
        config.set(userPath + ".approved_by", "NeoDash");
        persistBridgeState(username, true, true, null);
        if (!approved) {
            config.set(userPath + ".bridge_approved_at", System.currentTimeMillis());
        }
        return save() ? new AuthResult(true, "ok") : new AuthResult(false, "save_failed");
    }

    public AuthResult approveBridgeUserSafe(String actor, String username, String role, List<String> extraPermissions) {
        refreshConfigView();
        if (!isMainAdmin(actor)) {
            return new AuthResult(false, "only_main_admin");
        }
        if (!userExists(username)) {
            return new AuthResult(false, "user_not_found");
        }
        String userPath = "users." + username;
        if (!config.getBoolean(userPath + ".is_bridge_user", false)) {
            return new AuthResult(false, "not_bridge_user");
        }

        String normalizedRole = normalizeRole(role);
        if (!roleExists(normalizedRole)) {
            normalizedRole = "MODERATOR";
        }

        LinkedHashSet<String> mergedPerms = new LinkedHashSet<>(config.getStringList(userPath + ".permissions"));
        if (extraPermissions != null) {
            for (String perm : extraPermissions) {
                if (perm != null && !perm.isBlank()) {
                    mergedPerms.add(perm.trim());
                }
            }
        }

        config.set(userPath + ".role", normalizedRole);
        config.set(userPath + ".permissions", new ArrayList<>(mergedPerms));
        persistBridgeState(username, true, true, null);
        config.set(userPath + ".bridge_approved_at", System.currentTimeMillis());

        if (save()) {
            return new AuthResult(true, "ok");
        }
        return new AuthResult(false, "save_failed");
    }

    public AuthResult denyBridgeUserSafe(String actor, String username) {
        refreshConfigView();
        if (!isMainAdmin(actor)) {
            return new AuthResult(false, "only_main_admin");
        }
        if (!userExists(username)) {
            return new AuthResult(false, "user_not_found");
        }
        String userPath = "users." + username;
        if (!config.getBoolean(userPath + ".is_bridge_user", false)) {
            return new AuthResult(false, "not_bridge_user");
        }
        if (config.getBoolean(userPath + ".bridge_approved", false)) {
            return new AuthResult(false, "already_approved");
        }

        config.set(userPath, null);
        return save() ? new AuthResult(true, "ok") : new AuthResult(false, "save_failed");
    }

    public AuthResult approveBridgeByToken(String token, boolean allow, String defaultRole) {
        refreshConfigView();
        if (allow && isSetupRequired()) {
            return new AuthResult(false, "setup_required");
        }
        if (token == null || token.isBlank()) {
            return new AuthResult(false, "invalid_token");
        }

        String username = findUserByApprovalToken(token);
        if (username == null) {
            return new AuthResult(false, "invalid_token");
        }

        if (!allow) {
            config.set("users." + username, null);
            return save() ? new AuthResult(true, "ok") : new AuthResult(false, "save_failed");
        }

        String role = normalizeRole(defaultRole);
        if (!roleExists(role)) {
            role = "MODERATOR";
        }

        String userPath = "users." + username;
        persistBridgeState(username, true, true, null);
        config.set(userPath + ".bridge_approved_at", System.currentTimeMillis());
        config.set(userPath + ".role", role);
        return save() ? new AuthResult(true, username) : new AuthResult(false, "save_failed");
    }

    public List<UserInfo> getPendingBridgeUsers() {
        refreshConfigView();
        List<UserInfo> pending = new ArrayList<>();
        if (!config.isConfigurationSection("users")) {
            return pending;
        }

        for (String username : config.getConfigurationSection("users").getKeys(false)) {
            String userPath = "users." + username;
            boolean isBridgeUser = config.getBoolean(userPath + ".is_bridge_user", false);
            boolean bridgeApproved = config.getBoolean(userPath + ".bridge_approved", false);
            if (!isBridgeUser || bridgeApproved) {
                continue;
            }

            String displayRole = isMainAdminInternal(username)
                    ? "MAIN_ADMIN"
                    : normalizeRole(config.getString(userPath + ".role", "MODERATOR"));
            pending.add(new UserInfo(
                    username,
                    displayRole,
                    config.getStringList(userPath + ".permissions"),
                    config.getString(userPath + ".linkedPlayer", ""),
                    isMainAdminInternal(username),
                    true,
                    false,
                    config.getString(userPath + ".approval_token", "")));
        }
        return pending;
    }

    private String findUserByApprovalToken(String token) {
        if (!config.isConfigurationSection("users")) {
            return null;
        }
        for (String username : config.getConfigurationSection("users").getKeys(false)) {
            String configuredToken = config.getString("users." + username + ".approval_token", "");
            if (configuredToken != null && MessageDigest.isEqual(
                    configuredToken.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8))) {
                long createdAt = config.getLong("users." + username + ".bridge_created_at", 0L);
                if (createdAt <= 0L || System.currentTimeMillis() - createdAt > BRIDGE_APPROVAL_TTL_MS) {
                    config.set("users." + username + ".approval_token", null);
                    save();
                    return null;
                }
                return username;
            }
        }
        return null;
    }

    private boolean registerBridgePendingUser(String username, String approvalToken) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        String saltStr = Base64.getEncoder().encodeToString(salt);
        String randomPassword = UUID.randomUUID().toString() + UUID.randomUUID();
        String hash = hash(randomPassword, salt);

        String userPath = "users." + username;
        config.set(userPath + ".hash", hash);
        config.set(userPath + ".salt", saltStr);
        config.set(userPath + ".role", "MODERATOR");
        config.set(userPath + ".permissions", List.of());
        config.set(userPath + ".linkedPlayer", username);
        config.set(userPath + ".linkedUuid", "BRIDGE");
        config.set(userPath + ".is_bridge_user", true);
        config.set(userPath + ".bridge_approved", false);
        persistBridgeState(username, true, false, approvalToken);
        config.set(userPath + ".bridge_created_at", System.currentTimeMillis());

        boolean saved = save();
        if (saved) {
            WebActionLogger.log("BRIDGE_PENDING_CREATED", "user=" + username);
        }
        return saved;
    }

    private void persistBridgeState(String username, boolean isBridgeUser, boolean approved, String approvalToken) {
        if (username == null || username.isBlank()) {
            return;
        }
        String userPath = "users." + username;
        config.set(userPath + ".is_bridge_user", isBridgeUser);
        config.set(userPath + ".bridge_approved", approved);
        config.set(userPath + ".approval_token", approvalToken == null || approvalToken.isBlank() ? null : approvalToken);
    }

    private void normalizeBridgeFlagsOnLoad() {
        if (!config.isConfigurationSection("users")) {
            return;
        }
        for (String username : config.getConfigurationSection("users").getKeys(false)) {
            String userPath = "users." + username;
            boolean hasBridgeFlag = config.contains(userPath + ".is_bridge_user");
            boolean hasApprovedFlag = config.contains(userPath + ".bridge_approved");
            boolean hasTokenFlag = config.contains(userPath + ".approval_token");

            if (!hasBridgeFlag && (hasApprovedFlag || hasTokenFlag)) {
                config.set(userPath + ".is_bridge_user", true);
            }

            boolean isBridgeUser = config.getBoolean(userPath + ".is_bridge_user", false);
            if (isBridgeUser && !hasApprovedFlag) {
                String token = config.getString(userPath + ".approval_token", "");
                boolean pending = token != null && !token.isBlank();
                config.set(userPath + ".bridge_approved", !pending);
            }
        }
    }

    /** The encrypted 2FA store of this panel (null when it cannot be opened: the plain config keeps working). */
    private dash.mfa.TwoFactorService twoFactorStore() {
        try {
            dash.mfa.TwoFactorService service = dash.mfa.TwoFactorService.forDir(userFile.getAbsoluteFile().getParentFile().toPath());
            return service.usable() ? service : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /**
     * The owner registration code secret. It used to live in clear text in web-users.yml; it now lives in the encrypted
     * 2FA store. The first read after the update moves it (the value stays the same, so the code on the Users page and
     * in the owner's app keeps working) and removes the clear copy only after reading it back.
     */
    public String getOrCreateOwner2faSecret() {
        dash.mfa.TwoFactorService store = twoFactorStore();
        if (store != null) {
            try {
                String vaulted = store.ownerSecret();
                if (vaulted != null) {
                    if (config.contains("owner-2fa-secret")) {
                        config.set("owner-2fa-secret", null);
                        save();
                    }
                    return vaulted;
                }
                String legacy = config.getString("owner-2fa-secret", "");
                String secret = legacy == null || legacy.isBlank() ? newOwnerSecret() : legacy;
                store.setOwnerSecret(secret);
                if (secret.equals(store.ownerSecret())) {
                    if (config.contains("owner-2fa-secret")) {
                        config.set("owner-2fa-secret", null);
                        save();
                        WebActionLogger.log("OWNER_2FA_MIGRATED", "owner code secret moved to the encrypted 2FA store");
                    }
                    return secret;
                }
            } catch (RuntimeException ex) {
                // fall through to the plain config below
            }
        }
        String secret = config.getString("owner-2fa-secret", "");
        if (secret == null || secret.isBlank()) {
            byte[] raw = new byte[20];
            new SecureRandom().nextBytes(raw);
            secret = Base64.getEncoder().encodeToString(raw);
            config.set("owner-2fa-secret", secret);
            save();
        }
        return secret;
    }

    private static String newOwnerSecret() {
        byte[] raw = new byte[20];
        new SecureRandom().nextBytes(raw);
        return Base64.getEncoder().encodeToString(raw);
    }

    public String regenerateOwner2faSecret(String actor) {
        if (!isMainAdmin(actor)) {
            return null;
        }
        String secret = newOwnerSecret();
        dash.mfa.TwoFactorService store = twoFactorStore();
        boolean stored = false;
        if (store != null) {
            try {
                store.setOwnerSecret(secret);
                stored = secret.equals(store.ownerSecret());
            } catch (RuntimeException ex) {
                stored = false;
            }
        }
        if (stored) {
            config.set("owner-2fa-secret", null);
        } else {
            config.set("owner-2fa-secret", secret);
        }
        save();
        WebActionLogger.log("OWNER_2FA_REGENERATED", "actor=" + actor);
        return secret;
    }

    public String getCurrentOwner2faCode() {
        String secret = getOrCreateOwner2faSecret();
        return generateTotp(secret, System.currentTimeMillis() / 30000L);
    }

    public int getOwner2faSecondsRemaining() {
        return (int) (30 - ((System.currentTimeMillis() / 1000L) % 30));
    }

    public boolean verifyOwner2faCode(String code) {
        if (code == null || code.isBlank()) {
            return false;
        }
        String normalized = code.replaceAll("\\s+", "").trim();
        String secret = getOrCreateOwner2faSecret();
        long step = System.currentTimeMillis() / 30000L;
        if (normalized.equals(generateTotp(secret, step))
                || normalized.equals(generateTotp(secret, step - 1))
                || normalized.equals(generateTotp(secret, step + 1))) {
            return true;
        }
        // The main admin's own authenticator app (set up on the Security page) works as the owner code too.
        String mainAdmin = config.getString("main-admin", "");
        dash.mfa.TwoFactorService store = twoFactorStore();
        return store != null && mainAdmin != null && !mainAdmin.isBlank() && store.peekTotp(mainAdmin, normalized);
    }

    private boolean registerUser(String username, String password, String linkedPlayer, String linkedUuid, String role,
            List<String> extraPermissions) {
        if (username == null || username.isBlank() || password == null || password.length() < 12) {
            return false;
        }
        if (userExists(username)) {
            return false;
        }

        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        String saltStr = Base64.getEncoder().encodeToString(salt);
        String hash = hash(password, salt);

        return registerUserHash(username, hash, saltStr, linkedPlayer, linkedUuid, role, extraPermissions);
    }

    private boolean validNewCredentials(String username, String password) {
        // No dots: the user name becomes a segment of the config path "users.<name>.hash", so "Alex.hash" would
        // overwrite another account's settings.
        return username != null && username.trim().matches("[A-Za-z0-9_-]{3,32}")
                && password != null && password.length() >= 12 && password.length() <= 256
                && dash.security.PasswordPolicy.problem(username, password) == null;
    }

    /** Permission strings that may be stored for a role or an invite: known namespace, optional trailing wildcard. */
    public static boolean isValidPermissionString(String permission) {
        return permission != null && permission.length() <= 80
                && permission.matches("\\*|dash\\.\\*|dash\\.web(\\.[a-z0-9_]+)*(\\.\\*)?");
    }

    private boolean registerUserHash(String username, String hash, String saltStr, String linkedPlayer,
            String linkedUuid, String role, List<String> extraPermissions) {
        if (username == null || username.isBlank() || hash == null || hash.isBlank()
                || saltStr == null || saltStr.isBlank()) {
            return false;
        }
        if (userExists(username) || nameTaken(username)) {
            return false;
        }

        String userPath = "users." + username;
        config.set(userPath + ".hash", hash);
        config.set(userPath + ".salt", saltStr);
        config.set(userPath + ".role", normalizeRole(role));
        config.set(userPath + ".permissions", extraPermissions == null ? List.of() : List.copyOf(extraPermissions));
        config.set(userPath + ".linkedPlayer", linkedPlayer);
        config.set(userPath + ".linkedUuid", linkedUuid);
        config.set(userPath + ".is_bridge_user", false);
        config.set(userPath + ".bridge_approved", false);
        config.set(userPath + ".approval_token", null);
        if ((config.getString("main-admin", "").isBlank()) && "ADMIN".equals(normalizeRole(role))) {
            config.set("main-admin", username);
            config.set(dash.neolink.OwnerLink.KEY, null);
        }

        boolean saved = save();
        if (saved) {
            WebActionLogger.logRegistration(username, linkedPlayer == null ? "Unknown" : linkedPlayer);
        }
        return saved;
    }

    private static final byte[] DUMMY_SALT = new byte[16];

    /**
     * Spends the same time a real password check costs, so that "unknown user" and "wrong password" cannot be told
     * apart by the response time.
     */
    private void burnHashTime(String password) {
        try {
            hash(password == null ? "" : password, DUMMY_SALT);
        } catch (RuntimeException ignored) {
            // Timing padding only.
        }
    }

    public boolean check(String username, String password) {
        if (!isRegistered())
            return false;

        if (config.contains("admin.hash") && config.contains("admin.salt") && config.getString("admin.username") != null) {
            String storedUser = config.getString("admin.username");
            if (storedUser != null && storedUser.equals(username)) {
                String saltStr = config.getString("admin.salt");
                String storedHash = config.getString("admin.hash");
                return verifyAndUpgradePassword("admin.hash", password, saltStr, storedHash);
            }
        }

        if (username == null || !userExists(username)) {
            burnHashTime(password);
            return false;
        }

        String userPath = "users." + username;
        String saltStr = config.getString(userPath + ".salt");
        String storedHash = config.getString(userPath + ".hash");
        if (saltStr == null || storedHash == null) {
            burnHashTime(password);
            return false;
        }

        return verifyAndUpgradePassword(userPath + ".hash", password, saltStr, storedHash);
    }

    /** Upper and lower case do not make a new name: the main admin is recognised without looking at the case. */
    public boolean nameTaken(String username) {
        if (username == null) {
            return false;
        }
        String wanted = username.trim();
        if (isLegacyAdminInternal(wanted)) {
            return true;
        }
        var users = config.getConfigurationSection("users");
        // An account that came from NeoDash is told apart by its own mark, a local one may stand next to it.
        return users != null && users.getKeys(false).stream().anyMatch(name -> wanted.equalsIgnoreCase(name)
                && !config.getBoolean("users." + name + ".is_bridge_user", false));
    }

    public boolean userExists(String username) {
        return config.contains("users." + username + ".hash");
    }

    public boolean userHasPermission(String username, String permission) {
        if (username == null || permission == null) {
            return false;
        }
        if (isMainAdmin(username)) {
            return true;
        }
        if (config.contains("admin.username") && username.equals(config.getString("admin.username"))) {
            return true;
        }

        String userPath = "users." + username;
        if (!config.isConfigurationSection(userPath)) {
            return false;
        }

        List<String> effective = new ArrayList<>();
        String role = normalizeRole(config.getString(userPath + ".role", "MODERATOR"));
        effective.addAll(getRolePermissionsInternal(role));
        effective.addAll(config.getStringList(userPath + ".permissions"));
        return matchesPermission(effective, permission);
    }

    public boolean setUserRole(String username, String role) {
        if (isMainAdmin(username) && !"ADMIN".equals(normalizeRole(role))) {
            return false;
        }
        if (!userExists(username)) {
            return false;
        }
        config.set("users." + username + ".role", normalizeRole(role));
        return save();
    }

    public AuthResult setUserRoleSafe(String actor, String username, String role) {
        refreshConfigView();
        if (!userExists(username)) {
            return new AuthResult(false, "user_not_found");
        }
        if (actor == null || actor.isBlank()) {
            return new AuthResult(false, "actor_not_found");
        }

        if (role == null || role.isBlank()) {
            return new AuthResult(false, "invalid_role");
        }
        String normalized = normalizeRole(role);
        if (!roleExists(normalized)) {
            return new AuthResult(false, "role_not_found");
        }
        if (isMainAdmin(username) && !"ADMIN".equals(normalized)) {
            // The web handler records the blocked attempt (ROLE_CHANGE_BLOCKED) with the reason; no second entry here.
            return new AuthResult(false, "main_admin_protected");
        }

        if (!isMainAdmin(actor)) {
            int actorValue = getActorRoleValue(actor);
            int targetUserValue = getUserRoleValue(username);
            int targetRoleValue = getRoleValueInternal(normalized);
            if (targetUserValue >= actorValue) {
                return new AuthResult(false, "cannot_manage_same_or_higher_user");
            }
            if (targetRoleValue >= actorValue) {
                return new AuthResult(false, "cannot_assign_same_or_higher_role");
            }
        }

        config.set("users." + username + ".role", normalized);
        return save() ? new AuthResult(true, "ok") : new AuthResult(false, "save_failed");
    }

    /**
     * Checks an invite request: the role must exist, may not be MAIN_ADMIN or at/above the inviter's own rank, and every
     * extra permission must be well-formed and held by the inviter. Returns null when the invite is allowed,
     * otherwise a reason key.
     */
    public String validateInvite(String actor, String role, List<String> permissions) {
        refreshConfigView();
        String normalized = normalizeRole(role == null || role.isBlank() ? "MODERATOR" : role);
        if (normalized.isBlank() || "MAIN_ADMIN".equals(normalized) || !roleExists(normalized)) {
            return "invalid_role";
        }
        boolean main = actor != null && isMainAdmin(actor);
        if (!main && getRoleValueInternal(normalized) >= getActorRoleValue(actor)) {
            return "cannot_assign_same_or_higher_role";
        }
        if (permissions != null) {
            for (String permission : permissions) {
                if (!isValidPermissionString(permission)) {
                    return "invalid_permission";
                }
                if (!main && !userHasPermission(actor, permission)) {
                    return "cannot_grant_permission_you_lack";
                }
            }
        }
        return null;
    }

    /**
     * Checks a just-in-time permission grant: the target must be a real account, the permission well-formed, and
     * (unless the actor is the main admin) no wildcard, no account-management right, a permission the actor holds
     * and a target that ranks below the actor. Returns null when allowed, otherwise a sentence for the operator.
     */
    public String validateTemporaryGrant(String actor, String targetUser, String permission) {
        refreshConfigView();
        String target = targetUser == null ? "" : targetUser.trim();
        if (target.isEmpty() || !getUsers().containsKey(target)) {
            return "Temporary access target is not a known panel user.";
        }
        String wanted = permission == null ? "" : permission.trim().toLowerCase(Locale.ROOT);
        if (!isValidPermissionString(wanted)) {
            return "Temporary access permission is invalid.";
        }
        if (actor != null && isMainAdmin(actor)) {
            return null;
        }
        if (wanted.contains("*")) {
            return "Only the main admin can grant wildcard permissions.";
        }
        if (Set.of("dash.web.users.manage", "dash.web.settings.write", "dash.web.intelligence.write").contains(wanted)) {
            return "Only the main admin can grant account, settings or intelligence control temporarily.";
        }
        if (actor == null || !userHasPermission(actor, wanted)) {
            return "You can only grant permissions you hold yourself.";
        }
        if (isMainAdmin(target) || getUserRoleValue(target) >= getActorRoleValue(actor)) {
            return "You can only grant temporary access to users below your own level.";
        }
        return null;
    }

    public AuthResult createRoleSafe(String actor, String roleName, String presetRole) {
        String normalizedRole = normalizeRoleNameForCreate(roleName);
        if (normalizedRole == null) {
            return new AuthResult(false, "invalid_role_name");
        }
        if ("MAIN_ADMIN".equals(normalizedRole)) {
            return new AuthResult(false, "reserved_role");
        }
        if (roleExists(normalizedRole)) {
            return new AuthResult(false, "role_exists");
        }

        String normalizedPreset = normalizeRole(presetRole);
        if (!roleExists(normalizedPreset)) {
            return new AuthResult(false, "preset_not_found");
        }
        if ("ADMIN".equals(normalizedPreset) && !isMainAdmin(actor)) {
            WebActionLogger.log("ROLE_CREATE_BLOCKED",
                    "actor=" + actor + " role=" + normalizedRole + " reason=admin_preset_requires_main_admin");
            return new AuthResult(false, "admin_preset_requires_main_admin");
        }

        List<String> presetPermissions = new ArrayList<>(getRolePermissionsInternal(normalizedPreset));
        if (!isMainAdmin(actor)) {
            for (String presetPermission : presetPermissions) {
                if (presetPermission != null && !userHasPermission(actor, presetPermission)) {
                    WebActionLogger.log("ROLE_CREATE_BLOCKED",
                            "actor=" + actor + " role=" + normalizedRole + " reason=preset_exceeds_actor_permissions");
                    return new AuthResult(false, "cannot_grant_permission_you_lack");
                }
            }
        }
        int presetValue = getRoleValueInternal(normalizedPreset);
        int newRoleValue = presetValue;
        if (!isMainAdmin(actor)) {
            int actorValue = getActorRoleValue(actor);
            newRoleValue = Math.min(presetValue, Math.max(0, actorValue - 1));
            if (newRoleValue >= actorValue) {
                return new AuthResult(false, "cannot_create_same_or_higher_role");
            }
        }
        config.set("roles." + normalizedRole + ".permissions", presetPermissions);
        config.set("roles." + normalizedRole + ".value", newRoleValue);
        boolean saved = save();
        if (!saved) {
            return new AuthResult(false, "save_failed");
        }

        WebActionLogger.log("ROLE_CREATED",
                "actor=" + actor + " role=" + normalizedRole + " preset=" + normalizedPreset);
        return new AuthResult(true, normalizedRole);
    }

    public AuthResult setRoleValueSafe(String actor, String role, int value) {
        if (role == null || role.isBlank()) {
            return new AuthResult(false, "invalid_role");
        }
        String normalized = normalizeRole(role);
        if (normalized.isBlank() || "MAIN_ADMIN".equals(normalized)) {
            return new AuthResult(false, "invalid_role");
        }
        if (!roleExists(normalized)) {
            return new AuthResult(false, "role_not_found");
        }
        if (value < 0 || value > 1_000_000) {
            return new AuthResult(false, "invalid_role_value");
        }
        if ("ADMIN".equals(normalized) && !isMainAdmin(actor)) {
            return new AuthResult(false, "only_main_admin_can_edit_admin_role");
        }

        if (!isMainAdmin(actor)) {
            int actorValue = getActorRoleValue(actor);
            int currentRoleValue = getRoleValueInternal(normalized);
            if (currentRoleValue >= actorValue) {
                return new AuthResult(false, "cannot_manage_same_or_higher_role");
            }
            if (value >= actorValue) {
                return new AuthResult(false, "cannot_set_role_value_same_or_higher_than_self");
            }
        }

        config.set("roles." + normalized + ".value", value);
        if (save()) {
            WebActionLogger.log("ROLE_VALUE_UPDATED",
                    "actor=" + actor + " role=" + normalized + " value=" + value);
            return new AuthResult(true, "ok");
        }
        return new AuthResult(false, "save_failed");
    }

    public AuthResult deleteRoleSafe(String actor, String role) {
        if (role == null || role.isBlank()) {
            return new AuthResult(false, "invalid_role");
        }
        String normalized = normalizeRole(role);
        if (normalized.isBlank()) {
            return new AuthResult(false, "invalid_role");
        }
        if (!roleExists(normalized)) {
            return new AuthResult(false, "role_not_found");
        }
        if ("ADMIN".equals(normalized) || "MODERATOR".equals(normalized) || "MAIN_ADMIN".equals(normalized)) {
            return new AuthResult(false, "system_role_protected");
        }

        if (!isMainAdmin(actor)) {
            int actorValue = getActorRoleValue(actor);
            int roleValue = getRoleValueInternal(normalized);
            if (roleValue >= actorValue) {
                return new AuthResult(false, "cannot_manage_same_or_higher_role");
            }
        }

        if (config.isConfigurationSection("users")) {
            for (String username : config.getConfigurationSection("users").getKeys(false)) {
                String userRole = normalizeRole(config.getString("users." + username + ".role", "MODERATOR"));
                if (normalized.equals(userRole)) {
                    return new AuthResult(false, "role_in_use");
                }
            }
        }

        config.set("roles." + normalized, null);
        if (save()) {
            WebActionLogger.log("ROLE_DELETED", "actor=" + actor + " role=" + normalized);
            return new AuthResult(true, "ok");
        }
        return new AuthResult(false, "save_failed");
    }

    public AuthResult transferMainAdmin(String actor, String newMainAdmin) {
        synchronized (FILE_LOCK) {
            return transferMainAdminLocked(actor, newMainAdmin);
        }
    }

    private AuthResult transferMainAdminLocked(String actor, String newMainAdmin) {
        refreshConfigView();
        if (actor == null || !isMainAdmin(actor)) {
            WebActionLogger.log("MAIN_ADMIN_TRANSFER_BLOCKED",
                    "actor=" + actor + " target=" + newMainAdmin + " reason=not_main_admin");
            return new AuthResult(false, "main_admin_only");
        }
        if (!userExists(newMainAdmin)) {
            return new AuthResult(false, "user_not_found");
        }

        String role = normalizeRole(config.getString("users." + newMainAdmin + ".role", "MODERATOR"));
        if (!"ADMIN".equals(role)) {
            return new AuthResult(false, "target_not_admin");
        }

        config.set("main-admin", newMainAdmin);
        config.set("main-admin-transferred-to", newMainAdmin);
        String linkedNeoUser = config.getString(dash.neolink.OwnerLink.KEY + ".user", "");
        config.set(dash.neolink.OwnerLink.KEY, null); // the NeoDash link belongs to the previous main admin
        boolean saved = save();
        if (saved) {
            if (linkedNeoUser != null && !linkedNeoUser.isBlank()) {
                WebActionLogger.log("MAIN_ADMIN_UNLINKED", "neodash_user=" + linkedNeoUser + " main_admin=" + actor + " reason=main_admin_transferred");
            }
            WebActionLogger.log("MAIN_ADMIN_TRANSFER",
                    "actor=" + actor + " newMainAdmin=" + newMainAdmin);
            return new AuthResult(true, "ok");
        }
        return new AuthResult(false, "save_failed");
    }

    public AuthResult deleteUserSafe(String actor, String username) {
        synchronized (FILE_LOCK) {
            return deleteUserSafeLocked(actor, username);
        }
    }

    private AuthResult deleteUserSafeLocked(String actor, String username) {
        refreshConfigView();
        if (!userExists(username)) {
            return new AuthResult(false, "user_not_found");
        }
        if (isMainAdmin(username)) {
            WebActionLogger.log("USER_DELETE_BLOCKED",
                    "actor=" + actor + " target=" + username + " reason=main_admin_protected");
            return new AuthResult(false, "main_admin_protected");
        }
        // Only the main admin may delete an ADMIN; everyone else needs the ADMIN role to delete anybody at all,
        // so a moderator with the users permission cannot remove administrators.
        if (actor != null && actor.equalsIgnoreCase(username)) {
            return new AuthResult(false, "cannot_delete_self");
        }
        boolean actorIsMain = actor != null && isMainAdmin(actor);
        String actorRole = actor == null ? "" : normalizeRole(config.getString("users." + actor + ".role", "MODERATOR"));
        String targetRole = normalizeRole(config.getString("users." + username + ".role", "MODERATOR"));
        if (!actorIsMain && (!"ADMIN".equals(actorRole) || "ADMIN".equals(targetRole))) {
            WebActionLogger.log("USER_DELETE_BLOCKED",
                    "actor=" + actor + " target=" + username + " reason=insufficient_rank");
            return new AuthResult(false, "insufficient_rank");
        }

        config.set("users." + username, null);
        boolean saved = save();
        if (saved) {
            WebActionLogger.log("USER_DELETED", "actor=" + actor + " target=" + username);
            return new AuthResult(true, "ok");
        }
        return new AuthResult(false, "save_failed");
    }

    public String getMainAdmin() {
        return config.getString("main-admin", "");
    }

    // ------------------------------------------------------------------ main admin linked with a NeoDash user

    /**
     * The main admin a verified NeoDash sign-on for {@code ssoUser} belongs to, or null. Only the explicit link counts: a
     * NeoDash user who merely has the main admin's name gets nothing here.
     */
    public String linkedOwnerForSso(String ssoUser) {
        refreshConfigView();
        dash.neolink.OwnerLink link = ownerLink();
        return link != null && link.covers(ssoUser) ? link.owner() : null;
    }

    /** Whether a session that was opened through the link may go on. */
    public boolean ownerLinkCovers(String ssoUser, String owner) {
        dash.neolink.OwnerLink link = ownerLink();
        return link != null && link.owner().equals(owner) && link.covers(ssoUser);
    }

    /** The account has a password of its own in this panel (also the single admin account of old versions). */
    public boolean hasPassword(String username) {
        return username != null && (userExists(username)
                || (config.contains("admin.hash") && username.equals(config.getString("admin.username", ""))));
    }

    @Override
    public dash.neolink.OwnerLink ownerLink() {
        dash.neolink.OwnerLink link = storedOwnerLink();
        return link != null && link.validFor(getMainAdmin(), hasPassword(getMainAdmin()), !isSetupRequired()) ? link : null;
    }

    private dash.neolink.OwnerLink storedOwnerLink() {
        String key = dash.neolink.OwnerLink.KEY;
        return config.contains(key) ? new dash.neolink.OwnerLink(config.getString(key + ".user", ""),
                config.getString(key + ".main-admin", ""), config.getLong(key + ".since", 0L)) : null;
    }

    private void dropVoidOwnerLink() {
        dash.neolink.OwnerLink stored = storedOwnerLink();
        if (stored != null && ownerLink() == null) {
            config.set(dash.neolink.OwnerLink.KEY, null);
            WebActionLogger.log("MAIN_ADMIN_UNLINKED", "neodash_user=" + stored.neoUser() + " main_admin=" + stored.owner()
                    + " reason=main_admin_changed");
        }
    }

    @Override
    public List<Candidate> ownerLinkCandidates() {
        List<Candidate> out = new ArrayList<>();
        for (UserInfo user : getUsers().values()) {
            if (user.bridgeUser() && !user.mainAdmin() && !isLegacyAdminInternal(user.username()) && userExists(user.username())) {
                out.add(new Candidate(user.username(), user.role(), user.bridgeApproved()));
            }
        }
        return out;
    }

    @Override
    public String linkOwner(String actor, String neoUser) {
        synchronized (FILE_LOCK) {
            refreshConfigView();
            String owner = getMainAdmin();
            if (isSetupRequired() || owner.isBlank() || !owner.equals(actor)) {
                return "not_main";
            }
            if (!hasPassword(owner) || config.getBoolean("users." + owner + ".is_bridge_user", false)) {
                return "own_account";
            }
            if (ownerLink() != null) {
                return "already";
            }
            if (ownerLinkCandidates().stream().noneMatch(c -> c.name().equals(neoUser))) {
                return "account";
            }
            // NeoDash signs names without upper and lower case: every spelling is the same person and goes with it.
            List<String> remove = new ArrayList<>();
            for (String name : config.getConfigurationSection("users").getKeys(false)) {
                if (dash.neolink.OwnerLink.sameUser(name, neoUser)) {
                    if (!config.getBoolean("users." + name + ".is_bridge_user", false)) {
                        return "same_name";
                    }
                    remove.add(name);
                }
            }
            YamlConfiguration next = YamlConfiguration.loadConfiguration(userFile);
            if (!next.contains("users." + neoUser)) {
                return "save"; // the file could not be read just now: never write a nearly empty one back
            }
            String languageKey = userExists(owner) ? "users." + owner + ".ui_language" : "admin.ui_language";
            String language = next.getString("users." + neoUser + ".ui_language", "");
            if (!next.contains(languageKey) && language != null && !language.isBlank()) {
                next.set(languageKey, language);
            }
            for (String name : remove) {
                next.set("users." + name, null);
            }
            next.set(dash.neolink.OwnerLink.KEY + ".user", neoUser);
            next.set(dash.neolink.OwnerLink.KEY + ".main-admin", owner);
            next.set(dash.neolink.OwnerLink.KEY + ".since", System.currentTimeMillis());
            // The link and the deletion are one write: either both happened or neither.
            if (!write(next)) {
                refreshConfigView();
                return "save";
            }
            config = next;
            return null;
        }
    }

    @Override
    public String unlinkOwner(String actor) {
        synchronized (FILE_LOCK) {
            refreshConfigView();
            if (actor == null || !actor.equals(getMainAdmin())) {
                return "not_main";
            }
            if (storedOwnerLink() == null) {
                return "not_linked";
            }
            config.set(dash.neolink.OwnerLink.KEY, null);
            if (!save()) {
                refreshConfigView();
                return "save";
            }
            return null;
        }
    }

    /** Per-user UI language code (e.g. "en", "de"). Falls back to "en" when unset. */
    public String getUserLanguage(String username) {
        if (username == null || username.isBlank()) {
            return "auto";
        }
        refreshConfigView();
        String path = "users." + username + ".ui_language";
        if (config.contains(path)) {
            String code = config.getString(path, "auto");
            return code == null || code.isBlank() ? "auto" : code.trim().toLowerCase(Locale.ROOT);
        }
        if (config.contains("admin.username")
                && username.equals(config.getString("admin.username"))
                && config.contains("admin.ui_language")) {
            String code = config.getString("admin.ui_language", "auto");
            return code == null || code.isBlank() ? "auto" : code.trim().toLowerCase(Locale.ROOT);
        }
        return "auto";
    }

    /** Persists a per-user UI language preference. Returns true on successful save. */
    public boolean setUserLanguage(String username, String languageCode) {
        if (username == null || username.isBlank()) {
            return false;
        }
        String code = languageCode == null ? "en" : languageCode.trim().toLowerCase(Locale.ROOT);
        if (code.isEmpty()) code = "en";
        refreshConfigView();
        if (config.contains("admin.username") && username.equals(config.getString("admin.username"))) {
            config.set("admin.ui_language", code);
            return save();
        }
        if (!userExists(username)) {
            return false;
        }
        config.set("users." + username + ".ui_language", code);
        return save();
    }

    public boolean isMainAdmin(String username) {
        return isMainAdminInternal(username);
    }

    public Map<String, UserInfo> getUsers() {
        refreshConfigView();
        Map<String, UserInfo> users = new LinkedHashMap<>();
        if (!config.isConfigurationSection("users")) {
            return users;
        }

        for (String username : config.getConfigurationSection("users").getKeys(false)) {
            String userPath = "users." + username;
            boolean isMain = isMainAdminInternal(username);
            String displayRole = isMain
                    ? "MAIN_ADMIN"
                    : normalizeRole(config.getString(userPath + ".role", "MODERATOR"));
            users.put(username, new UserInfo(
                    username,
                    displayRole,
                    config.getStringList(userPath + ".permissions"),
                    config.getString(userPath + ".linkedPlayer", ""),
                    isMain,
                    isMain ? false : config.getBoolean(userPath + ".is_bridge_user", false),
                    config.getBoolean(userPath + ".bridge_approved", false),
                    config.getString(userPath + ".approval_token", "")));
        }

        if (config.contains("admin.username")) {
            String adminUsername = config.getString("admin.username");
            users.putIfAbsent(adminUsername,
                    new UserInfo(adminUsername, "ADMIN", List.of(), config.getString("admin.linkedPlayer", ""),
                            isMainAdmin(adminUsername), false, true, ""));
        }

        return users;
    }

    public UserInfo findLinkedUser(String playerName, String playerUuid) {
        String safeName = playerName == null ? "" : playerName.trim();
        String safeUuid = playerUuid == null ? "" : playerUuid.trim();
        Map<String, UserInfo> users = getUsers();
        for (UserInfo user : users.values()) {
            String root = "users." + user.username();
            String configuredUuid = firstConfigured(root + ".linkedUuid", root + ".linkedUUID",
                    root + ".playerUuid", root + ".minecraftUuid", root + ".uuid");
            String configuredName = firstConfigured(root + ".linkedPlayer", root + ".player",
                    root + ".playerName", root + ".minecraftPlayer", root + ".minecraftName");
            // NeoDash sign-on stores its own account name here; it is not a Minecraft player and proves nothing in game.
            if ("BRIDGE".equalsIgnoreCase(configuredUuid)) continue;
            if (configuredName.isBlank()) configuredName = user.linkedPlayer();
            if (user.username().equalsIgnoreCase(config.getString("admin.username", ""))) {
                if (configuredUuid.isBlank()) configuredUuid = firstConfigured("admin.linkedUuid", "admin.playerUuid", "admin.uuid");
                if (configuredName.isBlank()) configuredName = firstConfigured("admin.linkedPlayer", "admin.player", "admin.playerName");
            }
            if (samePlayerUuid(safeUuid, configuredUuid)
                    || (!safeName.isBlank() && safeName.equalsIgnoreCase(configuredName))) {
                return user;
            }
        }
        return null;
    }

    private String firstConfigured(String... paths) {
        for (String path : paths) {
            String value = config.getString(path, "");
            if (value != null && !value.isBlank()) return value.trim();
        }
        return "";
    }

    private static boolean samePlayerUuid(String left, String right) {
        if (left == null || right == null || left.isBlank() || right.isBlank()) return false;
        return left.replace("-", "").equalsIgnoreCase(right.replace("-", ""));
    }

    public boolean isLinkedMainAdmin(String playerName, String playerUuid) {
        UserInfo user = findLinkedUser(playerName, playerUuid);
        return user != null && user.mainAdmin();
    }

    /** Role names ordered by rank (lowest first), so a form that preselects the first entry never defaults to ADMIN. */
    public Set<String> getRoleNames() {
        if (!config.isConfigurationSection("roles")) {
            return new LinkedHashSet<>(List.of("MODERATOR", "ADMIN"));
        }
        List<String> names = new ArrayList<>(config.getConfigurationSection("roles").getKeys(false));
        names.remove("MAIN_ADMIN");
        names.sort(Comparator.comparingInt((String name) -> config.getInt("roles." + name + ".value", 0))
                .thenComparing(Comparator.naturalOrder()));
        return Collections.unmodifiableSet(new LinkedHashSet<>(names));
    }

    public Map<String, Integer> getRoleValues() {
        Map<String, Integer> roleValues = new LinkedHashMap<>();
        for (String role : getRoleNames()) {
            String normalized = normalizeRole(role);
            roleValues.put(normalized, getRoleValueInternal(normalized));
        }
        return roleValues;
    }

    public int getActorRoleValue(String username) {
        refreshConfigView();
        if (username == null || username.isBlank()) {
            return 0;
        }
        if (isMainAdmin(username)) {
            return getHighestRoleValue() + 1;
        }
        if (!userExists(username)) {
            return 0;
        }
        String role = normalizeRole(config.getString("users." + username + ".role", "MODERATOR"));
        return getRoleValueInternal(role);
    }

    /** The rank value of a role by name (for "this role or higher" checks). */
    public int roleValueOf(String role) {
        refreshConfigView();
        return getRoleValueInternal(role);
    }

    public int getUserRoleValue(String username) {
        return getActorRoleValue(username);
    }

    public List<String> getRolePermissions(String role) {
        return List.copyOf(getRolePermissionsInternal(normalizeRole(role)));
    }

    public Map<String, List<String>> getRolesWithPermissions() {
        Map<String, List<String>> roles = new LinkedHashMap<>();
        for (String role : getRoleNames()) {
            String normalized = normalizeRole(role);
            roles.put(normalized, List.copyOf(getRolePermissionsInternal(normalized)));
        }
        return roles;
    }

    public Set<String> getEffectivePermissions(String username) {
        if (username == null) {
            return Set.of();
        }
        if (isMainAdmin(username)) {
            return Set.of("dash.web.*", "*");
        }
        if (config.contains("admin.username") && username.equals(config.getString("admin.username"))) {
            return Set.of("dash.web.*", "*");
        }

        String userPath = "users." + username;
        if (!config.isConfigurationSection(userPath)) {
            return Set.of();
        }

        LinkedHashSet<String> effective = new LinkedHashSet<>();
        String role = normalizeRole(config.getString(userPath + ".role", "MODERATOR"));
        effective.addAll(getRolePermissionsInternal(role));
        effective.addAll(config.getStringList(userPath + ".permissions"));
        return Set.copyOf(effective);
    }

    public AuthResult updateRolePermissionsSafe(String actor, String role, List<String> add, List<String> remove) {
        // A missing role must not silently fall back to MODERATOR (normalizeRole's default for registrations).
        if (role == null || role.isBlank()) {
            return new AuthResult(false, "invalid_role");
        }
        String normalized = normalizeRole(role);
        if (normalized.isBlank()) {
            return new AuthResult(false, "invalid_role");
        }
        if ("MAIN_ADMIN".equals(normalized)) {
            WebActionLogger.log("ROLE_PERMISSIONS_BLOCKED",
                    "actor=" + actor + " role=" + normalized + " reason=main_admin_role_hidden");
            return new AuthResult(false, "main_admin_role_hidden");
        }
        if ("ADMIN".equals(normalized) && !isMainAdmin(actor)) {
            WebActionLogger.log("ROLE_PERMISSIONS_BLOCKED",
                    "actor=" + actor + " role=" + normalized + " reason=only_main_admin_can_edit_admin_role");
            return new AuthResult(false, "only_main_admin_can_edit_admin_role");
        }

        if (!isMainAdmin(actor)) {
            int actorValue = getActorRoleValue(actor);
            int roleValue = getRoleValueInternal(normalized);
            if (roleValue >= actorValue) {
                return new AuthResult(false, "cannot_manage_same_or_higher_role");
            }
        }

        String rolePermPath = "roles." + normalized + ".permissions";
        if (!config.contains(rolePermPath) && !config.isConfigurationSection("roles." + normalized)) {
            return new AuthResult(false, "role_not_found");
        }

        LinkedHashSet<String> permissions = new LinkedHashSet<>(config.getStringList(rolePermPath));
        if (remove != null) {
            for (String perm : remove) {
                if (perm != null && !perm.isBlank()) {
                    permissions.remove(perm.trim());
                }
            }
        }
        if (add != null) {
            for (String perm : add) {
                if (perm == null || perm.isBlank()) {
                    continue;
                }
                String wanted = perm.trim();
                if (!isValidPermissionString(wanted)) {
                    return new AuthResult(false, "invalid_permission");
                }
                // Nobody can hand out a permission (or wildcard) they do not hold themselves.
                if (!isMainAdmin(actor) && !userHasPermission(actor, wanted)) {
                    WebActionLogger.log("ROLE_PERMISSIONS_BLOCKED",
                            "actor=" + actor + " role=" + normalized + " reason=permission_not_held perm=" + wanted);
                    return new AuthResult(false, "cannot_grant_permission_you_lack");
                }
                permissions.add(wanted);
            }
        }

        config.set(rolePermPath, new ArrayList<>(permissions));
        boolean saved = save();
        if (!saved) {
            return new AuthResult(false, "save_failed");
        }

        WebActionLogger.log("ROLE_PERMISSIONS_UPDATED",
                "actor=" + actor + " role=" + normalized + " add=" + (add == null ? 0 : add.size())
                        + " remove=" + (remove == null ? 0 : remove.size()));
        return new AuthResult(true, "ok");
    }

    private void ensureDefaultRoles() {
        if (!config.contains("roles.ADMIN.permissions")) {
            config.set("roles.ADMIN.permissions", List.of("dash.web.*"));
        }
        if (!config.contains("roles.ADMIN.value")) {
            config.set("roles.ADMIN.value", 100);
        }
        if (!config.contains("roles.MODERATOR.permissions")) {
            config.set("roles.MODERATOR.permissions",
                    List.of(
                            "dash.web.players.read",
                            "dash.web.players.kick",
                            "dash.web.players.ban",
                            "dash.web.players.moderate",
                            "dash.web.stats.read",
                            "dash.web.console.read",
                            "dash.web.guardian.read",
                            "dash.web.guardian.inspect",
                            "dash.web.guardian.preview",
                            "dash.web.guardian.cases",
                            "dash.web.guardian.notes",
                            "dash.web.guardian.filters"));
        }
        if (!config.contains("roles.MODERATOR.value")) {
            config.set("roles.MODERATOR.value", 50);
        }
    }

    private void ensureMainAdmin() {
        String configured = config.getString("main-admin", "");
        if (!configured.isBlank() && config.getBoolean("users." + configured + ".is_bridge_user", false) && isSetupRequired()) {
            // Older versions made the first NeoDash visitor the main admin. Take that back: the owner claims in the game.
            config.set("main-admin", null);
            WebActionLogger.log("MAIN_ADMIN_REVOKED", "user=" + configured + " reason=panel_never_claimed_in_game");
            configured = "";
        }
        if (!configured.isBlank() && (userExists(configured) || configured.equals(config.getString("admin.username", "")))) {
            return;
        }

        if (config.contains("admin.username")) {
            config.set("main-admin", config.getString("admin.username"));
            return;
        }

        if (!config.isConfigurationSection("users")) {
            return;
        }

        for (String username : config.getConfigurationSection("users").getKeys(false)) {
            String role = normalizeRole(config.getString("users." + username + ".role", "MODERATOR"));
            if ("ADMIN".equals(role) && !config.getBoolean("users." + username + ".is_bridge_user", false)) {
                config.set("main-admin", username);
                return;
            }
        }
    }

    private List<String> getRolePermissionsInternal(String role) {
        return config.getStringList("roles." + normalizeRole(role) + ".permissions");
    }

    private boolean roleExists(String role) {
        String normalized = normalizeRole(role);
        return config.contains("roles." + normalized + ".permissions")
                || config.isConfigurationSection("roles." + normalized);
    }

    private String normalizeRoleNameForCreate(String roleName) {
        if (roleName == null) {
            return null;
        }
        String normalized = roleName.trim()
                .replaceAll("\\s+", "_")
                .replace('.', '_')
                .toUpperCase(Locale.ROOT);
        if (normalized.isBlank() || normalized.length() > 64) {
            return null;
        }
        return normalized;
    }

    private String normalizeRole(String role) {
        if (role == null || role.isBlank()) {
            return "MODERATOR";
        }
        return role.toUpperCase(Locale.ROOT);
    }

    private int getRoleValueInternal(String role) {
        String normalized = normalizeRole(role);
        int fallback = switch (normalized) {
            case "ADMIN" -> 100;
            case "MODERATOR" -> 50;
            default -> 0;
        };
        return config.getInt("roles." + normalized + ".value", fallback);
    }

    private int getHighestRoleValue() {
        int highest = 0;
        for (String role : getRoleNames()) {
            highest = Math.max(highest, getRoleValueInternal(role));
        }
        return highest;
    }

    private boolean matchesPermission(List<String> grants, String requested) {
        if (grants.contains("dash.web.*") || grants.contains("*")) {
            return true;
        }
        for (String grant : grants) {
            if (grant.equalsIgnoreCase(requested)) {
                return true;
            }
            if (grant.endsWith(".*")) {
                String prefix = grant.substring(0, grant.length() - 1);
                if (requested.startsWith(prefix)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean save() {
        synchronized (FILE_LOCK) {
            return write(config);
        }
    }

    /** Writes a complete copy first and then puts it in place, so an interrupted write never leaves half a file. */
    private boolean write(YamlConfiguration content) {
        try {
            java.nio.file.Path target = userFile.toPath();
            if (java.nio.file.Files.exists(target)) {
                target = target.toRealPath();
            }
            java.nio.file.Path next = target.resolveSibling(target.getFileName() + ".new");
            java.nio.file.Files.deleteIfExists(next);
            java.nio.file.Files.createFile(next);
            FilePermissions.ownerReadWrite(next);
            java.nio.file.Files.writeString(next, content.saveToString(), StandardCharsets.UTF_8);
            try {
                java.nio.file.Files.move(next, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException notReplaceable) {
                // For example a single file mounted into a container: it can be written but not replaced.
                java.nio.file.Files.copy(next, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                java.nio.file.Files.deleteIfExists(next);
            }
            FilePermissions.ownerReadWrite(target);
            return true;
        } catch (IOException e) {
            e.printStackTrace();
            return false;
        }
    }

    private void refreshConfigView() {
        synchronized (FILE_LOCK) {
            if (!userFile.exists()) {
                return;
            }
            config = YamlConfiguration.loadConfiguration(userFile);
        }
    }

    private boolean isMainAdminInternal(String username) {
        return username != null && username.equalsIgnoreCase(getMainAdmin());
    }

    private boolean isLegacyAdminInternal(String username) {
        if (username == null || username.isBlank()) {
            return false;
        }
        String legacyAdmin = config.getString("admin.username", "");
        return !legacyAdmin.isBlank() && username.equalsIgnoreCase(legacyAdmin);
    }

    private void clearBridgeFlags(String username) {
        if (username == null || username.isBlank()) {
            return;
        }
        String userPath = "users." + username;
        if (!config.isConfigurationSection(userPath)) {
            return;
        }
        if (config.getBoolean(userPath + ".is_bridge_user", false)
                || !config.getBoolean(userPath + ".bridge_approved", true)
                || !config.getString(userPath + ".approval_token", "").isBlank()) {
            config.set(userPath + ".is_bridge_user", false);
            config.set(userPath + ".bridge_approved", true);
            config.set(userPath + ".approval_token", null);
            save();
        }
    }

    private String hash(String password, byte[] salt) {
        return PasswordHasher.hash(password, salt);
    }

    private boolean verifyAndUpgradePassword(String hashPath, String password, String saltString, String storedHash) {
        try {
            byte[] salt = Base64.getDecoder().decode(saltString);
            if (!PasswordHasher.verify(password, salt, storedHash)) {
                return false;
            }
            if (PasswordHasher.needsUpgrade(storedHash)) {
                config.set(hashPath, PasswordHasher.hash(password, salt));
                save();
            }
            return true;
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private String generateTotp(String base64Secret, long timestep) {
        try {
            byte[] secret = Base64.getDecoder().decode(base64Secret);
            byte[] data = ByteBuffer.allocate(8).putLong(timestep).array();
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] hmac = mac.doFinal(data);
            int offset = hmac[hmac.length - 1] & 0x0F;
            int binary = ((hmac[offset] & 0x7F) << 24)
                    | ((hmac[offset + 1] & 0xFF) << 16)
                    | ((hmac[offset + 2] & 0xFF) << 8)
                    | (hmac[offset + 3] & 0xFF);
            int otp = binary % 1_000_000;
            return String.format("%06d", otp);
        } catch (Exception e) {
            return "000000";
        }
    }

    public record UserInfo(String username, String role, List<String> permissions, String linkedPlayer,
            boolean mainAdmin, boolean bridgeUser, boolean bridgeApproved, String approvalToken) {
    }

    public record BridgeSsoResult(boolean created, boolean approved, String username, String approvalToken) {
    }

    public record AuthResult(boolean success, String message) {
    }
}
