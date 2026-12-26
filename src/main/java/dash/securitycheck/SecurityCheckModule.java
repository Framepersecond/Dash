package dash.securitycheck;

import dash.api.ApiKey;
import dash.api.ApiKeyStore;
import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.feature.PublicSite;
import dash.mfa.TwoFactorPolicy;
import dash.mfa.TwoFactorService;
import dash.rotation.SecretTools;
import dash.sessions.SessionAccess;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;

/**
 * "Security check" page: one traffic-light list of the things that most often go wrong on a panel (admins without a
 * second factor, proxy and client-address settings, plain HTTP on a public address, old secrets, an outdated panel or
 * Java, ports open on every interface, risky defaults), each with one sentence and a link to where it is fixed. Read
 * only, no network calls (the update state comes from the existing update check's cache). Platform free, identical in
 * Dash, ForgeDash and FabricDash; platform facts come through {@link SecurityPlatform}.
 */
public final class SecurityCheckModule implements FeatureModule {
    public static final String ID = "security-check";
    public static final String PERMISSION = "dash.web.settings.read";
    public static final String KEY_MAX_AGE = "features.security-check.secret-max-age-days";
    public static final int DEFAULT_MAX_AGE = 90;
    static final String PAGE = "/security-check";
    static final String INTRO = "A quick look at the settings that most often weaken a panel. Nothing here is changed automatically; follow the links to fix an item.";

    private final LongSupplier clock;
    private volatile FeatureHost host;
    private volatile SecretAges ages;

    public SecurityCheckModule() {
        this(System::currentTimeMillis);
    }

    public SecurityCheckModule(LongSupplier clock) {
        this.clock = clock;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Security check";
    }

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
        this.ages = new SecretAges(host.moduleDataDir(ID).resolve("secret-ages.txt"), clock);
    }

    @Override
    public List<Route> routes() {
        return List.of(Route.get(PAGE, PERMISSION, this::page));
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Security check", PAGE, "health_and_safety", PERMISSION).inGroup("Admin"));
    }

    @Override
    public List<String> translations() {
        List<String> out = new ArrayList<>(SecurityCheck.TEXTS);
        out.add(INTRO);
        out.add("This page is not available right now.");
        return out;
    }

    private FeatureResponse page(FeatureRequest r) {
        FeatureHost h = host;
        if (h == null) {
            return FeatureResponse.page("Security check", dash.web.M3.banner("info", "This page is not available right now.", "info"));
        }
        return FeatureResponse.page("Security check", SecurityCheck.render(items(h), INTRO));
    }

    /** The checks of the security page, for the in-game summary (empty while the module has no host). */
    public List<SecurityCheck.Item> currentChecks() {
        FeatureHost h = host;
        return h == null ? List.of() : items(h);
    }

    /** All checks with the facts of this panel. */
    List<SecurityCheck.Item> items(FeatureHost h) {
        long now = clock.getAsLong();
        int maxAge = (int) Math.max(1, Math.min(3650, h.configLong(KEY_MAX_AGE, DEFAULT_MAX_AGE)));
        boolean https = h.configBoolean("ssl-enabled", h.configBoolean("ssl.enabled", false));
        String panelUrl = h.configString("panel-url", "");
        boolean allowList = h.configBoolean("features.ip-allowlist.enabled", false);
        List<SecurityCheck.Item> items = new ArrayList<>();

        // second factor
        TwoFactorService twoFactor = null;
        try {
            twoFactor = TwoFactorService.forDir(h.dataDir());
        } catch (RuntimeException ex) {
            h.warn("Security check: two-factor state not available", ex);
        }
        int admins = 0;
        int protectedAdmins = 0;
        String mainAdmin = "";
        if (twoFactor != null) {
            TwoFactorService.Directory dir = twoFactor.directory();
            for (String user : dir.users()) {
                if (dir.bridgeUser(user)) {
                    continue;
                }
                boolean main = dir.mainAdmin(user);
                String role = dir.roleOf(user) == null ? "" : dir.roleOf(user);
                if (main) {
                    mainAdmin = user;
                }
                if (main || role.equalsIgnoreCase("ADMIN") || role.equalsIgnoreCase("MAIN_ADMIN")) {
                    admins++;
                    if (twoFactor.hasAnyMethod(user)) {
                        protectedAdmins++;
                    }
                }
            }
        }
        items.add(SecurityCheck.twoFactor(admins, protectedAdmins, twoFactor != null && twoFactor.usable(), "/security"));

        // proxy and transport
        List<String> ips = new ArrayList<>();
        SessionAccess sessions = SessionAccess.Holder.current();
        if (sessions != null) {
            for (SessionAccess.Entry e : sessions.listAll()) {
                if (e.ip() != null && !e.ip().isBlank() && !e.bridge()) {
                    ips.add(e.ip());
                }
            }
        }
        items.add(SecurityCheck.proxy(new SecurityCheck.ProxyFacts(h.configString("proxy.client-ip", "auto"),
                h.configBoolean("proxy.trust-forwarded-headers", false), h.configString("proxy.trusted-proxies", ""), panelUrl, https,
                allowList, ips), "/ip-allowlist"));
        items.add(SecurityCheck.transport(panelUrl, https, "/plugin-settings"));

        // secrets
        String bridge = h.configString("bridge.secret", "");
        long since = ages.since("bridge", bridge == null || bridge.isBlank() ? "" : SecretTools.fingerprint(bridge));
        List<SecurityCheck.Secret> secrets = List.of(new SecurityCheck.Secret("Bridge secret", bridge != null && !bridge.isBlank(),
                SecretTools.validSecret(bridge), ages.ageDays(since), since));
        int tokens = 0;
        int oldTokens = 0;
        try {
            for (ApiKey key : ApiKeyStore.forFile(h.dataDir().resolve("api-keys.txt")).list()) {
                if (!key.isToken() || key.revoked()) {
                    continue;
                }
                tokens++;
                if ((now - key.createdAtEpochMillis()) / 86_400_000L >= maxAge) {
                    oldTokens++;
                }
            }
        } catch (RuntimeException ex) {
            h.warn("Security check: API tokens not available", ex);
        }
        items.add(SecurityCheck.secrets(secrets, tokens, oldTokens, maxAge, "/secret-rotation"));

        // versions
        SecurityPlatform platform = SecurityPlatform.Holder.current();
        items.add(platform == null
                ? new SecurityCheck.Item("version", "system_update", "Panel version", SecurityCheck.Status.INFO,
                        "The update state is not available on this platform.", "Open updates", "/updates")
                : SecurityCheck.version(platform.panelVersion(), platform.updateCheckEnabled(), platform.lastUpdateCheck(), platform.lastUpdateError(),
                        platform.updateAvailable(), platform.latestKnownVersion(), now, "/updates"));
        items.add(javaItem(now));

        // ports
        List<SecurityCheck.Listener> listeners = new ArrayList<>();
        listeners.add(new SecurityCheck.Listener("Panel", "0.0.0.0", (int) h.configLong("port", 8080)));
        try {
            PublicSite site = PublicSite.of(h);
            if (site != null && site.settings().enabled()) {
                listeners.add(new SecurityCheck.Listener("Public website", site.settings().bind(), site.settings().port()));
            }
        } catch (RuntimeException ignored) {
            // no public site on this panel
        }
        items.add(SecurityCheck.ports(listeners, allowList, "/ip-allowlist"));

        // defaults
        List<String> findings = new ArrayList<>();
        if (twoFactor != null && twoFactor.usable() && twoFactor.policy().mode() == TwoFactorPolicy.Mode.OFF) {
            findings.add("a second factor is optional for everybody");
        }
        if (mainAdmin.toLowerCase(Locale.ROOT).matches("admin|administrator|root|owner")) {
            findings.add("the main admin has the guessable name \"" + mainAdmin + "\"");
        }
        if (h.configBoolean("proxy.trust-forwarded-headers", false)) {
            findings.add("the old switch proxy.trust-forwarded-headers is on");
        }
        items.add(SecurityCheck.defaults(findings, "/security"));
        return items;
    }

    static SecurityCheck.Item javaItem(long now) {
        Runtime.Version v = Runtime.version();
        LocalDate built = null;
        try {
            String date = System.getProperty("java.version.date");
            built = date == null || date.isBlank() ? null : LocalDate.parse(date.trim());
        } catch (RuntimeException ignored) {
            // unknown build date
        }
        return SecurityCheck.java(v.feature(), v.toString(), built, java.time.Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate());
    }
}
