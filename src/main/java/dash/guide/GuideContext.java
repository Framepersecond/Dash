package dash.guide;

import dash.api.ApiKeyStore;
import dash.feature.FeatureHost;
import dash.feature.PublicAddress;
import dash.feature.PublicSite;
import dash.mcp.McpAccessModule;
import dash.mcp.McpState;
import dash.mfa.TwoFactorService;
import dash.restart.RestartEngine;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * What the guide may look at for one viewer: the configuration through the feature host, the platform-free services (two-factor,
 * API tokens, MCP switch, restart engine, public website) and the {@link GuideFacts} of the platform. Only reads; it never changes
 * a setting and never returns a secret, only whether one is set.
 */
public final class GuideContext {
    private final FeatureHost host;
    private final String user;
    private final GuideFacts facts;

    public GuideContext(FeatureHost host, String user, GuideFacts facts) {
        this.host = host;
        this.user = user == null ? "" : user;
        this.facts = facts == null ? new GuideFacts() {
        } : facts;
    }

    public FeatureHost host() {
        return host;
    }

    public String user() {
        return user;
    }

    public GuideFacts facts() {
        return facts;
    }

    // ------------------------------------------------------------------ config

    public boolean bool(String key, boolean fallback) {
        return host.configBoolean(key, fallback);
    }

    public String str(String key) {
        String value = host.configString(key, "");
        return value == null ? "" : value.trim();
    }

    /** True when a text setting holds something; the value itself is never handed on. */
    public boolean isSet(String key) {
        return !str(key).isEmpty();
    }

    /** Switch of a community feature module ({@code features.<id>.enabled}, off until somebody switches it on). */
    public boolean featureOn(String moduleId) {
        return bool("features." + moduleId + ".enabled", false);
    }

    // ------------------------------------------------------------------ rights

    public boolean can(String permission) {
        return permission == null || permission.isEmpty() || host.hasPermission(user, permission);
    }

    /** The main admin, or an admin while the main admin has not reserved it. */
    public boolean manager() {
        return dash.feature.Manage.may(host, user);
    }

    public boolean mainAdmin() {
        return host.isMainAdmin(user);
    }

    /** The name of the main admin (the one who can switch the community tools on), or "" when it cannot be found. */
    public String mainAdminName() {
        try {
            TwoFactorService.Directory d = twoFactor().directory();
            for (String name : d.users()) {
                if (d.mainAdmin(name)) {
                    return name;
                }
            }
        } catch (RuntimeException ignored) {
            // unknown
        }
        return "";
    }

    // ------------------------------------------------------------------ services

    public TwoFactorService twoFactor() {
        return TwoFactorService.forDir(host.dataDir());
    }

    public int accounts() {
        try {
            return twoFactor().directory().users().size();
        } catch (RuntimeException ex) {
            return 0;
        }
    }

    public PublicSite site() {
        return PublicSite.of(host);
    }

    public boolean siteOn() {
        PublicSite s = site();
        return s != null && s.settings().enabled();
    }

    public boolean addressKnown() {
        return PublicAddress.info(host).source() != PublicAddress.Source.NONE;
    }

    public boolean apiOn() {
        return bool("api.enabled", false);
    }

    public int apiTokens() {
        try {
            return ApiKeyStore.forFile(host.dataDir().resolve("api-keys.txt")).activeCount();
        } catch (RuntimeException ex) {
            return 0;
        }
    }

    public boolean mcpOn() {
        try {
            return McpState.forDir(McpAccessModule.mcpDir(host.dataDir())).enabled();
        } catch (RuntimeException ex) {
            return false;
        }
    }

    public int restartSchedules() {
        RestartEngine e = RestartEngine.Holder.current();
        return e == null ? 0 : e.schedules().size();
    }

    /** True when the backup folder of Dash holds at least one file. */
    public boolean hasLocalBackup() {
        Path base = host.dataDir().resolve("backups");
        try (java.util.stream.Stream<Path> files = Files.isDirectory(base) ? Files.list(base) : java.util.stream.Stream.<Path>empty()) {
            return files.findAny().isPresent();
        } catch (java.io.IOException | RuntimeException ex) {
            return false;
        }
    }

    public List<String> accountNames() {
        try {
            return twoFactor().directory().users();
        } catch (RuntimeException ex) {
            return List.of();
        }
    }
}
