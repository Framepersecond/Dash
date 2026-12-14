package dash.securitycheck;

import dash.security.ClientIp;
import dash.web.M3;

import java.net.URI;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The checks of the "Security check" page as pure functions: every check gets plain facts and answers one {@link Item}
 * (traffic light, one sentence, where to fix it). No check opens a connection, resolves a name or reads a secret; the
 * modules collect the facts. Platform free, identical in Dash, ForgeDash, FabricDash and NeoDash.
 */
public final class SecurityCheck {

    /** OK = green, WARN = yellow, BAD = red, INFO = nothing to judge. */
    public enum Status { OK, WARN, BAD, INFO }

    /** {@code fixHref} may be empty (nothing in the panel fixes it). */
    public record Item(String id, String icon, String title, Status status, String explanation, String fixLabel, String fixHref) {
    }

    /** A secret with its age; {@code days} counts from {@code since} (when the panel first saw this value). */
    public record Secret(String name, boolean configured, boolean valid, long days, long since) {
    }

    /** A listening socket of the panel. {@code bind} is the configured address ("0.0.0.0" = every interface). */
    public record Listener(String name, String bind, int port) {
    }

    /** Facts about how browsers reach the panel. {@code sessionIps}: client addresses of the current sessions. */
    public record ProxyFacts(String clientIpMode, boolean legacyTrustForwarded, String trustedProxies, String panelUrl, boolean https,
            boolean allowListOn, List<String> sessionIps) {
    }

    /** Java 26 (first feature release after 25 LTS) came out on this day; one feature release every six months. */
    private static final LocalDate JAVA_26 = LocalDate.of(2026, 3, 17);
    private static final Set<Integer> LTS = Set.of(8, 11, 17, 21, 25);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);

    private SecurityCheck() {
    }

    // ------------------------------------------------------------------ checks

    public static Item twoFactor(int admins, int protectedAdmins, boolean usable, String fixHref) {
        String title = "Two-factor sign-in for admins";
        if (!usable) {
            return new Item("twofa", "shield_lock", title, Status.BAD,
                    "The two-factor store could not be opened, so no admin can use a second factor right now.", "Open security", fixHref);
        }
        if (admins <= 0) {
            return new Item("twofa", "shield_lock", title, Status.INFO, "There are no admin accounts to check.", "Open security", fixHref);
        }
        String share = protectedAdmins + " of " + admins + " admin" + (admins == 1 ? "" : "s");
        if (protectedAdmins >= admins) {
            return new Item("twofa", "shield_lock", title, Status.OK, share + " use a second factor.", "Open security", fixHref);
        }
        Status status = protectedAdmins * 2 >= admins ? Status.WARN : Status.BAD;
        return new Item("twofa", "shield_lock", title, status, "Only " + share + " use a second factor; a stolen password is enough for the others.",
                "Open security", fixHref);
    }

    public static Item proxy(ProxyFacts f, String fixHref) {
        String title = "Proxy and client address";
        ClientIp.Mode mode = ClientIp.mode(f.clientIpMode(), f.legacyTrustForwarded());
        boolean trustedListed = f.trustedProxies() != null && !f.trustedProxies().isBlank();
        boolean proxied = !f.https() && f.panelUrl() != null && f.panelUrl().trim().toLowerCase(Locale.ROOT).startsWith("https://");
        boolean publicUrl = isPublicUrl(f.panelUrl());
        List<String> ips = f.sessionIps() == null ? List.of() : f.sessionIps();
        boolean allPrivate = !ips.isEmpty() && ips.stream().allMatch(ip -> ClientIp.isTrustedProxy(ClientIp.clean(ip)));
        if (mode == ClientIp.Mode.FORWARDED && !trustedListed) {
            return new Item("proxy", "lan", title, f.allowListOn() ? Status.BAD : Status.WARN,
                    "Forwarding headers are believed from every address, so anyone who reaches the port directly can pretend to be any address"
                            + (f.allowListOn() ? " and slip past the IP allow-list." : "; list your proxy as trusted instead."),
                    "Set trusted proxies", fixHref);
        }
        if (mode == ClientIp.Mode.DIRECT && proxied) {
            return new Item("proxy", "lan", title, Status.WARN,
                    "The panel is reached through a proxy but ignores forwarding headers, so every visitor looks like the proxy in rate limits and the audit log.",
                    "Set trusted proxies", fixHref);
        }
        if (mode == ClientIp.Mode.AUTO && publicUrl && allPrivate && !trustedListed) {
            return new Item("proxy", "lan", title, Status.WARN,
                    "The panel has a public address but every signed-in browser shows a private one: the proxy probably does not send X-Forwarded-For, or it is not trusted.",
                    "Set trusted proxies", fixHref);
        }
        return new Item("proxy", "lan", title, Status.OK,
                mode == ClientIp.Mode.DIRECT ? "Client addresses come straight from the connection and no proxy is configured."
                        : "Forwarding headers are believed only from proxies you run or listed.", "Set trusted proxies", fixHref);
    }

    public static Item transport(String panelUrl, boolean https, String fixHref) {
        String title = "Encrypted connection";
        String url = panelUrl == null ? "" : panelUrl.trim().toLowerCase(Locale.ROOT);
        if (https) {
            return new Item("https", "lock", title, Status.OK, "The panel serves HTTPS itself.", "Open settings", fixHref);
        }
        if (url.startsWith("https://")) {
            return new Item("https", "lock", title, Status.OK, "Browsers use HTTPS; your proxy ends the encryption.", "Open settings", fixHref);
        }
        if (url.startsWith("http://") && isPublicUrl(panelUrl)) {
            return new Item("https", "lock", title, Status.BAD,
                    "The panel is published on a public address with plain HTTP, so passwords and session cookies cross the internet unencrypted.",
                    "Open settings", fixHref);
        }
        if (url.isEmpty()) {
            return new Item("https", "lock", title, Status.INFO,
                    "No public panel address is set; if the panel is reachable from the internet, put it behind HTTPS.", "Open settings", fixHref);
        }
        return new Item("https", "lock", title, Status.OK, "Plain HTTP is used on a local network address only.", "Open settings", fixHref);
    }

    public static Item secrets(List<Secret> secrets, int tokens, int oldTokens, int maxDays, String fixHref) {
        String title = "Secret age";
        List<String> problems = new ArrayList<>();
        boolean invalid = false;
        int configured = 0;
        for (Secret s : secrets) {
            if (!s.configured()) {
                continue;
            }
            configured++;
            if (!s.valid()) {
                invalid = true;
                problems.add(s.name() + " is too weak");
            } else if (s.days() >= maxDays) {
                problems.add(s.name() + " unchanged for " + s.days() + " days");
            }
        }
        if (oldTokens > 0) {
            problems.add(oldTokens + " API token" + (oldTokens == 1 ? "" : "s") + " older than " + maxDays + " days");
        }
        if (!problems.isEmpty()) {
            return new Item("secrets", "key", title, invalid ? Status.BAD : Status.WARN,
                    "Rotate: " + String.join("; ", problems) + ".", "Open secret rotation", fixHref);
        }
        if (configured == 0 && tokens == 0) {
            return new Item("secrets", "key", title, Status.OK, "No bridge secret or API token is in use.", "Open secret rotation", fixHref);
        }
        return new Item("secrets", "key", title, Status.OK, "Every bridge secret and API token is younger than " + maxDays + " days.",
                "Open secret rotation", fixHref);
    }

    public static Item version(String current, boolean checkOn, long lastCheck, String lastError, boolean updateAvailable, String latest,
            long now, String fixHref) {
        String title = "Panel version";
        String running = current == null || current.isBlank() ? "This version" : "Version " + current;
        if (!checkOn) {
            return new Item("version", "system_update", title, Status.WARN,
                    running + " runs with the update check switched off, so you will not hear about security fixes.", "Open updates", fixHref);
        }
        if (updateAvailable) {
            return new Item("version", "system_update", title, Status.WARN,
                    running + " is out of date" + (latest == null || latest.isBlank() ? "" : "; " + latest + " is available") + ".", "Open updates", fixHref);
        }
        if (lastCheck <= 0) {
            return new Item("version", "system_update", title, Status.INFO,
                    running + " has not been compared with the latest release yet.", "Open updates", fixHref);
        }
        if (lastError != null && !lastError.isBlank() && now - lastCheck > 7L * 86_400_000L) {
            return new Item("version", "system_update", title, Status.WARN,
                    "The update check has failed for more than a week (" + lastError + ").", "Open updates", fixHref);
        }
        return new Item("version", "system_update", title, Status.OK,
                running + " is the latest release (checked " + DAY.format(java.time.Instant.ofEpochMilli(lastCheck)) + ").", "Open updates", fixHref);
    }

    /** {@code buildDate} is the {@code java.version.date} of the runtime (may be null). */
    public static Item java(int feature, String version, LocalDate buildDate, LocalDate today) {
        String title = "Java runtime";
        String name = "Java " + (version == null || version.isBlank() ? String.valueOf(feature) : version);
        if (feature < 17) {
            return new Item("java", "coffee", title, Status.BAD, name + " is too old: it gets no public security updates any more.", "", "");
        }
        int newest = newestFeature(today);
        if (!LTS.contains(feature) && feature < newest) {
            return new Item("java", "coffee", title, Status.BAD,
                    name + " is a short-term release that no longer gets security updates; move to Java 25 LTS.", "", "");
        }
        if (buildDate != null && today != null) {
            long days = ChronoUnit.DAYS.between(buildDate, today);
            if (days > 380) {
                return new Item("java", "coffee", title, Status.BAD,
                        name + " is from " + buildDate + " and has missed several quarterly security updates.", "", "");
            }
            if (days > 200) {
                return new Item("java", "coffee", title, Status.WARN,
                        name + " is from " + buildDate + "; a newer update of the same line has security fixes.", "", "");
            }
        }
        return new Item("java", "coffee", title, Status.OK, name + " is a supported release with recent security updates.", "", "");
    }

    /** The newest Java feature release on {@code today} (one every six months after Java 26). */
    static int newestFeature(LocalDate today) {
        if (today == null || today.isBefore(JAVA_26)) {
            return 25;
        }
        return 26 + (int) (ChronoUnit.MONTHS.between(JAVA_26, today) / 6);
    }

    public static Item ports(List<Listener> listeners, boolean allowListOn, String fixHref) {
        String title = "Open ports";
        List<String> open = new ArrayList<>();
        for (Listener l : listeners) {
            String bind = l.bind() == null || l.bind().isBlank() ? "0.0.0.0" : l.bind().trim();
            if (bind.equals("0.0.0.0") || bind.equals("::") || bind.equals("*") || bind.equals("[::]")) {
                open.add(l.name() + " on port " + l.port());
            }
        }
        if (open.isEmpty()) {
            return new Item("ports", "router", title, Status.OK, "No panel port listens on every network interface.", "Open IP allow-list", fixHref);
        }
        String list = String.join(", ", open);
        if (allowListOn) {
            return new Item("ports", "router", title, Status.OK, list + " listen on every interface (0.0.0.0); the IP allow-list limits who gets in.",
                    "Open IP allow-list", fixHref);
        }
        return new Item("ports", "router", title, Status.WARN, list + " listen on every interface (0.0.0.0) without an IP allow-list; close the port in the firewall or limit it to your proxy.",
                "Open IP allow-list", fixHref);
    }

    /** {@code findings}: one short phrase per weak or default setting (empty = none). */
    public static Item defaults(List<String> findings, String fixHref) {
        String title = "Default and weak settings";
        if (findings.isEmpty()) {
            return new Item("defaults", "tune", title, Status.OK, "No risky default setting was found.", "Open settings", fixHref);
        }
        return new Item("defaults", "tune", title, Status.WARN, "Change: " + String.join("; ", findings) + ".", "Open settings", fixHref);
    }

    // ------------------------------------------------------------------ helpers

    /** True when the URL's host is not a local name or private address (no DNS lookup). Empty or broken: false. */
    public static boolean isPublicUrl(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        try {
            String host = URI.create(url.trim()).getHost();
            if (host == null || host.isBlank()) {
                return false;
            }
            host = host.toLowerCase(Locale.ROOT);
            if (host.startsWith("[") && host.endsWith("]")) {
                host = host.substring(1, host.length() - 1);
            }
            if (host.equals("localhost") || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".lan")
                    || host.endsWith(".internal") || host.endsWith(".home.arpa") || !host.contains(".") && !host.contains(":")) {
                return false;
            }
            String ip = ClientIp.clean(host);
            return ip.isEmpty() || !ClientIp.isTrustedProxy(ip);
        } catch (RuntimeException ex) {
            return false;
        }
    }

    /** Counts per status: {ok, warn, bad, info}. */
    public static int[] counts(List<Item> items) {
        int[] c = new int[4];
        for (Item i : items) {
            c[i.status().ordinal()]++;
        }
        return c;
    }

    // ------------------------------------------------------------------ page

    public static String render(List<Item> items, String intro) {
        int[] c = counts(items);
        StringBuilder html = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:900px\">");
        String summary;
        String tone;
        if (c[Status.BAD.ordinal()] > 0) {
            summary = c[Status.BAD.ordinal()] + " item" + (c[Status.BAD.ordinal()] == 1 ? " needs" : "s need") + " attention now.";
            tone = "err";
        } else if (c[Status.WARN.ordinal()] > 0) {
            summary = c[Status.WARN.ordinal()] + " item" + (c[Status.WARN.ordinal()] == 1 ? " is" : "s are") + " worth a look.";
            tone = "warn";
        } else {
            summary = "Everything checked looks good.";
            tone = "ok";
        }
        html.append(M3.banner(tone.equals("ok") ? "verified_user" : tone.equals("err") ? "gpp_bad" : "gpp_maybe", M3.esc(summary), tone));
        StringBuilder rows = new StringBuilder();
        rows.append("<div style=\"color:var(--onv);font-size:14px\">").append(M3.esc(intro)).append("</div>");
        rows.append("<ul style=\"list-style:none;margin:0;padding:0;display:flex;flex-direction:column;gap:4px\">");
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            String trailing = chip(item.status());
            if (item.fixHref() != null && !item.fixHref().isBlank()) {
                trailing = trailing + M3.linkButton("text", "arrow_forward", item.fixLabel(), item.fixHref(), null);
            }
            rows.append("<li data-check=\"").append(M3.esc(item.id())).append("\" data-status=\"").append(item.status().name().toLowerCase(Locale.ROOT))
                    .append("\">").append(M3.row(item.icon(), M3.esc(item.title()), M3.esc(item.explanation()),
                            "<div style=\"display:flex;align-items:center;gap:8px;flex-wrap:wrap;justify-content:flex-end\">" + trailing + "</div>",
                            M3.stackRadius(i, items.size())))
                    .append("</li>");
        }
        rows.append("</ul>");
        String chip = M3.chip(c[Status.OK.ordinal()] + " of " + items.size() + " good", c[Status.BAD.ordinal()] > 0 ? "err" : c[Status.WARN.ordinal()] > 0 ? "warn" : "ok");
        html.append(M3.section("health_and_safety", "Checks", chip, rows.toString()));
        return html.append("</div>").toString();
    }

    private static String chip(Status status) {
        return switch (status) {
            case OK -> M3.chip("Good", "ok");
            case WARN -> M3.chip("Check", "warn");
            case BAD -> M3.chip("Fix now", "err");
            default -> M3.chip("Info", "info");
        };
    }

    /** Fixed English texts of the page (whole text nodes) for the translation run. */
    public static final List<String> TEXTS = List.of(
            "Security check", "Checks", "Good", "Check", "Fix now", "Info", "Everything checked looks good.",
            "Two-factor sign-in for admins", "Proxy and client address", "Encrypted connection", "Secret age", "Panel version", "Java runtime",
            "Open ports", "Default and weak settings",
            "Open security", "Set trusted proxies", "Open settings", "Open secret rotation", "Open updates", "Open IP allow-list",
            "There are no admin accounts to check.",
            "The two-factor store could not be opened, so no admin can use a second factor right now.",
            "The panel is reached through a proxy but ignores forwarding headers, so every visitor looks like the proxy in rate limits and the audit log.",
            "The panel has a public address but every signed-in browser shows a private one: the proxy probably does not send X-Forwarded-For, or it is not trusted.",
            "Forwarding headers are believed only from proxies you run or listed.",
            "Client addresses come straight from the connection and no proxy is configured.",
            "The panel serves HTTPS itself.", "Browsers use HTTPS; your proxy ends the encryption.",
            "The panel is published on a public address with plain HTTP, so passwords and session cookies cross the internet unencrypted.",
            "No public panel address is set; if the panel is reachable from the internet, put it behind HTTPS.",
            "Plain HTTP is used on a local network address only.",
            "No bridge secret or API token is in use.",
            "No panel port listens on every network interface.",
            "No risky default setting was found.");
}
