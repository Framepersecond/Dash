package dash;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import dash.api.ApiKeyStore;
import dash.api.ApiSettings;
import dash.api.DashApiProvider;
import dash.api.ReadApiHandler;
import dash.web.*;
import com.google.gson.JsonObject;
import dash.data.AutopilotEngine;
import dash.data.AutopilotModels;
import dash.data.GuardianDataManager;
import dash.data.IntelligenceManager;
import dash.data.OperationsManager;
import dash.feature.FeatureHttp;
import dash.feature.FeatureRegistry;
import dash.guardian.GuardianActionService;
import dash.integration.CoreProtectBridge;
import dash.bridge.ConsoleCatcher;
import dash.bridge.BridgeSecurity;
import dash.security.BasePath;
import dash.security.ClientIp;
import dash.security.HttpSecurity;
import dash.security.LoginRateLimiter;
import dash.security.DiscordWebhookPolicy;

import java.io.*;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.lang.management.ManagementFactory;
import java.time.Duration;

public class AdminWebServer {

    private static final String SESSION_COOKIE_NAME = "dash_auth";
    private static final long SESSION_TTL_MS = 3600000L;

    private final JavaPlugin plugin;
    private final WebAuth auth;
    private final OperationsManager operationsManager;
    private final IntelligenceManager intelligenceManager;
    /** Created by {@link #startAutopilot()}; null when the engine could not be built (the endpoints then answer 503). */
    private volatile AutopilotHost autopilot;
    /** Feature modules (dash.feature): registry, platform services and the HTTP gate; see startFeatures(). */
    private final FeatureRegistry features;
    private final FeatureHostImpl featureHost;
    private final FeatureHttp featureHttp;
    private final dash.mfa.TwoFactorService twoFactor;
    private final dash.mfa.TwoFactorHttp twoFactorHttp;
    private final dash.sessions.DeviceTracker deviceTracker;
    private final dash.sessions.SessionAccess sessionAccess = new WebSessionAccess();
    private HttpServer server;
    // IP allow-list + trusted proxies (Wave 2 / H3); created in start(), read by the filter and getClientIp.
    private volatile dash.access.PanelAccess panelAccess;
    private ExecutorService httpExecutor;
    private final int port;
    private final Map<String, SessionInfo> sessions = new ConcurrentHashMap<>();
    /** Sessions carried over from before a restart, keyed by token hash until their browser comes back. */
    private final Map<String, dash.security.SessionStore.Saved> restoredSessions = new ConcurrentHashMap<>();
    // One replay cache for both SSO entry points (/sso and the signed query on any page), so a signature that was
    // consumed on one path cannot be replayed on the other.
    private final Map<String, Long> usedSsoSignatures = dash.web.SsoAuthHandler.replayCache();
    private final LoginRateLimiter loginRateLimiter = new LoginRateLimiter(
            5, Duration.ofMinutes(15), Duration.ofMinutes(15));
    // Registration codes and the owner 2FA code are guessable secrets: allow only a few attempts per address.
    private final LoginRateLimiter registrationRateLimiter = new LoginRateLimiter(
            5, Duration.ofMinutes(15), Duration.ofMinutes(15));
    // Anonymous public pages: bounded request rate per address, a short cache for the status page and a lock after
    // repeated wrong report tokens.
    private final dash.security.HitRateLimiter publicPageLimiter = new dash.security.HitRateLimiter(60, Duration.ofMinutes(1));
    private final dash.security.HitRateLimiter reportSubmitLimiter = new dash.security.HitRateLimiter(10, Duration.ofMinutes(1));
    private final LoginRateLimiter reportTokenLimiter = new LoginRateLimiter(
            10, Duration.ofMinutes(10), Duration.ofMinutes(10));
    private volatile IntelligenceManager.PublicStatus cachedPublicStatus;
    private volatile long cachedPublicStatusAt;
    // Password spraying: many different user names from one address never trip the per-name limiter above.
    // Many addresses (proxies, an IPv6 /64) against one account: a per-name budget independent of the address.
    private final LoginRateLimiter loginUserRateLimiter = new LoginRateLimiter(
            50, Duration.ofMinutes(15), Duration.ofMinutes(5));
    private final LoginRateLimiter loginIpRateLimiter = new LoginRateLimiter(
            30, Duration.ofMinutes(15), Duration.ofMinutes(15));

    private static final java.security.SecureRandom SESSION_ID_RANDOM = new java.security.SecureRandom();

    /** Public id of a session in the session overview; unrelated to the cookie token. */
    private static String newSessionId() {
        byte[] raw = new byte[12];
        SESSION_ID_RANDOM.nextBytes(raw);
        return HexFormat.of().formatHex(raw);
    }

    private static class SessionInfo {
        final String id;
        final String username;
        final long expiresAt;
        final boolean bridgeBound;
        final String bridgeSecretSnapshot;
        final long createdAt;
        final String userAgent;
        final String ip;
        /** The NeoDash user behind a session of the main admin (their accounts are linked), otherwise null. */
        final String linkedNeoUser;
        volatile long lastSeen;

        SessionInfo(String id, String username, long expiresAt, boolean bridgeBound, String bridgeSecretSnapshot, long createdAt,
                long lastSeen, String userAgent, String ip, String linkedNeoUser) {
            this.linkedNeoUser = linkedNeoUser;
            this.id = id == null || id.isBlank() ? newSessionId() : id;
            this.username = username;
            this.expiresAt = expiresAt;
            this.bridgeBound = bridgeBound;
            this.bridgeSecretSnapshot = bridgeSecretSnapshot == null ? "" : bridgeSecretSnapshot.trim();
            this.createdAt = createdAt;
            this.lastSeen = lastSeen;
            this.userAgent = userAgent == null ? "" : userAgent;
            this.ip = ip == null ? "" : ip;
        }
    }

    public AdminWebServer(JavaPlugin plugin, int port) {
        this.plugin = plugin;
        this.port = port;
        this.auth = new WebAuth(plugin);
        this.operationsManager = new OperationsManager(
                plugin.getDataFolder().toPath(),
                dash.Compat.serverRoot().toPath(),
                "Paper");
        this.intelligenceManager = new IntelligenceManager(
                plugin.getDataFolder().toPath().resolve("intelligence"),
                dash.Compat.serverRoot().toPath(),
                "Paper");
        this.features = FeatureRegistry.production(this::isCoreAction,
                dash.pumpkin.Pumpkin.active() ? List.of(dash.pumpkin.PumpkinModule::new) : List.of());
        this.featureHost = new FeatureHostImpl(plugin, intelligenceManager, this::userHasWebPermission, auth::isMainAdmin,
                auth::userExists);
        this.featureHttp = new FeatureHttp(features, featureHost, new FeatureServices());
        // Plugin update manager: the Paper adapter and the MCP tools must exist before start() builds the MCP service.
        dash.update.UpdateBackend.Holder.install(new PaperUpdateBackend(plugin, intelligenceManager));
        dash.update.UpdateTools.register();
        this.twoFactor = dash.mfa.TwoFactorService.forDir(plugin.getDataFolder().toPath());
        this.twoFactor.setAudit((action, detail, actor, ip) -> WebActionLogger.log(action, detail,
                actor == null || actor.isBlank() ? null : actor, ip == null || ip.isBlank() ? null : ip));
        this.twoFactor.setPasswordCheck(auth::check);
        this.twoFactor.setDirectory(new TwoFactorDirectory());
        this.twoFactorHttp = new dash.mfa.TwoFactorHttp(twoFactor, new TwoFactorServices());
        dash.web.LoginPage.passkeyAvailable = twoFactor::anyPasskey;
        this.deviceTracker = new dash.sessions.DeviceTracker(plugin.getDataFolder().toPath().resolve("devices.dat"),
                new SessionDirectory(),
                (action, detail, actor, ip) -> WebActionLogger.log(action, detail,
                        actor == null || actor.isBlank() ? null : actor, ip == null || ip.isBlank() ? null : ip),
                this::notifySecurityEvent);
        dash.securitycheck.SecurityPlatform.Holder.install(new PaperSecurityPlatform(plugin));
        // A reset of somebody's second factor ends all their sessions: whoever held the old state loses it.
        this.twoFactor.setOnReset(user -> {
            int ended = sessionAccess.revokeAll(user);
            WebActionLogger.log("SESSIONS_ENDED_2FA_RESET", "user=" + user + " count=" + ended, null, null);
        });
    }

    /** Webhook event {@code security}: new devices and similar security news. */
    private void notifySecurityEvent(String title, String message) {
        try {
            DiscordWebhookManager hooks = Dash.getDiscordWebhookManager();
            if (hooks != null) {
                hooks.dispatchEmbed(DiscordWebhookManager.EVENT_SECURITY, title, message, 0xF59E0B);
            }
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("Security notification could not be sent: " + ex.getMessage());
        }
    }

    private final class SessionDirectory implements dash.sessions.DeviceTracker.Directory {
        @Override
        public boolean isAdmin(String user) {
            if (auth.isMainAdmin(user)) {
                return true;
            }
            WebAuth.UserInfo info = auth.getUsers().get(user);
            return info != null && info.role() != null
                    && (info.role().equalsIgnoreCase("ADMIN") || info.role().equalsIgnoreCase("MAIN_ADMIN"));
        }

        @Override
        public String mainAdmin() {
            return auth.getMainAdmin();
        }
    }

    /** The live sessions as the overview module sees them. */
    private final class WebSessionAccess implements dash.sessions.SessionAccess {
        private List<Entry> collect(String onlyUser) {
            long now = System.currentTimeMillis();
            List<Entry> out = new ArrayList<>();
            sessions.forEach((token, s) -> {
                if (s.expiresAt > now && (onlyUser == null || onlyUser.equalsIgnoreCase(s.username))) {
                    out.add(new Entry(s.id, s.username, s.userAgent, s.ip, s.createdAt, s.lastSeen, s.expiresAt, s.bridgeBound));
                }
            });
            restoredSessions.values().forEach(saved -> {
                if (saved.expiresAt() > now && !saved.id().isEmpty() && auth.getUsers().containsKey(saved.username())
                        && (onlyUser == null || onlyUser.equalsIgnoreCase(saved.username()))) {
                    out.add(new Entry(saved.id(), saved.username(), saved.userAgent(), saved.ip(), saved.created(), saved.lastSeen(),
                            saved.expiresAt(), false));
                }
            });
            out.sort((a, b) -> Long.compare(b.lastSeen(), a.lastSeen()));
            return out;
        }

        @Override
        public List<Entry> list(String user) {
            return user == null ? List.of() : collect(user);
        }

        @Override
        public List<Entry> listAll() {
            return collect(null);
        }

        @Override
        public boolean revoke(String id) {
            if (id == null || id.isBlank()) {
                return false;
            }
            boolean live = sessions.entrySet().removeIf(e -> e.getValue().id.equals(id));
            boolean restored = restoredSessions.values().removeIf(saved -> id.equals(saved.id()));
            return live || restored;
        }

        @Override
        public int revokeOthers(String user, String exceptId) {
            return endSessions(user, exceptId);
        }

        @Override
        public int revokeAll(String user) {
            return endSessions(user, null);
        }

        @Override
        public dash.sessions.DeviceTracker devices() {
            return deviceTracker;
        }
    }

    /** Ends the sessions of {@code user} except the one with id {@code exceptId}; returns how many were ended. */
    private int endSessions(String user, String exceptId) {
        if (user == null || user.isBlank()) {
            return 0;
        }
        int[] ended = {0};
        sessions.entrySet().removeIf(e -> {
            boolean hit = user.equalsIgnoreCase(e.getValue().username) && !e.getValue().id.equals(exceptId);
            if (hit) {
                ended[0]++;
            }
            return hit;
        });
        restoredSessions.values().removeIf(saved -> {
            boolean hit = user.equalsIgnoreCase(saved.username()) && !saved.id().equals(exceptId);
            if (hit) {
                ended[0]++;
            }
            return hit;
        });
        return ended[0];
    }

    /** Rights that were lent to an account for a while end with it (an account of the same name must not inherit them). */
    private void endTemporaryAccess(String user) {
        for (IntelligenceManager.TemporaryGrant grant : intelligenceManager.temporaryGrants(true)) {
            if (grant.username().equalsIgnoreCase(user)) {
                intelligenceManager.revokeTemporaryAccess(grant.id(), "account_removed");
            }
        }
    }

    public void start() {
        ConsoleLogAppender.register();
        dash.security.SessionStore.load(sessionFile()).forEach((hash, saved) -> restoredSessions.put(hash, saved.id().isEmpty()
                ? new dash.security.SessionStore.Saved(saved.username(), saved.expiresAt(), newSessionId(), 0L, 0L, "", "") : saved));
        dash.sessions.SessionAccess.Holder.install(sessionAccess);
        dash.neolink.OwnerLinkStore.Holder.install(auth, this::endTemporaryAccess);
        panelAccess = new dash.access.PanelAccess(new ConfigPanelAccessStore(),
                (action, detail, ip) -> WebActionLogger.log(action, detail, "anonymous", ip), System::currentTimeMillis);
        dash.access.PanelAccess.Holder.install(panelAccess);
        ensureUpdaterConfigStructure();
        PluginBrowserPage.recordStartupScan(
                dash.Compat.serverRoot().toPath().toAbsolutePath().normalize(),
                plugin.getDataFolder().toPath().toAbsolutePath().normalize(),
                "plugins",
                "bukkit");

        try {
            // IP allow-list (Wave 2 / H3): every context of this server runs the allow-list filter before its handler.
            server = dash.access.PanelAccessFilter.guard(HttpServer.create(new InetSocketAddress(port), 0), this::clientIpMode);

            server.createContext(BundledMotion.SCRIPT_PATH, this::serveBundledMotionScript);
            server.createContext(BundledMotion.STYLE_PATH, this::serveBundledMotionStyle);
            server.createContext("/updates/check", new UpdateCheckHandler());
            server.createContext(BundledM3.STYLE_PATH, t -> serveBundledAsset(t, BundledM3.style(),
                    "text/css; charset=utf-8", "Design stylesheet unavailable"));
            server.createContext(BundledM3.ELEMENTS_PATH, t -> serveBundledAsset(t, BundledM3.elements(),
                    "text/javascript; charset=utf-8", "Design elements unavailable"));
            server.createContext(BundledM3.RUNTIME_PATH, t -> serveBundledAsset(t, BundledM3.runtime(),
                    "text/javascript; charset=utf-8", "Design runtime unavailable"));
        server.createContext(dash.web.I18n.runtimePath(), t -> serveBundledAsset(t, dash.web.I18n.runtime(), "text/javascript; charset=utf-8", "Language runtime unavailable"));
        server.createContext(dash.web.I18n.ASSET_PREFIX, t -> serveBundledAsset(t, dash.web.I18n.dictionaryForPath(t.getRequestURI().getPath()), "text/javascript; charset=utf-8", "Language pack unavailable"));
            server.createContext(BundledPublic.ASSET_PREFIX, t -> serveBundledAsset(t, BundledPublic.bytes(t.getRequestURI().getPath()),
                    BundledPublic.contentType(t.getRequestURI().getPath()), "Page asset unavailable"));
            registerReadApi();
            server.createContext("/", new PageHandler());
            server.createContext("/login", new PageHandler());
            server.createContext("/console", new PageHandler());
            server.createContext("/players", new PageHandler());
            server.createContext("/files", new PageHandler());
            server.createContext("/files/edit", new PageHandler());
            server.createContext("/plugins", new PageHandler());
            server.createContext("/plugin-browser", new PageHandler());
            server.createContext("/intelligence", new PageHandler());
            server.createContext("/status", new PageHandler());
            server.createContext("/maintenance", new PageHandler());
            server.createContext("/doctor", new PageHandler());
            server.createContext("/ai", new PageHandler());
            server.createContext("/staff", new PageHandler());
            server.createContext("/report", new PageHandler());
            server.createContext("/notifications", new PageHandler());
            server.createContext("/graphs", new PageHandler());
            server.createContext("/guardian", new PageHandler());
            server.createContext("/users", new PageHandler());
            server.createContext("/permissions", new PageHandler());
            server.createContext("/settings", new PageHandler());
            server.createContext("/setup", new PageHandler());
            server.createContext("/waiting-room", new PageHandler());
            server.createContext("/audit", new PageHandler());
            server.createContext("/plugin-settings", new PageHandler());
            server.createContext("/scheduled-tasks", new PageHandler());
            server.createContext("/updates", new PageHandler());

            server.createContext("/api/console", new ConsoleApiHandler());
            server.createContext("/api/health", exactPath("/api/health", new HealthApiHandler()));
            server.createContext("/api/server/state", exactPath("/api/server/state", new HealthApiHandler()));
            server.createContext("/api/ping", exactPath("/api/ping", new HealthApiHandler()));
            server.createContext("/api/restart-info", exactPath("/api/restart-info", new RestartInfoHandler()));
            server.createContext("/api/logout", exactPath("/api/logout", new LogoutApiHandler()));
            server.createContext("/api/stats", exactPath("/api/stats", new StatsApiHandler()));
            server.createContext("/api/stats/history", new StatsHistoryHandler());
            server.createContext("/api/guardian", new GuardianApiHandler());
            server.createContext("/api/autopilot", exactPath("/api/autopilot", new AutopilotApiHandler()));
            server.createContext("/api/settings", new SettingsApiHandler());
            server.createContext("/api/plugin-browser/search", new PluginBrowserSearchHandler());
            server.createContext("/api/files/save", new FileSaveHandler());
            server.createContext("/api/files/download", new FileDownloadHandler());
            server.createContext("/api/backups/download", new BackupDownloadHandler());
            server.createContext("/api/upload/icon", new IconUploadHandler());
            server.createContext("/api/upload/datapack", new DatapackUploadHandler());
            server.createContext("/api/upload/file", new FileUploadHandler());
            server.createContext("/api/upload/plugin", new PluginUploadHandler());
            server.createContext("/api/update/download", new UpdateDownloadHandler());
            server.createContext("/api/update/restart", new UpdateRestartHandler());
            server.createContext("/api/players", new BridgePlayersHandler());
            server.createContext("/api/players/profile", new PlayerProfileHandler());
            server.createContext("/api/bridge/console", new BridgeConsoleHandler());
            server.createContext("/api/bridge/rotate-secret", new BridgeSecretRotationHandler());
            server.createContext("/api/webhook/approve", new WebhookApproveHandler());
            server.createContext("/api/ui-language", new UiLanguageHandler());
            server.createContext("/sso", new SsoAuthHandler(plugin, auth, this));
            // Feature modules: their routes and API endpoints (a path the panel already serves switches that module off).
            featureHttp.mount(server);
            featureHttp.publicSite().apply(); // the optional public website listener (public-site.enabled)
            server.createContext("/webauthn", twoFactorHttp);

            server.createContext("/action", new ActionHandler());

            httpExecutor = Executors.newFixedThreadPool(8, runnable -> {
                Thread thread = new Thread(runnable, "dash-http");
                thread.setDaemon(true);
                return thread;
            });
            // Wrap the pool so the per-request audit actor never leaks to the next request on a pooled thread.
            final ExecutorService pool = httpExecutor;
            server.setExecutor(command -> pool.execute(() -> {
                try {
                    command.run();
                } finally {
                    WebActionLogger.clearActor();
                }
            }));
            server.start();
            plugin.getLogger().info("Web admin started on port " + port);
        } catch (IOException e) {
            plugin.getLogger().severe("Failed to start web server: " + e.getMessage());
        }
    }

    private java.nio.file.Path sessionFile() {
        return plugin.getDataFolder().toPath().resolve("sessions.dat");
    }

    /** Remembers signed-in (non-bridge) sessions as token hashes so a panel restart keeps people logged in. */
    private void persistSessions() {
        Map<String, dash.security.SessionStore.Saved> keep = new java.util.HashMap<>(restoredSessions);
        sessions.forEach((token, session) -> {
            if (!session.bridgeBound && session.linkedNeoUser == null) {
                keep.put(dash.security.SessionStore.hash(token), new dash.security.SessionStore.Saved(session.username, session.expiresAt,
                        session.id, session.createdAt, session.lastSeen, session.userAgent, session.ip));
            }
        });
        dash.security.SessionStore.save(sessionFile(), keep);
    }

    /**
     * Creates the Autopilot engine on top of the intelligence manager and starts its single evaluation thread.
     * A failure here only disables the Autopilot: the panel keeps running.
     */
    public synchronized void startAutopilot() {
        if (autopilot != null) {
            return;
        }
        try {
            AutopilotHost host = new AutopilotHost(plugin, intelligenceManager);
            host.start();
            autopilot = host;
        } catch (RuntimeException | LinkageError ex) {
            plugin.getLogger().log(java.util.logging.Level.WARNING, "Autopilot could not start: " + ex.getMessage(), ex);
        }
    }

    public synchronized void stopAutopilot() {
        AutopilotHost host = autopilot;
        autopilot = null;
        if (host != null) {
            host.close();
        }
    }

    /**
     * Enables the feature modules (onEnable, background jobs) once the web server is up. A failing module never stops
     * the panel: the registry isolates it and marks it failed.
     */
    public synchronized void startFeatures() {
        try {
            PaperOperations.install(plugin, intelligenceManager, (name, uuid) -> auth.findLinkedUser(name, uuid) != null,
                    () -> autopilot == null ? null : autopilot.engine());
            FeatureRegistry.install(features);
            installInGameCommands();
            features.start(featureHost);
        } catch (RuntimeException | LinkageError ex) {
            plugin.getLogger().log(java.util.logging.Level.WARNING, "Feature modules could not start: " + ex.getMessage(), ex);
        }
    }

    /**
     * Gives the in-game {@code /dash} commands what only this server owns: the permission and audit host, the link between a
     * player and a panel account, and the number of active Autopilot alerts.
     */
    private void installInGameCommands() {
        dash.cmd.PanelBridge.install(featureHost, new dash.cmd.PanelBridge.Link() {
            @Override
            public String linkedUser(String playerName, String playerUuid) {
                WebAuth.UserInfo user = auth.findLinkedUser(playerName, playerUuid);
                return user == null ? "" : user.username();
            }

            @Override
            public String roleOf(String panelUser) {
                WebAuth.UserInfo user = auth.getUsers().get(panelUser);
                return user == null ? "" : user.role();
            }

            @Override
            public java.util.List<String> roles() {
                return new java.util.ArrayList<>(auth.getRoleValues().keySet());
            }

            @Override
            public boolean mainAdmin(String panelUser) {
                WebAuth.UserInfo user = auth.getUsers().get(panelUser);
                return user != null && user.mainAdmin();
            }
        });
        dash.cmd.PanelBridge.alerts(() -> {
            AutopilotHost host = autopilot;
            return host == null || host.engine() == null ? -1 : host.engine().status().openDiagnoses();
        });
    }

    /** Stops the module jobs and calls onDisable (reverse order); first step of the shutdown. Safe to call twice. */
    public synchronized void stopFeatures() {
        try {
            features.stop();
        } catch (RuntimeException | LinkageError ex) {
            plugin.getLogger().log(java.util.logging.Level.WARNING, "Feature modules did not stop cleanly: " + ex.getMessage(), ex);
        } finally {
            PaperOperations.uninstall();
            dash.cmd.PanelBridge.uninstall(featureHost);
            FeatureRegistry.uninstall(features);
            dash.update.UpdateTools.unregister();
            dash.update.UpdateBackend.Holder.uninstall(dash.update.UpdateBackend.Holder.current());
            featureHost.close();
        }
    }

    public void stop() {
        dash.sessions.SessionAccess.Holder.uninstall(sessionAccess);
        dash.neolink.OwnerLinkStore.Holder.uninstall(auth);
        dash.access.PanelAccess.Holder.uninstall(panelAccess);
        featureHttp.publicSite().stop();
        stopFeatures();
        stopAutopilot();
        // Close the listener first so a failure in the cleanup below can never leave a half-dead panel online.
        try {
            if (server != null)
                server.stop(0);
        } finally {
            try {
                if (httpExecutor != null) {
                    httpExecutor.shutdownNow();
                    httpExecutor = null;
                }
            } finally {
                try {
                    persistSessions();
                } catch (RuntimeException ex) {
                    plugin.getLogger().warning("Could not persist sessions on shutdown: " + ex.getMessage());
                }
            }
        }
    }

    private boolean isAuthenticated(HttpExchange t) {
        return resolveSession(t) != null;
    }

    private String getSessionUser(HttpExchange t) {
        SessionInfo session = resolveSession(t);
        return session == null ? null : session.username;
    }

    private void setSession(HttpExchange t, String username) {
        WebAuth.UserInfo userInfo = auth.getUsers().get(username);
        String bridgeSecret = (userInfo != null && userInfo.bridgeUser())
                ? plugin.getConfig().getString("bridge.secret", "")
                : null;
        setSession(t, username, bridgeSecret, null);
    }

    private void setSession(HttpExchange t, String username, String bridgeSecretSnapshot, String linkedNeoUser) {
        long now = System.currentTimeMillis();
        sessions.entrySet().removeIf(entry -> entry.getValue().expiresAt < now);
        String token = HttpSecurity.newSessionToken();
        boolean bridgeBound = bridgeSecretSnapshot != null && !bridgeSecretSnapshot.isBlank();
        String userAgent = t.getRequestHeaders().getFirst("User-Agent");
        userAgent = userAgent == null ? "" : userAgent.length() > 300 ? userAgent.substring(0, 300) : userAgent;
        String clientIp = getClientIp(t);
        sessions.put(token, new SessionInfo(newSessionId(), username, now + SESSION_TTL_MS, bridgeBound,
                bridgeSecretSnapshot, now, now, userAgent, clientIp, linkedNeoUser));
        try {
            deviceTracker.observe(username, userAgent, clientIp, loginCountry(t));
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("New-device check failed: " + ex.getMessage());
        }
        t.getResponseHeaders().add(
                "Set-Cookie",
                SESSION_COOKIE_NAME + "=" + token + "; Path=/; Max-Age=3600; HttpOnly; SameSite=Lax"
                        + HttpSecurity.secureCookieSuffix(t, configuredHttps()));
    }

    public void createAuthenticatedSession(HttpExchange t, String username) {
        setSession(t, username);
    }

    private SessionInfo resolveSession(HttpExchange t) {
        SessionInfo session = resolveSessionRaw(t);
        if (session != null && auth.isSetupRequired()) {
            return null; // no session counts while the panel has no owner
        }
        return session != null && twoFactorBlocked(t, session.username) ? null : session;
    }

    private boolean twoFactorEnforced(String user) {
        if (user == null || twoFactor.policy().mode() == dash.mfa.TwoFactorPolicy.Mode.OFF || !twoFactor.usable()) {
            return false;
        }
        WebAuth.UserInfo info = auth.getUsers().get(user);
        return twoFactor.standing(user, info == null ? "" : info.role(), info != null && info.bridgeUser())
                == dash.mfa.TwoFactorPolicy.Standing.ENFORCED;
    }

    /** Pages and calls a user may still use while 2FA is required and not yet set up. */
    private boolean twoFactorBlocked(HttpExchange t, String user) {
        if (!twoFactorEnforced(user)) {
            return false;
        }
        String path = t.getRequestURI().getPath();
        return !(path.equals("/security") || path.startsWith("/security/") || path.startsWith("/webauthn/")
                || path.equals("/action") || path.equals("/api/logout") || path.equals("/login") || path.equals("/status")
                || path.equals("/report") || path.equals("/api/ping") || path.equals("/api/health"));
    }

    /** Start page after a sign-in: the security page while a required second factor is missing. */
    private String landingAfterLogin(String user) {
        WebAuth.UserInfo info = auth.getUsers().get(user);
        dash.mfa.TwoFactorPolicy.Standing standing = twoFactor.standing(user, info == null ? "" : info.role(),
                info != null && info.bridgeUser());
        return standing == dash.mfa.TwoFactorPolicy.Standing.GRACE || standing == dash.mfa.TwoFactorPolicy.Standing.ENFORCED
                ? "/security" : "/";
    }

    private void sendTwoFactorPage(HttpExchange t, String ticket, String error, int status) throws IOException {
        t.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        sendResponseWithStatus(t, status, dash.web.TwoFactorLoginPage.render(ticket == null ? "" : ticket, error,
                twoFactor.ticketHasTotp(ticket), twoFactor.ticketHasPasskey(ticket)));
    }

    private final class TwoFactorDirectory implements dash.mfa.TwoFactorService.Directory {
        @Override
        public List<String> roles() {
            return new ArrayList<>(auth.getRoleNames());
        }

        @Override
        public List<String> users() {
            return new ArrayList<>(auth.getUsers().keySet());
        }

        @Override
        public String roleOf(String user) {
            WebAuth.UserInfo info = auth.getUsers().get(user);
            return info == null ? "" : info.role();
        }

        @Override
        public boolean bridgeUser(String user) {
            WebAuth.UserInfo info = auth.getUsers().get(user);
            return info != null && info.bridgeUser();
        }

        @Override
        public boolean mainAdmin(String user) {
            return auth.isMainAdmin(user);
        }

        @Override
        public boolean hasPassword(String user) {
            return auth.hasPassword(user);
        }
    }

    private final class TwoFactorServices implements dash.mfa.TwoFactorHttp.Services {
        @Override
        public String sessionUser(HttpExchange t) {
            return getSessionUser(t);
        }

        @Override
        public boolean sameOrigin(HttpExchange t) {
            return HttpSecurity.isSameOriginMutation(t, configuredPublicPanelUrl());
        }

        @Override
        public String clientIp(HttpExchange t) {
            return getClientIp(t);
        }

        @Override
        public void send(HttpExchange t, int status, String body) throws IOException {
            sendResponseWithStatus(t, status, body);
        }

        @Override
        public String publicUrl() {
            return configuredPublicPanelUrl();
        }

        @Override
        public boolean https() {
            return configuredHttps();
        }

        @Override
        public void startSession(HttpExchange t, String user, String method) {
            setSession(t, user);
            String ip = getClientIp(t);
            WebActionLogger.log("LOGIN_2FA", "user=" + user + " method=" + method + " from " + ip, user, ip);
            WebActionLogger.logLogin(user, ip);
        }

        @Override
        public String landingFor(String user) {
            return landingAfterLogin(user);
        }
    }

    private SessionInfo resolveSessionRaw(HttpExchange t) {
        String token = getSessionToken(t);
        if (token == null) {
            return null;
        }

        SessionInfo session = sessions.get(token);
        if (session == null && !restoredSessions.isEmpty()) {
            dash.security.SessionStore.Saved saved = restoredSessions.remove(dash.security.SessionStore.hash(token));
            if (saved != null && saved.expiresAt() > System.currentTimeMillis() && auth.getUsers().containsKey(saved.username())) {
                session = new SessionInfo(saved.id(), saved.username(), saved.expiresAt(), false, null, saved.created(),
                        saved.lastSeen(), saved.userAgent(), saved.ip(), null);
                sessions.put(token, session);
            }
        }
        if (session == null) {
            return null;
        }

        if (session.expiresAt <= System.currentTimeMillis()) {
            sessions.remove(token);
            return null;
        }

        if (session.bridgeBound && !bridgeSecretStillValid(session.bridgeSecretSnapshot)) {
            sessions.remove(token);
            return null;
        }

        if (session.linkedNeoUser != null && !auth.ownerLinkCovers(session.linkedNeoUser, session.username)) {
            sessions.remove(token); // the link that opened this session is gone
            return null;
        }

        session.lastSeen = System.currentTimeMillis();
        // From here on this request thread acts for that user: audit rows use it as their actor.
        WebActionLogger.setActor(session.username);
        return session;
    }

    private boolean bridgeSecretStillValid(String snapshot) {
        String current = plugin.getConfig().getString("bridge.secret", "");
        if (current == null || current.isBlank() || snapshot == null || snapshot.isBlank()) {
            return false;
        }
        return BridgeSecurity.equalsConstantTime(snapshot.trim().getBytes(StandardCharsets.UTF_8),
                current.trim().getBytes(StandardCharsets.UTF_8));
    }

    private String getSessionToken(HttpExchange t) {
        String cookie = t.getRequestHeaders().getFirst("Cookie");
        if (cookie == null || cookie.isBlank()) {
            return null;
        }
        String[] parts = cookie.split(";");
        for (String part : parts) {
            String trimmed = part.trim();
            if (trimmed.startsWith(SESSION_COOKIE_NAME + "=")) {
                String value = trimmed.substring((SESSION_COOKIE_NAME + "=").length()).trim();
                return value.isBlank() ? null : value;
            }
        }
        return null;
    }

    /**
     * Drops every session belonging to a user. Permission lookups already fail
     * closed once the account is gone, but without this the deleted user keeps
     * an authenticated session — and the panel around it — until the token's
     * own TTL runs out.
     */
    private void invalidateSessionsFor(String username) {
        if (username == null || username.isBlank()) {
            return;
        }
        sessions.values().removeIf(session -> username.equalsIgnoreCase(session.username));
        restoredSessions.values().removeIf(saved -> username.equalsIgnoreCase(saved.username()));
    }

    private void clearSession(HttpExchange t) {
        String token = getSessionToken(t);
        if (token != null) {
            sessions.remove(token);
            restoredSessions.remove(dash.security.SessionStore.hash(token));
        }
        t.getResponseHeaders().add(
                "Set-Cookie",
                SESSION_COOKIE_NAME + "=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax"
                        + HttpSecurity.secureCookieSuffix(t, configuredHttps()));
    }

    /** Answer to a valid NeoDash sign-on while nobody owns this panel: the setup page, no account and no session. */
    public void sendUnclaimedPage(HttpExchange t, String user, String neoDashUrl) throws IOException {
        WebActionLogger.log("SSO_REJECTED", "user=" + user + " reason=panel_not_claimed");
        sendResponse(t, SetupPage.renderUnclaimed(neoDashUrl));
    }

    private boolean bootstrapBridgeSessionFromSignedQuery(HttpExchange t, String path) throws IOException {
        if (isAuthenticated(t)) {
            return false;
        }

        if (!plugin.getConfig().getBoolean("bridge.enabled", true)) {
            return false;
        }

        String rawQuery = t.getRequestURI().getRawQuery();
        String user = getQueryParam(rawQuery, "user");
        String timestampRaw = getQueryParam(rawQuery, "timestamp");
        String signature = getQueryParam(rawQuery, "signature");

        // Only treat this as an SSO bootstrap attempt when all signed parameters are present.
        if (signature == null || user == null || timestampRaw == null) {
            return false;
        }

        if (user.isBlank()) {
            redirect(t, "/login?error=sso_invalid");
            return true;
        }
        String normalizedUser = user.trim();

        String bridgeSecret = plugin.getConfig().getString("bridge.secret", "").trim();
        if (bridgeSecret.isBlank()) {
            redirect(t, "/login?error=sso_invalid");
            return true;
        }

        dash.security.SsoSignature.Status status = dash.security.SsoSignature.verify(normalizedUser, timestampRaw, signature,
                bridgeSecret, System.currentTimeMillis(), usedSsoSignatures);
        if (status != dash.security.SsoSignature.Status.OK) {
            logRejectedSso(t, normalizedUser, status);
            redirect(t, status == dash.security.SsoSignature.Status.EXPIRED ? "/login?error=sso_expired" : "/login?error=sso_invalid");
            return true;
        }

        if (auth.isSetupRequired()) {
            sendUnclaimedPage(t, normalizedUser, getQueryParam(rawQuery, "master_url"));
            return true;
        }
        LinkedSignIn linked = signInLinkedOwner(t, normalizedUser, timestampRaw, getQueryParam(rawQuery, "role"),
                getQueryParam(rawQuery, "grant"), bridgeSecret);
        if (linked != LinkedSignIn.NOT_LINKED && !linked.accepted()) {
            redirect(t, "/login?error=sso_invalid");
            return true;
        }
        if (linked.accepted()) {
            persistNeoDashReturnUrlsFromQuery(rawQuery, normalizedUser, timestampRaw, bridgeSecret, true);
            redirect(t, "/".equals(linked.landing()) ? withoutAuthParams(path, rawQuery) : linked.landing());
            return true;
        }
        WebAuth.BridgeSsoResult result = auth.getOrCreateBridgeUserForSso(normalizedUser);
        String sessionUser = result.username() == null ? normalizedUser : result.username();
        WebAuth.UserInfo bridgeUserInfo = auth.getUsers().get(sessionUser);
        boolean pendingBridgeUser = bridgeUserInfo != null && bridgeUserInfo.bridgeUser() && !bridgeUserInfo.bridgeApproved();
        if (!result.approved() || pendingBridgeUser || !isApprovedBridgeUser(sessionUser)) {
            // Only send users to waiting-room after we can see the pending bridge entry in persisted auth data.
            if (bridgeUserInfo == null || !bridgeUserInfo.bridgeUser()) {
                redirect(t, "/login?error=sso_invalid");
                return true;
            }
            redirect(t, "/waiting-room?user=" + encodeForQuery(normalizedUser));
            return true;
        }

        persistNeoDashReturnUrlsFromQuery(rawQuery, normalizedUser, timestampRaw, bridgeSecret, false);
        setSession(t, sessionUser, bridgeSecret, null);
        redirect(t, withoutAuthParams(path, rawQuery));
        return true;
    }

    /** The requested page without the sign-on parameters. */
    private String withoutAuthParams(String path, String rawQuery) {
        String cleanedQuery = stripAuthBootstrapParams(rawQuery);
        boolean empty = cleanedQuery == null || cleanedQuery.isBlank();
        return "/login".equals(path) && empty ? "/" : empty ? path : path + "?" + cleanedQuery;
    }

    /** How a verified sign-on of the linked NeoDash user ended; {@code landing} is the page to open. */
    public record LinkedSignIn(boolean accepted, String landing) {
        public static final LinkedSignIn NOT_LINKED = new LinkedSignIn(false, "");
        static final LinkedSignIn REFUSED = new LinkedSignIn(false, "/login");
    }

    /**
     * Signs the main admin in when {@code ssoUser} (already verified by its signature) is the NeoDash user they linked
     * with their account. The session ends with the bridge secret, with the link and is marked as coming from NeoDash.
     * The role NeoDash sends changes nothing here, but a role with a wrong signature means the address was tampered with.
     */
    public LinkedSignIn signInLinkedOwner(HttpExchange t, String ssoUser, String timestamp, String role, String grant,
            String bridgeSecret) {
        String owner = auth.linkedOwnerForSso(ssoUser);
        if (owner == null) {
            return LinkedSignIn.NOT_LINKED;
        }
        String ip = getClientIp(t);
        if (bridgeSecret == null || bridgeSecret.isBlank()
                || dash.security.SsoSignature.grant(ssoUser, timestamp, role, grant, bridgeSecret) == dash.security.SsoSignature.Grant.BROKEN) {
            WebActionLogger.log("SSO_REJECTED", "user=" + ssoUser + " reason=role_signature_mismatch linked_main_admin=true from " + ip, null, ip);
            return LinkedSignIn.REFUSED;
        }
        setSession(t, owner, bridgeSecret, ssoUser);
        WebActionLogger.log("MAIN_ADMIN_LOGIN_NEODASH", "user=" + owner + " neodash_user=" + ssoUser + " from " + ip, owner, ip);
        return new LinkedSignIn(true, landingAfterLogin(owner));
    }

    /** A sign-on link that was not accepted. Says so when it was aimed at the user who is linked with the main admin. */
    public void logRejectedSso(HttpExchange t, String user, dash.security.SsoSignature.Status status) {
        String ip = getClientIp(t);
        String reason = switch (status) {
            case EXPIRED -> "expired";
            case REPLAYED -> "replay_detected";
            default -> "signature_mismatch";
        };
        WebActionLogger.log("SSO_REJECTED", "user=" + user + " reason=" + reason
                + (auth.linkedOwnerForSso(user) != null ? " linked_main_admin=true" : "") + " from " + ip, null, ip);
    }

    /** True when the session of this request was opened through NeoDash. */
    private boolean sessionFromNeoDash(HttpExchange t) {
        SessionInfo session = resolveSessionRaw(t);
        return session != null && session.bridgeBound;
    }

    private boolean isApprovedBridgeUser(String username) {
        if (username == null || username.isBlank()) {
            return false;
        }
        WebAuth.UserInfo info = auth.getUsers().get(username);
        return info != null && info.bridgeUser() && info.bridgeApproved();
    }

    private String stripAuthBootstrapParams(String rawQuery) {
        if (rawQuery == null || rawQuery.isBlank()) {
            return null;
        }
        String[] parts = rawQuery.split("&");
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (part == null || part.isBlank()) {
                continue;
            }
            String[] pair = part.split("=", 2);
            String key = pair.length > 0 ? pair[0] : "";
            if ("user".equals(key) || "timestamp".equals(key) || "signature".equals(key) || "token".equals(key)
                    || "master_url".equals(key) || "restart_url".equals(key)
                    || "role".equals(key) || "grant".equals(key) || "ret".equals(key)) {
                continue;
            }
            if (!out.isEmpty()) {
                out.append("&");
            }
            out.append(part);
        }
        return out.toString();
    }

    private void persistNeoDashReturnUrlsFromQuery(String rawQuery, String user, String timestamp, String secret, boolean mainAdmin) {
        String masterUrl = getQueryParam(rawQuery, "master_url");
        String restartUrl = getQueryParam(rawQuery, "restart_url");
        if (!mainAdmin && !dash.security.SsoSignature.mayStoreUrls(user, timestamp, masterUrl, restartUrl, getQueryParam(rawQuery, "ret"),
                secret, plugin.getConfig().getString("bridge.master_url", ""))) {
            return;
        }
        boolean changed = false;
        if (isSafePanelUrl(masterUrl)) {
            plugin.getConfig().set("bridge.master_url", masterUrl.trim());
            changed = true;
        }
        if (isSafePanelUrl(restartUrl)) {
            plugin.getConfig().set("bridge.restart_url", restartUrl.trim());
            changed = true;
        }
        if (changed) {
            plugin.saveConfig();
        }
    }

    /** Switching a stored command on runs it as the server console, so it needs the same rights as typing it. */
    private boolean mayRunTask(dash.data.ScheduledTaskManager.ScheduledTask task, String user) {
        if (!dash.data.ScheduledTaskManager.TYPE_COMMAND.equalsIgnoreCase(task.taskType())) {
            return true;
        }
        String extra = dash.security.ConsoleCommandPolicy.requiredExtraPermission(task.payload());
        return userHasWebPermission(user, "dash.web.console.command") && (extra == null || userHasWebPermission(user, extra))
                && (!dash.security.ConsoleCommandPolicy.needsMainAdmin(task.payload()) || auth.isMainAdmin(user));
    }

    private boolean isSafePanelUrl(String value) {
        String lower = value == null ? "" : value.toLowerCase(Locale.ROOT).trim();
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    private String resolveActionReturnTarget(String requested, String referer) {
        String direct = safeLocalReturnTarget(requested);
        if (direct != null) {
            return direct;
        }
        if (referer != null && !referer.isBlank()) {
            try {
                java.net.URI uri = java.net.URI.create(referer.trim());
                String path = uri.getRawPath();
                String candidate = (path == null || path.isBlank() ? "/" : path)
                        + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
                String local = safeLocalReturnTarget(candidate);
                if (local != null) {
                    return local;
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
        return "/";
    }

    private String safeLocalReturnTarget(String value) {
        String candidate = value == null ? "" : value.trim();
        if (candidate.startsWith("/") && !candidate.startsWith("//")
                && !candidate.contains("\\") && !candidate.contains("\r") && !candidate.contains("\n")) {
            return candidate;
        }
        return null;
    }

    private String withActionMessage(String returnTarget, String message) {
        String target = safeLocalReturnTarget(returnTarget);
        if (target == null) {
            target = "/";
        }
        int queryIndex = target.indexOf('?');
        String path = queryIndex < 0 ? target : target.substring(0, queryIndex);
        return path + "?msg=" + encodeForQuery(message == null ? "" : message);
    }

    /**
     * The main admin's own browser tells which address players can use (see {@link PublicAddress}). Only requests with a valid session
     * of the main admin get here; forwarded headers count only when the request came through a trusted proxy.
     */
    private void learnPublicAddress(HttpExchange t, boolean mainAdmin) {
        try {
            String remote = t.getRemoteAddress() == null || t.getRemoteAddress().getAddress() == null ? "" : t.getRemoteAddress().getAddress().getHostAddress();
            boolean viaProxy = !remote.isEmpty() && !remote.equals(getClientIp(t));
            dash.feature.PublicAddress.learn(featureHost, t instanceof com.sun.net.httpserver.HttpsExchange, t.getRequestHeaders().getFirst("Host"),
                    t.getRequestHeaders().getFirst("X-Forwarded-Proto"), t.getRequestHeaders().getFirst("X-Forwarded-Host"), viaProxy, mainAdmin);
        } catch (RuntimeException ex) {
            // a failed guess must never break a page
        }
    }

    private String getClientIp(HttpExchange t) {
        // One rule for the whole panel (audit, rate limits, sessions, allow-list): the configured trusted proxies.
        dash.access.PanelAccess access = panelAccess;
        return ClientIp.resolve(t, clientIpMode(), (access == null ? dash.access.PanelAccess.Holder.current() : access).trustedRule());
    }

    /** Country of a sign-in from Cloudflare's header, only when the request really came through Cloudflare (see LoginCountry). */
    private String loginCountry(HttpExchange t) {
        try {
            String peer = t.getRemoteAddress() == null || t.getRemoteAddress().getAddress() == null ? ""
                    : t.getRemoteAddress().getAddress().getHostAddress();
            dash.access.PanelAccess access = dash.access.PanelAccess.Holder.current();
            return dash.sessions.LoginCountry.resolve(peer, name -> t.getRequestHeaders().getFirst(name), clientIpMode(),
                    access == null ? null : access.trustedRule());
        } catch (RuntimeException ex) {
            return "";
        }
    }

    private ClientIp.Mode clientIpMode() {
        return ClientIp.mode(plugin.getConfig().getString("proxy.client-ip", "auto"),
                plugin.getConfig().getBoolean("proxy.trust-forwarded-headers", false));
    }

    /** Settings of the IP allow-list in config.yml ({@code features.ip-allowlist.*}, {@code proxy.trusted-proxies}). */
    private final class ConfigPanelAccessStore implements dash.access.PanelAccess.Store {
        @Override
        public dash.access.PanelAccess.Settings load() {
            return new dash.access.PanelAccess.Settings(plugin.getConfig().getBoolean("features.ip-allowlist.enabled", false),
                    plugin.getConfig().getString("features.ip-allowlist.entries", ""),
                    plugin.getConfig().getString("proxy.trusted-proxies", ""));
        }

        @Override
        public void save(dash.access.PanelAccess.Settings settings) {
            synchronized (plugin.getConfig()) {
                plugin.getConfig().set("features.ip-allowlist.enabled", settings.enabled());
                plugin.getConfig().set("features.ip-allowlist.entries", settings.entries());
                plugin.getConfig().set("proxy.trusted-proxies", settings.trustedProxies());
                plugin.saveConfig();
            }
        }
    }

    private boolean ensurePermission(HttpExchange t, String permission, boolean jsonResponse) throws IOException {
        String feature = FeatureFlags.featureForPath(t.getRequestURI().getPath());
        if (feature != null && !FeatureFlags.enabled(feature)) {
            sendResponseWithStatus(t, 404, jsonResponse ? "{\"success\":false,\"error\":\"Feature disabled\"}" : "Feature disabled");
            return false;
        }
        if (!isAuthenticated(t)) {
            t.sendResponseHeaders(403, 0);
            t.close();
            return false;
        }
        if (!ensureSameOriginMutation(t, jsonResponse)) {
            return false;
        }

        String username = getSessionUser(t);
        if (username == null || !userHasWebPermission(username, permission)) {
            WebActionLogger.log("ACCESS_DENIED",
                    "user=" + (username == null ? "anonymous" : username) + " ip=" + getClientIp(t)
                            + " path=" + t.getRequestURI().getPath() + " required=" + permission);
            t.getResponseHeaders().add("Content-Type", jsonResponse ? "application/json" : "text/html");
            if (jsonResponse) {
                sendResponseWithStatus(t, 403, "{\"success\": false, \"error\": \"Forbidden\"}");
            } else {
                sendResponseWithStatus(t, 403,
                        "<html><body style='background:#0f172a;color:#fff;font-family:sans-serif;display:flex;align-items:center;justify-content:center;height:100vh'><div><h1>403 Forbidden</h1><p>Missing permission: "
                                + permission + "</p></div></body></html>");
            }
            return false;
        }

        return true;
    }

    private boolean ensureAnyPermission(HttpExchange t, boolean jsonResponse, String... permissions) throws IOException {
        if (!isAuthenticated(t)) {
            t.sendResponseHeaders(403, 0);
            t.close();
            return false;
        }
        if (!ensureSameOriginMutation(t, jsonResponse)) {
            return false;
        }

        String username = getSessionUser(t);
        if (username != null) {
            for (String permission : permissions) {
                if (permission != null && !permission.isBlank() && userHasWebPermission(username, permission)) {
                    return true;
                }
            }
        }

        String required = String.join(" OR ", Arrays.stream(permissions)
                .filter(p -> p != null && !p.isBlank())
                .toList());
        WebActionLogger.log("ACCESS_DENIED",
                "user=" + (username == null ? "anonymous" : username) + " ip=" + getClientIp(t)
                        + " path=" + t.getRequestURI().getPath() + " requiredAny=" + required);
        t.getResponseHeaders().add("Content-Type", jsonResponse ? "application/json" : "text/html");
        if (jsonResponse) {
            sendResponseWithStatus(t, 403, "{\"success\": false, \"error\": \"Forbidden\"}");
        } else {
            sendResponseWithStatus(t, 403,
                    "<html><body style='background:#0f172a;color:#fff;font-family:sans-serif;display:flex;align-items:center;justify-content:center;height:100vh'><div><h1>403 Forbidden</h1><p>Missing permission: "
                            + required + "</p></div></body></html>");
        }
        return false;
    }

    private boolean ensureBridgeBearer(HttpExchange t) throws IOException {
        if (!plugin.getConfig().getBoolean("bridge.enabled", true)) {
            sendResponseWithStatus(t, 404, "Bridge disabled");
            return false;
        }

        String authHeader = t.getRequestHeaders().getFirst("Authorization");
        String secret = plugin.getConfig().getString("bridge.secret", "");
        if (!bearerAccepted(t, authHeader, secret)) {
            sendResponseWithStatus(t, 401, "Unauthorized");
            return false;
        }
        return true;
    }

    // Bearer credentials are guessable secrets too: a handful of wrong ones per address locks that address out.
    private final LoginRateLimiter bearerRateLimiter = new LoginRateLimiter(
            10, Duration.ofMinutes(15), Duration.ofMinutes(15));

    private boolean bearerAccepted(HttpExchange t, String authHeader, String secret) {
        if (authHeader == null || authHeader.isBlank()) {
            return false; // a browser without credentials is not a guessing attempt
        }
        String key = "bearer|" + getClientIp(t);
        if (!bearerRateLimiter.isAllowed(key)) {
            return false;
        }
        boolean accepted = BridgeSecurity.bearerMatchesSecret(authHeader, secret);
        if (accepted) {
            bearerRateLimiter.recordSuccess(key);
        } else {
            bearerRateLimiter.recordFailure(key);
            WebActionLogger.log("BRIDGE_AUTH_FAILED", "path=" + t.getRequestURI().getPath() + " ip=" + getClientIp(t),
                    "anonymous", getClientIp(t));
        }
        return accepted;
    }

    /** Serves {@code delegate} only for exactly {@code path}: a context also matches every longer path prefix. */
    private HttpHandler exactPath(String path, HttpHandler delegate) {
        return exchange -> {
            if (!path.equals(exchange.getRequestURI().getPath())) {
                sendResponseWithStatus(exchange, 404, "{\"error\":\"Not found\"}");
                return;
            }
            delegate.handle(exchange);
        };
    }

    private boolean isBridgeBearerAuthorized(HttpExchange t) {
        if (!plugin.getConfig().getBoolean("bridge.enabled", true)) {
            return false;
        }
        String authHeader = t.getRequestHeaders().getFirst("Authorization");
        String secret = plugin.getConfig().getString("bridge.secret", "");
        return bearerAccepted(t, authHeader, secret);
    }

    private class PageHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            HtmlTemplate.setUiLanguage(dash.web.I18n.resolve(null, t.getRequestHeaders().getFirst("Cookie"), t.getRequestHeaders().getFirst("Accept-Language")));
            try {
                handlePage(t);
            } finally {
                HtmlTemplate.clearUiLanguage();
            }
        }

        private void handlePage(HttpExchange t) throws IOException {
            HttpSecurity.ensureContentType(t.getResponseHeaders(), HttpSecurity.HTML_UTF8);
            String path = t.getRequestURI().getPath();
            String query = t.getRequestURI().getQuery();

            // A public module (status page) may take over a path the core serves; it answers only while it is switched on.
            if (featureHttp.handlePublic(t)) {
                return;
            }

            SessionInfo rawSession = resolveSessionRaw(t);
            if (rawSession != null && twoFactorBlocked(t, rawSession.username)) {
                redirect(t, "/security");
                return;
            }

            if (rawSession != null && "GET".equals(t.getRequestMethod())
                    && (auth.isMainAdmin(rawSession.username) || auth.getActorRoleValue(rawSession.username) >= auth.roleValueOf("ADMIN"))) {
                learnPublicAddress(t, auth.isMainAdmin(rawSession.username));
            }

            if (bootstrapBridgeSessionFromSignedQuery(t, path)) {
                return;
            }

            if (path.equals("/status")) {
                if (!FeatureFlags.enabled("intelligence")) {
                    sendResponseWithStatus(t, 404, "Feature disabled");
                    return;
                }
                if (!publicPageLimiter.allow("status|" + getClientIp(t))) {
                    t.getResponseHeaders().set("Retry-After", "30");
                    sendResponseWithStatus(t, 429, "Too many requests");
                    return;
                }
                // Building the status opens several databases: reuse the result for a few seconds.
                long statusNow = System.currentTimeMillis();
                IntelligenceManager.PublicStatus publicStatus = cachedPublicStatus;
                if (publicStatus == null || statusNow - cachedPublicStatusAt > 10_000L) {
                    publicStatus = intelligenceManager.publicStatus();
                    cachedPublicStatus = publicStatus;
                    cachedPublicStatusAt = statusNow;
                }
                t.getResponseHeaders().set("Cache-Control", "public, max-age=10");
                sendResponse(t, IntelligencePage.renderPublicStatus(publicStatus, "Paper server", 0L, List.of()));
                return;
            }

            if (path.equals("/report")) {
                if (!FeatureFlags.enabled("tickets")) {
                    sendResponseWithStatus(t, 404, "Reports are disabled");
                    return;
                }
                String token = getQueryParam(query, "token");
                String message = null;
                PublicReportLinks.Outcome outcome = null;
                Map<String, String> reportForm = Map.of();
                String reportClient = getClientIp(t);
                if (!publicPageLimiter.allow("report|" + reportClient)
                        || ("POST".equalsIgnoreCase(t.getRequestMethod()) && !reportSubmitLimiter.allow("submit|" + reportClient))
                        || !reportTokenLimiter.isAllowed(reportClient)) {
                    t.getResponseHeaders().set("Retry-After", "60");
                    sendResponseWithStatus(t, 429, "Too many requests");
                    return;
                }
                if ("POST".equalsIgnoreCase(t.getRequestMethod())) {
                    Map<String, String> params = parseFormData(new String(readRequestBodyStrict(t, 24L * 1024L), StandardCharsets.UTF_8));
                    reportForm = params;
                    token = params.get("token");
                    outcome = PublicReportLinks.submitOutcome(plugin.getDataFolder().toPath(), token,
                            params.get("title"), params.get("body"), params.get("category"),
                            params.get("target_player"), params.get("reporter"), params.get("contact"), params.get("website"),
                            params.get("evidence"));
                    message = outcome.message();
                    if (outcome.submitted()) {
                        // the reporter is the one the link names, never the value of the form field
                        notifyIngameTicket(outcome.reporter(), outcome.target());
                    }
                    WebActionLogger.log("PUBLIC_REPORT_SUBMIT", "result=" + message.replaceAll("[^A-Za-z ]", ""));
                } else if (!"GET".equalsIgnoreCase(t.getRequestMethod())) {
                    sendResponseWithStatus(t, 405, "Method not allowed");
                    return;
                }
                if (token != null && !token.isBlank()
                        && PublicReportLinks.inspect(plugin.getDataFolder().toPath(), token) == null
                        && (outcome == null || !outcome.submitted())) {
                    // Wrong, expired or used token: counts toward the lock so tokens cannot be probed in bulk.
                    reportTokenLimiter.recordFailure(reportClient);
                }
                sendResponse(t, PublicReportLinks.render(plugin.getDataFolder().toPath(), token, outcome, "/report", reportForm));
                return;
            }

            if (path.equals("/setup")) {
                String code = null;
                String msg = null;
                if (query != null && query.startsWith("code=")) {
                    code = URLDecoder.decode(query.substring(5), "UTF-8");
                }
                msg = getQueryParam(query, "msg");
                sendResponse(t, SetupPage.render(code, auth.isSetupRequired(), msg));
                return;
            }

            if (path.equals("/waiting-room")) {
                // This page is reachable without a session, so the user parameter is display-only: the verified
                // SSO paths (handleSso here and SsoAuthHandler) create the pending bridge entry before redirecting.
                String pendingUser = getQueryParam(query, "user");
                sendResponse(t, WaitingRoomPage.render(pendingUser));
                return;
            }

            if (auth.isSetupRequired()) {
                sendResponse(t, SetupPage.render(null, true, null));
                return;
            }

            if (path.equals("/login")) {
                serveLogin(t);
                return;
            }

            if (!isAuthenticated(t)) {
                serveLogin(t);
                return;
            }

            String sessionUser = getSessionUser(t);
            String html;
            // Set inside the try: these are thread locals on a pooled request
            // thread, so anything that throws before the finally is reached
            // would leave one request's permissions visible to the next.
            try {
                HtmlTemplate.setUiPermissions(effectiveUiPermissions(sessionUser));
                HtmlTemplate.setUiUser(sessionUser);
                WebAuth.UserInfo sessionUserInfo = auth.getUsers().get(sessionUser);
                boolean sessionIsBridgeUser = sessionUserInfo != null && sessionUserInfo.bridgeUser() || sessionFromNeoDash(t);
                String bridgeMasterUrl = plugin.getConfig().getString("bridge.master_url", "");
                HtmlTemplate.setBridgeContext(sessionIsBridgeUser, bridgeMasterUrl);
                HtmlTemplate.setUiLanguagePreference(auth.getUserLanguage(sessionUser));
                HtmlTemplate.setUiLanguage(dash.web.I18n.resolve(auth.getUserLanguage(sessionUser), t.getRequestHeaders().getFirst("Cookie"), t.getRequestHeaders().getFirst("Accept-Language")));

                String requestedFeature = FeatureFlags.featureForPath(path);
                if (requestedFeature != null && !FeatureFlags.enabled(requestedFeature)) {
                    redirect(t, "/settings?msg=" + encodeForQuery(
                            "The " + requestedFeature + " feature is disabled in Settings."));
                    return;
                }
                if (path.equals("/")) {
                    if (!ensurePermission(t, "dash.web.stats.read", false))
                        return;
                    html = DashboardPage.render();
                } else if (path.equals("/console")) {
                    if (!ensurePermission(t, "dash.web.console.read", false))
                        return;
                    html = dash.web.ConsolePage.render();
                } else if (path.equals("/players")) {
                    if (!ensurePermission(t, "dash.web.players.read", false))
                        return;
                    html = PlayersPage.render(query, auth);
                } else if (path.startsWith("/players/") && path.endsWith("/inventory")) {
                    if (!ensurePermission(t, "dash.web.players.read", false))
                        return;
                    String playerName = path.replace("/players/", "").replace("/inventory", "");
                    html = InventoryPage.render(playerName);
                } else if (path.startsWith("/players/") && path.endsWith("/enderchest")) {
                    if (!ensurePermission(t, "dash.web.players.read", false))
                        return;
                    String playerName = path.replace("/players/", "").replace("/enderchest", "");
                    html = InventoryPage.renderEnderChest(playerName);
                } else if (path.equals("/plugins")) {
                    if (!ensurePermission(t, "dash.web.plugins.read", false))
                        return;
                    html = PluginsPage.render();
                } else if (path.equals("/plugin-browser")) {
                    if (!ensurePermission(t, "dash.web.plugins.read", false))
                        return;
                    String msg = getQueryParam(query, "msg");
                    html = PluginBrowserPage.render(msg);
                } else if (path.equals("/operations")) {
                    redirect(t, "/intelligence");
                    return;
                } else if (path.equals("/intelligence")) {
                    if (!ensurePermission(t, "dash.web.intelligence.read", false))
                        return;
                    String msg = getQueryParam(query, "msg");
                    try {
                        html = IntelligencePage.render(
                                intelligenceManager,
                                msg,
                                query,
                                userHasWebPermission(sessionUser, "dash.web.intelligence.write"),
                                userHasWebPermission(sessionUser, "dash.web.users.manage"),
                                sessionUser,
                                0L,
                                List.of(),
                                intelligenceRuntimeMetrics(),
                                null,
                                null);
                    } catch (RuntimeException | LinkageError ex) {
                        String incident = java.util.UUID.randomUUID().toString().substring(0, 8);
                        plugin.getLogger().log(java.util.logging.Level.SEVERE,
                                "Intelligence page render failed (incident " + incident + ")", ex);
                        html = IntelligencePage.renderUnavailable(incident);
                    }
                } else if (path.equals("/ai")) {
                    // The internal Dash AI was removed; its page address now leads to the MCP "AI access" page.
                    redirect(t, "/ai-access");
                    return;
                } else if (path.equals("/maintenance")) {
                    if (!ensurePermission(t, "dash.web.settings.read", false))
                        return;
                    String msg = getQueryParam(query, "msg");
                    html = MaintenancePage.render(msg);
                } else if (path.equals("/doctor")) {
                    // The old standalone Doctor page was folded into Maintenance (crash diagnostics and repair actions).
                    redirect(t, "/maintenance");
                    return;
                } else if (path.equals("/staff")) {
                    if (!ensurePermission(t, "dash.web.stats.read", false))
                        return;
                    String msg = getQueryParam(query, "msg");
                    html = StaffPage.render(msg, query);
                } else if (path.equals("/notifications")) {
                    if (!ensurePermission(t, "dash.web.pluginsettings.read", false))
                        return;
                    String msg = getQueryParam(query, "msg");
                    html = NotificationSettingsPage.render(msg);
                } else if (path.equals("/graphs")) {
                    if (!ensurePermission(t, "dash.web.stats.read", false))
                        return;
                    html = GraphsPage.render();
                } else if (path.equals("/guardian")) {
                    if (!ensurePermission(t, "dash.web.guardian.read", false))
                        return;
                    String msg = getQueryParam(query, "msg");
                    html = GuardianPage.render(msg);
                } else if (path.equals("/users")) {
                    if (!ensurePermission(t, "dash.web.users.manage", false))
                        return;
                    auth.reload();
                    String inviteCode = getQueryParam(query, "code");
                    String message = getQueryParam(query, "msg");
                    html = UsersPage.render(auth.getUsers(), auth.getRoleNames(), auth.getRoleValues(), sessionUser,
                            auth.isMainAdmin(sessionUser), inviteCode, message,
                            Dash.getRegistrationApprovalManager() == null ? List.of()
                                    : Dash.getRegistrationApprovalManager().listPending(),
                            auth.getPendingBridgeUsers(), sessionFromNeoDash(t));
                } else if (path.equals("/permissions")) {
                    if (!ensurePermission(t, "dash.web.users.manage", false))
                        return;
                    auth.reload();
                    String selectedRole = getQueryParam(query, "role");
                    String message = getQueryParam(query, "msg");
                    html = PermissionsPage.render(auth.getRolesWithPermissions(), auth.getRoleValues(), selectedRole,
                            message, auth.isMainAdmin(sessionUser), auth.getActorRoleValue(sessionUser));
                } else if (path.equals("/settings")) {
                    if (!ensurePermission(t, "dash.web.settings.read", false))
                        return;
                    String msg = getQueryParam(query, "msg");
                    try {
                        html = SettingsPage.render(sessionUser, auth.isMainAdmin(sessionUser), msg,
                                getQueryParam(query, dash.web.GameRulesSection.WORLD_PARAM));
                    } catch (Exception ex) {
                        plugin.getLogger().warning("Failed to render settings page: " + ex.getMessage());
                        html = HtmlTemplate.page("Settings", "/settings",
                                M3.banner("error", "Settings are temporarily unavailable on this server type. Check missing config files and try again.", "err"));
                    }
                } else if (path.equals("/audit/export")) {
                    if (!ensurePermission(t, "dash.web.audit.read", false))
                        return;
                    dash.data.AuditDataManager exportMgr = Dash.getAuditDataManager();
                    String exportQuery = getQueryParam(query, "q");
                    List<dash.data.AuditDataManager.AuditEntry> exportRows = exportMgr == null ? List.of()
                            : exportQuery != null && !exportQuery.isBlank() ? exportMgr.searchLogs(exportQuery.trim(), 10_000, 0)
                            : exportMgr.getRecentLogs(10_000, 0);
                    WebActionLogger.log("AUDIT_EXPORT", "rows=" + exportRows.size() + " query=" + (exportQuery == null ? "" : exportQuery),
                            sessionUser, getClientIp(t));
                    t.getResponseHeaders().set("Content-Type", "text/csv; charset=utf-8");
                    t.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"dash-audit.csv\"");
                    t.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
                    sendResponse(t, AuditLogPage.csv(exportRows));
                    return;
                } else if (path.equals("/audit")) {
                    if (!ensurePermission(t, "dash.web.audit.read", false))
                        return;
                    String searchQ = getQueryParam(query, "q");
                    html = AuditLogPage.render(searchQ, parseInt(getQueryParam(query, "page"), 1));
                } else if (path.equals("/plugin-settings")) {
                    if (!ensurePermission(t, "dash.web.pluginsettings.read", false))
                        return;
                    String msg = getQueryParam(query, "msg");
                    html = PluginSettingsPage.render(msg, auth.isMainAdmin(getSessionUser(t)));
                } else if (path.equals("/scheduled-tasks")) {
                    if (!ensurePermission(t, "dash.web.tasks.read", false))
                        return;
                    String msg = getQueryParam(query, "msg");
                    html = ScheduledTasksPage.render(msg);
                } else if (path.equals("/updates")) {
                    if (!ensurePermission(t, "dash.web.settings.read", false))
                        return;
                    GithubUpdater updater = Dash.getGithubUpdater();
                    String currentVersion = plugin.getDescription() != null ? plugin.getDescription().getVersion() : "unknown";
                    String latestVersion = currentVersion;
                    boolean updateAvailable = false;
                    boolean updatePrepared = false;
                    boolean updaterEnabled = updater != null && updater.isEnabled();
                    if (updaterEnabled) {
                        latestVersion = updater.getLatestVersion();
                        updateAvailable = updater.isUpdateAvailable();
                        updatePrepared = updater.isUpdatePrepared();
                    }
                    html = UpdatesPage.render(currentVersion, latestVersion, updateAvailable, updatePrepared,
                            updaterEnabled, updater == null ? null : updater.getLastCheckError());
                } else if (path.equals("/files")) {
                    if (!ensurePermission(t, "dash.web.files.read", false))
                        return;
                    String filePath = query != null && query.startsWith("path=")
                            ? URLDecoder.decode(query.substring(5), "UTF-8")
                            : "";
                    html = FilesPage.render(filePath);
                } else if (path.equals("/files/edit")) {
                    if (!ensurePermission(t, "dash.web.files.read", false))
                        return;
                    String filePath = query != null && query.startsWith("path=")
                            ? URLDecoder.decode(query.substring(5), "UTF-8")
                            : "";
                    html = FilesPage.renderEditor(filePath);
                } else if (path.startsWith("/players/") && path.endsWith("/profile")) {
                    if (!ensurePermission(t, "dash.web.players.read", false))
                        return;
                    String playerName = path.replace("/players/", "").replace("/profile", "");
                    html = PlayerProfilePage.render(playerName, auth);
                } else if (path.startsWith("/players/") && path.endsWith("/teleport")) {
                    if (!ensurePermission(t, "dash.web.players.moderate", false))
                        return;
                    String playerName = path.replace("/players/", "").replace("/teleport", "");
                    html = TeleportPage.render(playerName);
                } else if (path.startsWith("/players/") && !path.contains("/")) {
                    if (!ensurePermission(t, "dash.web.players.read", false))
                        return;
                    String playerName = path.replace("/players/", "");
                    if (!playerName.isEmpty()) {
                        html = PlayerProfilePage.render(playerName, auth);
                    } else {
                        html = PlayersPage.render(query, auth);
                    }
                } else {
                    if (!ensurePermission(t, "dash.web.stats.read", false))
                        return;
                    html = DashboardPage.render();
                }
            } catch (RuntimeException | LinkageError renderFailure) {
                // Without this the JDK server just drops the connection: no log line, no page for the user.
                plugin.getLogger().log(java.util.logging.Level.WARNING, "Page render failed for " + path, renderFailure);
                sendResponseWithStatus(t, 500, "<!doctype html><meta charset=\"utf-8\"><title>Page error</title>"
                        + "<body style=\"font-family:sans-serif;padding:32px\"><h1>This page could not be rendered</h1>"
                        + "<p>The error was written to the server log.</p><p><a href=\"/\">Back to the dashboard</a></p></body>");
                return;
            } finally {
                HtmlTemplate.clearUiPermissions();
                HtmlTemplate.clearBridgeContext();
                HtmlTemplate.clearUiLanguage();
                HtmlTemplate.clearUiUser();
            }

            sendResponse(t, html);
        }
    }

    private void serveLogin(HttpExchange t) throws IOException {
        String error = getQueryParam(t.getRequestURI().getRawQuery(), "error");
        sendResponse(t, LoginPage.render(error));
    }

    private class UpdateCheckHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!"POST".equalsIgnoreCase(t.getRequestMethod())) {
                t.sendResponseHeaders(405, -1);
                t.close();
                return;
            }
            if (!ensurePermission(t, "dash.web.settings.read", true)) {
                return;
            }
            t.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            GithubUpdater updater = Dash.getGithubUpdater();
            if (updater == null || !updater.isEnabled()) {
                sendResponseWithStatus(t, 400, "{\"success\":false,\"error\":\"Updater disabled\"}");
                return;
            }
            String latestVersion = updater.checkForUpdates();
            boolean updateAvailable = updater.isUpdateAvailable();
            String checkError = updater.getLastCheckError();
            WebActionLogger.log("UPDATE_CHECK", "latest=" + latestVersion + " available=" + updateAvailable
                    + (checkError == null ? "" : " error=" + checkError), getSessionUser(t), getClientIp(t));
            if (checkError != null) {
                // Do not report "up to date" when the check itself failed.
                sendResponseWithStatus(t, 502, "{\"success\":false,\"error\":\"" + jsonEscape(checkError) + "\"}");
                return;
            }
            sendResponseWithStatus(t, 200, "{\"success\":true,\"latestVersion\":\"" + jsonEscape(latestVersion)
                    + "\",\"updateAvailable\":" + updateAvailable + "}");
        }
    }

    private class ConsoleApiHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!ensurePermission(t, "dash.web.console.read", true)) {
                return;
            }
            String query = t.getRequestURI().getRawQuery();
            if ("json".equals(getQueryParam(query, "format"))) {
                long after = 0L;
                try {
                    String raw = getQueryParam(query, "after");
                    after = raw == null ? 0L : Long.parseLong(raw);
                } catch (NumberFormatException ignored) {
                }
                java.time.format.DateTimeFormatter clock = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss");
                java.time.ZoneId zone = java.time.ZoneId.systemDefault();
                StringBuilder json = new StringBuilder("{\"lines\":[");
                boolean first = true;
                for (ConsoleLogAppender.Entry entry : ConsoleLogAppender.getEntries(after)) {
                    json.append(first ? "" : ",").append("{\"seq\":").append(entry.seq())
                            .append(",\"t\":\"").append(clock.format(java.time.Instant.ofEpochMilli(entry.time()).atZone(zone)))
                            .append("\",\"lvl\":\"").append(jsonEscape(entry.level()))
                            .append("\",\"msg\":\"").append(jsonEscape(entry.display())).append("\"}");
                    first = false;
                }
                json.append("]}");
                t.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                sendResponse(t, json.toString());
                return;
            }
            List<String> logs = ConsoleLogAppender.getLogs();
            String response = String.join("\n", logs);
            // Raw log lines are attacker-influenced text (chat, player names): never let a browser treat them as HTML.
            t.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
            t.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            sendResponse(t, response);
        }
    }

    private class StatsApiHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            try {
                if (!"GET".equalsIgnoreCase(t.getRequestMethod())) {
                    t.sendResponseHeaders(405, -1);
                    t.close();
                    return;
                }

                // During first-run setup, allow minimal telemetry for wrapper panels.
                if (!isSetupTelemetryBypass(t)) {
                    // Keep standalone panel behavior (session+permission), but also allow bridge bearer auth.
                    String authHeader = t.getRequestHeaders().getFirst("Authorization");
                    String bridgeSecret = plugin.getConfig().getString("bridge.secret", "");
                    boolean bridgeAuthorized = bearerAccepted(t, authHeader, bridgeSecret);
                    if (!bridgeAuthorized && !ensurePermission(t, "dash.web.stats.read", true)) {
                        return;
                    }
                }

                double currentTps = 20.0;
                try {
                    double[] tps = Compat.tps();
                    currentTps = (tps != null && tps.length > 0) ? tps[0] : 20.0;
                    if (currentTps > 20.0)
                        currentTps = 20.0;
                } catch (Throwable ignored) {
                }

                long maxMem = Runtime.getRuntime().maxMemory() / 1024 / 1024;
                long totalMem = Runtime.getRuntime().totalMemory() / 1024 / 1024;
                long freeMem = Runtime.getRuntime().freeMemory() / 1024 / 1024;
                long usedMem = totalMem - freeMem;

                double cpuPercent = 0.0;
                try {
                    java.lang.management.OperatingSystemMXBean osBean = java.lang.management.ManagementFactory
                            .getOperatingSystemMXBean();
                    if (osBean instanceof com.sun.management.OperatingSystemMXBean) {
                        double load = ((com.sun.management.OperatingSystemMXBean) osBean).getSystemCpuLoad();
                        cpuPercent = (load < 0.0) ? 0.0 : (load * 100.0);
                    }
                } catch (Exception e) {
                    // Ignore fallback to 0.0
                }

                String uptimeStr = formatUptime();
                String dashVersion = plugin.getDescription() != null ? plugin.getDescription().getVersion() : "unknown";

                StatsCollector collector = Dash.getStatsCollector();
                StatsCollector.StatsSample latestSample = collector != null ? collector.getLatest() : null;
                double mspt = latestSample != null ? latestSample.mspt : (currentTps > 0 ? 1000.0 / currentTps : 50.0);
                int overworldChunks = latestSample != null ? latestSample.overworldChunks : 0;
                int netherChunks = latestSample != null ? latestSample.netherChunks : 0;
                int endChunks = latestSample != null ? latestSample.endChunks : 0;

                long uptimeSeconds = ManagementFactory.getRuntimeMXBean().getUptime() / 1000L;
                int onlinePlayers = Bukkit.getOnlinePlayers().size();
                int maxPlayers = ServerActions.maxPlayers();

                // Keep legacy keys for the local dashboard and add camelCase keys for NeoDash.
                // Locale.ROOT: a German-locale JVM would otherwise print "20,00" and break the JSON.
                String json = String.format(Locale.ROOT,
                        "{\"tps\": %.2f, \"ram_used\": %d, \"ram_max\": %d, \"ramUsed\": %d, \"ramMax\": %d, \"cpu_percent\": %.2f, \"cpuPercent\": %.2f, \"cpuUsage\": %.2f, \"uptime\": \"%s\", \"uptime_seconds\": %d, \"online_players\": %d, \"max_players\": %d, \"dashVersion\": \"%s\", \"overworld_chunks\": %d, \"nether_chunks\": %d, \"end_chunks\": %d, \"mspt\": %.2f}",
                        currentTps, usedMem, maxMem, usedMem, maxMem, cpuPercent, cpuPercent, cpuPercent,
                        jsonEscape(uptimeStr), uptimeSeconds, onlinePlayers, maxPlayers, jsonEscape(dashVersion),
                        overworldChunks, netherChunks, endChunks, mspt);

                t.getResponseHeaders().add("Content-Type", "application/json");
                sendResponse(t, json);
            } catch (Exception e) {
                sendResponse(t, "{\"error\": \"Internal Error\"}");
            }
        }
    }

    private class HealthApiHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!"GET".equalsIgnoreCase(t.getRequestMethod())) {
                t.sendResponseHeaders(405, -1);
                t.close();
                return;
            }

            if (!isSetupTelemetryBypass(t)) {
                String authHeader = t.getRequestHeaders().getFirst("Authorization");
                String secret = plugin.getConfig().getString("bridge.secret", "");
                if (!bearerAccepted(t, authHeader, secret)) {
                    sendResponseWithStatus(t, 401, "{\"error\":\"Unauthorized\"}");
                    return;
                }
            }

            String dashVersion = plugin.getDescription() != null ? plugin.getDescription().getVersion() : "unknown";
            String json = "{\"status\":\"online\",\"uptime\":\"" + jsonEscape(formatUptime())
                    + "\",\"dashVersion\":\"" + jsonEscape(dashVersion) + "\"}";
            t.getResponseHeaders().add("Content-Type", "application/json");
            sendResponse(t, json);
        }
    }

    /** Tells the signed-in panel what a restart will really do (linked NeoDash, restart script, or stop only). */
    private class RestartInfoHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!"GET".equalsIgnoreCase(t.getRequestMethod()) || resolveSession(t) == null) {
                sendResponseWithStatus(t, 401, "{\"error\":\"Unauthorized\"}");
                return;
            }
            String script = Compat.restartScript();
            String mode = dash.restart.RestartMode.detect(plugin.getConfig().getString("bridge.restart_url", ""), script, dash.Compat.serverRoot());
            t.getResponseHeaders().add("Content-Type", "application/json");
            t.getResponseHeaders().set("Cache-Control", "no-store");
            sendResponse(t, "{\"mode\":\"" + mode + "\"}");
        }
    }

    private class LogoutApiHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            // Logging out changes state: POST only, same-origin only (a cross-site GET used to end the session).
            if (!"POST".equalsIgnoreCase(t.getRequestMethod())) {
                t.sendResponseHeaders(405, -1);
                t.close();
                return;
            }
            if (!ensureSameOriginMutation(t, true)) {
                return;
            }

            clearSession(t);
            t.getResponseHeaders().add("Content-Type", "application/json");
            sendResponse(t, "{\"success\":true}");
        }
    }

    private class StatsHistoryHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!ensurePermission(t, "dash.web.stats.read", true)) {
                return;
            }
            try {
                StatsCollector collector = Dash.getStatsCollector();
                String range = getQueryParam(t.getRequestURI().getRawQuery(), "range");
                if (collector != null && "1".equals(getQueryParam(t.getRequestURI().getRawQuery(), "view"))) {
                    // what the graphs page draws; names of changed plugins and settings only for people who may read the audit log
                    t.getResponseHeaders().add("Content-Type", "application/json");
                    t.getResponseHeaders().set("Cache-Control", "no-store");
                    sendResponse(t, collector.viewJson(graphRange(range), userHasWebPermission(getSessionUser(t), "dash.web.audit.read")));
                    return;
                }
                long span = graphRangeMillis(range);
                String json = collector != null
                        ? collector.getHistoryJson(System.currentTimeMillis() - span, 1_200)
                        : "[]";
                t.getResponseHeaders().add("Content-Type", "application/json");
                sendResponse(t, json);
            } catch (Exception e) {
                sendResponse(t, "[]");
            }
        }
    }

    private static String graphRange(String range) {
        return "7d".equals(range) || "24h".equals(range) || "6h".equals(range) ? range : "1h";
    }

    private long graphRangeMillis(String range) {
        if ("7d".equals(range)) return TimeUnit.DAYS.toMillis(7);
        if ("24h".equals(range)) return TimeUnit.HOURS.toMillis(24);
        if ("6h".equals(range)) return TimeUnit.HOURS.toMillis(6);
        return TimeUnit.HOURS.toMillis(1);
    }

    private class GuardianApiHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            String path = t.getRequestURI().getPath();
            t.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            boolean bridgeAuthorized = isBridgeBearerAuthorized(t);
            if (path.startsWith("/api/guardian/export/")) {
                if (!bridgeAuthorized && !ensurePermission(t, "dash.web.guardian.export", true)) return;
                handleGuardianExport(t, path);
                return;
            }
            if (path.equals("/api/guardian/coreprotect/import")) {
                if (!"POST".equalsIgnoreCase(t.getRequestMethod())) {
                    sendResponseWithStatus(t, 405, "{\"success\":false,\"error\":\"method_not_allowed\"}");
                    return;
                }
                if (!bridgeAuthorized && !ensurePermission(t, "dash.web.guardian.import", true)) return;
                handleCoreProtectImport(t);
                return;
            }
            if (path.equals("/api/guardian/rollback") || path.equals("/api/guardian/restore")) {
                if (!"POST".equalsIgnoreCase(t.getRequestMethod())) {
                    sendResponseWithStatus(t, 405, "{\"success\":false,\"error\":\"method_not_allowed\"}");
                    return;
                }
                if (bridgeAuthorized) {
                    // NeoDash has already checked the human user's Guardian action permission.
                } else if (path.endsWith("/restore")) {
                    if (!ensureAnyPermission(t, true, "dash.web.guardian.restore", "dash.web.guardian.rollback",
                            "dash.web.guardian.manage")) return;
                } else if (!ensureAnyPermission(t, true, "dash.web.guardian.rollback", "dash.web.guardian.manage")) {
                    return;
                }
                handleGuardianAction(t, path.endsWith("/restore") ? "restore" : "rollback");
                return;
            }
            if (path.equals("/api/guardian/purge")) {
                if (!"POST".equalsIgnoreCase(t.getRequestMethod())) {
                    sendResponseWithStatus(t, 405, "{\"success\":false,\"error\":\"method_not_allowed\"}");
                    return;
                }
                if (!bridgeAuthorized
                        && !ensureAnyPermission(t, true, "dash.web.guardian.purge", "dash.web.guardian.manage")) return;
                handleGuardianPurge(t);
                return;
            }
            if (path.equals("/api/guardian/cases") && "POST".equalsIgnoreCase(t.getRequestMethod())) {
                if (!bridgeAuthorized
                        && !ensureAnyPermission(t, true, "dash.web.guardian.cases", "dash.web.guardian.manage")) return;
                handleGuardianCaseCreate(t);
                return;
            }
            if (path.equals("/api/guardian/cases/update") && "POST".equalsIgnoreCase(t.getRequestMethod())) {
                if (!bridgeAuthorized
                        && !ensureAnyPermission(t, true, "dash.web.guardian.cases", "dash.web.guardian.manage")) return;
                handleGuardianCaseUpdate(t);
                return;
            }
            if (path.equals("/api/guardian/cases/evidence") && "POST".equalsIgnoreCase(t.getRequestMethod())) {
                if (!bridgeAuthorized
                        && !ensureAnyPermission(t, true, "dash.web.guardian.cases", "dash.web.guardian.manage")) return;
                handleGuardianEvidenceAdd(t);
                return;
            }
            if (path.equals("/api/guardian/player-notes") && "POST".equalsIgnoreCase(t.getRequestMethod())) {
                if (!bridgeAuthorized
                        && !ensureAnyPermission(t, true, "dash.web.guardian.notes", "dash.web.guardian.manage")) return;
                handleGuardianPlayerNoteSave(t);
                return;
            }
            if (path.equals("/api/guardian/player-notes/delete") && "POST".equalsIgnoreCase(t.getRequestMethod())) {
                if (!bridgeAuthorized
                        && !ensureAnyPermission(t, true, "dash.web.guardian.notes", "dash.web.guardian.manage")) return;
                handleGuardianPlayerNoteDelete(t);
                return;
            }
            if (path.equals("/api/guardian/saved-filters") && "POST".equalsIgnoreCase(t.getRequestMethod())) {
                if (!bridgeAuthorized
                        && !ensureAnyPermission(t, true, "dash.web.guardian.filters", "dash.web.guardian.manage")) return;
                handleGuardianFilterSave(t);
                return;
            }
            if (path.equals("/api/guardian/saved-filters/delete") && "POST".equalsIgnoreCase(t.getRequestMethod())) {
                if (!bridgeAuthorized
                        && !ensureAnyPermission(t, true, "dash.web.guardian.filters", "dash.web.guardian.manage")) return;
                handleGuardianFilterDelete(t);
                return;
            }
            if (path.equals("/api/guardian/protected-regions") && "POST".equalsIgnoreCase(t.getRequestMethod())) {
                if (!bridgeAuthorized && !ensurePermission(t, "dash.web.guardian.manage", true)) return;
                handleGuardianProtectedRegionSave(t);
                return;
            }
            if (path.equals("/api/guardian/protected-regions/delete") && "POST".equalsIgnoreCase(t.getRequestMethod())) {
                if (!bridgeAuthorized && !ensurePermission(t, "dash.web.guardian.manage", true)) return;
                handleGuardianProtectedRegionDelete(t);
                return;
            }
            if (path.equals("/api/guardian/alert-rules") && "POST".equalsIgnoreCase(t.getRequestMethod())) {
                if (!bridgeAuthorized && !ensurePermission(t, "dash.web.guardian.manage", true)) return;
                handleGuardianAlertRuleSave(t);
                return;
            }
            if (path.equals("/api/guardian/alert-rules/delete") && "POST".equalsIgnoreCase(t.getRequestMethod())) {
                if (!bridgeAuthorized && !ensurePermission(t, "dash.web.guardian.manage", true)) return;
                handleGuardianAlertRuleDelete(t);
                return;
            }
            if (path.equals("/api/guardian/alert-rules/evaluate") && "POST".equalsIgnoreCase(t.getRequestMethod())) {
                if (!bridgeAuthorized
                        && !ensureAnyPermission(t, true, "dash.web.guardian.cases", "dash.web.guardian.manage")) return;
                handleGuardianAlertRuleEvaluate(t);
                return;
            }
            if (path.equals("/api/guardian/retention") && "POST".equalsIgnoreCase(t.getRequestMethod())) {
                if (!bridgeAuthorized
                        && !ensureAnyPermission(t, true, "dash.web.guardian.purge", "dash.web.guardian.manage")) return;
                handleGuardianRetentionSave(t);
                return;
            }
            if (path.equals("/api/guardian/retention/apply") && "POST".equalsIgnoreCase(t.getRequestMethod())) {
                if (!bridgeAuthorized
                        && !ensureAnyPermission(t, true, "dash.web.guardian.purge", "dash.web.guardian.manage")) return;
                handleGuardianRetentionApply(t);
                return;
            }
            if (!"GET".equalsIgnoreCase(t.getRequestMethod())) {
                sendResponseWithStatus(t, 405, "{\"success\":false,\"error\":\"method_not_allowed\"}");
                return;
            }
            if (!bridgeAuthorized && !ensurePermission(t, "dash.web.guardian.read", true)) return;
            // The UI hides these areas from plain readers; the API must enforce the same split.
            if (!bridgeAuthorized) {
                if ((path.startsWith("/api/guardian/cases") || path.equals("/api/guardian/incidents"))
                        && !ensureAnyPermission(t, true, "dash.web.guardian.cases", "dash.web.guardian.manage")) return;
                if ((path.startsWith("/api/guardian/protected-regions") || path.startsWith("/api/guardian/alert-rules")
                        || path.equals("/api/guardian/activity"))
                        && !ensurePermission(t, "dash.web.guardian.manage", true)) return;
                if (path.equals("/api/guardian/retention")
                        && !ensureAnyPermission(t, true, "dash.web.guardian.purge", "dash.web.guardian.manage")) return;
            }

            GuardianDataManager guardian = Dash.getGuardianDataManager();
            if (guardian == null) {
                sendResponseWithStatus(t, 503, "{\"success\":false,\"error\":\"guardian_unavailable\"}");
                return;
            }

            String query = t.getRequestURI().getRawQuery();
            if (path.equals("/api/guardian") || path.equals("/api/guardian/stats")) {
                sendResponse(t, guardianStatsJson(guardian.getServerStats()));
            } else if (path.equals("/api/guardian/status")) {
                sendResponse(t, guardianStatusJson(guardian.getStatus()));
            } else if (path.equals("/api/guardian/logs/blocks")) {
                sendResponse(t, guardianBlockLogsJson(guardian.searchBlockLogs(
                        getQueryParam(query, "player"),
                        getQueryParam(query, "world"),
                        sinceFromQuery(query),
                        null,
                        GuardianDataManager.parseBlockAction(getQueryParam(query, "action")),
                        parseInt(getQueryParam(query, "page"), 1),
                        parseInt(getQueryParam(query, "limit"), 50))));
            } else if (path.equals("/api/guardian/logs/containers")) {
                sendResponse(t, guardianContainerLogsJson(guardian.searchContainerLogs(
                        getQueryParam(query, "player"),
                        getQueryParam(query, "world"),
                        sinceFromQuery(query),
                        null,
                        GuardianDataManager.parseContainerAction(getQueryParam(query, "action")),
                        parseInt(getQueryParam(query, "page"), 1),
                        parseInt(getQueryParam(query, "limit"), 50))));
            } else if (path.equals("/api/guardian/lookup") || path.equals("/api/guardian/near")) {
                sendResponse(t, guardianLookupJson(guardian, query, path.equals("/api/guardian/near")));
            } else if (path.equals("/api/guardian/has-placed") || path.equals("/api/guardian/has-removed")) {
                sendResponse(t, guardianHasActionJson(guardian, query, path.endsWith("has-placed")));
            } else if (path.equals("/api/guardian/worlds")) {
                sendResponse(t, stringArrayJson(guardian.getDistinctWorlds()));
            } else if (path.equals("/api/guardian/timeline")) {
                long to = System.currentTimeMillis() / 1000L;
                long from = sinceFromQuery(query, 24);
                sendResponse(t, guardianTimelineJson(guardian.getTimelineStats(from, to)));
            } else if (path.equals("/api/guardian/timeline/events") || path.equals("/api/guardian/timeline/player")) {
                sendResponse(t, guardianTimelineEventsJson(guardian.searchTimeline(
                        getQueryParam(query, "q"),
                        getQueryParam(query, "player"),
                        getQueryParam(query, "world"),
                        sinceFromQuery(query),
                        null,
                        parseInt(getQueryParam(query, "limit"), 100))));
            } else if (path.equals("/api/guardian/cases")) {
                sendResponse(t, guardianCasesJson(guardian.listCases(
                        getQueryParam(query, "status"),
                        getQueryParam(query, "player"),
                        parseInt(getQueryParam(query, "limit"), 30))));
            } else if (path.equals("/api/guardian/cases/evidence")) {
                sendResponse(t, guardianEvidenceJson(guardian.listCaseEvidence(
                        parseLong(getQueryParam(query, "caseId"), 0L))));
            } else if (path.equals("/api/guardian/cases/bundle")) {
                sendResponse(t, guardianCaseBundleJson(guardian, parseLong(getQueryParam(query, "caseId"), 0L)));
            } else if (path.equals("/api/guardian/player-notes")) {
                if (!bridgeAuthorized
                        && !ensureAnyPermission(t, true, "dash.web.guardian.notes", "dash.web.guardian.manage")) return;
                sendResponse(t, guardianPlayerNotesJson(guardian.listPlayerNotes(
                        getQueryParam(query, "q"),
                        getQueryParam(query, "severity"),
                        parseInt(getQueryParam(query, "limit"), 20))));
            } else if (path.equals("/api/guardian/saved-filters")) {
                sendResponse(t, guardianFiltersJson(guardian.listSavedFilters()));
            } else if (path.equals("/api/guardian/incidents")) {
                long from = sinceFromQuery(query, 24);
                sendResponse(t, guardianIncidentsJson(guardian.listIncidents(from, parseInt(getQueryParam(query, "limit"), 20))));
            } else if (path.equals("/api/guardian/scores")) {
                long from = sinceFromQuery(query, 24);
                sendResponse(t, guardianScoresJson(guardian.listSuspicionScores(from, parseInt(getQueryParam(query, "limit"), 20))));
            } else if (path.equals("/api/guardian/preview-diff")) {
                sendResponse(t, guardianPreviewDiffJson(guardianPreviewDiff(guardian, query)));
            } else if (path.equals("/api/guardian/replay")) {
                sendResponse(t, guardianTimelineEventsJson(guardian.searchTimelineReplay(
                        getQueryParam(query, "q"),
                        getQueryParam(query, "player"),
                        getQueryParam(query, "world"),
                        sinceFromQuery(query),
                        null,
                        parseInt(getQueryParam(query, "limit"), 80))));
            } else if (path.equals("/api/guardian/container-restore-plan")) {
                sendResponse(t, guardianItemAmountsJson(guardian.containerRestorePlan(
                        getQueryParam(query, "player"),
                        getQueryParam(query, "world"),
                        sinceFromQuery(query),
                        parseOptionalInt(getQueryParam(query, "x")),
                        parseOptionalInt(getQueryParam(query, "y")),
                        parseOptionalInt(getQueryParam(query, "z")),
                        parseOptionalInt(getQueryParam(query, "radius")),
                        parseInt(getQueryParam(query, "limit"), 500))));
            } else if (path.equals("/api/guardian/protected-regions")) {
                sendResponse(t, guardianProtectedRegionsJson(guardian.listProtectedRegions()));
            } else if (path.equals("/api/guardian/protected-regions/hits")) {
                long from = sinceFromQuery(query, 24);
                sendResponse(t, guardianProtectedRegionHitsJson(
                        guardian.listProtectedRegionHits(from, parseInt(getQueryParam(query, "limit"), 20))));
            } else if (path.equals("/api/guardian/alert-rules")) {
                sendResponse(t, guardianAlertRulesJson(guardian.listAlertRules()));
            } else if (path.equals("/api/guardian/alert-rules/hits")) {
                sendResponse(t, guardianAlertHitsJson(guardian.evaluateAlertRules(false, actorLabel(t))));
            } else if (path.equals("/api/guardian/retention")) {
                sendResponse(t, guardianRetentionJson(guardian.getRetentionPolicy()));
            } else if (path.equals("/api/guardian/inbox")) {
                long from = sinceFromQuery(query, 24);
                sendResponse(t, guardianInboxJson(guardian.getInbox(from)));
            } else if (path.equals("/api/guardian/activity")) {
                sendResponse(t, guardianActivityJson());
            } else if (path.equals("/api/guardian/heatmap")) {
                long from = sinceFromQuery(query, 24);
                sendResponse(t, guardianHeatmapJson(guardian.getHeatmapData(from, parseInt(getQueryParam(query, "limit"), 50))));
            } else if (path.equals("/api/guardian/suspicious")) {
                long from = sinceFromQuery(query, 24);
                sendResponse(t, guardianSuspiciousJson(guardian.getSuspiciousPlayers(from)));
            } else if (path.equals("/api/guardian/peak-hours")) {
                long from = sinceFromQuery(query, 168);
                sendResponse(t, intIntMapJson(guardian.getPeakHoursData(from)));
            } else if (path.equals("/api/guardian/top-players")) {
                long from = sinceFromQuery(query, 168);
                sendResponse(t, guardianPlayerActivityJson(
                        guardian.getTopPlayersData(from, parseInt(getQueryParam(query, "limit"), 10))));
            } else if (path.equals("/api/guardian/block-types")) {
                long from = sinceFromQuery(query, 168);
                sendResponse(t, stringIntMapJson(guardian.getBlockTypesData(from, getQueryParam(query, "action"),
                        parseInt(getQueryParam(query, "limit"), 20))));
            } else if (path.equals("/api/guardian/custom")) {
                long from = sinceFromQuery(query, 168);
                sendResponse(t, guardianCustomStatsJson(guardian, from, getQueryParam(query, "action"),
                        parseInt(getQueryParam(query, "limit"), 10)));
            } else if (path.equals("/api/guardian/coreprotect/status")) {
                CoreProtectBridge.Status status = new CoreProtectBridge(plugin).status();
                sendResponse(t, "{\"available\":" + status.available()
                        + ",\"apiVersion\":" + status.apiVersion()
                        + ",\"message\":\"" + jsonEscape(status.message()) + "\"}");
            } else {
                sendResponseWithStatus(t, 404, "{\"success\":false,\"error\":\"not_found\"}");
            }
        }
    }

    private void handleCoreProtectImport(HttpExchange t) throws IOException {
        GuardianDataManager guardian = Dash.getGuardianDataManager();
        if (guardian == null) {
            sendResponseWithStatus(t, 503, "{\"success\":false,\"error\":\"guardian_unavailable\"}");
            return;
        }
        String body = new String(readRequestBodyStrict(t, 1024L * 1024L), StandardCharsets.UTF_8);
        Map<String, String> params = parseFormData(body);
        int hours = Math.max(1, Math.min(parseInt(params.get("hours"), 24), 2160));
        int limit = Math.max(1, Math.min(parseInt(params.get("limit"), 2000), 10000));
        CoreProtectBridge.ImportResult result = new CoreProtectBridge(plugin)
                .importRecent(guardian, hours * 3600, limit, params.get("player"));
        WebActionLogger.log("GUARDIAN_COREPROTECT_IMPORT",
                "user=" + getSessionUser(t) + " hours=" + hours + " limit=" + limit
                        + " blocks=" + result.blocksImported() + " containers=" + result.containersImported());
        sendResponse(t, "{\"success\":" + result.success()
                + ",\"blocksImported\":" + result.blocksImported()
                + ",\"containersImported\":" + result.containersImported()
                + ",\"message\":\"" + jsonEscape(result.message()) + "\"}");
    }

    private void handleGuardianAction(HttpExchange t, String mode) throws IOException {
        GuardianDataManager guardian = Dash.getGuardianDataManager();
        if (guardian == null) {
            sendResponseWithStatus(t, 503, "{\"success\":false,\"error\":\"guardian_unavailable\"}");
            return;
        }
        String body = new String(readRequestBodyStrict(t, 1024L * 1024L), StandardCharsets.UTF_8);
        Map<String, String> params = parseFormData(body);
        GuardianActionService.ActionRequest request = guardianActionRequest(params);
        // Previews change nothing; real rollbacks and restores obey the same guardrails as every other action.
        if (!request.preview() && guardianBlockedByGuardrail(t, "guardian_" + mode, params)) {
            return;
        }
        GuardianActionService.ActionResult result = "restore".equals(mode)
                ? new GuardianActionService(plugin).restore(guardian, request)
                : new GuardianActionService(plugin).rollback(guardian, request);
        WebActionLogger.log("GUARDIAN_" + mode.toUpperCase(Locale.ROOT),
                "user=" + getSessionUser(t) + " preview=" + request.preview() + " player=" + request.player()
                        + " world=" + request.world() + " changedBlocks=" + result.changedBlocks()
                        + " changedContainers=" + result.changedContainers());
        sendResponse(t, guardianActionResultJson(result));
    }

    /**
     * Applies the intelligence guardrails (operator reason, player limit, backup, maintenance window, dual control)
     * to a destructive Guardian API call. Answers 428 and returns true when the call must not run.
     */
    private boolean guardianBlockedByGuardrail(HttpExchange t, String action, Map<String, String> params)
            throws IOException {
        String user = getSessionUser(t);
        if (user == null || user.isBlank()) {
            user = "NeoDash"; // bridge-authorized call: the human was identified by NeoDash
        }
        IntelligenceManager.GuardDecision decision = intelligenceManager.authorizeAction(action, user,
                params.get("reason"), Bukkit.getOnlinePlayers().size(), params);
        if (decision.allowed()) {
            return false;
        }
        WebActionLogger.log("ACTION_GUARDRAIL", "action=" + action + " actor=" + user + " result=" + decision.message(),
                user, getClientIp(t));
        String lower = decision.message() == null ? "" : decision.message().toLowerCase(Locale.ROOT);
        String error = lower.contains("reason is required") ? "reason_required"
                : lower.contains("dual control") ? "dual_control" : "guardrail_blocked";
        t.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        sendResponseWithStatus(t, 428, "{\"success\":false,\"error\":\"" + error + "\",\"message\":\""
                + jsonEscape(decision.message()) + "\",\"approvalId\":\"" + jsonEscape(decision.approvalId()) + "\"}");
        return true;
    }

    private void handleGuardianPurge(HttpExchange t) throws IOException {
        GuardianDataManager guardian = Dash.getGuardianDataManager();
        if (guardian == null) {
            sendResponseWithStatus(t, 503, "{\"success\":false,\"error\":\"guardian_unavailable\"}");
            return;
        }
        String body = new String(readRequestBodyStrict(t, 1024L * 1024L), StandardCharsets.UTF_8);
        Map<String, String> params = parseFormData(body);
        if (guardianBlockedByGuardrail(t, "guardian_purge", params)) {
            return;
        }
        int hours = Math.max(1, Math.min(parseInt(params.get("hours"), 720), 24000));
        long cutoff = (System.currentTimeMillis() / 1000L) - (hours * 3600L);
        GuardianDataManager.PurgeResult result = guardian.purgeOlderThan(cutoff, params.get("world"),
                csvList(params.get("include")));
        WebActionLogger.log("GUARDIAN_PURGE",
                "user=" + getSessionUser(t) + " hours=" + hours + " world=" + params.get("world")
                        + " blocks=" + result.blockRows() + " containers=" + result.containerRows());
        sendResponse(t, "{\"success\":true,\"blockRows\":" + result.blockRows()
                + ",\"containerRows\":" + result.containerRows()
                + ",\"message\":\"Purged " + (result.blockRows() + result.containerRows()) + " Guardian rows.\"}");
    }

    private void handleGuardianCaseCreate(HttpExchange t) throws IOException {
        GuardianDataManager guardian = Dash.getGuardianDataManager();
        if (guardian == null) {
            sendResponseWithStatus(t, 503, "{\"success\":false,\"error\":\"guardian_unavailable\"}");
            return;
        }
        Map<String, String> params = parseFormData(new String(readRequestBodyStrict(t, 1024L * 1024L), StandardCharsets.UTF_8));
        GuardianDataManager.CaseRecord created = guardian.createCase(
                params.get("title"),
                params.get("priority"),
                params.get("player"),
                params.get("world"),
                parseOptionalInt(params.get("x")),
                parseOptionalInt(params.get("y")),
                parseOptionalInt(params.get("z")),
                params.get("notes"),
                actorLabel(t));
        if (created == null) {
            sendResponseWithStatus(t, 400, "{\"success\":false,\"error\":\"case_create_failed\"}");
            return;
        }
        WebActionLogger.log("GUARDIAN_CASE_CREATE",
                "user=" + actorLabel(t) + " case=" + created.id() + " player=" + created.playerName());
        sendResponse(t, "{\"success\":true,\"case\":" + guardianCaseJson(created) + "}");
    }

    private void handleGuardianCaseUpdate(HttpExchange t) throws IOException {
        GuardianDataManager guardian = Dash.getGuardianDataManager();
        if (guardian == null) {
            sendResponseWithStatus(t, 503, "{\"success\":false,\"error\":\"guardian_unavailable\"}");
            return;
        }
        Map<String, String> params = parseFormData(new String(readRequestBodyStrict(t, 1024L * 1024L), StandardCharsets.UTF_8));
        long caseId = parseLong(params.get("caseId"), 0L);
        boolean updated = guardian.updateCase(caseId, params.get("status"), params.get("priority"),
                params.get("notes"), actorLabel(t));
        if (!updated) {
            sendResponseWithStatus(t, 404, "{\"success\":false,\"error\":\"case_not_found\"}");
            return;
        }
        GuardianDataManager.CaseRecord record = guardian.getCase(caseId);
        WebActionLogger.log("GUARDIAN_CASE_UPDATE",
                "user=" + actorLabel(t) + " case=" + caseId + " status=" + params.get("status"));
        sendResponse(t, "{\"success\":true,\"case\":" + guardianCaseJson(record) + "}");
    }

    private void handleGuardianEvidenceAdd(HttpExchange t) throws IOException {
        GuardianDataManager guardian = Dash.getGuardianDataManager();
        if (guardian == null) {
            sendResponseWithStatus(t, 503, "{\"success\":false,\"error\":\"guardian_unavailable\"}");
            return;
        }
        Map<String, String> params = parseFormData(new String(readRequestBodyStrict(t, 1024L * 1024L), StandardCharsets.UTF_8));
        long caseId = parseLong(params.get("caseId"), 0L);
        long eventId = parseLong(params.get("eventId"), 0L);
        boolean added = guardian.addCaseEvidence(caseId, params.get("eventType"), eventId, params.get("label"),
                actorLabel(t));
        if (!added) {
            sendResponseWithStatus(t, 400, "{\"success\":false,\"error\":\"evidence_add_failed\"}");
            return;
        }
        WebActionLogger.log("GUARDIAN_EVIDENCE_ADD",
                "user=" + actorLabel(t) + " case=" + caseId + " type=" + params.get("eventType")
                        + " event=" + eventId);
        sendResponse(t, "{\"success\":true,\"evidence\":" + guardianEvidenceJson(guardian.listCaseEvidence(caseId)) + "}");
    }

    private void handleGuardianPlayerNoteSave(HttpExchange t) throws IOException {
        GuardianDataManager guardian = Dash.getGuardianDataManager();
        if (guardian == null) {
            sendResponseWithStatus(t, 503, "{\"success\":false,\"error\":\"guardian_unavailable\"}");
            return;
        }
        Map<String, String> params = parseFormData(new String(readRequestBodyStrict(t, 1024L * 1024L), StandardCharsets.UTF_8));
        GuardianDataManager.PlayerNoteRecord note = guardian.upsertPlayerNote(
                params.get("player"),
                params.get("severity"),
                params.get("notes"),
                actorLabel(t));
        if (note == null) {
            sendResponseWithStatus(t, 400, "{\"success\":false,\"error\":\"player_note_save_failed\"}");
            return;
        }
        WebActionLogger.log("GUARDIAN_PLAYER_NOTE_SAVE",
                "user=" + actorLabel(t) + " player=" + note.playerName() + " severity=" + note.severity());
        sendResponse(t, "{\"success\":true,\"note\":" + guardianPlayerNoteJson(note)
                + ",\"notes\":" + guardianPlayerNotesJson(guardian.listPlayerNotes(null, null, 20)) + "}");
    }

    private void handleGuardianPlayerNoteDelete(HttpExchange t) throws IOException {
        GuardianDataManager guardian = Dash.getGuardianDataManager();
        if (guardian == null) {
            sendResponseWithStatus(t, 503, "{\"success\":false,\"error\":\"guardian_unavailable\"}");
            return;
        }
        Map<String, String> params = parseFormData(new String(readRequestBodyStrict(t, 1024L * 1024L), StandardCharsets.UTF_8));
        boolean deleted = guardian.deletePlayerNote(params.get("player"));
        WebActionLogger.log("GUARDIAN_PLAYER_NOTE_DELETE",
                "user=" + actorLabel(t) + " player=" + params.get("player"));
        sendResponse(t, "{\"success\":" + deleted
                + ",\"notes\":" + guardianPlayerNotesJson(guardian.listPlayerNotes(null, null, 20)) + "}");
    }

    private void handleGuardianFilterSave(HttpExchange t) throws IOException {
        GuardianDataManager guardian = Dash.getGuardianDataManager();
        if (guardian == null) {
            sendResponseWithStatus(t, 503, "{\"success\":false,\"error\":\"guardian_unavailable\"}");
            return;
        }
        Map<String, String> params = parseFormData(new String(readRequestBodyStrict(t, 1024L * 1024L), StandardCharsets.UTF_8));
        boolean saved = guardian.saveFilter(params.get("name"), params.get("query"), actorLabel(t));
        if (!saved) {
            sendResponseWithStatus(t, 400, "{\"success\":false,\"error\":\"filter_save_failed\"}");
            return;
        }
        WebActionLogger.log("GUARDIAN_FILTER_SAVE", "user=" + actorLabel(t) + " name=" + params.get("name"));
        sendResponse(t, "{\"success\":true,\"filters\":" + guardianFiltersJson(guardian.listSavedFilters()) + "}");
    }

    private void handleGuardianFilterDelete(HttpExchange t) throws IOException {
        GuardianDataManager guardian = Dash.getGuardianDataManager();
        if (guardian == null) {
            sendResponseWithStatus(t, 503, "{\"success\":false,\"error\":\"guardian_unavailable\"}");
            return;
        }
        Map<String, String> params = parseFormData(new String(readRequestBodyStrict(t, 1024L * 1024L), StandardCharsets.UTF_8));
        boolean deleted = guardian.deleteFilter(parseLong(params.get("id"), 0L));
        sendResponse(t, "{\"success\":" + deleted + ",\"filters\":"
                + guardianFiltersJson(guardian.listSavedFilters()) + "}");
    }

    private void handleGuardianProtectedRegionSave(HttpExchange t) throws IOException {
        GuardianDataManager guardian = Dash.getGuardianDataManager();
        if (guardian == null) {
            sendResponseWithStatus(t, 503, "{\"success\":false,\"error\":\"guardian_unavailable\"}");
            return;
        }
        Map<String, String> params = parseFormData(new String(readRequestBodyStrict(t, 1024L * 1024L), StandardCharsets.UTF_8));
        long idValue = parseLong(params.get("id"), 0L);
        GuardianDataManager.ProtectedRegionRecord region = guardian.upsertProtectedRegion(
                idValue > 0 ? idValue : null,
                params.get("name"),
                params.get("world"),
                parseOptionalInt(params.get("x1")),
                parseOptionalInt(params.get("y1")),
                parseOptionalInt(params.get("z1")),
                parseOptionalInt(params.get("x2")),
                parseOptionalInt(params.get("y2")),
                parseOptionalInt(params.get("z2")),
                params.get("severity"),
                actorLabel(t));
        if (region == null) {
            sendResponseWithStatus(t, 400, "{\"success\":false,\"error\":\"region_save_failed\"}");
            return;
        }
        WebActionLogger.log("GUARDIAN_REGION_SAVE", "user=" + actorLabel(t) + " region=" + region.name());
        sendResponse(t, "{\"success\":true,\"region\":" + guardianProtectedRegionJson(region)
                + ",\"regions\":" + guardianProtectedRegionsJson(guardian.listProtectedRegions()) + "}");
    }

    private void handleGuardianProtectedRegionDelete(HttpExchange t) throws IOException {
        GuardianDataManager guardian = Dash.getGuardianDataManager();
        if (guardian == null) {
            sendResponseWithStatus(t, 503, "{\"success\":false,\"error\":\"guardian_unavailable\"}");
            return;
        }
        Map<String, String> params = parseFormData(new String(readRequestBodyStrict(t, 1024L * 1024L), StandardCharsets.UTF_8));
        long id = parseLong(params.get("id"), 0L);
        boolean deleted = guardian.deleteProtectedRegion(id);
        WebActionLogger.log("GUARDIAN_REGION_DELETE", "user=" + actorLabel(t) + " id=" + id);
        sendResponse(t, "{\"success\":" + deleted
                + ",\"regions\":" + guardianProtectedRegionsJson(guardian.listProtectedRegions()) + "}");
    }

    private void handleGuardianAlertRuleSave(HttpExchange t) throws IOException {
        GuardianDataManager guardian = Dash.getGuardianDataManager();
        if (guardian == null) {
            sendResponseWithStatus(t, 503, "{\"success\":false,\"error\":\"guardian_unavailable\"}");
            return;
        }
        Map<String, String> params = parseFormData(new String(readRequestBodyStrict(t, 1024L * 1024L), StandardCharsets.UTF_8));
        long idValue = parseLong(params.get("id"), 0L);
        GuardianDataManager.AlertRuleRecord rule = guardian.upsertAlertRule(
                idValue > 0 ? idValue : null,
                params.get("name"),
                isChecked(params, "enabled"),
                parseInt(params.get("windowSeconds"), parseInt(params.get("window_seconds"), 600)),
                parseInt(params.get("minActions"), parseInt(params.get("min_actions"), 25)),
                params.get("action"),
                params.get("material"),
                isChecked(params, "autoCase") || isChecked(params, "auto_case"),
                params.get("priority"),
                actorLabel(t));
        if (rule == null) {
            sendResponseWithStatus(t, 400, "{\"success\":false,\"error\":\"alert_rule_save_failed\"}");
            return;
        }
        WebActionLogger.log("GUARDIAN_ALERT_RULE_SAVE", "user=" + actorLabel(t) + " rule=" + rule.name());
        sendResponse(t, "{\"success\":true,\"rule\":" + guardianAlertRuleJson(rule)
                + ",\"rules\":" + guardianAlertRulesJson(guardian.listAlertRules()) + "}");
    }

    private void handleGuardianAlertRuleDelete(HttpExchange t) throws IOException {
        GuardianDataManager guardian = Dash.getGuardianDataManager();
        if (guardian == null) {
            sendResponseWithStatus(t, 503, "{\"success\":false,\"error\":\"guardian_unavailable\"}");
            return;
        }
        Map<String, String> params = parseFormData(new String(readRequestBodyStrict(t, 1024L * 1024L), StandardCharsets.UTF_8));
        long id = parseLong(params.get("id"), 0L);
        boolean deleted = guardian.deleteAlertRule(id);
        WebActionLogger.log("GUARDIAN_ALERT_RULE_DELETE", "user=" + actorLabel(t) + " id=" + id);
        sendResponse(t, "{\"success\":" + deleted
                + ",\"rules\":" + guardianAlertRulesJson(guardian.listAlertRules()) + "}");
    }

    private void handleGuardianAlertRuleEvaluate(HttpExchange t) throws IOException {
        GuardianDataManager guardian = Dash.getGuardianDataManager();
        if (guardian == null) {
            sendResponseWithStatus(t, 503, "{\"success\":false,\"error\":\"guardian_unavailable\"}");
            return;
        }
        Map<String, String> params = parseFormData(new String(readRequestBodyStrict(t, 1024L * 1024L), StandardCharsets.UTF_8));
        boolean autoCase = isChecked(params, "autoCase") || isChecked(params, "auto_case");
        List<GuardianDataManager.AlertHitRecord> hits = guardian.evaluateAlertRules(autoCase, actorLabel(t));
        WebActionLogger.log("GUARDIAN_ALERT_RULE_EVALUATE",
                "user=" + actorLabel(t) + " hits=" + hits.size() + " autoCase=" + autoCase);
        sendResponse(t, "{\"success\":true,\"hits\":" + guardianAlertHitsJson(hits)
                + ",\"cases\":" + guardianCasesJson(guardian.listCases("OPEN", null, 10)) + "}");
    }

    private void handleGuardianRetentionSave(HttpExchange t) throws IOException {
        GuardianDataManager guardian = Dash.getGuardianDataManager();
        if (guardian == null) {
            sendResponseWithStatus(t, 503, "{\"success\":false,\"error\":\"guardian_unavailable\"}");
            return;
        }
        Map<String, String> params = parseFormData(new String(readRequestBodyStrict(t, 1024L * 1024L), StandardCharsets.UTF_8));
        GuardianDataManager.RetentionPolicyRecord policy = guardian.saveRetentionPolicy(
                parseInt(params.get("logDays"), parseInt(params.get("log_days"), 90)),
                isChecked(params, "keepCases") || isChecked(params, "keep_cases"),
                actorLabel(t));
        WebActionLogger.log("GUARDIAN_RETENTION_SAVE",
                "user=" + actorLabel(t) + " days=" + policy.logDays());
        sendResponse(t, "{\"success\":true,\"policy\":" + guardianRetentionJson(policy) + "}");
    }

    private void handleGuardianRetentionApply(HttpExchange t) throws IOException {
        GuardianDataManager guardian = Dash.getGuardianDataManager();
        if (guardian == null) {
            sendResponseWithStatus(t, 503, "{\"success\":false,\"error\":\"guardian_unavailable\"}");
            return;
        }
        if (guardianBlockedByGuardrail(t, "guardian_retention_apply",
                parseFormData(new String(readRequestBodyStrict(t, 64L * 1024L), StandardCharsets.UTF_8)))) {
            return;
        }
        GuardianDataManager.PurgeResult result = guardian.applyRetentionPolicy();
        WebActionLogger.log("GUARDIAN_RETENTION_APPLY",
                "user=" + actorLabel(t) + " blocks=" + result.blockRows() + " containers=" + result.containerRows());
        sendResponse(t, "{\"success\":true,\"blockRows\":" + result.blockRows()
                + ",\"containerRows\":" + result.containerRows()
                + ",\"message\":\"Retention purged " + (result.blockRows() + result.containerRows()) + " rows.\"}");
    }

    private void handleGuardianExport(HttpExchange t, String path) throws IOException {
        GuardianDataManager guardian = Dash.getGuardianDataManager();
        if (guardian == null) {
            sendResponseWithStatus(t, 503, "Guardian unavailable");
            return;
        }
        String query = t.getRequestURI().getRawQuery();
        // The export honours every filter of the lookup (position, radius, include/exclude) and reads page by page up
        // to a hard cap, instead of silently cutting at the data layer's per-query limit.
        Integer x = parseOptionalInt(getQueryParam(query, "x"));
        Integer y = parseOptionalInt(getQueryParam(query, "y"));
        Integer z = parseOptionalInt(getQueryParam(query, "z"));
        Integer radius = parseOptionalInt(getQueryParam(query, "radius"));
        List<String> include = csvList(getQueryParam(query, "include"));
        List<String> exclude = csvList(getQueryParam(query, "exclude"));
        final int pageSize = 10_000;
        final int maxPages = 10;
        if (path.endsWith("/blocks")) {
            List<GuardianDataManager.BlockLogEntry> rows = new ArrayList<>();
            boolean truncated = false;
            for (int page = 1; page <= maxPages; page++) {
                List<GuardianDataManager.BlockLogEntry> chunk = guardian.searchBlockLogsAdvanced(
                        getQueryParam(query, "player"), getQueryParam(query, "world"), sinceFromQuery(query), null,
                        GuardianDataManager.parseBlockAction(getQueryParam(query, "action")), x, y, z, radius,
                        include, exclude, page, pageSize, false);
                rows.addAll(chunk);
                if (chunk.size() < pageSize) break;
                truncated = page == maxPages;
            }
            t.getResponseHeaders().set("Content-Type", "text/csv; charset=utf-8");
            t.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"guardian-blocks.csv\"");
            sendResponse(t, guardianBlocksCsv(rows) + (truncated ? "# truncated at " + rows.size() + " rows\r\n" : ""));
        } else if (path.endsWith("/containers")) {
            List<GuardianDataManager.ContainerLogEntry> rows = new ArrayList<>();
            boolean truncated = false;
            for (int page = 1; page <= maxPages; page++) {
                List<GuardianDataManager.ContainerLogEntry> chunk = guardian.searchContainerLogsAdvanced(
                        getQueryParam(query, "player"), getQueryParam(query, "world"), sinceFromQuery(query), null,
                        GuardianDataManager.parseContainerAction(getQueryParam(query, "action")), x, y, z, radius,
                        include, exclude, page, pageSize, false);
                rows.addAll(chunk);
                if (chunk.size() < pageSize) break;
                truncated = page == maxPages;
            }
            t.getResponseHeaders().set("Content-Type", "text/csv; charset=utf-8");
            t.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"guardian-containers.csv\"");
            sendResponse(t, guardianContainersCsv(rows) + (truncated ? "# truncated at " + rows.size() + " rows\r\n" : ""));
        } else {
            sendResponseWithStatus(t, 404, "Not found");
        }
    }

    private class UpdateDownloadHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!"POST".equalsIgnoreCase(t.getRequestMethod())) {
                t.sendResponseHeaders(405, -1);
                t.close();
                return;
            }
            if (!ensurePermission(t, "dash.web.settings.write", true)) {
                return;
            }

            GithubUpdater updater = Dash.getGithubUpdater();
            if (updater == null || !updater.isEnabled()) {
                sendResponseWithStatus(t, 400, "{\"success\":false,\"error\":\"Updater disabled\"}");
                return;
            }

            if (!updater.isUpdateAvailable()) {
                WebActionLogger.log("UPDATE_DOWNLOAD", "result=no_newer_release", getSessionUser(t), getClientIp(t));
                sendResponseWithStatus(t, 409, "{\"success\":false,\"error\":\"No newer release is available\"}");
                return;
            }
            boolean downloaded = updater.downloadUpdate();
            WebActionLogger.log("UPDATE_DOWNLOAD", "version=" + updater.getLatestVersion() + " staged=" + downloaded,
                    getSessionUser(t), getClientIp(t));
            if (downloaded) {
                sendResponseWithStatus(t, 200,
                        "{\"success\":true,\"message\":\"Update downloaded and staged as Dash-update.jar. It will be applied automatically when the server stops.\"}");
            } else {
                sendResponseWithStatus(t, 500, "{\"success\":false,\"error\":\"Update download failed\"}");
            }
        }
    }

    private class UpdateRestartHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!"POST".equalsIgnoreCase(t.getRequestMethod())) {
                t.sendResponseHeaders(405, -1);
                t.close();
                return;
            }
            if (!ensurePermission(t, "dash.web.server.control", true)) {
                return;
            }

            WebActionLogger.log("UPDATE_RESTART", "server stop scheduled to apply the staged update", getSessionUser(t),
                    getClientIp(t));
            Bukkit.getScheduler().runTaskLater(plugin, () -> ServerActions.stop(), 40L);
            sendResponseWithStatus(t, 200, "{\"success\":true,\"message\":\"Server shutdown scheduled — update will be applied automatically.\"}");
        }
    }

    private class BridgeConsoleHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!ensureBridgeBearer(t)) {
                return;
            }

            if ("GET".equalsIgnoreCase(t.getRequestMethod())) {
                List<String> logs = ConsoleCatcher.getRecentLogs();
                String response = String.join("\n", logs);
                t.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
                sendResponse(t, response);
                return;
            }

            if ("POST".equalsIgnoreCase(t.getRequestMethod())) {
                String body = new String(readRequestBodyStrict(t, 1024L * 1024L), StandardCharsets.UTF_8);
                String cmd = extractBridgeCommand(body, t.getRequestHeaders().getFirst("Content-Type"));
                if (cmd == null || cmd.isBlank()) {
                    t.getResponseHeaders().add("Content-Type", "application/json");
                    sendResponseWithStatus(t, 400, "{\"success\":false,\"error\":\"Missing command\"}");
                    return;
                }

                Bukkit.getScheduler().runTask(plugin, () -> ServerActions.console(cmd));
                WebActionLogger.log("BRIDGE_COMMAND", "cmd=" + cmd + " ip=" + getClientIp(t));
                t.getResponseHeaders().add("Content-Type", "application/json");
                sendResponse(t, "{\"success\":true}");
                return;
            }

            t.sendResponseHeaders(405, -1);
            t.close();
        }
    }

    private class WebhookApproveHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!"GET".equalsIgnoreCase(t.getRequestMethod())) {
                t.sendResponseHeaders(405, -1);
                t.close();
                return;
            }

            String token = getQueryParam(t.getRequestURI().getRawQuery(), "token");
            String action = getQueryParam(t.getRequestURI().getRawQuery(), "action");
            boolean allow = "allow".equalsIgnoreCase(action);
            boolean deny = "deny".equalsIgnoreCase(action);
            if (!allow && !deny) {
                sendResponseWithStatus(t, 400, "Invalid action");
                return;
            }

            // The approval token is a guessable-in-principle secret: limit wrong tokens per address.
            String approvalKey = "webhook|" + getClientIp(t);
            if (!bearerRateLimiter.isAllowed(approvalKey)) {
                t.getResponseHeaders().set("Retry-After", Long.toString(bearerRateLimiter.retryAfterSeconds(approvalKey)));
                sendResponseWithStatus(t, 429, "Too many attempts");
                return;
            }
            WebAuth.AuthResult result = auth.approveBridgeByToken(token, allow, "MODERATOR");
            if (!result.success()) {
                bearerRateLimiter.recordFailure(approvalKey);
                WebActionLogger.log("BRIDGE_WEBHOOK_APPROVAL_FAILED", "ip=" + getClientIp(t), "anonymous", getClientIp(t));
                sendResponseWithStatus(t, 400, "Request failed: " + result.message());
                return;
            }

            String auditMsg = allow ? "allowed user=" + result.message() : "denied pending bridge user";
            WebActionLogger.log("BRIDGE_WEBHOOK_APPROVAL", auditMsg + " from " + getClientIp(t));
            sendResponseWithStatus(t, 200, "Success");
        }
    }

    private class FileSaveHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!ensurePermission(t, "dash.web.files.write", true)) {
                return;
            }

            if (!"POST".equals(t.getRequestMethod())) {
                t.sendResponseHeaders(405, -1);
                t.close();
                return;
            }

            String body = new String(readRequestBodyStrict(t, 4L * 1024L * 1024L), StandardCharsets.UTF_8);
            Map<String, String> params = parseFormData(body);
            String filePath = params.get("path");
            String content = params.get("content");
            t.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");

            if (filePath == null || content == null) {
                sendResponse(t, "{\"success\":false,\"error\":\"Missing parameters\"}");
                return;
            }
            if (content.getBytes(StandardCharsets.UTF_8).length > 1024L * 1024L) {
                sendResponse(t, "{\"success\":false,\"error\":\"Content exceeds the 1 MiB editor limit\"}");
                return;
            }

            File serverDir = dash.Compat.serverRoot().getCanonicalFile();
            File file = new File(serverDir, filePath).getCanonicalFile();

            try {
                Path rootPath = serverDir.toPath();
                Path fileTarget = file.toPath();
                if (!fileTarget.startsWith(rootPath)) {
                    sendResponse(t, "{\"success\":false,\"error\":\"Access denied\"}");
                    return;
                }
                if (isProtectedLockFile(file) || !FilesPage.isEditableFile(file.getName())) {
                    sendResponse(t, "{\"success\":false,\"error\":\"This file type cannot be edited\"}");
                    return;
                }
                // The editor changes existing scripts; it does not create new start scripts or executables.
                if (!Files.exists(fileTarget) && dash.security.FileUploadPolicy.isScriptOrBinary(file.getName())) {
                    sendResponse(t, "{\"success\":false,\"error\":\"New scripts cannot be created in the editor\"}");
                    return;
                }
                if (Files.exists(fileTarget) && (!Files.isRegularFile(fileTarget) || Files.size(fileTarget) > 1024L * 1024L)) {
                    sendResponse(t, "{\"success\":false,\"error\":\"File is not editable in the web editor\"}");
                    return;
                }
                Path parent = fileTarget.getParent();
                if (parent == null || !Files.isDirectory(parent)) {
                    sendResponse(t, "{\"success\":false,\"error\":\"Parent folder does not exist\"}");
                    return;
                }

                if (Files.exists(fileTarget)) {
                    Files.copy(fileTarget, Path.of(fileTarget + ".bak"),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }

                // Keep the line-ending style of the file: the editor's text area only knows "\n".
                String toWrite = content;
                if (Files.isRegularFile(fileTarget)) {
                    try {
                        String existing = Files.readString(fileTarget, StandardCharsets.UTF_8);
                        int crlf = 0;
                        int lf = 0;
                        for (int i = 0; i < existing.length(); i++) {
                            if (existing.charAt(i) == '\n') {
                                if (i > 0 && existing.charAt(i - 1) == '\r') crlf++; else lf++;
                            }
                        }
                        if (crlf > lf && !content.contains("\r")) {
                            toWrite = content.replace("\n", "\r\n");
                        }
                    } catch (java.io.IOException | RuntimeException ignored) {
                        // Not valid UTF-8 text: write exactly what the editor sent.
                    }
                }
                Path temp = Files.createTempFile(parent, "." + file.getName() + "-", ".dash-save");
                try {
                    Files.writeString(temp, toWrite, StandardCharsets.UTF_8);
                    try {
                        Files.move(temp, fileTarget,
                                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
                        Files.move(temp, fileTarget, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                } finally {
                    Files.deleteIfExists(temp);
                }

                WebActionLogger.logFileEdit(serverDir.toPath().relativize(fileTarget).toString().replace('\\', '/'),
                        getClientIp(t));
                sendResponse(t, "{\"success\":true}");
            } catch (Exception e) {
                plugin.getLogger().warning("File save failed: " + e);
                sendResponse(t, "{\"success\":false,\"error\":\"Save failed\"}");
            }
        }
    }

    private class FileDownloadHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!ensurePermission(t, "dash.web.files.read", true)) {
                return;
            }
            if (!"GET".equals(t.getRequestMethod())) {
                t.sendResponseHeaders(405, -1);
                t.close();
                return;
            }

            String relativePath = getQueryParam(t.getRequestURI().getQuery(), "path");
            if (relativePath == null || relativePath.isBlank()) {
                t.sendResponseHeaders(400, -1);
                t.close();
                return;
            }

            File serverDir = dash.Compat.serverRoot().getCanonicalFile();
            File file = new File(serverDir, relativePath).getCanonicalFile();
            HttpSecurity.applyResponseHeaders(t, configuredHttps());
            t.getResponseHeaders().set("Cache-Control", "no-store");
            if (!file.toPath().startsWith(serverDir.toPath())
                    || dash.security.PanelFileGuard.isPanelData(plugin.getDataFolder(), file)) {
                t.sendResponseHeaders(403, -1);
                t.close();
                return;
            }
            // A ZIP of the whole server would carry every world and every secret outside the panel folder.
            if (file.equals(serverDir)) {
                t.sendResponseHeaders(403, -1);
                t.close();
                return;
            }
            WebActionLogger.log("FILE_DOWNLOAD", "path=" + serverDir.toPath().relativize(file.toPath()).toString()
                    .replace('\\', '/') + (file.isDirectory() ? " (zip)" : ""), getSessionUser(t), getClientIp(t));
            if (!file.exists()) {
                t.sendResponseHeaders(404, -1);
                t.close();
                return;
            }
            if (file.isDirectory()) {
                streamDirectoryZip(t, file, serverDir);
                return;
            }
            if (!file.isFile()) {
                t.sendResponseHeaders(404, -1);
                t.close();
                return;
            }

            String fileName = file.getName();
            String encodedName = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20");
            String contentType = Files.probeContentType(file.toPath());
            t.getResponseHeaders().set("Content-Type",
                    contentType == null ? "application/octet-stream" : contentType);
            t.getResponseHeaders().set("Content-Disposition",
                    "attachment; filename=\"" + fileName.replace("\"", "_")
                            + "\"; filename*=UTF-8''" + encodedName);
            t.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            t.sendResponseHeaders(200, file.length());
            try (OutputStream output = t.getResponseBody();
                    InputStream input = Files.newInputStream(file.toPath())) {
                input.transferTo(output);
            }
        }

        private void streamDirectoryZip(HttpExchange exchange, File directory, File serverRoot) throws IOException {
            String downloadName = directory.getName().replace("\"", "_") + ".zip";
            String encodedName = URLEncoder.encode(downloadName, StandardCharsets.UTF_8).replace("+", "%20");
            exchange.getResponseHeaders().set("Content-Type", "application/zip");
            exchange.getResponseHeaders().set("Content-Disposition",
                    "attachment; filename=\"" + downloadName + "\"; filename*=UTF-8''" + encodedName);
            exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            exchange.sendResponseHeaders(200, 0);

            java.nio.file.Path root = directory.toPath();
            java.nio.file.Path allowedRoot = serverRoot.toPath();
            try (OutputStream output = exchange.getResponseBody();
                    java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(output);
                    java.util.stream.Stream<java.nio.file.Path> paths = Files.walk(root)) {
                java.util.Iterator<java.nio.file.Path> iterator = paths.sorted().iterator();
                while (iterator.hasNext()) {
                    java.nio.file.Path path = iterator.next();
                    if (path.equals(root) || Files.isSymbolicLink(path)) continue;
                    java.nio.file.Path canonical = path.toFile().getCanonicalFile().toPath();
                    if (!canonical.startsWith(allowedRoot)) continue;
                    if (dash.security.PanelFileGuard.isPanelData(plugin.getDataFolder(), path.toFile())) continue;
                    String entryName = root.relativize(path).toString().replace('\\', '/');
                    if (Files.isDirectory(path)) entryName += "/";
                    zip.putNextEntry(new java.util.zip.ZipEntry(entryName));
                    if (Files.isRegularFile(path)) Files.copy(path, zip);
                    zip.closeEntry();
                }
                zip.finish();
            }
        }
    }

    private class OperationsEvidenceHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!"GET".equalsIgnoreCase(t.getRequestMethod())) {
                t.sendResponseHeaders(405, -1);
                t.close();
                return;
            }
            if (!ensureAnyPermission(t, true, "dash.web.audit.read", "dash.web.settings.read")) {
                return;
            }
            t.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            t.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"dash-security-evidence.json\"");
            t.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            sendResponse(t, operationsManager.securityEvidenceJson(getSessionUser(t)));
        }
    }

    private class BridgeSecretRotationHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            t.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            if (!"POST".equalsIgnoreCase(t.getRequestMethod())) {
                sendResponseWithStatus(t, 405, "{\"success\":false,\"error\":\"Method not allowed\"}");
                return;
            }
            if (!isBridgeBearerAuthorized(t)) {
                sendResponseWithStatus(t, 403, "{\"success\":false,\"error\":\"Forbidden\"}");
                return;
            }
            byte[] body = readRequestBodyOrReject(t, 4096L);
            if (body == null) return;
            String newSecret = parseFormData(new String(body, StandardCharsets.UTF_8))
                    .getOrDefault("new_secret", "").trim();
            if (!newSecret.matches("[A-Za-z0-9_-]{32,256}")) {
                sendResponseWithStatus(t, 400,
                        "{\"success\":false,\"error\":\"Secret must contain 32-256 URL-safe characters\"}");
                return;
            }
            String oldSecret = plugin.getConfig().getString("bridge.secret", "");
            try {
                plugin.getConfig().set("bridge.secret", newSecret);
                plugin.saveConfig();
                sessions.entrySet().removeIf(entry -> entry.getValue().bridgeBound);
                WebActionLogger.log("BRIDGE_SECRET_ROTATE",
                        "newFingerprint=" + operationsManager.secretFingerprint(newSecret) + " from " + getClientIp(t));
                sendResponse(t, "{\"success\":true}");
            } catch (Exception ex) {
                plugin.getConfig().set("bridge.secret", oldSecret);
                try { plugin.saveConfig(); } catch (Exception ignored) { }
                sendResponseWithStatus(t, 500, "{\"success\":false,\"error\":\"Secret save failed\"}");
            }
        }
    }

    private class ActionHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!"POST".equals(t.getRequestMethod())) {
                t.sendResponseHeaders(405, 0);
                t.close();
                return;
            }

            byte[] requestBody = readRequestBodyOrReject(t, 1024L * 1024L);
            if (requestBody == null) {
                return;
            }
            String body = new String(requestBody, StandardCharsets.UTF_8);
            Map<String, String> params = parseFormData(body);
            String action = params.get("action");
            String referer = t.getRequestHeaders().getFirst("Referer");
            String redirectTo = resolveActionReturnTarget(params.get("return_to"), referer);
            String clientIp = getClientIp(t);

            if ("register_code".equals(action)) {
                String code = params.get("code");
                String username = params.get("username");
                String password = params.get("password");
                String passwordConfirm = params.get("password_confirm");
                String owner2fa = params.get("owner_2fa_code");

                if (code != null && username != null && password != null) {
                    String registrationKey = "register:" + clientIp;
                    if (!registrationRateLimiter.isAllowed(registrationKey)) {
                        WebActionLogger.log("REGISTRATION_RATE_LIMITED", "ip=" + clientIp);
                        redirect(t, "/setup?msg=" + encodeForQuery("Too many registration attempts. Try again later."));
                        return;
                    }
                    registrationRateLimiter.recordFailure(registrationKey);
                    if (!username.trim().matches("[A-Za-z0-9_-]{3,32}")) {
                        redirect(t, "/setup?msg=" + encodeForQuery(
                                "Username must contain 3-32 letters, numbers, underscores or hyphens. The code was not consumed."));
                        return;
                    }
                    // Store exactly what was validated: a trailing space would create a look-alike account.
                    username = username.trim();
                    if (password.length() < 12 || password.length() > 256) {
                        redirect(t, "/setup?msg=" + encodeForQuery(
                                "Password must contain 12-256 characters. The registration code is still valid."));
                        return;
                    }
                    String passwordProblem = dash.security.PasswordPolicy.problem(username, password);
                    if (passwordProblem != null) {
                        redirect(t, "/setup?msg=" + encodeForQuery(passwordProblem + " The registration code is still valid."));
                        return;
                    }
                    if (!password.equals(passwordConfirm)) {
                        redirect(t, "/setup?msg=" + encodeForQuery(
                                "Passwords do not match. The registration code is still valid."));
                        return;
                    }
                    if (auth.isSetupRequired()) {
                        boolean success = auth.registerFirstAdminWithCode(code, username, password);
                        if (success) {
                            FeatureFlags.applySetupPreset(params.get("setup_profile"));
                            setSession(t, username);
                            redirect(t, "/setup-guide?run=all");
                            return;
                        }
                    } else {
                        if (!auth.verifyOwner2faCode(owner2fa)) {
                            // Same answer as for a wrong code: the reply must not tell which of the two secrets was right.
                            redirect(t, "/setup?msg=" + encodeForQuery(
                                    "Invalid registration data. Check the registration code and the owner 2FA code."));
                            return;
                        }

                        if (auth.nameTaken(username)) {
                            redirect(t, "/setup?msg=" + encodeForQuery("This user name is not available."));
                            return;
                        }
                        RegistrationManager.RegistrationCode regCode = Dash.getRegistrationManager().validateAndConsume(code);
                        if (regCode == null) {
                            redirect(t, "/setup?msg=" + encodeForQuery(
                                    "Invalid registration data. Check the registration code and the owner 2FA code."));
                            return;
                        }
                        RegistrationApprovalManager approvalManager = Dash.getRegistrationApprovalManager();
                        if (approvalManager == null) {
                            redirect(t, "/setup?msg=" + encodeForQuery("Approval manager unavailable."));
                            return;
                        }
                        String reqId = approvalManager.createPending(regCode, username, password, clientIp);
                        WebActionLogger.log("REGISTRATION_PENDING",
                                "request=" + reqId + " user=" + username + " role="
                                        + (regCode.role() == null ? "MODERATOR" : regCode.role()) + " from " + clientIp);
                        redirect(t, "/setup?msg=" + encodeForQuery("Registration request submitted. Waiting for MAIN_ADMIN web approval."));
                        return;
                    }
                }
                redirect(t, "/setup?msg=" + encodeForQuery("Invalid, expired or already-used registration code."));
                return;
            }

            if ("login".equals(action)) {
                String username = params.getOrDefault("username", "").trim();
                if (username.length() > 64) {
                    username = username.substring(0, 64);
                }
                String ipBucket = dash.security.ClientIp.bucket(clientIp);
                String loginKey = ipBucket + "|" + username;
                String ipKey = "ip|" + ipBucket;
                String nameKey = "user|" + username;
                boolean userLimited = !loginRateLimiter.isAllowed(loginKey);
                boolean nameLimited = !userLimited && !loginUserRateLimiter.isAllowed(nameKey);
                if (userLimited || nameLimited || !loginIpRateLimiter.isAllowed(ipKey)) {
                    String limitedKey = userLimited ? loginKey : nameLimited ? nameKey : ipKey;
                    LoginRateLimiter limiter = userLimited ? loginRateLimiter : nameLimited ? loginUserRateLimiter : loginIpRateLimiter;
                    t.getResponseHeaders().set("Retry-After", Long.toString(limiter.retryAfterSeconds(limitedKey)));
                    t.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
                    sendResponseWithStatus(t, 429, LoginPage.render("rate_limited"));
                    return;
                }
                if (auth.check(username, params.get("password"))) {
                    loginRateLimiter.recordSuccess(loginKey);
                    if (!twoFactor.usable()) {
                        // Fail closed: treating everybody as "no 2FA" would be a bypass. The console can reset the store.
                        WebActionLogger.log("LOGIN_BLOCKED_2FA_STORE", "user=" + username + " problem=" + twoFactor.loadProblem()
                                + " from " + clientIp);
                        redirect(t, "/login?error=2fa_unavailable");
                        return;
                    }
                    String twoFactorTicket = twoFactor.beginLogin(username);
                    if (twoFactorTicket != null) {
                        // Password correct, second step pending: no session until the code or passkey is accepted.
                        sendTwoFactorPage(t, twoFactorTicket, null, 200);
                        return;
                    }
                    setSession(t, username);
                    WebActionLogger.logLogin(username, clientIp);
                    redirect(t, landingAfterLogin(username));
                } else {
                    loginRateLimiter.recordFailure(loginKey);
                    // Not reset on success: otherwise a spraying client could interleave one valid login.
                    loginIpRateLimiter.recordFailure(ipKey);
                    loginUserRateLimiter.recordFailure(nameKey);
                    WebActionLogger.log("LOGIN_FAILED", "User '" + username + "' failed from " + clientIp);
                    redirect(t, "/login?error=invalid");
                }
                return;
            }

            if ("login_2fa".equals(action)) {
                String ticket = params.get("ticket");
                dash.mfa.TwoFactorService.Outcome outcome = twoFactor.submitCode(ticket, params.get("code"), clientIp);
                switch (outcome.status()) {
                    case OK -> {
                        setSession(t, outcome.user());
                        WebActionLogger.log("LOGIN_2FA", "user=" + outcome.user() + " method="
                                + (outcome.usedRecoveryCode() ? "recovery_code" : "totp") + " from " + clientIp, outcome.user(), clientIp);
                        WebActionLogger.logLogin(outcome.user(), clientIp);
                        redirect(t, landingAfterLogin(outcome.user()));
                    }
                    case WRONG -> sendTwoFactorPage(t, ticket, "wrong", 200);
                    case LOCKED -> {
                        t.getResponseHeaders().set("Retry-After", "600");
                        sendTwoFactorPage(t, ticket, "locked", 429);
                    }
                    default -> redirect(t, "/login?error=2fa_expired");
                }
                return;
            }

            if (!isAuthenticated(t)) {
                redirect(t, "/");
                return;
            }
            if (!ensureSameOriginMutation(t, false)) {
                return;
            }

            String actionFeature = FeatureFlags.featureForAction(action);
            if (actionFeature != null && !FeatureFlags.enabled(actionFeature)) {
                redirect(t, "/settings?msg=" + encodeForQuery(
                        "The " + actionFeature + " feature is disabled in Settings."));
                return;
            }

            if ("logout".equals(action)) {
                clearSession(t);
                WebActionLogger.logLogout(clientIp);
                redirect(t, "/");
                return;
            }

            // Required 2FA not set up yet (grace over): only logout and the security page work.
            if (twoFactorEnforced(getSessionUser(t))) {
                redirect(t, "/security");
                return;
            }

            // Feature modules: a module action goes through the module gate (permission, main admin, guardrails, audit);
            // a name no module owns continues below and stays unknown.
            if (featureHttp.handleAction(t, params, redirectTo)) {
                return;
            }

            String requiredPermission = requiredPermissionForAction(action);
            if (requiredPermission == null && !usesSeparateActionAuthorization(action)) {
                sendResponseWithStatus(t, 400, "<html><body>Unknown or unauthorized action.</body></html>");
                return;
            }
            if (requiredPermission != null && !ensurePermission(t, requiredPermission, false)) {
                return;
            }

            if ("gamerule".equals(action)) {
                // Any rule the server reports: the old per-rule right, the "all gamerules" right or settings.write.
                String ruleKey = params.get("rule");
                if (!dash.gamerules.GameRuleCatalog.validKey(ruleKey)) {
                    sendResponseWithStatus(t, 400, "<html><body>Invalid gamerule.</body></html>");
                    return;
                }
                if (!ensureAnyPermission(t, false, dash.gamerules.GameRuleCatalog.permissionsFor(ruleKey))) {
                    return;
                }
            }

            if ("set_motd".equals(action)) {
                if (!ensureAnyPermission(t, false, "dash.web.settings.motd.write", "dash.web.settings.write")) {
                    return;
                }
            }

            if ("set_distance".equals(action)) {
                boolean wantsView = params.containsKey("view") && params.get("view") != null
                        && !params.get("view").isBlank();
                boolean wantsSim = params.containsKey("sim") && params.get("sim") != null
                        && !params.get("sim").isBlank();
                boolean supportsSimulationDistance = ServerSettingsPage
                        .supportsPaperExtras(ServerSettingsPage.detectServerType());
                if (wantsSim && !supportsSimulationDistance) {
                    params.remove("sim");
                    wantsSim = false;
                }
                if (wantsView
                        && !ensureAnyPermission(t, false, "dash.web.settings.distance.view", "dash.web.settings.write")) {
                    return;
                }
                if (wantsSim && !ensureAnyPermission(t, false, "dash.web.settings.distance.simulation",
                        "dash.web.settings.write")) {
                    return;
                }
                if (!wantsView && !wantsSim) {
                    sendResponseWithStatus(t, 400, "<html><body>Missing distance values.</body></html>");
                    return;
                }
            }

            if ("apply_page_setup".equals(action)) {
                String profile = params.get("setup_profile");
                if (profile == null || !java.util.Set.of("minimal", "normal", "full").contains(profile)) {
                    redirect(t, "/settings?hl=page-setup&msg=" + encodeForQuery("Choose one of the page selections first."));
                    return;
                }
                FeatureFlags.applySetupPreset(profile);
                WebActionLogger.log("PAGE_SETUP", "profile=" + profile + " by " + getSessionUser(t));
                redirect(t, "/settings?hl=page-setup&msg=" + encodeForQuery("The pages were set up again."));
                return;
            }

            if ("save_feature_settings".equals(action)) {
                java.util.Map<String, Boolean> features = new java.util.LinkedHashMap<>();
                for (String id : FeatureFlags.IDS) features.put(id, isChecked(params, "feature_" + id));
                FeatureFlags.save(features);
                WebActionLogger.log("FEATURE_SETTINGS_SAVE", "by " + getSessionUser(t));
                redirect(t, "/settings?msg=" + encodeForQuery("Feature availability updated."));
                return;
            }

            if (action != null && action.startsWith("intel_jit_")
                    && !ensurePermission(t, "dash.web.users.manage", false)) {
                return;
            }

            // Dual control only means something if one operator cannot switch the rules off: changing or deleting
            // guardrails is reserved for the main admin.
            if (action != null && (action.equals("intel_guardrail_save") || action.equals("intel_guardrail_delete"))
                    && !auth.isMainAdmin(getSessionUser(t))) {
                WebActionLogger.log("ACTION_GUARDRAIL", "action=" + action + " actor=" + getSessionUser(t)
                        + " result=main_admin_required");
                redirect(t, intelligenceRedirect(action, "Only the main admin can change guardrails."));
                return;
            }

            // Mode and settings decide what the Autopilot may do on its own: the main admin only.
            if (AutopilotApi.isAutopilotAction(action)) {
                String autopilotProblem = AutopilotApi.accessProblem(action, params, auth.isMainAdmin(getSessionUser(t)));
                if (autopilotProblem != null) {
                    WebActionLogger.log("INTELLIGENCE_BLOCKED", "action=" + action + " reason=" + autopilotProblem,
                            getSessionUser(t), clientIp);
                    respondAutopilot(t, redirectTo, false, autopilotProblem);
                    return;
                }
            }

            // The kill switch (mode OFF) is never held back by a guardrail: stopping the Autopilot must always work.
            if (shouldApplyGuardrails(action) && !AutopilotApi.exemptFromGuardrails(action, params)) {
                IntelligenceManager.GuardDecision decision = intelligenceManager.authorizeAction(
                        action,
                        getSessionUser(t),
                        params.get("reason"),
                        Bukkit.getOnlinePlayers().size(),
                        params);
                if (!decision.allowed()) {
                    WebActionLogger.log("ACTION_GUARDRAIL",
                            "action=" + action + " actor=" + getSessionUser(t) + " result=" + decision.message());
                    if (sendGuardrailChallengeIfNeeded(t, decision, params)) {
                        return;
                    }
                    if (action.startsWith("intel_")) {
                        redirect(t, intelligenceRedirect(action, decision.message()));
                    } else {
                        redirect(t, withActionMessage(redirectTo, decision.message()));
                    }
                    return;
                }
            }

            if (AutopilotApi.isAutopilotAction(action)) {
                handleAutopilotAction(t, params, getSessionUser(t), clientIp, redirectTo);
                return;
            }

            if (action != null && action.startsWith("intel_")) {
                handleIntelligenceAction(t, params, getSessionUser(t), clientIp);
                return;
            }

            if (action != null && action.startsWith("operations_")) {
                redirect(t, "/intelligence?msg=" + encodeForQuery("Operations was removed in Dash 4.4."));
                return;
            }

            if ("invite_generate".equals(action)) {
                String invitePlayer = params.get("player");
                String inviteRole = params.get("role");
                String invitePermsRaw = params.get("permissions");
                List<String> invitePerms = invitePermsRaw == null || invitePermsRaw.isBlank() ? List.of()
                        : Arrays.stream(invitePermsRaw.split(",")).map(String::trim).filter(s -> !s.isBlank()).toList();
                String inviteError = auth.validateInvite(getSessionUser(t), inviteRole, invitePerms);
                if (inviteError != null) {
                    WebActionLogger.log("INVITE_CODE_BLOCKED", "role=" + inviteRole + " by " + getSessionUser(t)
                            + " reason=" + inviteError + " from " + clientIp);
                    redirect(t, "/users?msg=Blocked:%20" + inviteError);
                    return;
                }
                String targetName = invitePlayer == null || invitePlayer.isBlank() ? "Unbound" : invitePlayer;
                String targetUuid = "UNBOUND";
                if (!"Unbound".equals(targetName)) {
                    OfflinePlayer target = Bukkit.getOfflinePlayer(targetName);
                    if (target.getUniqueId() != null) {
                        targetUuid = target.getUniqueId().toString();
                    }
                }
                String generatedCode = Dash.getRegistrationManager().generateCode(targetUuid, targetName, inviteRole,
                        invitePerms);
                if (!"Unbound".equals(targetName)) {
                    Player onlineTarget = Bukkit.getPlayerExact(targetName);
                    if (onlineTarget != null) {
                        String setupUrl = SetupNotifier.buildSetupUrl(plugin, onlineTarget, generatedCode);
                        Compat.send(onlineTarget, Component.empty());
                        Compat.send(onlineTarget, Component.text("[Dash] ", NamedTextColor.AQUA)
                                .append(Component.text("Du wurdest von " + getSessionUser(t)
                                        + " in das Dash-Panel eingeladen! Dein Rang: " + inviteRole
                                        + ". Klicke hier, um dich zu registrieren.", NamedTextColor.YELLOW)
                                        .decorate(net.kyori.adventure.text.format.TextDecoration.BOLD)
                                        .clickEvent(net.kyori.adventure.text.event.ClickEvent.openUrl(setupUrl))));
                        Compat.send(onlineTarget, Component.text("Setup URL: " + setupUrl, NamedTextColor.GRAY));
                    }
                }
                WebActionLogger.log("INVITE_CODE_GENERATED",
                        "role=" + inviteRole + " target=" + targetName + " by " + getSessionUser(t)
                                + " from " + clientIp);
                redirect(t, "/users?code=" + generatedCode);
                return;
            }

            if ("role_permissions_save".equals(action)) {
                String role = params.get("role");
                List<String> add = splitCsv(params.get("add_permissions"));
                List<String> remove = splitCsv(params.get("remove_permissions"));
                WebAuth.AuthResult result = auth.updateRolePermissionsSafe(getSessionUser(t), role, add, remove);
                String message = result.success()
                        ? "Permissions updated"
                        : humanizeRolePermissionError(result.message());
                redirect(t,
                        "/permissions?role=" + encodeForQuery(role == null ? "" : role)
                                + "&msg=" + encodeForQuery(message));
                return;
            }

            if ("role_create".equals(action)) {
                String roleName = params.get("role_name");
                String presetRole = params.get("preset");
                WebAuth.AuthResult result = auth.createRoleSafe(getSessionUser(t), roleName, presetRole);
                if (result.success()) {
                    String createdRole = result.message();
                    redirect(t, "/permissions?role=" + encodeForQuery(createdRole));
                    return;
                }
                redirect(t,
                        "/permissions?msg=" + encodeForQuery(humanizeRoleCreationError(result.message())));
                return;
            }

            if ("role_set_value".equals(action)) {
                String role = params.get("role");
                String value = params.get("value");
                int parsedValue;
                try {
                    parsedValue = Integer.parseInt(value == null ? "" : value.trim());
                } catch (NumberFormatException ex) {
                    redirect(t, "/permissions?role=" + encodeForQuery(role == null ? "" : role)
                            + "&msg=" + encodeForQuery("Invalid role value."));
                    return;
                }

                WebAuth.AuthResult result = auth.setRoleValueSafe(getSessionUser(t), role, parsedValue);
                String message = result.success() ? "Role value updated" : humanizeRolePermissionError(result.message());
                redirect(t,
                        "/permissions?role=" + encodeForQuery(role == null ? "" : role)
                                + "&msg=" + encodeForQuery(message));
                return;
            }

            if ("role_delete".equals(action)) {
                String role = params.get("role");
                WebAuth.AuthResult result = auth.deleteRoleSafe(getSessionUser(t), role);
                String message = result.success() ? "Role deleted" : humanizeRolePermissionError(result.message());
                if (result.success()) {
                    redirect(t, "/permissions?msg=" + encodeForQuery(message));
                } else {
                    redirect(t,
                            "/permissions?role=" + encodeForQuery(role == null ? "" : role)
                                    + "&msg=" + encodeForQuery(message));
                }
                return;
            }

            if ("user_set_role".equals(action)) {
                String roleUser = params.get("username");
                String newRole = params.get("role");
                if (roleUser != null && newRole != null) {
                    WebAuth.AuthResult result = auth.setUserRoleSafe(getSessionUser(t), roleUser, newRole);
                    if (result.success()) {
                        WebActionLogger.log("ROLE_CHANGE",
                                "target=" + roleUser + " role=" + newRole + " from " + clientIp);
                        redirect(t, "/users?msg=Role%20updated");
                        return;
                    }
                    WebActionLogger.log("ROLE_CHANGE_BLOCKED",
                            "target=" + roleUser + " role=" + newRole + " from " + clientIp + " reason=" + result.message());
                    redirect(t, "/users?msg=" + encodeForQuery(humanizeRolePermissionError(result.message())));
                    return;
                }
                redirect(t, "/users?msg=Invalid%20role%20request");
                return;
            }

            if ("user_make_main_admin".equals(action)) {
                String targetUser = params.get("username");
                if (targetUser != null) {
                    String actor = getSessionUser(t);
                    if (sessionFromNeoDash(t) && !twoFactor.confirmOwnPassword(actor, params.get("password"), clientIp)) {
                        WebActionLogger.log("MAIN_ADMIN_TRANSFER_BLOCKED", "actor=" + actor + " target=" + targetUser
                                + " reason=password_required_in_neodash_session", actor, clientIp);
                        redirect(t, "/users?msg=" + encodeForQuery(twoFactor.passwordLocked(actor)
                                ? "Too many wrong passwords. Try again in a few minutes."
                                : "Blocked: you signed in through NeoDash. Type your Dash password to transfer the main admin role."));
                        return;
                    }
                    WebAuth.AuthResult result = auth.transferMainAdmin(getSessionUser(t), targetUser);
                    if (result.success()) {
                        redirect(t, "/users?msg=Main%20admin%20transferred");
                        return;
                    }
                    redirect(t, "/users?msg=Blocked:%20" + result.message());
                    return;
                }
                redirect(t, "/users?msg=Invalid%20main%20admin%20request");
                return;
            }

            if ("user_delete".equals(action)) {
                String targetUser = params.get("username");
                if (targetUser != null) {
                    WebAuth.AuthResult result = auth.deleteUserSafe(getSessionUser(t), targetUser);
                    if (result.success()) {
                        invalidateSessionsFor(targetUser);
                        twoFactor.forgetUser(targetUser);
                        deviceTracker.forgetUser(targetUser);
                        // WebAuth.deleteUserSafe already wrote the USER_DELETED entry with actor and target.
                        redirect(t, "/users?msg=User%20deleted");
                        return;
                    }
                    redirect(t, "/users?msg=Blocked:%20" + result.message());
                    return;
                }
                redirect(t, "/users?msg=Invalid%20delete%20request");
                return;
            }

            // --- Feature 1: Save Plugin Settings ---
            if ("save_plugin_settings".equals(action)) {
                if (!ensurePermission(t, "dash.web.pluginsettings.write", false)) return;

                String error = applyPluginSettings(params, clientIp, auth.isMainAdmin(getSessionUser(t)));
                if (error != null) {
                    redirect(t, "/plugin-settings?msg=" + encodeForQuery(error) + settingsTabFragment(params));
                    return;
                }
                redirect(t, "/plugin-settings?msg=Settings%20saved%20successfully" + settingsTabFragment(params));
                return;
            }

            // --- Feature 5: Scheduled Task actions ---
            if ("task_add".equals(action)) {
                if (!ensurePermission(t, "dash.web.tasks.write", false)) return;
                String taskType = params.get("task_type");
                String payload = params.get("payload");
                String intervalStr = params.get("interval");
                if (taskType != null && payload != null && intervalStr != null
                        && intervalStr.trim().matches("[0-9]{1,6}")) {
                    int interval = Integer.parseInt(intervalStr.trim());
                    if (interval >= 1 && interval <= 10080) {
                        // A command task runs as the server console later, so it needs the same rights the console does.
                        if (dash.data.ScheduledTaskManager.TYPE_COMMAND.equalsIgnoreCase(taskType.trim())) {
                            String taskUser = getSessionUser(t);
                            String extra = dash.security.ConsoleCommandPolicy.requiredExtraPermission(payload);
                            if (dash.security.ConsoleCommandPolicy.needsMainAdmin(payload) && !auth.isMainAdmin(taskUser)) {
                                redirect(t, "/scheduled-tasks?msg=" + encodeForQuery("Error: " + dash.security.ConsoleCommandPolicy.MAIN_ADMIN_ONLY));
                                return;
                            }
                            if (!userHasWebPermission(taskUser, "dash.web.console.command")
                                    || (extra != null && !userHasWebPermission(taskUser, extra))) {
                                WebActionLogger.log("TASK_ADD_BLOCKED", "type=command command="
                                        + dash.security.ConsoleCommandPolicy.maskForLog(payload), taskUser, clientIp);
                                redirect(t, "/scheduled-tasks?msg=" + encodeForQuery(
                                        "Error: Command tasks need the console command right"
                                                + (extra == null ? "." : " and " + extra + ".")));
                                return;
                            }
                        }
                        dash.data.ScheduledTaskManager mgr = Dash.getScheduledTaskManager();
                        if (mgr != null) {
                            int id = mgr.addTask(taskType, interval, payload, true);
                            if (id >= 1) {
                                WebActionLogger.log("TASK_ADD", "id=" + id + " type=" + taskType.trim() + " interval=" + interval
                                        + "min payload=" + dash.security.ConsoleCommandPolicy.maskForLog(payload) + " by "
                                        + getSessionUser(t) + " from " + clientIp);
                                redirect(t, "/scheduled-tasks?msg=Task%20created%20successfully");
                                return;
                            }
                        }
                    }
                }
                redirect(t, "/scheduled-tasks?msg=Error:%20Invalid%20task%20parameters");
                return;
            }

            if ("task_toggle".equals(action)) {
                if (!ensurePermission(t, "dash.web.tasks.write", false)) return;
                String taskIdStr = params.get("task_id");
                String enabledStr = params.get("enabled");
                if (taskIdStr != null && enabledStr != null) {
                    try {
                        int taskId = Integer.parseInt(taskIdStr.trim());
                        boolean enabled = Boolean.parseBoolean(enabledStr);
                        dash.data.ScheduledTaskManager mgr = Dash.getScheduledTaskManager();
                        if (mgr != null && mgr.getTask(taskId) == null) {
                            redirect(t, "/scheduled-tasks?msg=Error:%20Task%20not%20found");
                            return;
                        }
                        if (mgr != null && enabled && !mayRunTask(mgr.getTask(taskId), getSessionUser(t))) {
                            redirect(t, "/scheduled-tasks?msg=" + encodeForQuery("Error: Command tasks need the console command right."));
                            return;
                        }
                        if (mgr != null) {
                            mgr.setEnabled(taskId, enabled);
                            WebActionLogger.log("TASK_TOGGLE", "id=" + taskId + " enabled=" + enabled + " by " + getSessionUser(t) + " from " + clientIp);
                        }
                    } catch (NumberFormatException ignored) {}
                }
                redirect(t, "/scheduled-tasks");
                return;
            }

            if ("task_delete".equals(action)) {
                if (!ensurePermission(t, "dash.web.tasks.write", false)) return;
                String taskIdStr = params.get("task_id");
                if (taskIdStr != null) {
                    try {
                        int taskId = Integer.parseInt(taskIdStr.trim());
                        dash.data.ScheduledTaskManager mgr = Dash.getScheduledTaskManager();
                        if (mgr != null && mgr.getTask(taskId) == null) {
                            redirect(t, "/scheduled-tasks?msg=Error:%20Task%20not%20found");
                            return;
                        }
                        if (mgr != null) {
                            mgr.deleteTask(taskId);
                            WebActionLogger.log("TASK_DELETE", "id=" + taskId + " by " + getSessionUser(t) + " from " + clientIp);
                        }
                    } catch (NumberFormatException ignored) {}
                }
                redirect(t, "/scheduled-tasks?msg=Task%20deleted");
                return;
            }

            if ("registration_approve".equals(action)) {
                if (!auth.isMainAdmin(getSessionUser(t))) {
                    redirect(t, "/users?msg=" + encodeForQuery("Only MAIN_ADMIN can approve registrations."));
                    return;
                }
                String reqId = params.get("request_id");
                RegistrationApprovalManager approvalManager = Dash.getRegistrationApprovalManager();
                RegistrationApprovalManager.PendingRegistration pending = approvalManager == null ? null
                        : approvalManager.consume(reqId);
                if (pending == null) {
                    redirect(t, "/users?msg=" + encodeForQuery("Pending request not found or expired."));
                    return;
                }
                boolean ok = auth.registerApprovedPending(pending);
                WebActionLogger.log("REGISTRATION_APPROVAL",
                        "request=" + reqId + " user=" + pending.username() + " by " + getSessionUser(t)
                                + " success=" + ok + " from " + clientIp);
                redirect(t, "/users?msg=" + encodeForQuery(ok ? "Registration approved." : "Registration failed."));
                return;
            }

            if ("registration_deny".equals(action)) {
                if (!auth.isMainAdmin(getSessionUser(t))) {
                    redirect(t, "/users?msg=" + encodeForQuery("Only MAIN_ADMIN can deny registrations."));
                    return;
                }
                String reqId = params.get("request_id");
                RegistrationApprovalManager approvalManager = Dash.getRegistrationApprovalManager();
                boolean removed = approvalManager != null && approvalManager.deny(reqId);
                WebActionLogger.log("REGISTRATION_DENIED",
                        "request=" + reqId + " by " + getSessionUser(t) + " removed=" + removed + " from " + clientIp);
                redirect(t, "/users?msg=" + encodeForQuery(removed ? "Registration denied." : "Request not found."));
                return;
            }

            if ("bridge_user_allow".equals(action)) {
                if (!auth.isMainAdmin(getSessionUser(t))) {
                    redirect(t, "/users?msg=" + encodeForQuery("Only MAIN_ADMIN can approve bridge users."));
                    return;
                }
                String username = params.get("username");
                String role = params.get("role");
                List<String> extra = splitCsv(params.get("permissions"));
                WebAuth.AuthResult result = auth.approveBridgeUserSafe(getSessionUser(t), username, role, extra);
                WebActionLogger.log("BRIDGE_USER_ALLOW",
                        "user=" + username + " role=" + role + " by " + getSessionUser(t)
                                + " success=" + result.success() + " reason=" + result.message()
                                + " from " + clientIp);
                redirect(t, "/users?msg=" + encodeForQuery(result.success() ? "Bridge user approved." : result.message()));
                return;
            }

            if ("bridge_user_deny".equals(action)) {
                if (!auth.isMainAdmin(getSessionUser(t))) {
                    redirect(t, "/users?msg=" + encodeForQuery("Only MAIN_ADMIN can deny bridge users."));
                    return;
                }
                String username = params.get("username");
                WebAuth.AuthResult result = auth.denyBridgeUserSafe(getSessionUser(t), username);
                WebActionLogger.log("BRIDGE_USER_DENY",
                        "user=" + username + " by " + getSessionUser(t)
                                + " success=" + result.success() + " reason=" + result.message()
                                + " from " + clientIp);
                redirect(t, "/users?msg=" + encodeForQuery(result.success() ? "Bridge user denied." : result.message()));
                return;
            }

            if ("owner_2fa_regen".equals(action)) {
                if (!auth.isMainAdmin(getSessionUser(t))) {
                    redirect(t, "/users?msg=" + encodeForQuery("Only MAIN_ADMIN can regenerate owner 2FA."));
                    return;
                }
                String secret = auth.regenerateOwner2faSecret(getSessionUser(t));
                redirect(t, "/users?msg=" + encodeForQuery(secret == null
                        ? "Failed to regenerate owner 2FA secret."
                        : "Owner 2FA secret regenerated."));
                return;
            }

            if ("file_delete".equals(action)) {
                String relPath = params.get("path");
                if (relPath == null || relPath.isBlank()) {
                    redirect(t, "/files?msg=" + encodeForQuery("Missing file path."));
                    return;
                }
                File serverDir = dash.Compat.serverRoot();
                File target = new File(serverDir, relPath);
                try {
                    if (!target.getCanonicalFile().toPath().startsWith(serverDir.getCanonicalFile().toPath())) {
                        redirect(t, "/files?msg=" + encodeForQuery("Access denied."));
                        return;
                    }
                    if (isProtectedLockFile(target) || isProtectedLockFile(target.getCanonicalFile())) {
                        redirect(t, "/files?msg=" + encodeForQuery("Protected lock file cannot be deleted."));
                        return;
                    }
                    if (isProtectedFolder(serverDir.getCanonicalFile(), target.getCanonicalFile())) {
                        redirect(t, "/files?msg=" + encodeForQuery(
                                "The server folder, the plugins folder and active worlds cannot be deleted here."));
                        return;
                    }
                    boolean deleted = target.isDirectory() ? deleteRecursively(target) : target.delete();
                    WebActionLogger.log("FILE_DELETE",
                            "path=" + relPath + " by " + getSessionUser(t) + " success=" + deleted + " from " + clientIp);
                } catch (Exception ignored) {
                }
                String parentPath = relPath.contains("/") ? relPath.substring(0, relPath.lastIndexOf('/')) : "";
                redirect(t, "/files?path=" + encodeForQuery(parentPath));
                return;
            }

            if ("file_rename".equals(action)) {
                String relPath = params.get("path");
                String newName = params.get("new_name");
                if (relPath == null || relPath.isBlank() || newName == null || newName.isBlank()) {
                    redirect(t, "/files?msg=" + encodeForQuery("Missing rename parameters."));
                    return;
                }

                newName = newName.trim();
                if (newName.contains("/") || newName.contains("\\") || newName.contains("..") || ".".equals(newName)
                        || newName.isBlank() || newName.endsWith(".")) {
                    redirect(t, "/files?msg=" + encodeForQuery("Invalid target name."));
                    return;
                }

                File serverDir = dash.Compat.serverRoot();
                File source = new File(serverDir, relPath);
                try {
                    if (!source.getCanonicalFile().toPath().startsWith(serverDir.getCanonicalFile().toPath())) {
                        redirect(t, "/files?msg=" + encodeForQuery("Access denied."));
                        return;
                    }
                    if (!source.exists()) {
                        redirect(t, "/files?msg=" + encodeForQuery("Source not found."));
                        return;
                    }
                    if (isProtectedLockFile(source)) {
                        redirect(t, "/files?msg=" + encodeForQuery("Protected lock file cannot be renamed."));
                        return;
                    }

                    File parent = source.getParentFile();
                    if (parent == null) {
                        redirect(t, "/files?msg=" + encodeForQuery("Cannot rename this path."));
                        return;
                    }

                    File target = new File(parent, newName);
                    if (!target.getCanonicalFile().toPath().startsWith(serverDir.getCanonicalFile().toPath())) {
                        redirect(t, "/files?msg=" + encodeForQuery("Access denied."));
                        return;
                    }
                    if (isProtectedLockFile(target)) {
                        redirect(t, "/files?msg=" + encodeForQuery("Protected lock file name is not allowed."));
                        return;
                    }
                    if (isProtectedFolder(serverDir.getCanonicalFile(), source.getCanonicalFile())) {
                        redirect(t, "/files?msg=" + encodeForQuery(
                                "The server folder, the plugins folder and active worlds cannot be renamed here."));
                        return;
                    }
                    // Renaming must not be a way around the upload policy (x.txt -> x.jar / x.sh).
                    String sourceBare = dash.security.FileUploadPolicy.bareName(source.getName());
                    String targetBare = dash.security.FileUploadPolicy.bareName(newName);
                    String sourceExt = sourceBare.contains(".") ? sourceBare.substring(sourceBare.lastIndexOf('.')) : "";
                    String targetExt = targetBare.contains(".") ? targetBare.substring(targetBare.lastIndexOf('.')) : "";
                    if (!sourceExt.equals(targetExt)) {
                        String blocked = dash.security.FileUploadPolicy.blockedReason(
                                serverDir.getCanonicalFile().toPath(), target.getCanonicalFile().toPath(), newName,
                                PLUGIN_JAR_FOLDERS);
                        if (blocked != null) {
                            redirect(t, "/files?msg=" + encodeForQuery(blocked));
                            return;
                        }
                    }
                    if (target.exists()) {
                        redirect(t, "/files?msg=" + encodeForQuery("Target already exists."));
                        return;
                    }

                    boolean renamed = source.renameTo(target);
                    WebActionLogger.log("FILE_RENAME",
                            "path=" + relPath + " to=" + newName + " by " + getSessionUser(t)
                                    + " success=" + renamed + " from " + clientIp);

                    String parentPath = relPath.contains("/") ? relPath.substring(0, relPath.lastIndexOf('/')) : "";
                    String msg = renamed ? "Renamed successfully." : "Rename failed.";
                    redirect(t, "/files?path=" + encodeForQuery(parentPath) + "&msg=" + encodeForQuery(msg));
                    return;
                } catch (Exception ignored) {
                    redirect(t, "/files?msg=" + encodeForQuery("Rename failed."));
                    return;
                }
            }

            if ("plugin_delete".equals(action)) {
                String pluginName = params.get("plugin");
                String pluginFile = params.get("plugin_file");
                if (pluginFile == null || pluginFile.isBlank() || !pluginFile.toLowerCase(Locale.ROOT).endsWith(".jar")) {
                    redirect(t, "/plugins?msg=" + encodeForQuery("Invalid plugin file."));
                    return;
                }
                Plugin p = pluginName == null ? null : Bukkit.getPluginManager().getPlugin(pluginName);
                File pluginsDir = new File(dash.Compat.serverRoot(), "plugins");
                String safePluginFile = pluginFile.replaceAll("[^a-zA-Z0-9._-]", "_");
                File target = new File(pluginsDir, safePluginFile);
                // The protection must not depend on the "plugin" parameter the caller chooses: compare the jar itself.
                File ownJar = ownJarFile();
                boolean targetsOwnJar = false;
                try {
                    targetsOwnJar = ownJar != null && target.getCanonicalFile().equals(ownJar);
                } catch (IOException ignored) {
                }
                if ((p != null && p.equals(plugin)) || targetsOwnJar
                        || (ownJar != null && ownJar.getName().equalsIgnoreCase(safePluginFile))
                        || "dash-update.jar".equalsIgnoreCase(safePluginFile)) {
                    redirect(t, "/plugins?msg=" + encodeForQuery("Dash cannot delete itself while running."));
                    return;
                }
                if (p != null && p.isEnabled()) {
                    final Plugin toDisable = p;
                    try {
                        // Plugin state changes belong on the server thread, not on an HTTP worker.
                        Bukkit.getScheduler().callSyncMethod(plugin, () -> {
                            Bukkit.getPluginManager().disablePlugin(toDisable);
                            return null;
                        }).get(10, TimeUnit.SECONDS);
                    } catch (Exception ex) {
                        redirect(t, "/plugins?msg=" + encodeForQuery("The plugin could not be disabled before deleting."));
                        return;
                    }
                }
                try {
                    if (!target.getCanonicalFile().toPath().startsWith(pluginsDir.getCanonicalFile().toPath())) {
                        redirect(t, "/plugins?msg=" + encodeForQuery("Access denied."));
                        return;
                    }
                } catch (IOException ignored) {
                }
                boolean deleted = target.exists() && target.delete();
                WebActionLogger.log("PLUGIN_DELETE",
                        "plugin=" + pluginName + " file=" + pluginFile + " by " + getSessionUser(t)
                                + " success=" + deleted + " from " + clientIp);
                redirect(t, "/plugins?msg=" + encodeForQuery(deleted ? "Plugin file deleted."
                        : "The plugin file could not be deleted (not found or still in use)."));
                return;
            }

            if ("plugin_browser_install".equals(action)) {
                try {
                    String requestedName = params.get("file_name") == null ? ""
                            : params.get("file_name").trim().replaceAll("[^a-zA-Z0-9._-]", "_");
                    File ownJar = ownJarFile();
                    if ((ownJar != null && ownJar.getName().equalsIgnoreCase(requestedName))
                            || "dash-update.jar".equalsIgnoreCase(requestedName)) {
                        redirect(t, "/plugin-browser?msg=" + encodeForQuery(
                                "The running Dash jar cannot be replaced here. Use Updates instead."));
                        return;
                    }
                    String hostProblem = pluginDownloadHostProblem(params.get("download_url"),
                            isChecked(params, "allow_other_host"));
                    if (hostProblem != null) {
                        WebActionLogger.log("PLUGIN_BROWSER_INSTALL_BLOCKED",
                                "file=" + requestedName + " reason=" + hostProblem, getSessionUser(t), clientIp);
                        redirect(t, "/plugin-browser?msg=" + encodeForQuery(hostProblem));
                        return;
                    }
                    // Validation and download come first. No world backup is taken here (it ran before any check and
                    // rotated the real backups away); the jar that gets replaced is kept instead, right before the swap.
                    String msg = PluginBrowserPage.installFromUrl(
                            dash.Compat.serverRoot().toPath().toAbsolutePath().normalize(),
                            "plugins",
                            params.get("download_url"),
                            params.get("file_name"),
                            params.get("sha256"),
                            params.get("sha512"),
                            AdminWebServer.this::keepReplacedJar);
                    WebActionLogger.log("PLUGIN_BROWSER_INSTALL",
                            "file=" + requestedName + " host=" + downloadHost(params.get("download_url"))
                                    + " result=" + msg, getSessionUser(t), clientIp);
                    redirect(t, "/plugin-browser?msg=" + encodeForQuery(msg));
                } catch (Exception ex) {
                    plugin.getLogger().warning("Plugin browser install failed: " + ex);
                    redirect(t, "/plugin-browser?msg=" + encodeForQuery("Install failed: " + safeFailureMessage(ex)));
                }
                return;
            }

            if ("test_notification".equals(action)) {
                DiscordWebhookManager manager = Dash.getDiscordWebhookManager();
                int targets = manager == null ? 0 : manager.dispatchTest(
                        "Dash test notification from " + getSessionUser(t) + ". Delivery is working.");
                WebActionLogger.log("NOTIFICATION_TEST", "targets=" + targets + " by " + getSessionUser(t) + " from " + clientIp);
                String msg = targets == 0 ? "No Discord destination is configured."
                        : "Test notification queued for " + targets + " Discord destination" + (targets == 1 ? "." : "s.");
                redirect(t, "/notifications?msg=" + encodeForQuery(msg));
                return;
            }

            if ("save_notification_settings".equals(action)) {
                String notificationError = saveNotificationSettings(params);
                if (notificationError != null) {
                    redirect(t, "/notifications?msg=" + encodeForQuery(notificationError));
                    return;
                }
                WebActionLogger.log("NOTIFICATION_SETTINGS_SAVE", "by " + getSessionUser(t) + " from " + clientIp);
                redirect(t, "/notifications?msg=" + encodeForQuery("Notification and cloud backup settings saved."));
                return;
            }

            if ("doctor_delete_crash".equals(action) || "doctor_mark_reviewed".equals(action)) {
                String msg = DashDoctorPage.resolveCrashAction(
                        dash.Compat.serverRoot().toPath().toAbsolutePath().normalize(),
                        params.get("file"),
                        "doctor_delete_crash".equals(action));
                WebActionLogger.log("DASH_DOCTOR_ACTION", action + " file=" + params.get("file") + " from " + clientIp);
                redirect(t, "/maintenance?msg=" + encodeForQuery(msg));
                return;
            }

            if ("staff_ticket_create".equals(action) || "staff_note_create".equals(action)) {
                String msg = "staff_ticket_create".equals(action)
                        ? StaffPage.createDetailed(plugin.getDataFolder().toPath(), params.get("title"), params.get("body"),
                                params.get("priority"), params.get("target_player"), getSessionUser(t), params.get("category"))
                        : StaffPage.create(plugin.getDataFolder().toPath(), "note", params.get("title"), params.get("body"),
                                params.get("priority"), params.get("target_player"), getSessionUser(t));
                if ("staff_ticket_create".equals(action) && msg.toLowerCase(Locale.ROOT).contains("created")) {
                    notifyIngameTicket(getSessionUser(t), params.get("target_player"));
                }
                WebActionLogger.log("STAFF_WORKFLOW_CREATE", action + " by " + getSessionUser(t) + " from " + clientIp);
                redirect(t, "/staff?msg=" + encodeForQuery(msg));
                return;
            }

            if ("staff_report_link_create".equals(action)) {
                PublicReportLinks.CreatedLink link = PublicReportLinks.create(plugin.getDataFolder().toPath(),
                        getSessionUser(t), parseInt(params.get("lifetime_minutes"), 1440),
                        params.get("target_player"), params.get("category"));
                WebActionLogger.log("PUBLIC_REPORT_LINK_CREATE", "by=" + getSessionUser(t) + " from=" + clientIp);
                redirect(t, "/staff?view=links" + (link.success()
                        ? "&report_token=" + encodeForQuery(link.token())
                        : "&msg=" + encodeForQuery(link.reason() == null || link.reason().isBlank()
                                ? "Report link could not be created." : link.reason())));
                return;
            }

            if ("staff_report_link_revoke".equals(action)) {
                boolean revoked = PublicReportLinks.revoke(plugin.getDataFolder().toPath(), params.get("link_id"));
                WebActionLogger.log("PUBLIC_REPORT_LINK_REVOKE", "link=" + params.get("link_id") + " revoked=" + revoked
                        + " from=" + clientIp);
                redirect(t, "/staff?view=links&msg=" + encodeForQuery(revoked ? "Report link revoked." : "Report link not found."));
                return;
            }

            if ("staff_ticket_status".equals(action)) {
                String msg = StaffPage.updateStatus(plugin.getDataFolder().toPath(), params.get("ticket_id"), params.get("status"));
                WebActionLogger.log("STAFF_WORKFLOW_STATUS", "ticket=" + params.get("ticket_id") + " from " + clientIp);
                redirect(t, "/staff?msg=" + encodeForQuery(msg));
                return;
            }

            if ("staff_ticket_reply".equals(action)) {
                String msg = StaffPage.appendReply(plugin.getDataFolder().toPath(), params.get("ticket_id"),
                        getSessionUser(t), params.get("reply"), params.get("after_status"));
                WebActionLogger.log("STAFF_WORKFLOW_REPLY", "ticket=" + params.get("ticket_id") + " from " + clientIp);
                redirect(t, "/staff?msg=" + encodeForQuery(msg));
                return;
            }

            if ("staff_ticket_category".equals(action)) {
                String msg = StaffPage.setCategory(plugin.getDataFolder().toPath(), params.get("ticket_id"), params.get("category"));
                WebActionLogger.log("STAFF_WORKFLOW_CATEGORY", "ticket=" + params.get("ticket_id") + " from " + clientIp);
                redirect(t, "/staff?msg=" + encodeForQuery(msg));
                return;
            }

            if ("staff_ticket_delete".equals(action)) {
                String msg = StaffPage.delete(plugin.getDataFolder().toPath(), params.get("ticket_id"));
                WebActionLogger.log("STAFF_WORKFLOW_DELETE", "ticket=" + params.get("ticket_id") + " from " + clientIp);
                redirect(t, "/staff?msg=" + encodeForQuery(msg));
                return;
            }

            if ("backup_create".equals(action)) {
                dash.data.BackupManager manager = Dash.getBackupManager();
                if (manager == null) {
                    redirect(t, withActionMessage(redirectTo, "Backup service is unavailable."));
                    return;
                }
                try {
                    // The HTTP pool is small: wait a bounded time, the backup itself keeps running in the background.
                    dash.data.BackupManager.BackupResult result = manager.createBackupAsync().get(120, TimeUnit.SECONDS);
                    if (result.success()) {
                        WebActionLogger.logBackup("CREATE", result.fileName() + " from " + clientIp);
                        redirect(t, withActionMessage(redirectTo,
                                "Verified backup created: " + result.fileName() + "."));
                    } else {
                        // "&err=1" lets a client tell a failed backup from a finished one.
                        redirect(t, withActionMessage(redirectTo,
                                "Backup failed: " + (result.error() == null ? "Unknown error" : result.error())) + "&err=1");
                    }
                } catch (java.util.concurrent.TimeoutException ex) {
                    redirect(t, withActionMessage(redirectTo,
                            "Backup is still running. Refresh this page to see it when verification finishes."));
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    redirect(t, withActionMessage(redirectTo, "Backup was interrupted. Please retry.") + "&err=1");
                } catch (Exception ex) {
                    redirect(t, withActionMessage(redirectTo, "Backup failed safely.") + "&err=1");
                }
                return;
            }

            if ("backup_delete".equals(action)) {
                dash.data.BackupManager manager = Dash.getBackupManager();
                String backupName = params.get("name");
                boolean deleted = manager != null && backupName != null && manager.deleteBackup(backupName);
                if (deleted) {
                    WebActionLogger.logBackup("DELETE", backupName + " from " + clientIp);
                }
                redirect(t, withActionMessage(redirectTo,
                        deleted ? "Backup deleted." : "Backup was not found or could not be deleted."));
                return;
            }

            if ("restart".equals(action) && redirectToNeoDashRestartIfAvailable(t)) {
                return;
            }

            if ("command".equals(action)) {
                String commandText = params.get("cmd") == null ? "" : params.get("cmd").trim();
                while (commandText.startsWith("/")) {
                    commandText = commandText.substring(1).trim();
                }
                if (!commandText.isEmpty()) {
                    String commandProblem = dash.security.ConsoleCommandPolicy.problem(commandText);
                    if (commandProblem != null) {
                        redirect(t, withActionMessage(redirectTo, commandProblem));
                        return;
                    }
                    if (dash.security.ConsoleCommandPolicy.needsMainAdmin(commandText) && !auth.isMainAdmin(getSessionUser(t))) {
                        WebActionLogger.log("COMMAND_BLOCKED", "missing=main_admin command="
                                + dash.security.ConsoleCommandPolicy.maskForLog(commandText), getSessionUser(t), clientIp);
                        redirect(t, withActionMessage(redirectTo, dash.security.ConsoleCommandPolicy.MAIN_ADMIN_ONLY));
                        return;
                    }
                    // The console runs as the server console: commands that stop the server, change ops/permissions,
                    // ban or edit the whitelist need the matching right on top of "send commands".
                    String extraPermission = dash.security.ConsoleCommandPolicy.requiredExtraPermission(commandText);
                    if (extraPermission != null && !userHasWebPermission(getSessionUser(t), extraPermission)) {
                        WebActionLogger.log("COMMAND_BLOCKED", "missing=" + extraPermission + " command="
                                + dash.security.ConsoleCommandPolicy.maskForLog(commandText), getSessionUser(t), clientIp);
                        redirect(t, withActionMessage(redirectTo,
                                "This command needs the additional permission " + extraPermission + "."));
                        return;
                    }
                }
            }

            // Player-targeting actions: the name is used as an identifier (ban list, whitelist), so only real
            // player names are accepted. Without this an empty name ended up in banned-players.json.
            if (action != null && Set.of("kick", "ban", "unban", "freeze", "mute", "whitelist_add", "whitelist_remove",
                    "tp_to_coords", "give_item", "give_enderchest").contains(action)
                    && !dash.security.InputRules.isPlayerName(params.get("player"))) {
                redirect(t, withActionMessage(redirectTo, "Invalid player name."));
                return;
            }
            if ("tp_player_to_player".equals(action)
                    && (!dash.security.InputRules.isPlayerName(params.get("target"))
                    || !dash.security.InputRules.isPlayerName(params.get("destination")))) {
                redirect(t, withActionMessage(redirectTo, "Invalid player name."));
                return;
            }
            if ("delete_note".equals(action) && !String.valueOf(params.get("id")).matches("[0-9]{1,9}")) {
                redirect(t, withActionMessage(redirectTo, "Invalid note id."));
                return;
            }
            if ("plugin_disable".equals(action) && plugin.getName().equalsIgnoreCase(String.valueOf(params.get("plugin")))) {
                redirect(t, withActionMessage(redirectTo, "Dash cannot disable itself."));
                return;
            }

            final String actingUser = getSessionUser(t);
            // Set by the action body when something the operator asked for did not happen (offline player, bad item ...),
            // so the panel can say so instead of showing a success toast.
            final java.util.concurrent.atomic.AtomicReference<String> actionNote =
                    new java.util.concurrent.atomic.AtomicReference<>();
            CompletableFuture<Void> actionCompletion = new CompletableFuture<>();
            Bukkit.getScheduler().runTask(plugin, () -> {
                WebActionLogger.setActor(actingUser);
                try {
                    switch (action) {
                    case "command":
                        String cmd = params.get("cmd");
                        if (cmd != null) {
                            cmd = cmd.trim();
                            if (cmd.startsWith("/")) {
                                cmd = cmd.substring(1).trim();
                            }
                        }
                        if (cmd != null && !cmd.isEmpty()) {
                            ConsoleLogAppender.recordCommand(cmd);
                            actionNote.set(ServerActions.console(cmd));
                            WebActionLogger.logCommand(cmd, clientIp);
                        }
                        break;
                    case "restart":
                        WebActionLogger.log("RESTART", "Server restart initiated from " + clientIp);
                        Compat.restart();
                        break;
                    case "stop":
                        WebActionLogger.log("STOP", "Server stop initiated from " + clientIp);
                        actionNote.set(ServerActions.stop());
                        break;
                    case "kick":
                        Player kickTarget = Bukkit.getPlayerExact(params.get("player"));
                        if (kickTarget != null) {
                            Compat.kick(kickTarget, Component.text("Kicked by admin"));
                            WebActionLogger.logPlayerAction("KICK", params.get("player"), clientIp);
                        } else {
                            actionNote.set("Player is not online.");
                        }
                        break;
                    case "ban":
                        String banName = params.get("player");
                        String banProblem = ServerActions.ban(banName, "Banned by admin", null, "WebConsole");
                        if (banProblem != null) {
                            actionNote.set(banProblem);
                            break;
                        }
                        Player banTarget = Bukkit.getPlayerExact(banName);
                        if (banTarget != null)
                            Compat.kick(banTarget, Component.text("Banned by admin"));
                        WebActionLogger.logPlayerAction("BAN", banName, clientIp);
                        break;
                    case "unban":
                        String unbanName = params.get("player");
                        if (ServerActions.isBanned(unbanName)) {
                            String unbanProblem = ServerActions.pardon(unbanName);
                            if (unbanProblem == null) {
                                WebActionLogger.logPlayerAction("UNBAN", unbanName, clientIp);
                            } else {
                                actionNote.set(unbanProblem);
                            }
                        } else {
                            actionNote.set("That player is not banned.");
                        }
                        break;
                    case "freeze":
                        Player freezeTarget = Bukkit.getPlayerExact(params.get("player"));
                        if (freezeTarget != null) {
                            UUID uuid = freezeTarget.getUniqueId();
                            if (FreezeManager.toggleFreeze(uuid)) {
                                Compat.send(freezeTarget, 
                                        net.kyori.adventure.text.Component.text("§cYou have been frozen by an admin."));
                                WebActionLogger.logPlayerAction("FREEZE", params.get("player"), clientIp);
                            } else {
                                Compat.send(freezeTarget, net.kyori.adventure.text.Component
                                        .text("§aYou have been unfrozen by an admin."));
                                WebActionLogger.logPlayerAction("UNFREEZE", params.get("player"), clientIp);
                            }
                        } else {
                            actionNote.set("Player is not online.");
                        }
                        break;
                    case "tp_to_coords":
                        String coordsPlayer = params.get("player");
                        String xStr = params.get("x");
                        String yStr = params.get("y");
                        String zStr = params.get("z");
                        if (coordsPlayer != null && xStr != null && yStr != null && zStr != null) {
                            Player coordsTarget = Bukkit.getPlayerExact(coordsPlayer);
                            if (coordsTarget != null) {
                                try {
                                    double x = Double.parseDouble(xStr);
                                    double y = Double.parseDouble(yStr);
                                    double z = Double.parseDouble(zStr);
                                    // Out-of-range coordinates make the server throw while ticking the world (crash),
                                    // so only teleport inside the world border limits and the world height.
                                    World coordsWorld = coordsTarget.getWorld();
                                    if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                                            || Math.abs(x) > 29_999_984D || Math.abs(z) > 29_999_984D
                                            || y < coordsWorld.getMinHeight() || y > coordsWorld.getMaxHeight()) {
                                        WebActionLogger.logPlayerAction("TELEPORT_COORDS_REJECTED",
                                                coordsPlayer + " to " + xStr + "," + yStr + "," + zStr, clientIp);
                                        actionNote.set("Coordinates are outside the world limits.");
                                        break;
                                    }
                                    Worlds.teleport(coordsTarget, new Location(coordsWorld, x, y, z));
                                    WebActionLogger.logPlayerAction("TELEPORT_COORDS",
                                            coordsPlayer + " to " + x + "," + y + "," + z, clientIp);
                                } catch (NumberFormatException ignored) {
                                    actionNote.set("Coordinates must be numbers.");
                                }
                            } else {
                                actionNote.set("Player is not online.");
                            }
                        }
                        break;
                    case "tp_player_to_player":
                        String targetName = params.get("target");
                        String destName = params.get("destination");
                        if (targetName != null && destName != null) {
                            Player targetPlayer = Bukkit.getPlayerExact(targetName);
                            Player destPlayer = Bukkit.getPlayerExact(destName);
                            if (targetPlayer != null && destPlayer != null) {
                                Worlds.teleport(targetPlayer, destPlayer.getLocation());
                                WebActionLogger.logPlayerAction("TELEPORT_TO_PLAYER", targetName + " to " + destName,
                                        clientIp);
                            } else {
                                actionNote.set("Both players must be online.");
                            }
                        }
                        break;
                    case "gamerule": {
                        dash.gamerules.GameRuleCatalog.Change change = dash.gamerules.GameRuleCatalog.change(
                                dash.gamerules.PlatformGameRules.get(), params.get("world"), params.get("rule"), params.get("value"));
                        if (change.ok()) {
                            WebActionLogger.logSettingChange("gamerule", change.auditDetail(), clientIp);
                        } else {
                            actionNote.set(change.message());
                        }
                        break;
                    }
                    case "whitelist_add":
                        String addPlayer = params.get("player");
                        if (addPlayer != null) {
                            String addProblem = ServerActions.whitelist(addPlayer, true);
                            if (addProblem == null) {
                                WebActionLogger.logPlayerAction("WHITELIST_ADD", addPlayer, clientIp);
                            } else {
                                actionNote.set(addProblem);
                            }
                        }
                        break;
                    case "whitelist_remove":
                        String removePlayer = params.get("player");
                        if (removePlayer != null) {
                            String removeProblem = ServerActions.whitelist(removePlayer, false);
                            if (removeProblem == null) {
                                WebActionLogger.logPlayerAction("WHITELIST_REMOVE", removePlayer, clientIp);
                            } else {
                                actionNote.set(removeProblem);
                            }
                        }
                        break;
                    case "whitelist_toggle":
                        boolean newState = !ServerActions.whitelistOn();
                        String toggleProblem = ServerActions.whitelist(newState);
                        if (toggleProblem == null) {
                            WebActionLogger.logSettingChange("whitelist", String.valueOf(newState), clientIp);
                        } else {
                            actionNote.set(toggleProblem);
                        }
                        break;
                    case "plugin_enable":
                        String enablePlugin = params.get("plugin");
                        if (enablePlugin != null) {
                            Plugin p = Bukkit.getPluginManager().getPlugin(enablePlugin);
                            if (p != null) {
                                Bukkit.getPluginManager().enablePlugin(p);
                                WebActionLogger.logPluginAction("ENABLE", enablePlugin, clientIp);
                            } else {
                                actionNote.set("Plugin not found.");
                            }
                        }
                        break;
                    case "plugin_disable":
                        String disablePlugin = params.get("plugin");
                        if (disablePlugin != null) {
                            Plugin p = Bukkit.getPluginManager().getPlugin(disablePlugin);
                            if (p != null && p.equals(plugin)) {
                                actionNote.set("Dash cannot disable itself.");
                            } else if (p != null) {
                                Bukkit.getPluginManager().disablePlugin(p);
                                WebActionLogger.logPluginAction("DISABLE", disablePlugin, clientIp);
                            } else {
                                actionNote.set("Plugin not found.");
                            }
                        }
                        break;
                    case "chat":
                        String chatMsg = params.get("message");
                        String chatAs = params.get("as");
                        if (chatMsg != null && chatMsg.length() > 256) {
                            chatMsg = chatMsg.substring(0, 256);
                        }
                        if (chatMsg != null && !chatMsg.isEmpty()) {
                            String prefix = "as".equals(chatAs) ? "[ADMIN]" : "[SERVER]";
                            Compat.broadcast(Component.text(prefix + " " + chatMsg));
                            WebActionLogger.log("BROADCAST", prefix + " " + chatMsg + " from " + clientIp);
                        }
                        break;
                    case "mute":
                        WebActionLogger.logPlayerAction("MUTE", params.get("player"), clientIp);
                        break;
                    case "backup_schedule":
                        dash.data.BackupManager bms = Dash.getBackupManager();
                        String hours = params.get("hours");
                        if (bms != null && hours != null) {
                            try {
                                int interval = Integer.parseInt(hours);
                                if (!Set.of(0, 1, 6, 12, 24).contains(interval)) {
                                    break;
                                }
                                if (interval == 0) bms.stopSchedule();
                                else bms.startSchedule(interval);
                                WebActionLogger.logBackup("SCHEDULE", interval + " hours from " + clientIp);
                            } catch (NumberFormatException ignored) {
                            }
                        }
                        break;
                    case "datapack_toggle":
                        String dpName = params.get("name");
                        boolean dpEnable = Boolean.parseBoolean(params.get("enable"));
                        if (dpName != null) {
                            if (dash.pumpkin.Pumpkin.active()) {
                                actionNote.set("Dash cannot manage datapacks on Pumpkin.");
                                break;
                            }
                            dash.data.DatapackManager.toggleDatapack(dpName, dpEnable);
                            WebActionLogger.log("DATAPACK_TOGGLE", dpName + " = " + dpEnable + " from " + clientIp);
                        }
                        break;
                    case "datapack_delete":
                        String dpDelName = params.get("name");
                        if (dpDelName != null) {
                            dash.data.DatapackManager.deleteDatapack(dpDelName);
                            WebActionLogger.log("DATAPACK_DELETE", dpDelName + " from " + clientIp);
                        }
                        break;
                    case "set_motd":
                        String motd = params.get("motd");
                        if (motd != null) {
                            motd = motd.replace("\r\n", "\n").replace('\r', '\n');
                            // The MOTD has two lines; anything else is rejected instead of being cut silently.
                            if (motd.length() > 300 || motd.split("\n", -1).length > 2
                                    || motd.replace("\n", "").chars().anyMatch(Character::isISOControl)) {
                                actionNote.set("The MOTD can have two lines and up to 300 characters.");
                                break;
                            }
                            // Only the section sign works as a colour code in server.properties; "&a" would show up literally.
                            motd = motd.replaceAll("&([0-9a-fk-orA-FK-OR])", "§$1");
                            if (dash.pumpkin.Pumpkin.active()) {
                                String motdProblem = dash.pumpkin.Pumpkin.motd(motd);
                                if (motdProblem == null) {
                                    WebActionLogger.logSettingChange("motd", motd, clientIp);
                                } else {
                                    actionNote.set(motdProblem);
                                }
                                break;
                            }
                            try {
                                File serverProps = new File(dash.Compat.serverRoot(), "server.properties");
                                if (serverProps.exists()) {
                                    java.util.Properties props = new java.util.Properties();
                                    try (FileInputStream fis = new FileInputStream(serverProps)) {
                                        props.load(fis);
                                    }
                                    props.setProperty("motd", motd);
                                    try (FileOutputStream fos = new FileOutputStream(serverProps)) {
                                        props.store(fos, null);
                                    }
                                    WebActionLogger.logSettingChange("motd", motd, clientIp);
                                } else {
                                    actionNote.set("server.properties was not found.");
                                }
                            } catch (Exception ex) {
                                actionNote.set("server.properties could not be written.");
                            }
                        }
                        break;
                    case "spark_profile":
                        if (isSparkRuntimeAvailable()) {
                            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "spark profiler start --timeout 60");
                            WebActionLogger.log("SPARK_PROFILE", "Started from " + clientIp);
                        }
                        break;
                    case "add_note":
                        String noteUuid = params.get("uuid");
                        String noteText = params.get("note");
                        if (noteUuid != null && noteText != null) {
                            dash.data.PlayerDataManager pdm = Dash.getPlayerDataManager();
                            if (pdm != null) {
                                pdm.addNote(noteUuid, actingUser == null || actingUser.isBlank() ? "WebAdmin" : actingUser, noteText);
                                WebActionLogger.log("ADD_NOTE", "Player " + noteUuid + " from " + clientIp);
                            }
                        }
                        break;
                    case "delete_note":
                        String noteIdStr = params.get("id");
                        if (noteIdStr != null) {
                            dash.data.PlayerDataManager pdm2 = Dash.getPlayerDataManager();
                            if (pdm2 != null) {
                                pdm2.deleteNote(Integer.parseInt(noteIdStr.trim()));
                                WebActionLogger.log("DELETE_NOTE", "Note " + noteIdStr + " from " + clientIp);
                            }
                        }
                        break;
                    case "set_distance":
                        String viewDist = params.get("view");
                        String simDist = params.get("sim");
                        boolean supportsSimulationDistance = ServerSettingsPage
                                .supportsPaperExtras(ServerSettingsPage.detectServerType());
                        if (!distanceInRange(viewDist, 2, 32) || !distanceInRange(simDist, 2, 32)) {
                            WebActionLogger.log("SETTING_REJECTED", "distances view=" + viewDist + " sim=" + simDist
                                    + " ip=" + clientIp);
                            actionNote.set("View and simulation distance must be whole numbers from 2 to 32.");
                            break;
                        }
                        if ((viewDist != null && !viewDist.isBlank()) || (simDist != null && !simDist.isBlank())) {
                            if (dash.pumpkin.Pumpkin.active()) {
                                String distanceProblem = dash.pumpkin.Pumpkin.distances(
                                        viewDist == null || viewDist.isBlank() ? null : Integer.valueOf(viewDist.trim()),
                                        simDist == null || simDist.isBlank() ? null : Integer.valueOf(simDist.trim()));
                                if (distanceProblem == null) {
                                    WebActionLogger.logSettingChange("distances", "view=" + viewDist + ",sim=" + simDist, clientIp);
                                } else {
                                    actionNote.set(distanceProblem);
                                }
                                break;
                            }
                            try {
                                File propsFile = new File(dash.Compat.serverRoot(), "server.properties");
                                java.util.Properties props = new java.util.Properties();
                                try (java.io.FileInputStream fis = new java.io.FileInputStream(propsFile)) {
                                    props.load(fis);
                                }
                                if (viewDist != null && !viewDist.isBlank()) {
                                    props.setProperty("view-distance", viewDist);
                                }
                                if (supportsSimulationDistance && simDist != null && !simDist.isBlank()) {
                                    props.setProperty("simulation-distance", simDist);
                                }
                                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(propsFile)) {
                                    props.store(fos, null);
                                }
                                WebActionLogger.logSettingChange("distances",
                                        "view=" + (viewDist == null ? "-" : viewDist) + ",sim="
                                                + (simDist == null ? "-" : simDist),
                                        clientIp);
                            } catch (Exception ex) {
                                actionNote.set("server.properties could not be updated.");
                            }
                        }
                        break;
                    case "give_item":
                        String giveItemPlayer = params.get("player");
                        String giveItemMaterial = params.get("material");
                        String giveItemAmountStr = params.get("amount");
                        if (giveItemPlayer != null && giveItemMaterial != null) {
                            Player target = Bukkit.getPlayerExact(giveItemPlayer);
                            if (target != null) {
                                try {
                                    Material mat = Material.matchMaterial(giveItemMaterial.trim().toUpperCase(Locale.ROOT));
                                    int amount = giveItemAmountStr != null && !giveItemAmountStr.isBlank()
                                            ? Integer.parseInt(giveItemAmountStr.trim()) : 1;
                                    amount = Math.max(1, Math.min(amount, 64));
                                    if (mat != null && mat.isItem() && !mat.isAir()) {
                                        ItemStack item = new ItemStack(mat, amount);
                                        target.getInventory().addItem(item);
                                        WebActionLogger.log("GIVE_ITEM", amount + "x " + mat.name() + " to "
                                                + giveItemPlayer + " from " + clientIp);
                                    } else {
                                        actionNote.set("Unknown or unsupported item.");
                                    }
                                } catch (NumberFormatException ex) {
                                    actionNote.set("Amount must be a whole number.");
                                } catch (Exception ignored) {
                                    actionNote.set("The item could not be given.");
                                }
                            } else {
                                actionNote.set("Player is not online.");
                            }
                        }
                        break;
                    case "give_enderchest":
                        String giveECPlayer = params.get("player");
                        String giveECMaterial = params.get("material");
                        String giveECAmountStr = params.get("amount");
                        if (giveECPlayer != null && giveECMaterial != null) {
                            Player target = Bukkit.getPlayerExact(giveECPlayer);
                            if (target != null) {
                                try {
                                    Material mat = Material.matchMaterial(giveECMaterial.trim().toUpperCase(Locale.ROOT));
                                    int amount = giveECAmountStr != null && !giveECAmountStr.isBlank()
                                            ? Integer.parseInt(giveECAmountStr.trim()) : 1;
                                    amount = Math.max(1, Math.min(amount, 64));
                                    if (mat != null && mat.isItem() && !mat.isAir()) {
                                        ItemStack item = new ItemStack(mat, amount);
                                        target.getEnderChest().addItem(item);
                                        WebActionLogger.log("GIVE_ENDERCHEST", amount + "x " + mat.name() + " to "
                                                + giveECPlayer + " from " + clientIp);
                                    } else {
                                        actionNote.set("Unknown or unsupported item.");
                                    }
                                } catch (NumberFormatException ex) {
                                    actionNote.set("Amount must be a whole number.");
                                } catch (Exception ignored) {
                                    actionNote.set("The item could not be given.");
                                }
                            } else {
                                actionNote.set("Player is not online.");
                            }
                        }
                        break;
                    }
                } catch (Exception ex) {
                    plugin.getLogger().warning("Web action '" + action + "' failed: " + ex.getMessage());
                    actionCompletion.completeExceptionally(ex);
                } finally {
                    WebActionLogger.clearActor();
                    if (!actionCompletion.isDone()) {
                        actionCompletion.complete(null);
                    }
                }
            });

            try {
                actionCompletion.get(5, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                sendResponseWithStatus(t, 503, "Server action was interrupted. Please retry.");
                return;
            } catch (Exception ex) {
                plugin.getLogger().warning("Web action '" + action + "' did not complete in time.");
                sendResponseWithStatus(t, 500, "Server action failed or timed out.");
                return;
            }
            String note = actionNote.get();
            if (note != null) {
                redirect(t, withActionMessage(redirectTo, note));
                return;
            }
            redirect(t, redirectTo);
        }
    }

    private void ensureUpdaterConfigStructure() {
        try {
            boolean changed = false;
            if (plugin.getConfig().contains("github-repo")) {
                plugin.getConfig().set("github-repo", null);
                changed = true;
            }
            if (!(plugin.getConfig().get("updater") instanceof ConfigurationSection)) {
                plugin.getConfig().set("updater", null);
                changed = true;
            }

            String repo = plugin.getConfig().getString("updater.github-repo", "");
            if (!"Framepersecond/Dash".equalsIgnoreCase(repo == null ? "" : repo.trim())) {
                plugin.getConfig().set("updater.github-repo", "Framepersecond/Dash");
                changed = true;
            }

            if (changed) {
                plugin.saveConfig();
            }
        } catch (Exception ex) {
            plugin.getLogger().warning("Failed to normalize updater config structure: " + ex.getMessage());
        }
    }

    /**
     * Saves the plugin settings form. Every value is validated first and nothing is written unless all of them are
     * valid, so an error never leaves a half-applied configuration behind. Returns null on success, otherwise an
     * "Error: ..." sentence for the operator.
     */
    private String applyPluginSettings(Map<String, String> params, String clientIp, boolean mainAdmin) {
        try {
            String webPortStr = params.get("web_port");
            String serverIpVal = params.get("server_ip");
            String panelUrlVal = params.get("panel_url");
            String reportUrlVal = params.get("report_url");
            boolean sslEnabled = params.containsKey("ssl_enabled");
            String maxBackupsStr = params.get("max_backups");

            if (sslEnabled
                    && (serverIpVal == null || serverIpVal.trim().isBlank()
                    || panelUrlVal == null || panelUrlVal.trim().isBlank()
                    || reportUrlVal == null || reportUrlVal.trim().isBlank())) {
                return "Error: Server IP, Panel URL and Public Report URL are required when SSL is enabled";
            }

            Integer newPort = null;
            if (webPortStr != null) {
                newPort = dash.security.InputRules.parseIntInRange(webPortStr, 1, 65535);
                if (newPort == null) {
                    return "Error: Web port must be a number from 1 to 65535";
                }
                if (newPort == Bukkit.getPort()) {
                    return "Error: Web port must differ from the Minecraft server port";
                }
            }
            if (serverIpVal != null && !serverIpVal.trim().isEmpty()
                    && !dash.security.InputRules.isHostLike(serverIpVal.trim())) {
                return "Error: Server IP must be a host name or IP address";
            }
            String urlProblem = dash.security.InputRules.httpUrlProblem(panelUrlVal, false);
            if (urlProblem != null) {
                return "Error: Panel URL " + urlProblem;
            }
            urlProblem = dash.security.InputRules.httpUrlProblem(reportUrlVal, false);
            if (urlProblem != null) {
                return "Error: Public Report URL " + urlProblem;
            }
            Integer maxBackups = null;
            if (maxBackupsStr != null) {
                maxBackups = dash.security.InputRules.parseIntInRange(maxBackupsStr, 1, 100);
                if (maxBackups == null) {
                    return "Error: Max backups must be a number from 1 to 100";
                }
            }

            boolean bridgeEnabled = params.containsKey("bridge_enabled");
            String bridgeSecret = params.get("bridge_secret");
            String bridgeMasterUrl = params.get("bridge_master_url");
            String normalizedBridgeSecret = bridgeSecret == null ? "" : bridgeSecret.trim();
            if (!mainAdmin) {
                // Whoever knows the secret can sign in as anybody NeoDash may vouch for: nobody else changes this connection.
                String keptUrl = plugin.getConfig().getString("bridge.master_url", "");
                if (!normalizedBridgeSecret.isBlank() || (bridgeMasterUrl != null && !bridgeMasterUrl.trim().equals(keptUrl.trim()))) {
                    return "Error: Only the main admin can change the NeoDash connection";
                }
                bridgeEnabled = plugin.getConfig().getBoolean("bridge.enabled", true);
                bridgeMasterUrl = keptUrl;
            }
            if (!normalizedBridgeSecret.isBlank()
                    && (normalizedBridgeSecret.length() < 32 || "your-super-secret-key".equals(normalizedBridgeSecret)
                    || dash.security.InputRules.hasControlChars(normalizedBridgeSecret))) {
                return "Error: Bridge secret must contain at least 32 characters";
            }
            urlProblem = dash.security.InputRules.httpUrlProblem(bridgeMasterUrl, false);
            if (urlProblem != null) {
                return "Error: NeoDash URL " + urlProblem;
            }

            // Webhooks: an unchanged (masked) URL keeps the stored one; everything else must be a Discord webhook.
            DiscordWebhookManager whMgr = Dash.getDiscordWebhookManager();
            List<DiscordWebhookManager.WebhookEntry> stored = whMgr == null ? List.of() : whMgr.getWebhooks();
            List<Integer> webhookIndexes = params.keySet().stream()
                    .filter(k -> k.startsWith("wh_url_"))
                    .map(k -> k.substring("wh_url_".length()))
                    .map(idx -> {
                        try {
                            return Integer.parseInt(idx);
                        } catch (NumberFormatException ex) {
                            return null;
                        }
                    })
                    .filter(Objects::nonNull)
                    .sorted()
                    .toList();

            List<DiscordWebhookManager.WebhookEntry> webhookEntries = new ArrayList<>();
            for (Integer idx : webhookIndexes) {
                String whUrl = params.get("wh_url_" + idx);
                if (whUrl == null || whUrl.isBlank()) {
                    continue;
                }
                String effectiveUrl = whUrl.trim();
                for (DiscordWebhookManager.WebhookEntry existing : stored) {
                    if (effectiveUrl.equals(DiscordWebhookManager.maskUrl(existing.url()))) {
                        effectiveUrl = existing.url();
                        break;
                    }
                }
                if (!DiscordWebhookPolicy.isAllowed(effectiveUrl)) {
                    return "Error: Only Discord HTTPS webhook URLs are allowed";
                }
                List<String> events = new ArrayList<>();
                for (String evt : DiscordWebhookManager.ALL_EVENTS) {
                    if (params.containsKey("wh_evt_" + idx + "_" + evt)) {
                        events.add(evt);
                    }
                }
                webhookEntries.add(new DiscordWebhookManager.WebhookEntry(effectiveUrl, events));
            }

            // All input is valid: apply it in one go and save once.
            List<String> changed = new ArrayList<>();
            if (newPort != null && plugin.getConfig().getInt("port", 0) != newPort) {
                plugin.getConfig().set("port", newPort);
                changed.add("port");
            }
            if (serverIpVal != null && !serverIpVal.trim().equals(plugin.getConfig().getString("server-ip", ""))) {
                plugin.getConfig().set("server-ip", serverIpVal.trim());
                changed.add("server-ip");
            }
            if (sslEnabled != plugin.getConfig().getBoolean("ssl-enabled", false)) {
                plugin.getConfig().set("ssl-enabled", sslEnabled);
                changed.add("ssl-enabled");
            }
            if (panelUrlVal != null && !panelUrlVal.trim().equals(plugin.getConfig().getString("panel-url", ""))) {
                plugin.getConfig().set("panel-url", panelUrlVal.trim());
                changed.add("panel-url");
            }
            if (reportUrlVal != null && !reportUrlVal.trim().equals(plugin.getConfig().getString("report-url", ""))) {
                plugin.getConfig().set("report-url", reportUrlVal.trim());
                changed.add("report-url");
            }
            if (maxBackups != null && plugin.getConfig().getInt("backups.max-backups", 10) != maxBackups) {
                plugin.getConfig().set("backups.max-backups", maxBackups);
                changed.add("max-backups");
            }

            String existingSecret = plugin.getConfig().getString("bridge.secret", "");
            existingSecret = existingSecret == null ? "" : existingSecret.trim();
            // A blank secret field means "keep the current secret" (the page no longer sends the secret back).
            String finalSecret = normalizedBridgeSecret.isBlank() ? existingSecret : normalizedBridgeSecret;
            if (bridgeEnabled && finalSecret.isBlank()) {
                finalSecret = BridgeSecurity.generateSecret();
            }
            if (!finalSecret.equals(existingSecret)) {
                plugin.getConfig().set("bridge.secret", finalSecret);
                if (plugin.getConfig().contains("bridge-secret")) {
                    plugin.getConfig().set("bridge-secret", finalSecret);
                }
                changed.add("bridge-secret");
            }
            if (bridgeEnabled != plugin.getConfig().getBoolean("bridge.enabled", true)) {
                plugin.getConfig().set("bridge.enabled", bridgeEnabled);
                changed.add("bridge-enabled");
            }
            String newMasterUrl = bridgeMasterUrl == null ? "" : bridgeMasterUrl.trim();
            if (!newMasterUrl.equals(plugin.getConfig().getString("bridge.master_url", ""))) {
                plugin.getConfig().set("bridge.master_url", newMasterUrl);
                changed.add("bridge-master-url");
            }

            ensureUpdaterConfigStructure();
            plugin.saveConfig();

            if (whMgr != null) {
                whMgr.saveWebhooks(webhookEntries);
                if (stored.size() != webhookEntries.size()
                        || !stored.stream().map(DiscordWebhookManager.WebhookEntry::url).toList()
                                .equals(webhookEntries.stream().map(DiscordWebhookManager.WebhookEntry::url).toList())) {
                    changed.add("webhooks");
                }
            }

            // Field names only, never values: the audit log is readable by more people than the secrets are.
            WebActionLogger.logSettingChange("plugin_settings",
                    changed.isEmpty() ? "no changes" : "changed " + String.join(",", changed), clientIp);
            return null;
        } catch (Exception ex) {
            plugin.getLogger().warning("Failed to save plugin settings: " + ex.getMessage());
            return "Error: failed to save settings";
        }
    }

    private class SettingsApiHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!"POST".equalsIgnoreCase(t.getRequestMethod()) && !"PUT".equalsIgnoreCase(t.getRequestMethod())) {
                t.sendResponseHeaders(405, -1);
                t.close();
                return;
            }
            if (!ensurePermission(t, "dash.web.pluginsettings.write", true)) {
                return;
            }

            byte[] requestBody = readRequestBodyOrReject(t, 1024L * 1024L);
            if (requestBody == null) {
                return;
            }
            String body = new String(requestBody, StandardCharsets.UTF_8);
            Map<String, String> params = parseFormData(body);
            String error = applyPluginSettings(params, getClientIp(t), auth.isMainAdmin(getSessionUser(t)));

            t.getResponseHeaders().add("Content-Type", "application/json");
            if (error != null) {
                // Validation problems are the caller's fault (400); only an internal save failure is a 500.
                sendResponseWithStatus(t, error.startsWith("Error: failed") ? 500 : 400,
                        "{\"success\":false,\"error\":\"" + jsonEscape(error) + "\"}");
                return;
            }
            sendResponseWithStatus(t, 200, "{\"success\":true}");
        }
    }

    private String firstNonBlank(String... values) {
        if (values == null) {
            return "";
        }
        for (String value : values) {
            if (value != null && !value.trim().isBlank()) {
                return value.trim();
            }
        }
        return "";
    }

    private boolean isSparkRuntimeAvailable() {
        Plugin spark = Bukkit.getPluginManager().getPlugin("spark");
        if (spark != null && spark.isEnabled()) {
            return true;
        }
        try {
            Class.forName("me.lucko.spark.api.Spark");
            return true;
        } catch (Throwable ignored) {
        }
        try {
            Class.forName("me.lucko.spark.common.SparkPlatform");
            return true;
        } catch (Throwable ignored) {
        }
        Path latestLog = dash.Compat.serverRoot().toPath().resolve("logs").resolve("latest.log");
        if (!Files.isRegularFile(latestLog)) {
            return false;
        }
        try {
            List<String> lines = Files.readAllLines(latestLog, StandardCharsets.UTF_8);
            int start = Math.max(0, lines.size() - 160);
            for (int i = start; i < lines.size(); i++) {
                String lower = lines.get(i) == null ? "" : lines.get(i).toLowerCase(Locale.ROOT);
                if (lower.contains("bundles the spark profiler") || lower.contains("[spark]")) {
                    return true;
                }
            }
        } catch (IOException ignored) {
        }
        return false;
    }

    private boolean userHasWebPermission(String username, String permission) {
        if (username == null || username.isBlank() || permission == null || permission.isBlank()) return false;
        if (dash.mfa.TwoFactorModule.PERMISSION.equals(permission)) {
            // Everybody manages their own second factor.
            return auth.getUsers().containsKey(username) || auth.isMainAdmin(username);
        }
        if (auth.userHasPermission(username, permission)
                || intelligenceManager.hasTemporaryGrant(username, permission)) return true;
        if ("dash.web.intelligence.read".equals(permission)) {
            return auth.userHasPermission(username, "dash.web.stats.read")
                    || auth.userHasPermission(username, "dash.web.settings.read");
        }
        if ("dash.web.intelligence.write".equals(permission)) {
            return auth.userHasPermission(username, "dash.web.settings.write");
        }
        return false;
    }

    private Set<String> effectiveUiPermissions(String username) {
        Set<String> permissions = new LinkedHashSet<>(auth.getEffectivePermissions(username));
        if (auth.getUsers().containsKey(username) || auth.isMainAdmin(username)) {
            permissions.add(dash.mfa.TwoFactorModule.PERMISSION);
        }
        if (auth.userHasPermission(username, "dash.web.stats.read")
                || auth.userHasPermission(username, "dash.web.settings.read")) {
            permissions.add("dash.web.intelligence.read");
        }
        if (auth.userHasPermission(username, "dash.web.settings.write")) {
            permissions.add("dash.web.intelligence.write");
        }
        intelligenceManager.temporaryGrants(true).stream()
                .filter(grant -> grant.username().equalsIgnoreCase(username))
                .map(IntelligenceManager.TemporaryGrant::permission)
                .forEach(permissions::add);
        return Set.copyOf(permissions);
    }

    private IntelligencePage.RuntimeMetrics intelligenceRuntimeMetrics() {
        StatsCollector collector = Dash.getStatsCollector();
        StatsCollector.StatsSample latest = collector == null ? null : collector.getLatest();
        return new IntelligencePage.RuntimeMetrics(
                server != null,
                latest == null ? 20.0d : latest.tps,
                latest == null ? 0.0d : latest.mspt,
                latest == null ? 0L : latest.ramUsed,
                Bukkit.getOnlinePlayers().size());
    }

    private boolean redirectToNeoDashRestartIfAvailable(HttpExchange t) throws IOException {
        SessionInfo session = resolveSession(t);
        if (session == null) {
            return false;
        }
        if (dash.restart.NeoDashRestart.managed()) {
            return false; // NeoDash brings the server back by itself, no detour over its confirmation page
        }
        String restartUrl = plugin.getConfig().getString("bridge.restart_url", "").trim();
        String lower = restartUrl.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return false;
        }
        if ("dash-mutation".equalsIgnoreCase(String.valueOf(t.getRequestHeaders().getFirst("X-Requested-With")))) {
            // fetch() cannot follow a cross-origin redirect (no CORS on the NeoDash page): tell the page to navigate itself.
            t.getResponseHeaders().set("X-Dash-Navigate", restartUrl);
            t.getResponseHeaders().set("Cache-Control", "no-store");
            sendResponseWithStatus(t, 200, "Continue at the linked NeoDash to confirm the restart.");
            return true;
        }
        redirect(t, restartUrl);
        return true;
    }

    private boolean isSetupTelemetryBypass(HttpExchange t) {
        if (!auth.isSetupRequired() || !"GET".equalsIgnoreCase(t.getRequestMethod())) {
            return false;
        }
        String path = t.getRequestURI().getPath();
        return "/api/stats".equals(path) || "/api/ping".equals(path);
    }

    /** Permission of an action: module actions first (the registry rejects names the core owns), then the core table. */
    private String requiredPermissionForAction(String action) {
        String modulePermission = features.permissionForAction(action);
        return modulePermission != null ? modulePermission : corePermissionForAction(action);
    }

    /** True for names the core panel owns; a module may not declare them (checked by the registry at start). */
    private boolean isCoreAction(String action) {
        return corePermissionForAction(action) != null || usesSeparateActionAuthorization(action);
    }

    private String corePermissionForAction(String action) {
        if (action == null) {
            return null;
        }
        if (AutopilotApi.isAutopilotAction(action)) {
            // Mode and settings are further limited to the main admin in the action handler.
            return AutopilotApi.requiredPermission(action);
        }
        if (action.startsWith("intel_")) {
            return "dash.web.intelligence.write";
        }
        return switch (action) {
            case "command" -> "dash.web.console.command";
            case "restart", "stop" -> "dash.web.server.control";
            case "kick" -> "dash.web.players.kick";
            case "ban", "unban" -> "dash.web.players.ban";
            case "freeze", "tp_to_coords", "tp_player_to_player" -> "dash.web.players.moderate";
            case "gamerule", "set_motd", "set_distance" -> null;
            case "whitelist_add", "whitelist_remove", "whitelist_toggle" -> "dash.web.whitelist.manage";
            case "plugin_enable", "plugin_disable" -> "dash.web.plugins.manage";
            case "plugin_delete", "plugin_browser_install" -> "dash.web.plugins.manage";
            case "chat" -> "dash.web.chat.send";
            case "mute" -> "dash.web.players.moderate";
            case "backup_create" -> "dash.web.backups.create";
            case "backup_delete" -> "dash.web.backups.delete";
            case "backup_schedule" -> "dash.web.backups.schedule";
            case "datapack_toggle", "datapack_delete" -> "dash.web.datapacks.write";
            case "spark_profile" -> "dash.web.tools.spark";
            case "add_note", "delete_note" -> "dash.web.players.notes";
            case "give_item", "give_enderchest" -> "dash.web.players.inventory.write";
            case "invite_generate", "user_set_role", "user_make_main_admin", "user_delete", "role_create",
                    "role_permissions_save", "role_set_value", "role_delete", "bridge_user_allow",
                    "bridge_user_deny" -> "dash.web.users.manage";
            case "registration_approve", "registration_deny" -> "dash.web.users.manage";
            case "file_delete", "file_rename" -> "dash.web.files.write";
            case "owner_2fa_regen" -> "dash.web.settings.write";
            case "save_feature_settings", "apply_page_setup" -> "dash.web.settings.write";
            case "save_plugin_settings" -> "dash.web.pluginsettings.write";
            case "save_notification_settings", "test_notification" -> "dash.web.pluginsettings.write";
            case "doctor_delete_crash", "doctor_mark_reviewed" -> "dash.web.settings.write";
            case "staff_ticket_create" -> null;
            case "staff_note_create", "staff_ticket_status", "staff_ticket_category", "staff_ticket_reply", "staff_ticket_delete", "staff_report_link_create",
                    "staff_report_link_revoke" -> "dash.web.players.moderate";
            case "task_add", "task_toggle", "task_delete" -> "dash.web.tasks.write";
            case "operations_plan_create", "operations_plan_prepare", "operations_plan_status",
                    "operations_incident_create", "operations_incident_close",
                    "operations_handover_create", "operations_handover_ack",
                    "operations_drift_baseline", "operations_restore_drill",
                    "operations_alert_ack", "operations_capacity_sample",
                    "operations_recipe_create", "operations_recipe_toggle" -> "dash.web.settings.write";
            default -> null;
        };
    }

    private boolean shouldApplyGuardrails(String action) {
        return action != null && !action.isBlank()
                && !action.startsWith("intel_guardrail_")
                && !action.startsWith("intel_approval_");
    }

    private boolean sendGuardrailChallengeIfNeeded(HttpExchange exchange,
                                                    IntelligenceManager.GuardDecision decision,
                                                    Map<String, String> params) throws IOException {
        String reason = params.get("reason");
        if (reason != null && !reason.isBlank()) {
            return false;
        }
        String message = decision.message() == null ? "" : decision.message();
        if (!message.toLowerCase(Locale.ROOT).contains("reason is required")) {
            return false;
        }

        exchange.getResponseHeaders().set("X-Dash-Reason-Required", "1");
        String requestedWith = exchange.getRequestHeaders().getFirst("X-Requested-With");
        if (requestedWith != null && requestedWith.toLowerCase(Locale.ROOT).endsWith("-mutation")) {
            exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
            sendResponseWithStatus(exchange, 428, message);
        } else {
            sendResponseWithStatus(exchange, 428, GuardrailChallengePage.render(message, params));
        }
        return true;
    }

    /** The panel services the feature module gate needs; every method delegates to the helper the pages already use. */
    private final class FeatureServices implements FeatureHttp.Services {
        @Override
        public String sessionUser(HttpExchange exchange) {
            return getSessionUser(exchange);
        }

        @Override
        public boolean sameOriginMutation(HttpExchange exchange) {
            return HttpSecurity.isSameOriginMutation(exchange, configuredPublicPanelUrl());
        }

        @Override
        public String clientIp(HttpExchange exchange) {
            return getClientIp(exchange);
        }

        @Override
        public void send(HttpExchange exchange, int status, String body) throws IOException {
            sendResponseWithStatus(exchange, status, body);
        }

        @Override
        public void sendBytes(HttpExchange exchange, int status, byte[] body, String contentType) throws IOException {
            HttpSecurity.applyResponseHeaders(exchange, configuredHttps());
            exchange.getResponseHeaders().set("Content-Type", contentType);
            exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            if (exchange.getResponseHeaders().getFirst("Cache-Control") == null) {
                exchange.getResponseHeaders().set("Cache-Control", "no-store");
            }
            exchange.sendResponseHeaders(status, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body, 0, body.length);
                os.flush();
            }
        }

        @Override
        public void redirect(HttpExchange exchange, String location) throws IOException {
            AdminWebServer.this.redirect(exchange, location);
        }

        @Override
        public String withMessage(String returnTarget, String message) {
            return withActionMessage(returnTarget, message);
        }

        @Override
        public String language(HttpExchange exchange, String user) {
            return dash.web.I18n.resolve(auth.getUserLanguage(user), exchange.getRequestHeaders().getFirst("Cookie"),
                    exchange.getRequestHeaders().getFirst("Accept-Language"));
        }

        @Override
        public String renderPage(HttpExchange exchange, String user, String title, String crumb, String path, String bodyHtml) {
            // Same thread-local context as PageHandler; cleared again so nothing leaks to the next pooled request.
            try {
                HtmlTemplate.setUiPermissions(effectiveUiPermissions(user));
                HtmlTemplate.setUiUser(user);
                WebAuth.UserInfo info = auth.getUsers().get(user);
                HtmlTemplate.setBridgeContext(info != null && info.bridgeUser() || sessionFromNeoDash(exchange), plugin.getConfig().getString("bridge.master_url", ""));
                HtmlTemplate.setUiLanguagePreference(auth.getUserLanguage(user));
                HtmlTemplate.setUiLanguage(dash.web.I18n.resolve(auth.getUserLanguage(user),
                        exchange.getRequestHeaders().getFirst("Cookie"), exchange.getRequestHeaders().getFirst("Accept-Language")));
                return HtmlTemplate.page(title, path, bodyHtml,
                        new HtmlTemplate.Header(HtmlTemplate.routeFor(path), title, crumb, null));
            } finally {
                HtmlTemplate.clearUiPermissions();
                HtmlTemplate.clearBridgeContext();
                HtmlTemplate.clearUiLanguage();
                HtmlTemplate.clearUiUser();
            }
        }

        @Override
        public void loginPage(HttpExchange exchange) throws IOException {
            serveLogin(exchange);
        }

        @Override
        public void publicEnter(HttpExchange exchange) {
            HtmlTemplate.setUiLanguage(dash.web.I18n.resolve(null, exchange.getRequestHeaders().getFirst("Cookie"),
                    exchange.getRequestHeaders().getFirst("Accept-Language")));
        }

        @Override
        public void publicExit() {
            HtmlTemplate.clearUiLanguage();
        }

        @Override
        public boolean publicAsset(HttpExchange exchange) throws IOException {
            String path = exchange.getRequestURI().getPath();
            if (path.equals(BundledMotion.SCRIPT_PATH)) {
                serveBundledMotionScript(exchange);
            } else if (path.equals(BundledMotion.STYLE_PATH)) {
                serveBundledMotionStyle(exchange);
            } else if (path.equals(BundledM3.STYLE_PATH)) {
                serveBundledAsset(exchange, BundledM3.style(), "text/css; charset=utf-8", "Design stylesheet unavailable");
            } else if (path.equals(BundledM3.ELEMENTS_PATH)) {
                serveBundledAsset(exchange, BundledM3.elements(), "text/javascript; charset=utf-8", "Design elements unavailable");
            } else if (path.equals(BundledM3.RUNTIME_PATH)) {
                serveBundledAsset(exchange, BundledM3.runtime(), "text/javascript; charset=utf-8", "Design runtime unavailable");
            } else if (path.equals(dash.web.I18n.runtimePath())) {
                serveBundledAsset(exchange, dash.web.I18n.runtime(), "text/javascript; charset=utf-8", "Language runtime unavailable");
            } else if (path.startsWith(dash.web.I18n.ASSET_PREFIX)) {
                serveBundledAsset(exchange, dash.web.I18n.dictionaryForPath(path), "text/javascript; charset=utf-8", "Language pack unavailable");
            } else if (BundledPublic.isAsset(path)) {
                serveBundledAsset(exchange, BundledPublic.bytes(path), BundledPublic.contentType(path), "Page asset unavailable");
            } else {
                return false;
            }
            return true;
        }

        @Override
        public boolean guardrailChallenge(HttpExchange exchange, String message, Map<String, String> params) throws IOException {
            return sendGuardrailChallengeIfNeeded(exchange, new IntelligenceManager.GuardDecision(false, message, ""), params);
        }

        @Override
        public String sessionId(HttpExchange exchange) {
            SessionInfo session = resolveSessionRaw(exchange);
            return session == null ? "" : session.id;
        }
    }

    /** {@code GET /api/autopilot}: status, diagnosis, approvals and journal; per-user data, never cached. */
    private class AutopilotApiHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            t.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            t.getResponseHeaders().set("Cache-Control", "no-store");
            if (!"GET".equalsIgnoreCase(t.getRequestMethod())) {
                t.getResponseHeaders().set("Allow", "GET");
                sendResponseWithStatus(t, 405, AutopilotApi.unavailableJson("Use GET."));
                return;
            }
            // The NeoDash fleet bridge reads this with the bridge secret as bearer: read-only and only the card view.
            String bearer = t.getRequestHeaders().getFirst("Authorization");
            boolean bridgeCall = bearer != null && !bearer.isBlank();
            if (bridgeCall && !isBridgeBearerAuthorized(t)) {
                sendResponseWithStatus(t, 401, AutopilotApi.unavailableJson("Unauthorized"));
                return;
            }
            if (!bridgeCall && !ensurePermission(t, AutopilotApi.READ_PERMISSION, true)) {
                return;
            }
            AutopilotHost host = autopilot;
            if (host == null) {
                sendResponseWithStatus(t, 503, AutopilotApi.unavailableJson("Autopilot is not running on this server."));
                return;
            }
            if (bridgeCall) {
                sendResponse(t, AutopilotApi.bridgeJson(host.engine(), host.redactionList(), System.currentTimeMillis()));
                return;
            }
            String user = getSessionUser(t);
            String query = t.getRequestURI().getRawQuery();
            if ("1".equals(getQueryParam(query, "export"))) {
                t.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"autopilot-statistics.json\"");
                sendResponse(t, AutopilotExtras.exportJson(host.engine(), System.currentTimeMillis()));
                return;
            }
            String view = AutopilotApi.viewFor(getQueryParam(query, "brief"), getQueryParam(query, "view"));
            AutopilotApi.Viewer viewer = new AutopilotApi.Viewer(
                    userHasWebPermission(user, AutopilotApi.WRITE_PERMISSION), auth.isMainAdmin(user));
            sendResponse(t, AutopilotApi.statusJson(host.engine(), viewer, view, host.redactionList(),
                    System.currentTimeMillis()));
        }
    }

    /** Answers an Autopilot action: JSON for the page script, a redirect with a message for a plain form post. */
    private void respondAutopilot(HttpExchange t, String redirectTo, boolean ok, String message) throws IOException {
        if ("dash-mutation".equals(t.getRequestHeaders().getFirst("X-Requested-With"))) {
            t.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            sendResponse(t, "{\"ok\":" + ok + ",\"message\":" + M3.json(message == null ? "" : message) + "}");
            return;
        }
        redirect(t, withActionMessage(redirectTo, message));
    }

    private void handleAutopilotAction(HttpExchange t, Map<String, String> params, String actor, String clientIp,
            String redirectTo) throws IOException {
        String action = params.getOrDefault("action", "");
        AutopilotHost host = autopilot;
        if (host == null) {
            respondAutopilot(t, redirectTo, false, "Autopilot is not running on this server.");
            return;
        }
        AutopilotEngine engine = host.engine();
        String reason = params.get("reason") == null ? "" : params.get("reason").trim();
        String message;
        boolean ok = true;
        try {
            switch (action) {
                case AutopilotApi.ACTION_MODE -> {
                    AutopilotModels.Mode mode = AutopilotApi.parseMode(params.get("mode"));
                    if (mode == null) {
                        ok = false;
                        message = "Unknown Autopilot mode.";
                    } else {
                        AutopilotModels.Mode before = engine.settings().mode();
                        host.applyConfig(Map.of(AutopilotModels.Settings.KEY_MODE, mode.name()), actor);
                        WebActionLogger.log("AUTOPILOT_MODE", "from=" + before + " to=" + mode, actor, clientIp);
                        message = mode == AutopilotModels.Mode.OFF
                                ? "Autopilot is off. Queued actions were cancelled."
                                : "Autopilot mode is now " + mode.name().charAt(0) + mode.name().substring(1).toLowerCase(Locale.ROOT) + ".";
                    }
                }
                case AutopilotApi.ACTION_CONFIG -> {
                    AutopilotApi.ConfigChange change = AutopilotApi.parseConfig(params);
                    if (!change.ok()) {
                        ok = false;
                        message = change.error();
                    } else {
                        host.applyConfig(change.values(), actor);
                        WebActionLogger.log("AUTOPILOT_CONFIG", "values=" + change.values(), actor, clientIp);
                        message = "Autopilot settings saved.";
                    }
                }
                case AutopilotApi.ACTION_RUN_NOW -> message = host.runNow(actor);
                case AutopilotApi.ACTION_RULE_SAVE, AutopilotApi.ACTION_RULE_DELETE, AutopilotApi.ACTION_RULE_TOGGLE,
                        AutopilotApi.ACTION_RULE_TEST, AutopilotApi.ACTION_UNSNOOZE -> {
                    AutopilotExtras.Result extra = AutopilotExtras.run(engine, action, params, actor, auth.isMainAdmin(actor),
                            host.redactionList());
                    ok = extra.ok();
                    message = extra.message();
                    if (ok && AutopilotApi.ACTION_UNSNOOZE.equals(action)) {
                        message = message + " " + host.runNow(actor);
                    }
                    if (extra.json() != null && "dash-mutation".equals(t.getRequestHeaders().getFirst("X-Requested-With"))) {
                        t.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                        WebActionLogger.log("INTELLIGENCE", "action=" + action + " actor=" + actor + " ip=" + clientIp + " ok=" + ok,
                                actor, clientIp);
                        sendResponse(t, extra.json());
                        return;
                    }
                }
                default -> {
                    String id = params.get("journal_id") == null ? "" : params.get("journal_id").trim();
                    if (!id.matches("[A-Za-z0-9_-]{1,64}")) {
                        respondAutopilot(t, redirectTo, false, "Unknown journal entry.");
                        return;
                    }
                    java.util.Optional<AutopilotModels.JournalEntry> entry = engine.entry(id);
                    String rights = AutopilotApi.rightsProblem(action, entry.orElse(null),
                            userHasWebPermission(actor, "dash.web.files.write"),
                            userHasWebPermission(actor, "dash.web.plugins.manage"),
                            userHasWebPermission(actor, "dash.web.server.control"), !reason.isEmpty());
                    if (rights != null) {
                        if (AutopilotApi.REASON_REQUIRED.equals(rights) && sendGuardrailChallengeIfNeeded(t,
                                new IntelligenceManager.GuardDecision(false, rights, ""), params)) {
                            return;
                        }
                        WebActionLogger.log("INTELLIGENCE_BLOCKED", "action=" + action + " reason=" + rights, actor, clientIp);
                        respondAutopilot(t, redirectTo, false, rights);
                        return;
                    }
                    AutopilotModels.ActionResult result = switch (action) {
                        case AutopilotApi.ACTION_APPROVE -> engine.approve(id, actor);
                        case AutopilotApi.ACTION_REJECT -> engine.reject(id, actor, params.get("snooze"));
                        default -> engine.undo(id, actor);
                    };
                    ok = result.ok();
                    message = result.message();
                }
            }
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("Autopilot action failed safely: " + ex.getMessage());
            ok = false;
            message = "Autopilot action failed safely: " + (ex.getMessage() == null ? "internal error" : ex.getMessage());
        }
        WebActionLogger.log("INTELLIGENCE", "action=" + action + " actor=" + actor + " ip=" + clientIp + " ok=" + ok
                + (reason.isEmpty() ? "" : " reason=" + reason), actor, clientIp);
        respondAutopilot(t, redirectTo, ok, message);
    }

    private void handleIntelligenceAction(HttpExchange t, Map<String, String> params, String actor, String clientIp)
            throws IOException {
        String action = params.getOrDefault("action", "");
        String message;
        String rightsProblem = intelligenceRightsProblem(action, actor, params);
        if (rightsProblem != null) {
            WebActionLogger.log("INTELLIGENCE_BLOCKED", "action=" + action + " reason=" + rightsProblem, actor, clientIp);
            redirect(t, intelligenceRedirect(action, rightsProblem));
            return;
        }
        if (action.equals("intel_guardrail_save") || action.equals("intel_guardrail_delete")) {
            WebActionLogger.log("GUARDRAIL_CHANGE", "action=" + action + " pattern=" + params.get("action_pattern")
                    + " id=" + params.get("guardrail_id") + " max_players=" + params.get("max_players")
                    + " dual_control=" + isChecked(params, "dual_control") + " require_reason="
                    + isChecked(params, "require_reason") + " require_backup=" + isChecked(params, "require_backup"),
                    actor, clientIp);
        }
        try {
            switch (action) {
                case "intel_shadow_start" -> message = intelligenceManager.startShadowBootLab(
                        command -> CompletableFuture.runAsync(command), actor);
                case "intel_state_capture" -> message = intelligenceManager.captureState(params.get("label"), actor);
                case "intel_state_restore" -> message = intelligenceManager.restoreState(params.get("snapshot_id"), actor);
                case "intel_performance_sample" -> {
                    IntelligencePage.RuntimeMetrics live = intelligenceRuntimeMetrics();
                    message = intelligenceManager.recordPerformance(live.tps(), live.mspt(), live.memoryMb(),
                            live.players(), params.get("label"));
                }
                case "intel_safe_quarantine" -> message = intelligenceManager.quarantineArtifact(params.get("artifact"), actor);
                case "intel_safe_restore" -> message = intelligenceManager.restoreQuarantinedArtifact(params.get("quarantine_id"));
                case "intel_backup_restore" -> message = intelligenceManager.restoreBackupEntry(
                        params.get("backup"), params.get("entry"), actor);
                case "intel_guardrail_save" -> message = intelligenceManager.saveGuardrail(
                        params.get("action_pattern"),
                        parseInt(params.get("max_players"), -1),
                        isChecked(params, "require_backup"),
                        parseInt(params.get("quiet_start"), -1),
                        parseInt(params.get("quiet_end"), -1),
                        isChecked(params, "require_reason"),
                        isChecked(params, "dual_control"));
                case "intel_guardrail_delete" -> message = intelligenceManager.deleteGuardrail(params.get("guardrail_id"));
                case "intel_support_create" -> message = intelligenceManager.createSupportCase(
                        params.get("type"), params.get("player"), params.get("subject"), params.get("message"), actor);
                case "intel_support_update" -> message = intelligenceManager.updateSupportCase(
                        params.get("case_id"), params.get("status"), params.get("owner"));
                case "intel_support_reply" -> message = intelligenceManager.addSupportReply(
                        params.get("case_id"), actor, params.get("message"), isChecked(params, "public_reply"));
                case "intel_jit_grant" -> {
                    String grantProblem = auth.validateTemporaryGrant(actor, params.get("username"), params.get("permission"));
                    message = grantProblem != null ? grantProblem : intelligenceManager.grantTemporaryAccess(
                            params.get("username"), params.get("permission"), parseInt(params.get("minutes"), 0), actor);
                    WebActionLogger.log("JIT_GRANT", "target=" + params.get("username") + " permission="
                            + params.get("permission") + " minutes=" + params.get("minutes") + " allowed="
                            + (grantProblem == null), actor, clientIp);
                }
                case "intel_jit_revoke" -> message = intelligenceManager.revokeTemporaryAccess(params.get("grant_id"), actor);
                case "intel_approval_decide" -> {
                    String decision = params.getOrDefault("decision", "");
                    message = Set.of("approve", "reject").contains(decision)
                            ? intelligenceManager.decideApproval(params.get("approval_id"), actor,
                                    "approve".equals(decision))
                            : "Unsupported approval decision.";
                }
                case "intel_retention_save" -> message = intelligenceManager.saveRetentionPolicy(
                        parseInt(params.get("log_days"), 0),
                        parseInt(params.get("backup_days"), 0),
                        parseInt(params.get("crash_days"), 0),
                        parseInt(params.get("keep_min_backups"), 0), actor);
                case "intel_retention_apply" -> message = intelligenceManager.applyRetention(actor);
                case "intel_config_update" -> message = intelligenceManager.updateConfigScalar(
                        params.get("path"), params.get("key"), params.get("value"), actor);
                case "intel_service_sample" -> {
                    IntelligencePage.RuntimeMetrics live = intelligenceRuntimeMetrics();
                    message = intelligenceManager.recordServiceSample(live.online(), live.tps(), live.mspt());
                }
                case "intel_war_create" -> message = intelligenceManager.createWarRoom(
                        params.get("title"), params.get("severity"), params.get("summary"), actor);
                case "intel_war_update" -> message = intelligenceManager.addWarRoomUpdate(
                        params.get("room_id"), actor, params.get("message"), params.get("kind"),
                        isChecked(params, "publish"));
                case "intel_war_close" -> message = intelligenceManager.closeWarRoom(
                        params.get("room_id"), actor, params.get("resolution"), isChecked(params, "publish"));
                case "intel_status_update" -> message = intelligenceManager.updateStatusComponent(
                        params.get("component"), params.get("status"), params.get("message"), actor);
                case "intel_status_notice" -> message = intelligenceManager.postStatusNotice(
                        params.get("status"), params.get("title"), params.get("message"), isChecked(params, "apply_overall"), actor);
                case "intel_status_notice_delete" -> message = intelligenceManager.deleteStatusNotice(params.get("notice_id"));
                case "intel_status_override" -> message = intelligenceManager.setStatusOverride(
                        params.get("status"), params.get("message"), actor);
                case "intel_status_component_delete" -> message = intelligenceManager.deleteStatusComponent(params.get("component"));
                case "intel_status_unpublish" -> message = intelligenceManager.unpublishIncident(params.get("room_id"));
                default -> message = "Unsupported intelligence action.";
            }
        } catch (Exception ex) {
            plugin.getLogger().warning("Intelligence action failed safely: " + ex.getMessage());
            message = "Intelligence action failed safely: "
                    + (ex.getMessage() == null ? "internal error" : ex.getMessage());
        }
        WebActionLogger.log("INTELLIGENCE", "action=" + action + " actor=" + actor + " ip=" + clientIp
                + (params.get("reason") == null || params.get("reason").isBlank() ? "" : " reason=" + params.get("reason")));
        redirect(t, intelligenceRedirect(action, message));
    }

    /**
     * Intelligence actions that write files or move plugin jars need the matching file/plugin right as well: the
     * "intelligence.write" right alone (implied by settings.write) must not be a way to replace code on the server.
     * Restores and retention cleanup also need a reason, enforced here and not only in the browser form.
     */
    private String intelligenceRightsProblem(String action, String actor, Map<String, String> params) {
        boolean files = userHasWebPermission(actor, "dash.web.files.write");
        boolean plugins = userHasWebPermission(actor, "dash.web.plugins.manage");
        boolean reason = params.get("reason") != null && !params.get("reason").isBlank();
        switch (action) {
            case "intel_state_restore":
                if (!files || !plugins) {
                    return "Restoring a snapshot can replace plugin jars: it needs the file write and plugin manage rights.";
                }
                return reason ? null : "A reason is required for this action.";
            case "intel_backup_restore":
                String entry = params.get("entry") == null ? "" : params.get("entry");
                boolean code = dash.security.FileUploadPolicy.bareName(entry).endsWith(".jar")
                        || dash.security.FileUploadPolicy.isScriptOrBinary(entry);
                if (!files || (code && !plugins)) {
                    return "Restoring this entry needs the file write right" + (code ? " and the plugin manage right." : ".");
                }
                return null;
            case "intel_safe_quarantine":
            case "intel_safe_restore":
                return plugins ? null : "Moving plugin jars needs the plugin manage right.";
            case "intel_retention_apply":
                return reason ? null : "A reason is required for this action.";
            default:
                return null;
        }
    }

    private String intelligenceRedirect(String action, String message) {
        return "/intelligence?tab=" + intelligenceTabForAction(action) + "&msg="
                + encodeForQuery(message == null ? "" : message);
    }

    private String intelligenceTabForAction(String action) {
        if (action == null) return "lab";
        if (action.startsWith("intel_state_") || action.startsWith("intel_performance_")) return "change";
        if (action.startsWith("intel_support_")) return "players";
        if (action.startsWith("intel_guardrail_") || action.startsWith("intel_jit_")
                || action.startsWith("intel_approval_") || action.startsWith("intel_retention_")
                || action.startsWith("intel_config_")) return "policy";
        if (action.startsWith("intel_service_")) return "reliability";
        if (action.startsWith("intel_war_") || action.startsWith("intel_status_")) return "response";
        return "lab";
    }

    private void handleOperationsAction(HttpExchange t, Map<String, String> params, String actor, String clientIp)
            throws IOException {
        String action = params.getOrDefault("action", "");
        String tab = "overview";
        String message;
        try {
            switch (action) {
                case "operations_plan_create" -> {
                    tab = "planner";
                    message = operationsManager.createPlan(params.get("title"), params.get("change_type"),
                            params.get("scheduled_at"), params.get("details"), actor);
                }
                case "operations_plan_prepare" -> {
                    tab = "planner";
                    dash.data.BackupManager backupManager = Dash.getBackupManager();
                    if (backupManager == null) {
                        message = "Backup service is unavailable; preflight was not started.";
                    } else {
                        dash.data.BackupManager.BackupResult result = backupManager.createBackupAsync()
                                .get(15, TimeUnit.MINUTES);
                        message = result.success()
                                ? operationsManager.preparePlan(params.get("plan_id"), result.fileName())
                                : "Verified backup failed: " + (result.error() == null ? "unknown error" : result.error());
                    }
                }
                case "operations_plan_status" -> {
                    tab = "planner";
                    message = operationsManager.updatePlanStatus(params.get("plan_id"), params.get("status"));
                }
                case "operations_incident_create" -> {
                    tab = "incidents";
                    message = operationsManager.createIncident(params.get("title"), params.get("severity"),
                            params.get("summary"), actor);
                }
                case "operations_incident_close" -> {
                    tab = "incidents";
                    message = operationsManager.closeIncident(params.get("incident_id"), params.get("resolution"), actor);
                }
                case "operations_handover_create" ->
                        message = operationsManager.createHandover(params.get("summary"), actor);
                case "operations_handover_ack" ->
                        message = operationsManager.acknowledgeHandover(params.get("handover_id"), actor);
                case "operations_drift_baseline" -> {
                    tab = "recovery";
                    message = operationsManager.saveDriftBaseline();
                }
                case "operations_restore_drill" -> {
                    tab = "recovery";
                    message = operationsManager.runRestoreDrill(params.get("backup"));
                }
                case "operations_alert_ack" ->
                        message = operationsManager.acknowledgeAlert(params.get("signature"));
                case "operations_capacity_sample" -> {
                    tab = "recovery";
                    message = operationsManager.recordCapacity(true);
                }
                case "operations_recipe_create" -> {
                    tab = "automation";
                    message = activateOperationsRecipe(params);
                }
                case "operations_recipe_toggle" -> {
                    tab = "automation";
                    message = toggleOperationsRecipe(params);
                }
                default -> message = "Unsupported operations action.";
            }
        } catch (Exception ex) {
            plugin.getLogger().warning("Operations action failed: " + ex.getMessage());
            message = "Operation failed safely: " + (ex.getMessage() == null ? "internal error" : ex.getMessage());
        }
        WebActionLogger.log("OPERATIONS", "action=" + action + " actor=" + actor + " ip=" + clientIp);
        redirect(t, "/operations?tab=" + tab + "&msg=" + encodeForQuery(message));
    }

    private String activateOperationsRecipe(Map<String, String> params) {
        String recipe = params.getOrDefault("recipe", "").trim();
        int interval;
        try {
            interval = Integer.parseInt(params.getOrDefault("interval", "0"));
        } catch (NumberFormatException ex) {
            return "Interval must be a number between 1 and 10080 minutes.";
        }
        if (interval < 1 || interval > 10080) {
            return "Interval must be between 1 and 10080 minutes.";
        }
        String payload = params.getOrDefault("payload", "").trim();
        int taskId = -1;
        if ("daily_backup".equals(recipe)) {
            if (interval % 60 != 0) {
                return "Backup recipes require a whole-hour interval.";
            }
            dash.data.BackupManager manager = Dash.getBackupManager();
            if (manager == null) return "Backup service is unavailable.";
            manager.startSchedule(interval / 60);
        } else {
            dash.data.ScheduledTaskManager manager = Dash.getScheduledTaskManager();
            if (manager == null) return "Scheduled task service is unavailable.";
            String taskType = dash.data.ScheduledTaskManager.TYPE_COMMAND;
            String taskPayload;
            switch (recipe) {
                case "nightly_restart" -> taskPayload = "restart";
                case "hourly_save" -> taskPayload = "save-all";
                case "maintenance_notice" -> {
                    taskType = dash.data.ScheduledTaskManager.TYPE_BROADCAST;
                    taskPayload = payload.isBlank() ? "Scheduled maintenance begins soon." : payload;
                }
                default -> { return "Unsupported automation recipe."; }
            }
            taskId = manager.addTask(taskType, interval, taskPayload, true);
            if (taskId < 1) return "Scheduled task could not be created.";
            payload = taskPayload;
        }
        return operationsManager.recordAutomation(recipe, interval, payload, taskId, true);
    }

    private String toggleOperationsRecipe(Map<String, String> params) {
        OperationsManager.Automation automation = operationsManager.findAutomation(params.get("automation_id"))
                .orElse(null);
        if (automation == null) return "Automation recipe not found.";
        boolean enabled = Boolean.parseBoolean(params.getOrDefault("enabled", "false"));
        if ("daily_backup".equals(automation.recipe())) {
            dash.data.BackupManager manager = Dash.getBackupManager();
            if (manager == null) return "Backup service is unavailable.";
            if (enabled) manager.startSchedule(Math.max(1, automation.intervalMinutes() / 60));
            else manager.stopSchedule();
        } else {
            dash.data.ScheduledTaskManager manager = Dash.getScheduledTaskManager();
            if (manager == null || automation.taskId() < 1) return "Scheduled task is unavailable.";
            manager.setEnabled(automation.taskId(), enabled);
        }
        return operationsManager.setAutomationEnabled(automation.id(), enabled);
    }

    private boolean usesSeparateActionAuthorization(String action) {
        return "gamerule".equals(action)
                || "set_motd".equals(action)
                || "set_distance".equals(action)
                || "staff_ticket_create".equals(action);
    }

    /** Saves the notification form after validating every value; returns null on success, otherwise the reason. */
    private String saveNotificationSettings(Map<String, String> params) {
        if ("ingame".equals(params.get("settings_scope"))) {
            plugin.getConfig().set("notifications.ingame.enabled", params.containsKey("notifications.ingame.enabled"));
            plugin.getConfig().set("notifications.ingame.tickets", params.containsKey("notifications.ingame.tickets"));
            plugin.getConfig().set("notifications.ingame.applications", params.containsKey("notifications.ingame.applications"));
            plugin.getConfig().set("notifications.ingame.appeals", params.containsKey("notifications.ingame.appeals"));
            plugin.getConfig().set("notifications.ingame.updates", params.containsKey("notifications.ingame.updates"));
            plugin.getConfig().set("notifications.ingame.join-summary", params.containsKey("notifications.ingame.join-summary"));
            plugin.getConfig().set("notifications.ingame.security", params.containsKey("notifications.ingame.security"));
            plugin.getConfig().set("notifications.ingame.autopilot", params.containsKey("notifications.ingame.autopilot"));
            plugin.getConfig().set("notifications.ingame.users",
                    splitCsv(params.getOrDefault("notifications.ingame.users", "")));
            plugin.saveConfig();
            return null;
        }
        List<String> booleans = List.of(
                "notifications.panel.enabled",
                "notifications.discord.enabled",
                "notifications.email.enabled",
                "notifications.mobile.enabled",
                "notifications.events.startup_log",
                "notifications.events.restart",
                "notifications.events.plugin_updates",
                "cloud-backups.enabled",
                "cloud-backups.encrypt",
                "cloud-backups.pre_restart",
                "cloud-backups.pre_update",
                "backups.pre_restart",
                "backups.pre_update");
        List<String> strings = List.of(
                "discord.webhook_url",
                "notifications.email.to",
                "notifications.email.smtp_host",
                "notifications.mobile.webhook_url",
                "notifications.messages.restart",
                "notifications.messages.backup",
                "notifications.messages.crash",
                "cloud-backups.provider",
                "cloud-backups.bucket",
                "cloud-backups.path",
                "cloud-backups.retention_days");
        // Validate everything before touching the configuration.
        Map<String, String> clean = new LinkedHashMap<>();
        for (String key : strings) {
            String raw = params.getOrDefault(key, "");
            int limit = key.startsWith("notifications.messages.") ? 300 : key.endsWith("webhook_url") ? 500 : 256;
            if (raw.length() > limit || dash.security.InputRules.hasControlChars(raw)) {
                return "Error: " + key + " is too long or contains control characters.";
            }
            clean.put(key, raw.trim());
        }
        String discordUrl = clean.get("discord.webhook_url");
        if (!discordUrl.isEmpty() && !DiscordWebhookPolicy.isAllowed(discordUrl)) {
            return "Error: Only Discord HTTPS webhook URLs are allowed.";
        }
        String mobileUrl = clean.get("notifications.mobile.webhook_url");
        if (!mobileUrl.isEmpty() && (dash.security.InputRules.httpUrlProblem(mobileUrl, false) != null
                || !mobileUrl.toLowerCase(Locale.ROOT).startsWith("https://"))) {
            return "Error: The mobile webhook must be an https:// URL.";
        }
        String smtpHost = clean.get("notifications.email.smtp_host");
        if (!smtpHost.isEmpty() && !dash.security.InputRules.isHostLike(smtpHost)) {
            return "Error: SMTP host must be a host name or IP address.";
        }
        String retention = clean.get("cloud-backups.retention_days");
        if (!retention.isEmpty() && dash.security.InputRules.parseIntInRange(retention, 0, 3650) == null) {
            return "Error: Retention must be a number of days from 0 to 3650.";
        }
        for (String key : booleans) {
            plugin.getConfig().set(key, params.containsKey(key));
        }
        for (Map.Entry<String, String> entry : clean.entrySet()) {
            plugin.getConfig().set(entry.getKey(), entry.getValue());
        }
        plugin.saveConfig();
        return null;
    }

    private void notifyIngameTicket(String author, String target) {
        // The one notifier decides who is told (switches, panel permission, list) and adds the open button.
        dash.cmd.StaffNotifier.live(dash.cmd.StaffNotifier.TICKETS, "New ticket",
                (author == null || author.isBlank() ? "web" : author) + (target == null || target.isBlank() ? "" : " \u2192 " + target),
                dash.feature.FeatureHost.Severity.INFO);
    }

    private String getQueryParam(String query, String key) {
        if (query == null || query.isBlank()) {
            return null;
        }
        String[] parts = query.split("&");
        for (String part : parts) {
            String[] pair = part.split("=", 2);
            if (pair.length == 2 && key.equals(pair[0])) {
                try {
                    return URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
                } catch (Exception ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    private List<String> splitCsv(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .toList();
    }

    private String humanizeRolePermissionError(String key) {
        if (key == null || key.isBlank()) {
            return "Permission update was blocked.";
        }
        return switch (key) {
            case "only_main_admin_can_edit_admin_role" -> "Only the MAIN_ADMIN account can edit ADMIN role permissions.";
            case "main_admin_role_hidden" -> "MAIN_ADMIN is a system role and cannot be edited.";
            case "invalid_role" -> "Invalid role selected.";
            case "role_not_found" -> "The selected role was not found.";
            case "cannot_manage_same_or_higher_role" -> "You can only manage roles below your own level.";
            case "cannot_set_role_value_same_or_higher_than_self" -> "Role value must stay below your own level.";
            case "cannot_manage_same_or_higher_user" -> "You can only manage users below your own level.";
            case "cannot_assign_same_or_higher_role" -> "You cannot assign a role at or above your own level.";
            case "cannot_create_same_or_higher_role" -> "You cannot create a role at or above your own level.";
            case "invalid_role_value" -> "Role value must be between 0 and 1000000.";
            case "system_role_protected" -> "System roles cannot be deleted.";
            case "role_in_use" -> "Role is assigned to one or more users and cannot be deleted.";
            case "save_failed" -> "Failed to save role permissions.";
            default -> "Permission update was blocked.";
        };
    }

    private String humanizeRoleCreationError(String key) {
        if (key == null || key.isBlank()) {
            return "Role creation was blocked.";
        }
        return switch (key) {
            case "invalid_role_name" -> "Role name cannot be empty and must be at most 64 characters.";
            case "reserved_role" -> "MAIN_ADMIN is reserved and cannot be created.";
            case "role_exists" -> "That role already exists.";
            case "preset_not_found" -> "Selected preset role was not found.";
            case "admin_preset_requires_main_admin" -> "Only MAIN_ADMIN can create roles from the ADMIN preset.";
            case "cannot_create_same_or_higher_role" -> "You cannot create a role at or above your own level.";
            case "save_failed" -> "Failed to save role.";
            default -> "Role creation was blocked.";
        };
    }

    private String encodeForQuery(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    /**
     * Mounts the read-only HTTP API.
     *
     * <p>The context is always registered so that a disabled API answers a
     * clean 404 instead of falling through to the panel's catch-all handler
     * and leaking a redirect to the login page. {@link ReadApiHandler} checks
     * {@link ApiSettings#enabled()} on every request, so toggling the config
     * takes effect without a restart.
     */
    private void registerReadApi() {
        try {
            ApiSettings settings = new ApiSettings() {
                @Override
                public boolean enabled() {
                    return plugin.getConfig().getBoolean("api.enabled", false);
                }

                @Override
                public int rateLimitPerMinute() {
                    return plugin.getConfig().getInt("api.rate-limit-per-minute", 120);
                }

                @Override
                public boolean https() {
                    return configuredHttps();
                }
            };
            ApiKeyStore store = readApiKeyStore();
            // Tokens (scopes, owner rights, writes) run through the platform-free TokenApiV1 on top of this backend.
            PaperTokenApiBackend tokenBackend = new PaperTokenApiBackend(plugin, featureHost, () -> autopilot);
            dash.api.TokenApiV1 tokenApi = new dash.api.TokenApiV1(tokenBackend, store);
            server.createContext(ReadApiHandler.BASE_PATH, new ReadApiHandler(
                    () -> DashApiProvider.get().orElse(null), store, settings, WebActionLogger::log, tokenApi));
            // MCP server for external AI assistants: POST /mcp, bearer tokens of the token API, off until the main admin switches it on.
            dash.mcp.McpService mcpService = new dash.mcp.McpService(
                    new dash.mcp.McpServices(tokenApi, tokenBackend, () -> DashApiProvider.get().orElse(null), new PaperMcpPlatform(plugin)),
                    dash.mcp.McpState.forDir(dash.mcp.McpAccessModule.mcpDir(plugin.getDataFolder().toPath())),
                    plugin.getDescription().getVersion());
            server.createContext(dash.mcp.McpHttpHandler.PATH, new dash.mcp.McpHttpHandler(
                    mcpService, store, this::configuredPublicPanelUrl, this::configuredHttps));
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("[Dash] Read API could not be mounted: " + ex.getMessage());
        }
    }

    /** Lazily opens the key store; shared by the API handler and the settings page. */
    public ApiKeyStore readApiKeyStore() {
        return Dash.getApiKeyStore();
    }

    private boolean configuredHttps() {
        return plugin.getConfig().getBoolean("ssl-enabled", plugin.getConfig().getBoolean("ssl.enabled", false));
    }

    private String configuredPublicPanelUrl() {
        return plugin.getConfig().getString("panel-url", "");
    }

    /** Sub-path the panel is mounted under by a reverse proxy, e.g. {@code /admin}. */
    private String configuredBasePath() {
        String value = plugin.getConfig().getString("base-path", "");
        BasePath.remember(value);
        return value;
    }

    /** Resolves the sub-path prefix for one request; empty when served at the root. */
    private String basePathFor(HttpExchange t) {
        return BasePath.forRequest(t, configuredBasePath());
    }

    private boolean ensureSameOriginMutation(HttpExchange t, boolean jsonResponse) throws IOException {
        if (HttpSecurity.isSameOriginMutation(t, configuredPublicPanelUrl())) {
            return true;
        }
        WebActionLogger.log("CSRF_BLOCKED", "ip=" + getClientIp(t) + " path=" + t.getRequestURI().getPath() + " " + HttpSecurity.describeOrigin(t));
        t.getResponseHeaders().set("Content-Type", jsonResponse ? "application/json" : "text/html; charset=utf-8");
        sendResponseWithStatus(t, 403,
                jsonResponse ? "{\"success\":false,\"error\":\"Cross-site request blocked\"}"
                        : "<html><body><h1>403 Forbidden</h1><p>Cross-site request blocked.</p></body></html>");
        return false;
    }

    private byte[] readRequestBodyOrReject(HttpExchange t, long maxBytes) throws IOException {
        try {
            return HttpSecurity.readRequestBody(t, maxBytes);
        } catch (HttpSecurity.RequestBodyTooLargeException ex) {
            sendResponseWithStatus(t, 413, "Request body too large.");
            return null;
        }
    }

    private byte[] readRequestBodyStrict(HttpExchange t, long maxBytes) throws IOException {
        try {
            return HttpSecurity.readRequestBody(t, maxBytes);
        } catch (HttpSecurity.RequestBodyTooLargeException ex) {
            sendResponseWithStatus(t, 413, "Request body too large.");
            throw new IOException("Request rejected after exceeding the body limit.");
        }
    }

    /** "#tab" of the settings tab the browser was on (the full-page fallback of the settings save keeps it), or "". */
    static String settingsTabFragment(Map<String, String> params) {
        String tab = params == null ? null : params.get("ps_tab");
        return tab != null && tab.matches("[a-z0-9-]{1,80}") ? "#" + tab : "";
    }

    private void redirect(HttpExchange t, String location) throws IOException {
        HttpSecurity.applyResponseHeaders(t, configuredHttps());
        t.getResponseHeaders().set("Location", BasePath.rewriteLocation(location, basePathFor(t)));
        t.sendResponseHeaders(302, -1);
        t.close();
    }

    private void sendResponse(HttpExchange t, String response) throws IOException {
        HttpSecurity.applyResponseHeaders(t, configuredHttps());
        // Panel pages and API answers are per-user data: browsers and proxies must not keep copies.
        if (t.getResponseHeaders().getFirst("Cache-Control") == null) {
            t.getResponseHeaders().set("Cache-Control", "no-store");
        }
        String basePath = basePathFor(t);
        if (!basePath.isEmpty() && BasePath.isHtml(t.getResponseHeaders().getFirst("Content-Type"))) {
            response = BasePath.rewriteHtml(response, basePath);
        }
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        HttpSecurity.ensureContentType(t.getResponseHeaders(), HttpSecurity.HTML_UTF8);
        t.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = t.getResponseBody()) {
            os.write(bytes, 0, bytes.length);
            os.flush();
        }
    }

    private void serveBundledMotionScript(HttpExchange t) throws IOException {
        serveBundledAsset(t, BundledMotion.script(), "text/javascript; charset=utf-8", "Motion engine unavailable");
    }

    private void serveBundledMotionStyle(HttpExchange t) throws IOException {
        serveBundledAsset(t, BundledMotion.style(), "text/css; charset=utf-8", "Motion stylesheet unavailable");
    }

    /** Shared GET/HEAD responder for immutable, version-named assets baked into the jar. */
    private void serveBundledAsset(HttpExchange t, byte[] body, String contentType, String missingMessage)
            throws IOException {
        boolean head = "HEAD".equalsIgnoreCase(t.getRequestMethod());
        if (!head && !"GET".equalsIgnoreCase(t.getRequestMethod())) {
            t.getResponseHeaders().set("Allow", "GET, HEAD");
            sendResponseWithStatus(t, 405, "Method not allowed");
            return;
        }
        if (body.length == 0) {
            sendResponseWithStatus(t, 500, missingMessage);
            return;
        }
        HttpSecurity.applyResponseHeaders(t, configuredHttps());
        t.getResponseHeaders().set("Content-Type", contentType);
        t.getResponseHeaders().set("Cache-Control", "public, max-age=31536000, immutable");
        if (head) {
            t.getResponseHeaders().set("Content-Length", Integer.toString(body.length));
            t.sendResponseHeaders(200, -1);
            t.close();
            return;
        }
        t.sendResponseHeaders(200, body.length);
        try (OutputStream output = t.getResponseBody()) {
            output.write(body);
        }
    }

    private void sendResponseWithStatus(HttpExchange t, int status, String response) throws IOException {
        HttpSecurity.applyResponseHeaders(t, configuredHttps());
        if (t.getResponseHeaders().getFirst("Cache-Control") == null) {
            t.getResponseHeaders().set("Cache-Control", "no-store");
        }
        String basePath = basePathFor(t);
        if (!basePath.isEmpty() && BasePath.isHtml(t.getResponseHeaders().getFirst("Content-Type"))) {
            response = BasePath.rewriteHtml(response, basePath);
        }
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        HttpSecurity.ensureContentType(t.getResponseHeaders(), HttpSecurity.HTML_UTF8);
        t.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = t.getResponseBody()) {
            os.write(bytes, 0, bytes.length);
            os.flush();
        }
    }

    private class PluginBrowserSearchHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            t.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            if (!"GET".equalsIgnoreCase(t.getRequestMethod())) {
                sendResponseWithStatus(t, 405, "{\"success\":false,\"error\":\"method_not_allowed\"}");
                return;
            }
            if (!ensurePermission(t, "dash.web.plugins.read", true)) {
                return;
            }
            String query = getQueryParam(t.getRequestURI().getQuery(), "query");
            String sort = getQueryParam(t.getRequestURI().getQuery(), "sort");
            query = query == null ? "" : query.trim();
            if (query.length() > 100) {
                sendResponseWithStatus(t, 400, "{\"success\":false,\"error\":\"The search text is too long.\",\"hits\":[]}");
                return;
            }
            // Every search fans out to many Modrinth requests: limit it per user and reuse recent answers.
            String searcher = getSessionUser(t) == null ? getClientIp(t) : getSessionUser(t);
            String cacheKey = query.toLowerCase(Locale.ROOT) + "\n" + (sort == null ? "" : sort);
            long now = System.currentTimeMillis();
            Object[] cached = pluginSearchCache.get(cacheKey);
            if (cached != null && now - (Long) cached[0] < 60_000L) {
                sendResponse(t, (String) cached[1]);
                return;
            }
            if (!pluginSearchLimiter.allow("search|" + searcher)) {
                t.getResponseHeaders().set("Retry-After", "30");
                sendResponseWithStatus(t, 429, "{\"success\":false,\"error\":\"Too many searches. Wait a moment.\",\"hits\":[]}");
                return;
            }
            String result = PluginBrowserPage.searchJson(query, sort,
                    "[[\"all_project_types:plugin\"],[\"categories:bukkit\",\"categories:spigot\",\"categories:paper\",\"categories:purpur\"]]",
                    "[\"bukkit\",\"spigot\",\"paper\",\"purpur\"]");
            if (result.startsWith("{\"success\":true") && pluginSearchCache.size() < 200) {
                pluginSearchCache.put(cacheKey, new Object[]{now, result});
            }
            sendResponse(t, result);
        }
    }

    private final dash.security.HitRateLimiter pluginSearchLimiter = new dash.security.HitRateLimiter(10, Duration.ofMinutes(1));
    private final Map<String, Object[]> pluginSearchCache = new ConcurrentHashMap<>();

    private class UiLanguageHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!"POST".equalsIgnoreCase(t.getRequestMethod())) {
                t.sendResponseHeaders(405, -1);
                t.close();
                return;
            }
            if (!isAuthenticated(t)) {
                t.getResponseHeaders().add("Content-Type", "application/json");
                sendResponseWithStatus(t, 401, "{\"success\":false,\"error\":\"unauthorized\"}");
                return;
            }
            String user = getSessionUser(t);
            if (user == null || user.isBlank()) {
                t.getResponseHeaders().add("Content-Type", "application/json");
                sendResponseWithStatus(t, 401, "{\"success\":false,\"error\":\"no_session\"}");
                return;
            }
            String body = new String(readRequestBodyStrict(t, 1024L * 1024L), StandardCharsets.UTF_8);
            Map<String, String> params = parseFormData(body);
            String code = dash.web.I18n.normalizePreference(params.get("language"));
            boolean ok = auth.setUserLanguage(user, code);
            t.getResponseHeaders().add("Content-Type", "application/json");
            if (ok) {
                WebActionLogger.log("UI_LANGUAGE_SET", "user=" + user + " lang=" + code);
                sendResponse(t, "{\"success\":true,\"language\":\"" + code + "\"}");
            } else {
                sendResponseWithStatus(t, 500, "{\"success\":false,\"error\":\"save_failed\"}");
            }
        }
    }

    private Map<String, String> parseFormData(String formData) {
        Map<String, String> map = new HashMap<>();
        if (formData == null || formData.isBlank()) return map;
        String[] pairs = formData.split("&");
        for (String pair : pairs) {
            String[] keyVal = pair.split("=", 2);
            if (keyVal.length == 2) {
                try {
                    String key = URLDecoder.decode(keyVal[0], "UTF-8");
                    String val = URLDecoder.decode(keyVal[1], "UTF-8");
                    map.put(key, val);
                } catch (Exception ignored) {
                }
            } else if (keyVal.length == 1) {
                try {
                    String key = URLDecoder.decode(keyVal[0], "UTF-8");
                    map.put(key, "");
                } catch (Exception ignored) {
                }
            }
        }
        return map;
    }

    private String extractBridgeCommand(String body, String contentType) {
        if (body == null || body.isBlank()) {
            return null;
        }

        String normalizedContentType = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (normalizedContentType.contains("application/json") || body.trim().startsWith("{")) {
            String fromJson = extractJsonStringField(body, "command");
            if (fromJson == null || fromJson.isBlank()) {
                fromJson = extractJsonStringField(body, "cmd");
            }
            if (fromJson != null && !fromJson.isBlank()) {
                return fromJson.trim();
            }
        }

        Map<String, String> params = parseFormData(body);
        String cmd = params.get("command");
        if (cmd == null || cmd.isBlank()) {
            cmd = params.get("cmd");
        }
        return cmd == null ? null : cmd.trim();
    }

    private String formatUptime() {
        try {
            long uptimeMillis = ManagementFactory.getRuntimeMXBean().getUptime();
            long uptimeSeconds = uptimeMillis / 1000;
            long days = uptimeSeconds / 86400;
            long hours = (uptimeSeconds % 86400) / 3600;
            long minutes = (uptimeSeconds % 3600) / 60;
            if (days > 0) {
                return String.format("%dd %dh %dm", days, hours, minutes);
            }
            return String.format("%dh %dm", hours, minutes);
        } catch (Exception ignored) {
            return "Unknown";
        }
    }

    private int parseInt(String raw, int fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private long parseLong(String raw, long fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private Integer parseOptionalInt(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private List<String> csvList(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        List<String> values = new ArrayList<>();
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isBlank()) {
                values.add(trimmed);
            }
        }
        return values;
    }

    private GuardianActionService.ActionRequest guardianActionRequest(Map<String, String> params) {
        int hours = Math.max(1, Math.min(parseInt(params.get("hours"), 24), 2160));
        String scope = params.getOrDefault("scope", "both");
        return new GuardianActionService.ActionRequest(
                blankToNull(params.get("player")),
                blankToNull(params.get("world")),
                (System.currentTimeMillis() / 1000L) - (hours * 3600L),
                parseOptionalInt(params.get("x")),
                parseOptionalInt(params.get("y")),
                parseOptionalInt(params.get("z")),
                parseOptionalInt(params.get("radius")),
                blankToNull(params.get("action")),
                csvList(params.get("include")),
                csvList(params.get("exclude")),
                Math.max(1, Math.min(parseInt(params.get("limit"), 1000), 10000)),
                "true".equalsIgnoreCase(params.get("preview")) || "on".equalsIgnoreCase(params.get("preview")),
                !"containers".equalsIgnoreCase(scope),
                !"blocks".equalsIgnoreCase(scope));
    }

    private GuardianDataManager.ActionPreviewDiff guardianPreviewDiff(GuardianDataManager guardian, String query) {
        int hours = Math.max(1, Math.min(parseInt(getQueryParam(query, "hours"), 24), 2160));
        String scope = getQueryParam(query, "scope");
        return guardian.buildActionPreviewDiff(
                getQueryParam(query, "player"),
                getQueryParam(query, "world"),
                (System.currentTimeMillis() / 1000L) - (hours * 3600L),
                getQueryParam(query, "action"),
                parseOptionalInt(getQueryParam(query, "x")),
                parseOptionalInt(getQueryParam(query, "y")),
                parseOptionalInt(getQueryParam(query, "z")),
                parseOptionalInt(getQueryParam(query, "radius")),
                csvList(getQueryParam(query, "include")),
                csvList(getQueryParam(query, "exclude")),
                Math.max(1, Math.min(parseInt(getQueryParam(query, "limit"), 1000), 10000)),
                !"containers".equalsIgnoreCase(scope),
                !"blocks".equalsIgnoreCase(scope));
    }

    private String guardianLookupJson(GuardianDataManager guardian, String query, boolean near) {
        int radius = Math.max(0, Math.min(parseInt(getQueryParam(query, "radius"), near ? 5 : 0), 10000));
        Integer x = parseOptionalInt(getQueryParam(query, "x"));
        Integer y = parseOptionalInt(getQueryParam(query, "y"));
        Integer z = parseOptionalInt(getQueryParam(query, "z"));
        String action = getQueryParam(query, "action");
        Long since = sinceFromQuery(query);
        int limit = Math.max(1, Math.min(parseInt(getQueryParam(query, "limit"), 100), 10000));
        List<String> include = csvList(getQueryParam(query, "include"));
        List<String> exclude = csvList(getQueryParam(query, "exclude"));
        List<GuardianDataManager.BlockLogEntry> blocks = guardian.searchBlockLogsAdvanced(
                getQueryParam(query, "player"), getQueryParam(query, "world"), since, null,
                GuardianDataManager.parseBlockAction(action), x, y, z, radius, include, exclude, 1, limit, false);
        List<GuardianDataManager.ContainerLogEntry> containers = guardian.searchContainerLogsAdvanced(
                getQueryParam(query, "player"), getQueryParam(query, "world"), since, null,
                GuardianDataManager.parseContainerAction(action), x, y, z, radius, include, exclude, 1, limit, false);
        GuardianDataManager.QueryCount count = guardian.countAdvanced(getQueryParam(query, "player"),
                getQueryParam(query, "world"), since, null, action, x, y, z, radius, include, exclude);
        return "{\"success\":true,\"count\":{\"blocks\":" + count.blocks() + ",\"containers\":"
                + count.containers() + "},\"blocks\":" + guardianBlockLogsJson(blocks)
                + ",\"containers\":" + guardianContainerLogsJson(containers) + "}";
    }

    private String guardianHasActionJson(GuardianDataManager guardian, String query, boolean placed) {
        Integer x = parseOptionalInt(getQueryParam(query, "x"));
        Integer y = parseOptionalInt(getQueryParam(query, "y"));
        Integer z = parseOptionalInt(getQueryParam(query, "z"));
        String world = getQueryParam(query, "world");
        if (x == null || y == null || z == null || world == null || world.isBlank()) {
            return "{\"success\":false,\"error\":\"world_x_y_z_required\"}";
        }
        long since = sinceFromQuery(query, 24);
        boolean found = guardian.hasBlockAction(getQueryParam(query, "player"), world, x, y, z,
                placed ? GuardianDataManager.ACTION_PLACE : GuardianDataManager.ACTION_BREAK, since,
                Math.max(0, parseInt(getQueryParam(query, "offset"), 0)));
        return "{\"success\":true,\"found\":" + found + "}";
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private boolean isChecked(Map<String, String> params, String name) {
        if (params == null || name == null) {
            return false;
        }
        String value = params.get(name);
        return value != null && ("on".equalsIgnoreCase(value)
                || "true".equalsIgnoreCase(value)
                || "1".equals(value)
                || "yes".equalsIgnoreCase(value));
    }

    private String actorLabel(HttpExchange t) {
        String user = getSessionUser(t);
        return user == null || user.isBlank() ? "bridge" : user;
    }

    private Long sinceFromQuery(String query) {
        String hoursRaw = getQueryParam(query, "hours");
        if (hoursRaw == null || hoursRaw.isBlank()) return null;
        return sinceFromQuery(query, parseInt(hoursRaw, 24));
    }

    private long sinceFromQuery(String query, int fallbackHours) {
        String hoursRaw = getQueryParam(query, "hours");
        int hours = Math.max(1, Math.min(parseInt(hoursRaw, fallbackHours), 2160));
        return (System.currentTimeMillis() / 1000L) - (hours * 3600L);
    }

    private String guardianStatsJson(GuardianDataManager.ServerStats stats) {
        StringBuilder top = new StringBuilder("[");
        for (int i = 0; i < stats.topPlayers.size(); i++) {
            GuardianDataManager.PlayerActivity p = stats.topPlayers.get(i);
            if (i > 0) top.append(',');
            top.append("{\"player\":\"").append(jsonEscape(p.playerName())).append("\",")
                    .append("\"totalActions\":").append(p.totalActions()).append(',')
                    .append("\"blocksBroken\":").append(p.blocksBroken()).append(',')
                    .append("\"blocksPlaced\":").append(p.blocksPlaced()).append('}');
        }
        top.append(']');
        return "{"
                + "\"totalBlocksBroken\":" + stats.totalBlocksBroken + ','
                + "\"totalBlocksPlaced\":" + stats.totalBlocksPlaced + ','
                + "\"totalItemsRemoved\":" + stats.totalItemsRemoved + ','
                + "\"totalItemsAdded\":" + stats.totalItemsAdded + ','
                + "\"uniquePlayers\":" + stats.uniquePlayers + ','
                + "\"topPlayers\":" + top
                + "}";
    }

    private String guardianStatusJson(GuardianDataManager.GuardianStatus status) {
        return "{\"success\":true,\"available\":" + status.available()
                + ",\"databasePath\":\"" + jsonEscape(status.databasePath()) + "\""
                + ",\"databaseBytes\":" + status.databaseBytes()
                + ",\"blockRows\":" + status.blockRows()
                + ",\"containerRows\":" + status.containerRows()
                + ",\"coreProtectRequired\":false}";
    }

    private String guardianActionResultJson(GuardianActionService.ActionResult result) {
        return "{\"success\":" + result.success()
                + ",\"mode\":\"" + jsonEscape(result.mode()) + "\""
                + ",\"preview\":" + result.preview()
                + ",\"matchedBlocks\":" + result.matchedBlocks()
                + ",\"matchedContainers\":" + result.matchedContainers()
                + ",\"changedBlocks\":" + result.changedBlocks()
                + ",\"changedContainers\":" + result.changedContainers()
                + ",\"skipped\":" + result.skipped()
                + ",\"message\":\"" + jsonEscape(result.message()) + "\"}";
    }

    private String guardianBlockLogsJson(List<GuardianDataManager.BlockLogEntry> rows) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            GuardianDataManager.BlockLogEntry row = rows.get(i);
            if (i > 0) json.append(',');
            json.append("{\"id\":").append(row.id())
                    .append(",\"source\":\"").append(jsonEscape(row.source())).append('"')
                    .append(",\"timestamp\":").append(row.timestamp())
                    .append(",\"time\":\"").append(jsonEscape(row.formattedTime())).append('"')
                    .append(",\"player\":\"").append(jsonEscape(row.playerName())).append('"')
                    .append(",\"action\":\"").append(row.actionLabel()).append('"')
                    .append(",\"world\":\"").append(jsonEscape(row.world())).append('"')
                    .append(",\"x\":").append(row.x())
                    .append(",\"y\":").append(row.y())
                    .append(",\"z\":").append(row.z())
                    .append(",\"block\":\"").append(jsonEscape(row.blockType())).append('"')
                    .append(",\"oldBlock\":\"").append(jsonEscape(row.oldBlockType())).append("\"}");
        }
        return json.append(']').toString();
    }

    private String guardianContainerLogsJson(List<GuardianDataManager.ContainerLogEntry> rows) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            GuardianDataManager.ContainerLogEntry row = rows.get(i);
            if (i > 0) json.append(',');
            json.append("{\"id\":").append(row.id())
                    .append(",\"source\":\"").append(jsonEscape(row.source())).append('"')
                    .append(",\"timestamp\":").append(row.timestamp())
                    .append(",\"time\":\"").append(jsonEscape(row.formattedTime())).append('"')
                    .append(",\"player\":\"").append(jsonEscape(row.playerName())).append('"')
                    .append(",\"action\":\"").append(row.actionLabel()).append('"')
                    .append(",\"world\":\"").append(jsonEscape(row.world())).append('"')
                    .append(",\"x\":").append(row.x())
                    .append(",\"y\":").append(row.y())
                    .append(",\"z\":").append(row.z())
                    .append(",\"item\":\"").append(jsonEscape(row.itemMaterial())).append('"')
                    .append(",\"amount\":").append(row.itemAmount()).append('}');
        }
        return json.append(']').toString();
    }

    private String guardianTimelineJson(List<GuardianDataManager.TimelineEntry> rows) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            GuardianDataManager.TimelineEntry row = rows.get(i);
            if (i > 0) json.append(',');
            json.append("{\"timeSlot\":\"").append(jsonEscape(row.timeSlot())).append('"')
                    .append(",\"blockCount\":").append(row.blockCount())
                    .append(",\"containerCount\":").append(row.containerCount()).append('}');
        }
        return json.append(']').toString();
    }

    private String guardianTimelineEventsJson(List<GuardianDataManager.UnifiedTimelineEntry> rows) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            GuardianDataManager.UnifiedTimelineEntry row = rows.get(i);
            if (i > 0) json.append(',');
            json.append("{\"type\":\"").append(jsonEscape(row.eventType())).append('"')
                    .append(",\"id\":").append(row.id())
                    .append(",\"source\":\"").append(jsonEscape(row.source())).append('"')
                    .append(",\"timestamp\":").append(row.timestamp())
                    .append(",\"time\":\"").append(jsonEscape(row.formattedTime())).append('"')
                    .append(",\"player\":\"").append(jsonEscape(row.playerName())).append('"')
                    .append(",\"action\":\"").append(jsonEscape(row.action())).append('"')
                    .append(",\"world\":\"").append(jsonEscape(row.world())).append('"')
                    .append(",\"x\":").append(row.x())
                    .append(",\"y\":").append(row.y())
                    .append(",\"z\":").append(row.z())
                    .append(",\"target\":\"").append(jsonEscape(row.target())).append('"')
                    .append(",\"amount\":").append(row.amount())
                    .append('}');
        }
        return json.append(']').toString();
    }

    private String guardianCasesJson(List<GuardianDataManager.CaseRecord> rows) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) json.append(',');
            json.append(guardianCaseJson(rows.get(i)));
        }
        return json.append(']').toString();
    }

    private String guardianCaseJson(GuardianDataManager.CaseRecord row) {
        if (row == null) {
            return "null";
        }
        return "{\"id\":" + row.id()
                + ",\"title\":\"" + jsonEscape(row.title()) + "\""
                + ",\"status\":\"" + jsonEscape(row.status()) + "\""
                + ",\"priority\":\"" + jsonEscape(row.priority()) + "\""
                + ",\"player\":\"" + jsonEscape(row.playerName()) + "\""
                + ",\"world\":\"" + jsonEscape(row.world()) + "\""
                + ",\"x\":" + nullableNumber(row.x())
                + ",\"y\":" + nullableNumber(row.y())
                + ",\"z\":" + nullableNumber(row.z())
                + ",\"notes\":\"" + jsonEscape(row.notes()) + "\""
                + ",\"createdBy\":\"" + jsonEscape(row.createdBy()) + "\""
                + ",\"createdAt\":" + row.createdAt()
                + ",\"updatedAt\":" + row.updatedAt()
                + ",\"createdTime\":\"" + jsonEscape(row.formattedCreatedAt()) + "\""
                + ",\"updatedTime\":\"" + jsonEscape(row.formattedUpdatedAt()) + "\""
                + ",\"locked\":" + row.locked()
                + "}";
    }

    private String guardianEvidenceJson(List<GuardianDataManager.EvidenceRecord> rows) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            GuardianDataManager.EvidenceRecord row = rows.get(i);
            if (i > 0) json.append(',');
            json.append("{\"id\":").append(row.id())
                    .append(",\"caseId\":").append(row.caseId())
                    .append(",\"eventType\":\"").append(jsonEscape(row.eventType())).append('"')
                    .append(",\"eventId\":").append(row.eventId())
                    .append(",\"label\":\"").append(jsonEscape(row.label())).append('"')
                    .append(",\"addedBy\":\"").append(jsonEscape(row.addedBy())).append('"')
                    .append(",\"createdAt\":").append(row.createdAt())
                    .append(",\"createdTime\":\"").append(jsonEscape(row.formattedCreatedAt())).append("\"}");
        }
        return json.append(']').toString();
    }

    private String guardianFiltersJson(List<GuardianDataManager.SavedFilterRecord> rows) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            GuardianDataManager.SavedFilterRecord row = rows.get(i);
            if (i > 0) json.append(',');
            json.append("{\"id\":").append(row.id())
                    .append(",\"name\":\"").append(jsonEscape(row.name())).append('"')
                    .append(",\"query\":\"").append(jsonEscape(row.query())).append('"')
                    .append(",\"createdBy\":\"").append(jsonEscape(row.createdBy())).append('"')
                    .append(",\"createdAt\":").append(row.createdAt())
                    .append(",\"createdTime\":\"").append(jsonEscape(row.formattedCreatedAt())).append("\"}");
        }
        return json.append(']').toString();
    }

    private String guardianPlayerNotesJson(List<GuardianDataManager.PlayerNoteRecord> rows) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) json.append(',');
            json.append(guardianPlayerNoteJson(rows.get(i)));
        }
        return json.append(']').toString();
    }

    private String guardianPlayerNoteJson(GuardianDataManager.PlayerNoteRecord row) {
        if (row == null) {
            return "null";
        }
        return "{\"player\":\"" + jsonEscape(row.playerName()) + "\""
                + ",\"severity\":\"" + jsonEscape(row.severity()) + "\""
                + ",\"notes\":\"" + jsonEscape(row.notes()) + "\""
                + ",\"createdBy\":\"" + jsonEscape(row.createdBy()) + "\""
                + ",\"createdAt\":" + row.createdAt()
                + ",\"updatedAt\":" + row.updatedAt()
                + ",\"createdTime\":\"" + jsonEscape(row.formattedCreatedAt()) + "\""
                + ",\"updatedTime\":\"" + jsonEscape(row.formattedUpdatedAt()) + "\""
                + "}";
    }

    private String guardianIncidentsJson(List<GuardianDataManager.IncidentRecord> rows) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            GuardianDataManager.IncidentRecord row = rows.get(i);
            if (i > 0) json.append(',');
            json.append("{\"player\":\"").append(jsonEscape(row.playerName())).append('"')
                    .append(",\"world\":\"").append(jsonEscape(row.world())).append('"')
                    .append(",\"chunkX\":").append(row.chunkX())
                    .append(",\"chunkZ\":").append(row.chunkZ())
                    .append(",\"firstAt\":").append(row.firstAt())
                    .append(",\"lastAt\":").append(row.lastAt())
                    .append(",\"firstTime\":\"").append(jsonEscape(row.formattedFirstAt())).append('"')
                    .append(",\"lastTime\":\"").append(jsonEscape(row.formattedLastAt())).append('"')
                    .append(",\"totalActions\":").append(row.totalActions())
                    .append(",\"blockActions\":").append(row.blockActions())
                    .append(",\"containerActions\":").append(row.containerActions())
                    .append(",\"score\":").append(row.score())
                    .append('}');
        }
        return json.append(']').toString();
    }

    private String guardianScoresJson(List<GuardianDataManager.SuspicionScoreRecord> rows) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            GuardianDataManager.SuspicionScoreRecord row = rows.get(i);
            if (i > 0) json.append(',');
            json.append("{\"player\":\"").append(jsonEscape(row.playerName())).append('"')
                    .append(",\"score\":").append(row.score())
                    .append(",\"severity\":\"").append(jsonEscape(row.severity())).append('"')
                    .append(",\"totalActions\":").append(row.totalActions())
                    .append(",\"blockBreaks\":").append(row.blockBreaks())
                    .append(",\"containerRemoves\":").append(row.containerRemoves())
                    .append(",\"rareHits\":").append(row.rareHits())
                    .append(",\"dangerHits\":").append(row.dangerHits())
                    .append(",\"firstAt\":").append(row.firstAt())
                    .append(",\"lastAt\":").append(row.lastAt())
                    .append(",\"firstTime\":\"").append(jsonEscape(row.formattedFirstAt())).append('"')
                    .append(",\"lastTime\":\"").append(jsonEscape(row.formattedLastAt())).append("\"}");
        }
        return json.append(']').toString();
    }

    private String guardianItemAmountsJson(List<GuardianDataManager.ItemAmountRecord> rows) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            GuardianDataManager.ItemAmountRecord row = rows.get(i);
            if (i > 0) json.append(',');
            json.append("{\"item\":\"").append(jsonEscape(row.item())).append('"')
                    .append(",\"amount\":").append(row.amount()).append('}');
        }
        return json.append(']').toString();
    }

    private String guardianPreviewDiffJson(GuardianDataManager.ActionPreviewDiff diff) {
        return "{\"success\":true"
                + ",\"blockRows\":" + diff.blockRows()
                + ",\"containerRows\":" + diff.containerRows()
                + ",\"blockBreaks\":" + diff.blockBreaks()
                + ",\"blockPlaces\":" + diff.blockPlaces()
                + ",\"containerRemovedItems\":" + diff.containerRemovedItems()
                + ",\"containerAddedItems\":" + diff.containerAddedItems()
                + ",\"topTargets\":" + guardianItemAmountsJson(diff.topTargets())
                + "}";
    }

    private String guardianProtectedRegionsJson(List<GuardianDataManager.ProtectedRegionRecord> rows) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) json.append(',');
            json.append(guardianProtectedRegionJson(rows.get(i)));
        }
        return json.append(']').toString();
    }

    private String guardianProtectedRegionJson(GuardianDataManager.ProtectedRegionRecord row) {
        if (row == null) return "null";
        return "{\"id\":" + row.id()
                + ",\"name\":\"" + jsonEscape(row.name()) + "\""
                + ",\"world\":\"" + jsonEscape(row.world()) + "\""
                + ",\"minX\":" + row.minX()
                + ",\"minY\":" + row.minY()
                + ",\"minZ\":" + row.minZ()
                + ",\"maxX\":" + row.maxX()
                + ",\"maxY\":" + row.maxY()
                + ",\"maxZ\":" + row.maxZ()
                + ",\"severity\":\"" + jsonEscape(row.severity()) + "\""
                + ",\"createdBy\":\"" + jsonEscape(row.createdBy()) + "\""
                + ",\"createdAt\":" + row.createdAt()
                + ",\"updatedAt\":" + row.updatedAt()
                + ",\"createdTime\":\"" + jsonEscape(row.formattedCreatedAt()) + "\""
                + ",\"updatedTime\":\"" + jsonEscape(row.formattedUpdatedAt()) + "\""
                + "}";
    }

    private String guardianProtectedRegionHitsJson(List<GuardianDataManager.ProtectedRegionHitRecord> rows) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            GuardianDataManager.ProtectedRegionHitRecord row = rows.get(i);
            if (i > 0) json.append(',');
            json.append("{\"region\":\"").append(jsonEscape(row.regionName())).append('"')
                    .append(",\"severity\":\"").append(jsonEscape(row.severity())).append('"')
                    .append(",\"player\":\"").append(jsonEscape(row.playerName())).append('"')
                    .append(",\"world\":\"").append(jsonEscape(row.world())).append('"')
                    .append(",\"totalActions\":").append(row.totalActions())
                    .append(",\"lastAt\":").append(row.lastAt())
                    .append(",\"lastTime\":\"").append(jsonEscape(row.formattedLastAt())).append("\"}");
        }
        return json.append(']').toString();
    }

    private String guardianAlertRulesJson(List<GuardianDataManager.AlertRuleRecord> rows) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) json.append(',');
            json.append(guardianAlertRuleJson(rows.get(i)));
        }
        return json.append(']').toString();
    }

    private String guardianAlertRuleJson(GuardianDataManager.AlertRuleRecord row) {
        if (row == null) return "null";
        return "{\"id\":" + row.id()
                + ",\"name\":\"" + jsonEscape(row.name()) + "\""
                + ",\"enabled\":" + row.enabled()
                + ",\"windowSeconds\":" + row.windowSeconds()
                + ",\"minActions\":" + row.minActions()
                + ",\"action\":\"" + jsonEscape(row.action()) + "\""
                + ",\"material\":\"" + jsonEscape(row.material()) + "\""
                + ",\"autoCase\":" + row.autoCase()
                + ",\"priority\":\"" + jsonEscape(row.priority()) + "\""
                + ",\"createdBy\":\"" + jsonEscape(row.createdBy()) + "\""
                + ",\"createdAt\":" + row.createdAt()
                + ",\"updatedAt\":" + row.updatedAt()
                + ",\"createdTime\":\"" + jsonEscape(row.formattedCreatedAt()) + "\""
                + ",\"updatedTime\":\"" + jsonEscape(row.formattedUpdatedAt()) + "\""
                + "}";
    }

    private String guardianAlertHitsJson(List<GuardianDataManager.AlertHitRecord> rows) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            GuardianDataManager.AlertHitRecord row = rows.get(i);
            if (i > 0) json.append(',');
            json.append("{\"ruleId\":").append(row.ruleId())
                    .append(",\"rule\":\"").append(jsonEscape(row.ruleName())).append('"')
                    .append(",\"player\":\"").append(jsonEscape(row.playerName())).append('"')
                    .append(",\"count\":").append(row.count())
                    .append(",\"firstAt\":").append(row.firstAt())
                    .append(",\"lastAt\":").append(row.lastAt())
                    .append(",\"firstTime\":\"").append(jsonEscape(row.formattedFirstAt())).append('"')
                    .append(",\"lastTime\":\"").append(jsonEscape(row.formattedLastAt())).append('"')
                    .append(",\"priority\":\"").append(jsonEscape(row.priority())).append('"')
                    .append(",\"autoCase\":").append(row.autoCase())
                    .append('}');
        }
        return json.append(']').toString();
    }

    private String guardianRetentionJson(GuardianDataManager.RetentionPolicyRecord row) {
        return "{\"logDays\":" + row.logDays()
                + ",\"keepCases\":" + row.keepCases()
                + ",\"updatedBy\":\"" + jsonEscape(row.updatedBy()) + "\""
                + ",\"updatedAt\":" + row.updatedAt()
                + ",\"updatedTime\":\"" + jsonEscape(row.formattedUpdatedAt()) + "\""
                + "}";
    }

    private String guardianInboxJson(GuardianDataManager.GuardianInboxRecord inbox) {
        return "{\"openCases\":" + guardianCasesJson(inbox.openCases())
                + ",\"alerts\":" + guardianAlertHitsJson(inbox.alerts())
                + ",\"alertNotes\":" + guardianPlayerNotesJson(inbox.alertNotes())
                + ",\"incidents\":" + guardianIncidentsJson(inbox.incidents())
                + "}";
    }

    private String guardianCaseBundleJson(GuardianDataManager guardian, long caseId) {
        GuardianDataManager.CaseRecord record = guardian.getCase(caseId);
        if (record == null) {
            return "{\"success\":false,\"error\":\"case_not_found\"}";
        }
        return "{\"success\":true,\"case\":" + guardianCaseJson(record)
                + ",\"evidence\":" + guardianEvidenceJson(guardian.listCaseEvidence(caseId))
                + ",\"replay\":" + guardianTimelineEventsJson(guardian.searchTimelineReplay(
                        null, record.playerName(), record.world(), null, null, 80))
                + "}";
    }

    private String guardianActivityJson() {
        var audit = Dash.getAuditDataManager();
        if (audit == null) {
            return "[]";
        }
        StringBuilder json = new StringBuilder("[");
        List<dash.data.AuditDataManager.AuditEntry> rows = audit.searchLogs("GUARDIAN", 30);
        for (int i = 0; i < rows.size(); i++) {
            dash.data.AuditDataManager.AuditEntry row = rows.get(i);
            if (i > 0) json.append(',');
            json.append("{\"id\":").append(row.id())
                    .append(",\"timestamp\":").append(row.timestamp())
                    .append(",\"time\":\"").append(jsonEscape(row.getFormattedTime())).append('"')
                    .append(",\"user\":\"").append(jsonEscape(row.username())).append('"')
                    .append(",\"action\":\"").append(jsonEscape(row.action())).append('"')
                    .append(",\"details\":\"").append(jsonEscape(row.details())).append('"')
                    .append(",\"ip\":\"").append(jsonEscape(row.ipAddress())).append("\"}");
        }
        return json.append(']').toString();
    }

    private String nullableNumber(Integer value) {
        return value == null ? "null" : value.toString();
    }

    private String guardianHeatmapJson(List<GuardianDataManager.HeatmapEntry> rows) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            GuardianDataManager.HeatmapEntry row = rows.get(i);
            if (i > 0) json.append(',');
            json.append("{\"world\":\"").append(jsonEscape(row.world())).append('"')
                    .append(",\"chunkX\":").append(row.chunkX())
                    .append(",\"chunkZ\":").append(row.chunkZ())
                    .append(",\"count\":").append(row.count()).append('}');
        }
        return json.append(']').toString();
    }

    private String guardianSuspiciousJson(List<GuardianDataManager.SuspiciousEntry> rows) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            GuardianDataManager.SuspiciousEntry row = rows.get(i);
            if (i > 0) json.append(',');
            json.append("{\"player\":\"").append(jsonEscape(row.playerName())).append('"')
                    .append(",\"totalBroken\":").append(row.totalBroken())
                    .append(",\"diamonds\":").append(row.diamonds())
                    .append(",\"debris\":").append(row.debris()).append('}');
        }
        return json.append(']').toString();
    }

    private String guardianPlayerActivityJson(List<GuardianDataManager.PlayerActivity> rows) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            GuardianDataManager.PlayerActivity row = rows.get(i);
            if (i > 0) json.append(',');
            json.append("{\"player\":\"").append(jsonEscape(row.playerName())).append('"')
                    .append(",\"totalActions\":").append(row.totalActions())
                    .append(",\"blocksBroken\":").append(row.blocksBroken())
                    .append(",\"blocksPlaced\":").append(row.blocksPlaced()).append('}');
        }
        return json.append(']').toString();
    }

    private String guardianCustomStatsJson(GuardianDataManager guardian, long since, String action, int limit) {
        return "{\"since\":" + since
                + ",\"topPlayers\":" + guardianPlayerActivityJson(guardian.getTopPlayersData(since, limit))
                + ",\"peakHours\":" + intIntMapJson(guardian.getPeakHoursData(since))
                + ",\"blockTypes\":" + stringIntMapJson(guardian.getBlockTypesData(since, action, limit))
                + ",\"suspicious\":" + guardianSuspiciousJson(guardian.getSuspiciousPlayers(since))
                + "}";
    }

    private String stringArrayJson(List<String> values) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) json.append(',');
            json.append('"').append(jsonEscape(values.get(i))).append('"');
        }
        return json.append(']').toString();
    }

    private String stringIntMapJson(Map<String, Integer> values) {
        StringBuilder json = new StringBuilder("{");
        int idx = 0;
        for (Map.Entry<String, Integer> entry : values.entrySet()) {
            if (idx++ > 0) json.append(',');
            json.append('"').append(jsonEscape(entry.getKey())).append("\":").append(entry.getValue());
        }
        return json.append('}').toString();
    }

    private String intIntMapJson(Map<Integer, Integer> values) {
        StringBuilder json = new StringBuilder("{");
        int idx = 0;
        for (Map.Entry<Integer, Integer> entry : values.entrySet()) {
            if (idx++ > 0) json.append(',');
            json.append('"').append(entry.getKey()).append("\":").append(entry.getValue());
        }
        return json.append('}').toString();
    }

    private String guardianBlocksCsv(List<GuardianDataManager.BlockLogEntry> rows) {
        StringBuilder csv = new StringBuilder("timestamp,time,source,player,action,block,old_block,world,x,y,z\n");
        for (GuardianDataManager.BlockLogEntry row : rows) {
            csv.append(row.timestamp()).append(',')
                    .append(csv(row.formattedTime())).append(',')
                    .append(csv(row.source())).append(',')
                    .append(csv(row.playerName())).append(',')
                    .append(row.actionLabel()).append(',')
                    .append(csv(row.blockType())).append(',')
                    .append(csv(row.oldBlockType())).append(',')
                    .append(csv(row.world())).append(',')
                    .append(row.x()).append(',').append(row.y()).append(',').append(row.z()).append('\n');
        }
        return csv.toString();
    }

    private String guardianContainersCsv(List<GuardianDataManager.ContainerLogEntry> rows) {
        StringBuilder csv = new StringBuilder("timestamp,time,source,player,action,item,amount,world,x,y,z\n");
        for (GuardianDataManager.ContainerLogEntry row : rows) {
            csv.append(row.timestamp()).append(',')
                    .append(csv(row.formattedTime())).append(',')
                    .append(csv(row.source())).append(',')
                    .append(csv(row.playerName())).append(',')
                    .append(row.actionLabel()).append(',')
                    .append(csv(row.itemMaterial())).append(',')
                    .append(row.itemAmount()).append(',')
                    .append(csv(row.world())).append(',')
                    .append(row.x()).append(',').append(row.y()).append(',').append(row.z()).append('\n');
        }
        return csv.toString();
    }

    private String csv(String value) {
        if (value == null) return "";
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private String jsonEscape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder escaped = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> escaped.append("\\\\");
                case '"' -> escaped.append("\\\"");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                // Other control characters (ESC from colored logs, NUL, ...) and the JS line separators would
                // otherwise make the JSON invalid or break script embedding.
                default -> {
                    if (c < 0x20 || c == 0x7f || c == ' ' || c == ' ') {
                        escaped.append(String.format("\\u%04x", (int) c));
                    } else {
                        escaped.append(c);
                    }
                }
            }
        }
        return escaped.toString();
    }

    private String extractJsonStringField(String json, String fieldName) {
        Pattern p = Pattern.compile("\\\"" + Pattern.quote(fieldName)
                + "\\\"\\s*:\\s*\\\"((?:\\\\\\\"|\\\\\\\\|[^\\\"])*)\\\"");
        Matcher m = p.matcher(json);
        if (!m.find()) {
            return null;
        }
        return m.group(1)
                .replace("\\\\", "\\")
                .replace("\\\"", "\"")
                .replace("\\n", "\n")
                .replace("\\r", "\r")
                .replace("\\t", "\t");
    }

    private class BackupDownloadHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!ensurePermission(t, "dash.web.backups.read", true)) {
                return;
            }

            String query = t.getRequestURI().getQuery();
            String name = null;
            if (query != null && query.startsWith("name=")) {
                name = URLDecoder.decode(query.substring(5), "UTF-8");
            }

            dash.data.BackupManager bm = Dash.getBackupManager();
            if (bm == null || name == null) {
                t.sendResponseHeaders(404, 0);
                t.close();
                return;
            }

            File file = bm.getBackupFile(name);
            if (file == null) {
                t.sendResponseHeaders(404, 0);
                t.close();
                return;
            }

            WebActionLogger.logBackup("DOWNLOAD", file.getName() + " from " + getClientIp(t));

            HttpSecurity.applyResponseHeaders(t, configuredHttps());
            t.getResponseHeaders().set("Cache-Control", "no-store");
            t.getResponseHeaders().set("Content-Type", "application/zip");
            t.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + file.getName() + "\"");
            t.sendResponseHeaders(200, file.length());

            try (OutputStream os = t.getResponseBody(); FileInputStream fis = new FileInputStream(file)) {
                byte[] buffer = new byte[8192];
                int len;
                while ((len = fis.read(buffer)) != -1) {
                    os.write(buffer, 0, len);
                }
            }
        }
    }

    private class IconUploadHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!ensureAnyPermission(t, true, "dash.web.settings.icon.write", "dash.web.settings.write")) {
                return;
            }

            if (!"POST".equals(t.getRequestMethod())) {
                t.sendResponseHeaders(405, 0);
                t.close();
                return;
            }

            try {
                byte[] body = readRequestBodyOrReject(t, 2L * 1024L * 1024L);
                if (body == null) return;
                String contentType = t.getRequestHeaders().getFirst("Content-Type");

                if (contentType != null && contentType.contains("multipart/form-data")) {
                    String boundary = multipartBoundary(contentType);
                    byte[] fileData = extractFileFromMultipart(body, boundary);

                    if (fileData != null) {
                        String iconError = dash.security.ServerIcon.validate(fileData);
                        if (iconError != null) {
                            t.getResponseHeaders().add("Content-Type", "application/json");
                            sendResponse(t, "{\"success\": false, \"error\": \"" + iconError + "\"}");
                            return;
                        }
                        File iconFile = new File(dash.Compat.serverRoot(), "server-icon.png");
                        Files.write(iconFile.toPath(), fileData);
                        if (dash.pumpkin.Pumpkin.active()) {
                            dash.pumpkin.Pumpkin.icon(iconFile.getName());
                        }
                        WebActionLogger.logUpload("ICON", "server-icon.png", getClientIp(t));

                        t.getResponseHeaders().add("Content-Type", "application/json");
                        sendResponse(t, "{\"success\": true}");
                        return;
                    }
                }

                t.getResponseHeaders().add("Content-Type", "application/json");
                sendResponse(t, "{\"success\": false, \"error\": \"Invalid upload\"}");
            } catch (Exception e) {
                t.getResponseHeaders().add("Content-Type", "application/json");
                plugin.getLogger().warning("Upload failed: " + e);
                sendResponseWithStatus(t, 400, "{\"success\": false, \"error\": \"Upload failed.\"}");
            }
        }
    }

    private class DatapackUploadHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!ensurePermission(t, "dash.web.datapacks.write", true)) {
                return;
            }

            if (!"POST".equals(t.getRequestMethod())) {
                t.sendResponseHeaders(405, 0);
                t.close();
                return;
            }

            try {
                byte[] body = readRequestBodyOrReject(t, 64L * 1024L * 1024L);
                if (body == null) return;
                String contentType = t.getRequestHeaders().getFirst("Content-Type");

                if (contentType != null && contentType.contains("multipart/form-data")) {
                    String boundary = multipartBoundary(contentType);
                    byte[] fileData = extractFileFromMultipart(body, boundary);
                    String fileName = extractFileNameFromMultipart(body, boundary);

                    if (fileData != null && fileName != null) {
                        boolean success = dash.data.DatapackManager.uploadDatapack(fileName, fileData);
                        if (success) {
                            WebActionLogger.logUpload("DATAPACK", fileName, getClientIp(t));
                        }
                        t.getResponseHeaders().add("Content-Type", "application/json");
                        sendResponse(t, "{\"success\": " + success + "}");
                        return;
                    }
                }

                t.getResponseHeaders().add("Content-Type", "application/json");
                sendResponse(t, "{\"success\": false, \"error\": \"Invalid upload\"}");
            } catch (Exception e) {
                t.getResponseHeaders().add("Content-Type", "application/json");
                plugin.getLogger().warning("Upload failed: " + e);
                sendResponseWithStatus(t, 400, "{\"success\": false, \"error\": \"Upload failed.\"}");
            }
        }
    }

    private class BridgePlayersHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!"GET".equalsIgnoreCase(t.getRequestMethod())) {
                sendResponseWithStatus(t, 405, "Method not allowed");
                return;
            }
            if (!ensureBridgeBearer(t)) return;
            StringBuilder json = new StringBuilder("[");
            boolean first = true;
            Set<String> onlineNames = new HashSet<>();
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (!first) json.append(',');
                first = false;
                String uuid = player.getUniqueId().toString();
                onlineNames.add(player.getName().toLowerCase(Locale.ROOT));
                WebAuth.UserInfo linked = auth.findLinkedUser(player.getName(), uuid);
                String linkedUser = linked == null ? "" : linked.username() + " · " + linked.role();
                String world = player.getWorld() == null ? "Unknown" : Worlds.name(player.getWorld());
                json.append("{\"name\":\"").append(jsonEscape(player.getName()))
                        .append("\",\"uuid\":\"").append(jsonEscape(uuid))
                        .append("\",\"world\":\"").append(jsonEscape(world))
                        .append("\",\"ping\":\"").append(player.getPing()).append(" ms")
                        .append("\",\"linkedUser\":\"").append(jsonEscape(linkedUser)).append("\",\"online\":true}");
            }
            for (WebAuth.UserInfo user : auth.getUsers().values()) {
                String linkedPlayer = user.linkedPlayer();
                if (linkedPlayer == null || linkedPlayer.isBlank() || "N/A".equalsIgnoreCase(linkedPlayer)
                        || onlineNames.contains(linkedPlayer.toLowerCase(Locale.ROOT))) continue;
                if (!first) json.append(',');
                first = false;
                json.append("{\"name\":\"").append(jsonEscape(linkedPlayer))
                        .append("\",\"uuid\":\"\",\"world\":\"Offline\",\"ping\":\"-\",\"linkedUser\":\"")
                        .append(jsonEscape(user.username() + " · " + user.role())).append("\",\"online\":false}");
            }
            json.append(']');
            t.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            sendResponse(t, json.toString());
        }
    }

    private class PlayerProfileHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!ensurePermission(t, "dash.web.players.read", true)) {
                return;
            }

            // Parse the parameter itself: "name=x&foo=1" used to be read as the player "x&foo=1".
            String name = getQueryParam(t.getRequestURI().getRawQuery(), "name");

            if (name == null || name.isBlank()) {
                t.sendResponseHeaders(400, 0);
                t.close();
                return;
            }

            dash.data.PlayerDataManager pdm = Dash.getPlayerDataManager();
            if (pdm == null) {
                t.getResponseHeaders().add("Content-Type", "application/json");
                sendResponse(t, "{\"error\": \"Player data not available\"}");
                return;
            }

            dash.data.PlayerDataManager.PlayerInfo info = pdm.getPlayerInfo(name);
            if (info == null) {
                t.getResponseHeaders().add("Content-Type", "application/json");
                sendResponse(t, "{\"error\": \"Player not found\"}");
                return;
            }

            StringBuilder json = new StringBuilder();
            json.append("{\"uuid\":\"").append(info.uuid()).append("\",");
            json.append("\"name\":\"").append(jsonEscape(info.name())).append("\",");
            json.append("\"firstJoin\":").append(info.firstJoin()).append(",");
            json.append("\"lastJoin\":").append(info.lastJoin()).append(",");
            json.append("\"playtime\":\"").append(info.getFormattedPlaytime()).append("\",");
            json.append("\"sessions\":[");

            var sessions = pdm.getPlayerSessions(info.uuid(), 10);
            for (int i = 0; i < sessions.size(); i++) {
                var s = sessions.get(i);
                if (i > 0)
                    json.append(",");
                json.append("{\"join\":").append(s.joinTime()).append(",\"duration\":\"").append(s.getDuration())
                        .append("\"}");
            }
            json.append("],\"notes\":[");

            var notes = pdm.getPlayerNotes(info.uuid());
            for (int i = 0; i < notes.size(); i++) {
                var n = notes.get(i);
                if (i > 0)
                    json.append(",");
                json.append("{\"id\":").append(n.id()).append(",\"admin\":\"").append(jsonEscape(n.adminName()))
                        .append("\",\"note\":\"").append(jsonEscape(n.note())).append("\",\"time\":")
                        .append(n.createdAt()).append("}");
            }
            json.append("]}");

            t.getResponseHeaders().add("Content-Type", "application/json");
            sendResponse(t, json.toString());
        }
    }

    private byte[] extractFileFromMultipart(byte[] body, String boundary) {
        try {
            String bodyStr = new String(body, StandardCharsets.ISO_8859_1);
            String delimiter = "--" + boundary;
            int start = bodyStr.indexOf(delimiter);
            if (start == -1)
                return null;

            int headerEnd = bodyStr.indexOf("\r\n\r\n", start);
            if (headerEnd == -1)
                return null;

            int contentStart = headerEnd + 4;
            int contentEnd = bodyStr.indexOf("\r\n" + delimiter, contentStart);
            if (contentEnd == -1)
                return null;

            return Arrays.copyOfRange(body, contentStart, contentEnd);
        } catch (Exception e) {
            return null;
        }
    }

    private String extractFileNameFromMultipart(byte[] body, String boundary) {
        try {
            String bodyStr = new String(body, StandardCharsets.UTF_8);
            int fnIndex = bodyStr.indexOf("filename=\"");
            if (fnIndex == -1)
                return "upload.zip";

            int fnStart = fnIndex + 10;
            int fnEnd = bodyStr.indexOf("\"", fnStart);
            if (fnEnd == -1)
                return "upload.zip";

            return bodyStr.substring(fnStart, fnEnd);
        } catch (Exception e) {
            return "upload.zip";
        }
    }

    private class FileUploadHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!ensurePermission(t, "dash.web.files.write", true)) {
                return;
            }
            if (!"POST".equals(t.getRequestMethod())) {
                t.sendResponseHeaders(405, 0);
                t.close();
                return;
            }

            try {
                byte[] body = readRequestBodyOrReject(t, 64L * 1024L * 1024L);
                if (body == null) return;
                String contentType = t.getRequestHeaders().getFirst("Content-Type");

                if (contentType != null && contentType.contains("multipart/form-data")) {
                    String boundary = multipartBoundary(contentType);
                    byte[] fileData = extractFileFromMultipart(body, boundary);
                    String fileName = extractFileNameFromMultipart(body, boundary);
                    String path = extractFormField(body, boundary, "path");
                    String fullPath = extractFormField(body, boundary, "fullpath");

                    if (fileData != null && fileName != null) {
                        File serverDir = dash.Compat.serverRoot();
                        File targetFile;

                        if (fullPath != null && !fullPath.isEmpty()) {
                            fullPath = fullPath.replaceAll("\\.\\.", "").replaceAll("//+", "/");
                            targetFile = new File(serverDir, fullPath);
                        } else {
                            fileName = fileName.replaceAll("[^a-zA-Z0-9._-]", "_");
                            File targetDir = path != null && !path.isEmpty() ? new File(serverDir, path) : serverDir;
                            targetFile = new File(targetDir, fileName);
                        }

                        if (targetFile.getCanonicalFile().toPath().startsWith(serverDir.getCanonicalFile().toPath())) {
                            if (isProtectedLockFile(targetFile) || isProtectedLockFile(targetFile.getCanonicalFile())) {
                                t.getResponseHeaders().add("Content-Type", "application/json");
                                sendResponse(t, "{\"success\": false, \"error\": \"Protected lock file upload blocked\"}");
                                return;
                            }
                            String uploadBlocked = dash.security.FileUploadPolicy.blockedReason(
                                    serverDir.getCanonicalFile().toPath(), targetFile.getCanonicalFile().toPath(),
                                    targetFile.getName(), PLUGIN_JAR_FOLDERS);
                            if (uploadBlocked != null) {
                                WebActionLogger.log("UPLOAD_BLOCKED", "path=" + serverDir.getCanonicalFile().toPath()
                                        .relativize(targetFile.getCanonicalFile().toPath()) + " reason=" + uploadBlocked,
                                        getSessionUser(t), getClientIp(t));
                                t.getResponseHeaders().add("Content-Type", "application/json");
                                sendResponse(t, "{\"success\": false, \"error\": \"" + jsonEscape(uploadBlocked) + "\"}");
                                return;
                            }
                            File parentDir = targetFile.getParentFile();
                            if (parentDir != null && !parentDir.exists()) {
                                parentDir.mkdirs();
                            }
                            boolean overwritten = targetFile.exists();
                            Files.write(targetFile.toPath(), fileData);
                            WebActionLogger.logUpload("FILE", serverDir.getCanonicalFile().toPath()
                                    .relativize(targetFile.getCanonicalFile().toPath()).toString().replace('\\', '/')
                                    + (overwritten ? " (replaced existing file)" : ""), getClientIp(t));
                            t.getResponseHeaders().add("Content-Type", "application/json");
                            sendResponse(t, "{\"success\": true}");
                            return;
                        }
                    }
                }
                t.getResponseHeaders().add("Content-Type", "application/json");
                sendResponse(t, "{\"success\": false, \"error\": \"Invalid upload\"}");
            } catch (Exception e) {
                plugin.getLogger().warning("File upload failed: " + e);
                t.getResponseHeaders().add("Content-Type", "application/json");
                sendResponseWithStatus(t, 400, "{\"success\": false, \"error\": \"Upload failed.\"}");
            }
        }
    }

    /** Boundary of a multipart body; throws IllegalArgumentException (answered with 400) when it is missing. */
    private static String multipartBoundary(String contentType) {
        if (contentType == null) {
            throw new IllegalArgumentException("Missing content type.");
        }
        int index = contentType.indexOf("boundary=");
        if (index < 0 || index + 9 >= contentType.length()) {
            throw new IllegalArgumentException("Missing multipart boundary.");
        }
        String boundary = contentType.substring(index + 9).trim();
        int semicolon = boundary.indexOf(';');
        if (semicolon >= 0) {
            boundary = boundary.substring(0, semicolon).trim();
        }
        if (boundary.length() > 2 && boundary.startsWith("\"") && boundary.endsWith("\"")) {
            boundary = boundary.substring(1, boundary.length() - 1);
        }
        if (boundary.isBlank() || boundary.length() > 200) {
            throw new IllegalArgumentException("Invalid multipart boundary.");
        }
        return boundary;
    }

    private class PluginUploadHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange t) throws IOException {
            if (!ensurePermission(t, "dash.web.plugins.manage", true)) {
                return;
            }
            if (!"POST".equals(t.getRequestMethod())) {
                t.sendResponseHeaders(405, 0);
                t.close();
                return;
            }

            try {
                byte[] body = readRequestBodyOrReject(t, 64L * 1024L * 1024L);
                if (body == null) return;
                String contentType = t.getRequestHeaders().getFirst("Content-Type");

                if (contentType != null && contentType.contains("multipart/form-data")) {
                    String boundary = multipartBoundary(contentType);
                    byte[] fileData = extractFileFromMultipart(body, boundary);
                    String fileName = extractFileNameFromMultipart(body, boundary);

                    if (fileData != null && fileName != null
                            && fileName.toLowerCase(Locale.ROOT).endsWith(".jar")) {
                        File pluginsDir = new File(dash.Compat.serverRoot(), "plugins");
                        fileName = fileName.replaceAll("[^a-zA-Z0-9._-]", "_");
                        File ownJar = ownJarFile();
                        if (ownJar != null && (ownJar.getName().equalsIgnoreCase(fileName)
                                || "dash-update.jar".equalsIgnoreCase(fileName))) {
                            t.getResponseHeaders().add("Content-Type", "application/json");
                            sendResponseWithStatus(t, 409, "{\"success\": false, \"error\": \"The running Dash jar cannot be replaced by an upload. Use Updates instead.\"}");
                            return;
                        }
                        dash.security.JarUploadSecurity.validateArchive(
                                fileData, Set.of("plugin.yml", "paper-plugin.yml"));
                        boolean replacing = Files.exists(pluginsDir.toPath().resolve(fileName));
                        Path targetFile = dash.security.JarUploadSecurity.writeAtomically(
                                pluginsDir.toPath(), fileName, fileData);
                        WebActionLogger.logUpload("PLUGIN", fileName + " sha256=" + sha256Hex(fileData)
                                + (replacing ? " (replaced existing jar)" : ""), getClientIp(t));
                        t.getResponseHeaders().add("Content-Type", "application/json");
                        sendResponse(t, "{\"success\": true, \"message\": \"Plugin uploaded to "
                                + jsonEscape(targetFile.getFileName().toString()) + ". Restart to load.\"}");
                        return;
                    }
                }
                t.getResponseHeaders().add("Content-Type", "application/json");
                sendResponseWithStatus(t, 400, "{\"success\": false, \"error\": \"Only .jar files allowed\"}");
            } catch (IOException e) {
                // Validation messages of JarUploadSecurity start with "JAR"; anything else is an I/O detail to keep private.
                boolean validation = e.getMessage() != null && e.getMessage().startsWith("JAR");
                if (!validation) {
                    plugin.getLogger().warning("Plugin upload failed: " + e);
                }
                t.getResponseHeaders().add("Content-Type", "application/json");
                sendResponseWithStatus(t, validation ? 422 : 400, "{\"success\": false, \"error\": \""
                        + (validation ? jsonEscape(e.getMessage()) : "Upload failed.") + "\"}");
            } catch (Exception e) {
                plugin.getLogger().warning("Plugin upload failed: " + e);
                t.getResponseHeaders().add("Content-Type", "application/json");
                sendResponseWithStatus(t, 400, "{\"success\": false, \"error\": \"Upload failed.\"}");
            }
        }
    }

    private static String sha256Hex(byte[] data) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));
        } catch (java.security.NoSuchAlgorithmException ex) {
            return "unavailable";
        }
    }

    private String extractFormField(byte[] body, String boundary, String fieldName) {
        try {
            String bodyStr = new String(body, StandardCharsets.UTF_8);
            String search = "name=\"" + fieldName + "\"";
            int fieldIdx = bodyStr.indexOf(search);
            if (fieldIdx == -1)
                return null;

            int valueStart = bodyStr.indexOf("\r\n\r\n", fieldIdx) + 4;
            int valueEnd = bodyStr.indexOf("\r\n--", valueStart);
            if (valueEnd == -1)
                return null;

            return bodyStr.substring(valueStart, valueEnd).trim();
        } catch (Exception e) {
            return null;
        }
    }

    /** True for an empty value or a whole number within [min, max]; used for server.properties distances. */
    private static boolean distanceInRange(String raw, int min, int max) {
        if (raw == null || raw.isBlank()) {
            return true;
        }
        String value = raw.trim();
        if (!value.matches("\\d{1,3}")) {
            return false;
        }
        int number = Integer.parseInt(value);
        return number >= min && number <= max;
    }

    private boolean isProtectedLockFile(File file) {
        if (file == null) {
            return false;
        }
        // The panel's own data folder (password hashes, secrets, sessions, databases) is never file-manager territory.
        if (dash.security.PanelFileGuard.isPanelData(plugin.getDataFolder(), file)) {
            return true;
        }
        // Windows drops trailing dots and spaces, so "x.lock." is the lock file "x.lock".
        String name = dash.security.FileUploadPolicy.bareName(file.getName());
        return "session.lock".equals(name)
                || name.endsWith(".lock")
                || name.endsWith(".lck")
                || name.endsWith(".pid");
    }

    private static final List<String> PLUGIN_JAR_FOLDERS = List.of("plugins", "plugins/update");
    private static final List<String> DEFAULT_PLUGIN_DOWNLOAD_HOSTS = List.of("cdn.modrinth.com");

    private static String downloadHost(String rawUrl) {
        try {
            String host = java.net.URI.create(rawUrl == null ? "" : rawUrl.trim()).getHost();
            return host == null ? "?" : host.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException ex) {
            return "?";
        }
    }

    /** Null when the host may be used; the direct installer accepts other hosts only when the operator confirms it. */
    private String pluginDownloadHostProblem(String rawUrl, boolean allowOtherHost) {
        String host = downloadHost(rawUrl);
        if ("?".equals(host)) {
            return null; // installFromUrl reports the malformed URL itself
        }
        List<String> allowed = new ArrayList<>(DEFAULT_PLUGIN_DOWNLOAD_HOSTS);
        for (String configured : plugin.getConfig().getStringList("plugin-browser.allowed-hosts")) {
            if (configured != null && !configured.isBlank()) {
                allowed.add(configured.trim().toLowerCase(Locale.ROOT));
            }
        }
        for (String candidate : allowed) {
            if (host.equals(candidate) || host.endsWith("." + candidate)) {
                return null;
            }
        }
        if (allowOtherHost) {
            return null;
        }
        return "The download host " + host + " is not on the trusted list. Tick \"Allow other download hosts\" to install from it anyway.";
    }

    /** Keeps a copy of a jar that is about to be replaced (last five per file name). */
    private void keepReplacedJar(Path existingJar) {
        try {
            if (existingJar == null || !Files.isRegularFile(existingJar)) {
                return;
            }
            Path archive = plugin.getDataFolder().toPath().resolve("backups").resolve("replaced-jars");
            Files.createDirectories(archive);
            String base = existingJar.getFileName().toString();
            Files.copy(existingJar, archive.resolve(base + "." + System.currentTimeMillis() + ".bak"));
            try (java.util.stream.Stream<Path> files = Files.list(archive)) {
                List<Path> copies = files.filter(p -> p.getFileName().toString().startsWith(base + "."))
                        .sorted(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed()).toList();
                for (int i = 5; i < copies.size(); i++) {
                    Files.deleteIfExists(copies.get(i));
                }
            }
        } catch (IOException ex) {
            plugin.getLogger().warning("Could not keep a copy of the replaced jar: " + ex.getMessage());
        }
    }

    /** Exception text that is safe to show: no file system paths. */
    private static String safeFailureMessage(Exception ex) {
        String message = ex.getMessage();
        if (message == null || message.isBlank() || message.contains("/") || message.contains("\\")) {
            return "see the server log";
        }
        return message.length() > 160 ? message.substring(0, 160) : message;
    }

    /** The server folder itself, the plugins folder and every loaded world folder must never be deleted or renamed. */
    private boolean isProtectedFolder(File canonicalRoot, File canonicalTarget) throws IOException {
        if (canonicalTarget.equals(canonicalRoot) || canonicalTarget.equals(new File(canonicalRoot, "plugins").getCanonicalFile())) {
            return true;
        }
        for (World world : Worlds.all()) {
            if (world.getWorldFolder().getCanonicalFile().equals(canonicalTarget)) {
                return true;
            }
        }
        return false;
    }

    /** The jar this plugin is loaded from, or null when it cannot be determined. */
    private File ownJarFile() {
        try {
            return new File(plugin.getClass().getProtectionDomain().getCodeSource().getLocation().toURI())
                    .getCanonicalFile();
        } catch (Exception ex) {
            return null;
        }
    }

    private boolean deleteRecursively(File target) {
        if (target == null || !target.exists()) {
            return false;
        }
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (isProtectedLockFile(child)) {
                        continue;
                    }
                    if (!deleteRecursively(child)) {
                        return false;
                    }
                }
            }
        }
        return target.delete();
    }
}
