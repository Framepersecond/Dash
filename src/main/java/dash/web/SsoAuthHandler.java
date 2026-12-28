package dash.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import dash.AdminWebServer;
import dash.WebActionLogger;
import dash.WebAuth;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import dash.security.BasePath;
import dash.security.SsoSignature;

public class SsoAuthHandler implements HttpHandler {

    private static final ConcurrentHashMap<String, Long> USED_SIGNATURES = new ConcurrentHashMap<>();

    /** The signature replay cache shared with the signed-query bootstrap in {@code AdminWebServer}. */
    public static ConcurrentHashMap<String, Long> replayCache() {
        return USED_SIGNATURES;
    }

    private final JavaPlugin plugin;
    private final WebAuth auth;
    private final AdminWebServer webServer;

    public SsoAuthHandler(JavaPlugin plugin, WebAuth auth, AdminWebServer webServer) {
        this.plugin = plugin;
        this.auth = auth;
        this.webServer = webServer;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(405, -1);
            exchange.close();
            return;
        }

        if (!plugin.getConfig().getBoolean("bridge.enabled", true)) {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
            return;
        }

        Map<String, String> query = parseQuery(exchange.getRequestURI().getRawQuery());
        String username = query.get("user");
        String timestampRaw = query.get("timestamp");
        String signature = query.get("signature");

        // Missing SSO params means this is not a signed SSO attempt.
        if (signature == null || username == null || timestampRaw == null) {
            redirect(exchange, "/login");
            return;
        }

        if (username.isBlank()) {
            redirect(exchange, "/login?error=sso_invalid");
            return;
        }
        String normalizedUser = username.trim();

        String bridgeSecret = plugin.getConfig().getString("bridge.secret", "").trim();
        SsoSignature.Status status = SsoSignature.verify(normalizedUser, timestampRaw, signature, bridgeSecret,
                System.currentTimeMillis(), USED_SIGNATURES);
        if (status != SsoSignature.Status.OK) {
            webServer.logRejectedSso(exchange, normalizedUser, status);
            redirect(exchange, status == SsoSignature.Status.EXPIRED ? "/login?error=sso_expired" : "/login?error=sso_invalid");
            return;
        }

        if (auth.isSetupRequired()) {
            webServer.sendUnclaimedPage(exchange, normalizedUser, query.get("master_url"));
            return;
        }

        // The one NeoDash user the main admin linked with their own account comes in as the main admin.
        AdminWebServer.LinkedSignIn linked = webServer.signInLinkedOwner(exchange, normalizedUser, timestampRaw,
                query.get("role"), query.get("grant"), bridgeSecret);
        if (linked != AdminWebServer.LinkedSignIn.NOT_LINKED) {
            if (linked.accepted()) {
                persistNeoDashReturnUrls(query, normalizedUser, timestampRaw, bridgeSecret, true);
            }
            redirect(exchange, linked.accepted() ? linked.landing() : "/login?error=sso_invalid");
            return;
        }

        WebAuth.BridgeSsoResult result = auth.getOrCreateBridgeUserForSso(normalizedUser);
        String sessionUser = result.username() == null ? normalizedUser : result.username();
        // NeoDash vouches for its users with a second, role-bound signature: approve them right away.
        String grantRole = query.getOrDefault("role", "").trim().toUpperCase(Locale.ROOT);
        if (SsoSignature.grant(normalizedUser, timestampRaw, grantRole, query.get("grant"), bridgeSecret) == SsoSignature.Grant.VALID
                && plugin.getConfig().getBoolean("bridge.trust_neodash_roles", true)
                && auth.approveBridgeUserFromNeoDash(sessionUser, grantRole).success()) {
            WebActionLogger.log("SSO_APPROVED_BY_NEODASH", "user=" + sessionUser + " role=" + grantRole);
            result = new WebAuth.BridgeSsoResult(result.created(), true, sessionUser, null);
        }
        if (!result.approved() || !isApprovedBridgeUser(sessionUser)) {
            redirect(exchange, "/waiting-room?user=" + encode(normalizedUser));
            return;
        }

        persistNeoDashReturnUrls(query, normalizedUser, timestampRaw, bridgeSecret, false);
        webServer.createAuthenticatedSession(exchange, sessionUser);
        redirect(exchange, "/");
    }

    private void persistNeoDashReturnUrls(Map<String, String> query, String user, String timestamp, String secret, boolean mainAdmin) {
        String masterUrl = query.getOrDefault("master_url", "").trim();
        String restartUrl = query.getOrDefault("restart_url", "").trim();
        if (!mainAdmin && !SsoSignature.mayStoreUrls(user, timestamp, masterUrl, restartUrl, query.get("ret"), secret,
                plugin.getConfig().getString("bridge.master_url", ""))) {
            return;
        }
        boolean changed = false;
        if (isSafePanelUrl(masterUrl)) {
            plugin.getConfig().set("bridge.master_url", masterUrl);
            changed = true;
        }
        if (isSafePanelUrl(restartUrl)) {
            plugin.getConfig().set("bridge.restart_url", restartUrl);
            changed = true;
        }
        if (changed) {
            plugin.saveConfig();
        }
    }

    private boolean isSafePanelUrl(String value) {
        String lower = value == null ? "" : value.toLowerCase(Locale.ROOT).trim();
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    private boolean isApprovedBridgeUser(String username) {
        if (username == null || username.isBlank()) {
            return false;
        }
        WebAuth.UserInfo info = auth.getUsers().get(username);
        return info != null && info.bridgeUser() && info.bridgeApproved();
    }

    private void redirect(HttpExchange exchange, String location) throws IOException {
        exchange.getResponseHeaders().set("Location",
                BasePath.rewriteLocation(location, BasePath.forRequest(exchange, null)));
        exchange.sendResponseHeaders(302, -1);
        exchange.close();
    }

    private Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> values = new HashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) {
            return values;
        }

        String[] parts = rawQuery.split("&");
        for (String part : parts) {
            String[] kv = part.split("=", 2);
            if (kv.length == 2) {
                String key = URLDecoder.decode(kv[0], StandardCharsets.UTF_8);
                String value = URLDecoder.decode(kv[1], StandardCharsets.UTF_8);
                values.put(key, value);
            }
        }
        return values;
    }

    public static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }
}
