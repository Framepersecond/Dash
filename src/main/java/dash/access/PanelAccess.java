package dash.access;

import dash.security.ClientIp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * Who may open the panel at all: the IP allow-list (off by default) and the trusted-proxy list that decides which
 * address a request comes from. One instance per web server, published through {@link Holder} so the HTTP filter,
 * the settings page, the console command ({@code /dash allowlist}) and {@code getClientIp} all read the same state.
 *
 * <p>Client address: forwarding headers ({@code X-Forwarded-For}, {@code X-Real-IP}, ...) are only believed when the
 * socket peer is a trusted proxy; the {@code X-Forwarded-For} chain is walked right to left skipping trusted proxies
 * ({@link ClientIp}). Without a configured list the previous rule applies (loopback and private networks are proxies).</p>
 *
 * <p>Platform free; identical in Dash, ForgeDash and FabricDash.</p>
 */
public final class PanelAccess {
    /**
     * Paths a process on the same machine may always reach while the allow-list is on, as long as it connects directly
     * over loopback without any forwarding header: health probes and the NeoDash bridge (which still needs its secret).
     * The panel pages, the APIs and the MCP endpoint are never exempt.
     */
    static final Set<String> LOOPBACK_EXEMPT = Set.of("/api/health", "/api/ping", "/api/server/state",
            "/api/bridge/console", "/api/bridge/rotate-secret");
    static final List<String> FORWARDING_HEADERS = List.of("X-Forwarded-For", "X-Real-IP", "CF-Connecting-IP", "Forwarded");
    static final long AUDIT_PER_IP_MILLIS = 10 * 60_000L;
    static final int AUDIT_PER_MINUTE = 20;
    static final int MAX_ENTRIES = 500;

    /** What is stored: switch, allow-list text and trusted-proxy text (one entry per line or comma separated). */
    public record Settings(boolean enabled, String entries, String trustedProxies) {
        public Settings {
            entries = entries == null ? "" : entries.trim();
            trustedProxies = trustedProxies == null ? "" : trustedProxies.trim();
        }

        public static Settings off() {
            return new Settings(false, "", "");
        }

        public Settings withEnabled(boolean on) {
            return new Settings(on, entries, trustedProxies);
        }
    }

    /** Persistence of the settings (the panel's config file). */
    public interface Store {
        Settings load();

        void save(Settings settings) throws Exception;
    }

    /** Audit entry sink: action, detail, client address. */
    public interface AuditSink {
        void audit(String action, String detail, String ip);
    }

    /** The answer for one request. {@code exempt}: allowed only because of the loopback exemption. */
    public record Decision(boolean allowed, String clientIp, boolean exempt) {
    }

    /** The lock-out preview: the address a request resolves to under some settings, and the rule that admits it. */
    public record Preview(String clientIp, boolean allowed, String matchedRule) {
    }

    /** The parts of the current request the preview needs (socket peer and the forwarding headers). */
    public record Peer(String address, Map<String, String> headers) {
        public Peer {
            address = address == null ? "" : address;
            headers = headers == null ? Map.of() : Map.copyOf(headers);
        }

        public String header(String name) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                if (e.getKey().equalsIgnoreCase(name)) {
                    return e.getValue();
                }
            }
            return null;
        }
    }

    private record Compiled(Settings settings, List<Cidr> allow, List<Cidr> trusted) {
    }

    private static final ThreadLocal<Peer> CURRENT = new ThreadLocal<>();

    private final Store store;
    private final AuditSink audit;
    private final LongSupplier clock;
    private volatile Compiled state;
    private final Object auditLock = new Object();
    private final Map<String, Long> lastAuditByIp = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > 1024;
        }
    };
    private long minuteStart;
    private int minuteCount;
    private long suppressed;

    public PanelAccess(Store store, AuditSink audit, LongSupplier clock) {
        this.store = store;
        this.audit = audit == null ? (a, d, i) -> { } : audit;
        this.clock = clock == null ? System::currentTimeMillis : clock;
        Settings loaded;
        try {
            loaded = store == null ? Settings.off() : store.load();
        } catch (RuntimeException ex) {
            loaded = Settings.off();
        }
        this.state = compile(loaded == null ? Settings.off() : loaded);
    }

    // ------------------------------------------------------------------ settings

    public Settings settings() {
        return state.settings();
    }

    public boolean enabled() {
        return state.settings().enabled();
    }

    public List<Cidr> allowList() {
        return state.allow();
    }

    public List<Cidr> trustedProxies() {
        return state.trusted();
    }

    /** Problems of a settings value (bad entries, empty list while on); empty when it can be stored. */
    public static List<String> validate(Settings s) {
        List<String> errors = new ArrayList<>();
        List<Cidr> allow = Cidr.parseList(s.entries(), errors);
        List<String> proxyErrors = new ArrayList<>();
        Cidr.parseList(s.trustedProxies(), proxyErrors);
        for (String e : proxyErrors) {
            errors.add("Trusted proxies: " + e);
        }
        if (allow.size() > MAX_ENTRIES) {
            errors.add("At most " + MAX_ENTRIES + " entries are allowed.");
        }
        if (s.enabled() && allow.isEmpty()) {
            errors.add("Add at least one address or network before switching the allow-list on.");
        }
        return errors;
    }

    /** Validates, stores and applies new settings at once; throws {@link IllegalArgumentException} with the problems. */
    public synchronized void apply(Settings next) throws Exception {
        List<String> errors = validate(next);
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(String.join(" ", errors));
        }
        if (store != null) {
            store.save(next);
        }
        state = compile(next);
    }

    /** Emergency switch (console): turns the allow-list off, keeps the list. Returns false when it was off already. */
    public synchronized boolean disable() throws Exception {
        Settings s = state.settings();
        if (!s.enabled()) {
            return false;
        }
        Settings next = s.withEnabled(false);
        if (store != null) {
            store.save(next);
        }
        state = compile(next);
        return true;
    }

    private static Compiled compile(Settings s) {
        return new Compiled(s, List.copyOf(Cidr.parseList(s.entries(), null)), List.copyOf(Cidr.parseList(s.trustedProxies(), null)));
    }

    // ------------------------------------------------------------------ client address

    /** The trusted-proxy rule: the configured list, or loopback and private networks when the list is empty. */
    public Predicate<String> trustedRule() {
        return trustedRule(state.trusted());
    }

    static Predicate<String> trustedRule(List<Cidr> trusted) {
        return trusted.isEmpty() ? ClientIp::isTrustedProxy : ip -> Cidr.anyContains(trusted, ip);
    }

    /** The client address of a request under the current settings. */
    public String clientIp(String peer, Function<String, String> headers, ClientIp.Mode mode) {
        return ClientIp.resolve(peer, headers, mode, trustedRule());
    }

    // ------------------------------------------------------------------ decisions

    /** Allow or block one request (the filter calls this before anything else, also before the session check). */
    public Decision decide(String peer, Function<String, String> headers, String path, ClientIp.Mode mode) {
        Compiled s = state;
        String ip = ClientIp.resolve(peer, headers, mode, trustedRule(s.trusted()));
        if (!s.settings().enabled()) {
            return new Decision(true, ip, false);
        }
        if (Cidr.anyContains(s.allow(), ip)) {
            return new Decision(true, ip, false);
        }
        if (isLoopbackExempt(peer, headers, path)) {
            return new Decision(true, ip, true);
        }
        return new Decision(false, ip, false);
    }

    static boolean isLoopbackExempt(String peer, Function<String, String> headers, String path) {
        if (path == null || !LOOPBACK_EXEMPT.contains(path)) {
            return false;
        }
        String direct = ClientIp.clean(peer);
        if (!(direct.equals("127.0.0.1") || direct.startsWith("127.") || direct.equals("::1") || direct.equals("0:0:0:0:0:0:0:1"))) {
            return false;
        }
        for (String name : FORWARDING_HEADERS) {
            String v = headers == null ? null : headers.apply(name);
            if (v != null && !v.isBlank()) {
                return false;
            }
        }
        return true;
    }

    /** Would a request from {@code peer} be let in under {@code proposed}? Used for "would you be locked out?". */
    public static Preview preview(Settings proposed, Peer peer, ClientIp.Mode mode) {
        List<Cidr> allow = Cidr.parseList(proposed.entries(), null);
        List<Cidr> trusted = Cidr.parseList(proposed.trustedProxies(), null);
        String ip = ClientIp.resolve(peer.address(), peer::header, mode, trustedRule(trusted));
        for (Cidr c : allow) {
            if (c.contains(ip)) {
                return new Preview(ip, true, c.toString());
            }
        }
        return new Preview(ip, false, "");
    }

    /** Audits a blocked request, at most once per address per 10 minutes and 20 per minute overall. */
    public void recordBlocked(String ip, String path) {
        String detail;
        synchronized (auditLock) {
            long now = clock.getAsLong();
            Long last = lastAuditByIp.get(ip);
            if (last != null && now - last < AUDIT_PER_IP_MILLIS) {
                suppressed++;
                return;
            }
            if (now - minuteStart >= 60_000L) {
                minuteStart = now;
                minuteCount = 0;
            }
            if (minuteCount >= AUDIT_PER_MINUTE) {
                suppressed++;
                return;
            }
            minuteCount++;
            lastAuditByIp.put(ip, now);
            detail = "ip=" + ip + " path=" + clip(path) + (suppressed > 0 ? " suppressed_since_last=" + suppressed : "");
            suppressed = 0;
        }
        try {
            audit.audit("IP_BLOCKED", detail, ip);
        } catch (RuntimeException ignored) {
            // an audit failure must not turn a 403 into a 500
        }
    }

    private static String clip(String path) {
        String p = path == null ? "" : path.replaceAll("[\\p{Cntrl}\\s]", "_");
        return p.length() > 120 ? p.substring(0, 120) + "..." : p;
    }

    // ------------------------------------------------------------------ request context

    /** Set by the filter for the duration of one request (preview of other trusted-proxy settings). */
    public static void enter(Peer peer) {
        CURRENT.set(peer);
    }

    public static void leave() {
        CURRENT.remove();
    }

    /** The current request's peer, or null outside a panel request. */
    public static Peer currentPeer() {
        return CURRENT.get();
    }

    /** Short text for the console and the audit: state, entry count, proxies. */
    public String describe() {
        Compiled s = state;
        return "allow-list " + (s.settings().enabled() ? "ON" : "off") + ", " + s.allow().size() + " entr" + (s.allow().size() == 1 ? "y" : "ies")
                + ", trusted proxies: " + (s.trusted().isEmpty() ? "loopback and private networks (default)" : s.trusted().toString().toLowerCase(Locale.ROOT));
    }

    /** The instance of the running panel; a disabled default when none is installed. */
    public static final class Holder {
        private static final PanelAccess DEFAULT = new PanelAccess(null, null, null);
        private static volatile PanelAccess current;

        private Holder() {
        }

        public static void install(PanelAccess access) {
            current = access;
        }

        public static void uninstall(PanelAccess access) {
            if (current == access) {
                current = null;
            }
        }

        public static PanelAccess current() {
            PanelAccess c = current;
            return c == null ? DEFAULT : c;
        }

        public static boolean installed() {
            return current != null;
        }
    }
}
