package dash.chatmod;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.gdpr.GdprRegistry;
import dash.mcp.McpJson;
import dash.ops.Limiter;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Chat moderation: word and expression filters, link protection, spam rules, an escalating mute ladder, a log of offending
 * messages with a "suspicious players" overview, a live feed and staff actions. Off by default; only the main admin can switch
 * it on or add expression rules. The decisions are made by {@link ChatEngine}; this class is the web side, the storage and the
 * glue to the platform ({@link ChatPlatform}). Platform free.
 */
public final class ChatModerationModule implements FeatureModule {
    public static final String ID = "chat-moderation";
    public static final String READ = "dash.web.chatmod.read";
    public static final String WRITE = "dash.web.chatmod.write";
    static final String PAGE = "/chat-moderation";
    static final String KEY_ENABLED = ChatConfig.PREFIX + "enabled";
    private static volatile ChatModerationModule current;

    private final LongSupplier clock;
    private final ChatPlatform fixedPlatform;
    private volatile FeatureHost host;
    private volatile ChatConfig config = ChatConfig.defaults();
    private volatile RuleSet ruleSet = new RuleSet(List.of());
    private volatile java.util.Map<String, PackLibrary.Pack> library = java.util.Map.of();
    private volatile PackSet packSet = PackSet.empty();
    private volatile Presets.Settings packSettings;
    private volatile Path packDir;
    private volatile long libraryAt;
    private volatile ChatStore store;
    private volatile ChatEngine engine;
    private volatile RuleStore ruleStore;
    private volatile Path dbFile;
    private volatile ChatGdprProvider gdprProvider;
    private final Map<String, Limiter> limiters = new ConcurrentHashMap<>();
    private volatile long lastRetention;
    private volatile long badgeAt;
    private volatile int badgeValue;

    public ChatModerationModule() {
        this(System::currentTimeMillis, null);
    }

    public ChatModerationModule(LongSupplier clock, ChatPlatform platform) {
        this.clock = clock;
        this.fixedPlatform = platform;
    }

    /** The running module (for the MCP tools), or null. */
    public static ChatModerationModule current() {
        return current;
    }

    public ChatConfig config() {
        return config;
    }

    public ChatStore store() {
        return store;
    }

    public ChatEngine engine() {
        return engine;
    }

    public RuleStore rules() {
        return ruleStore;
    }

    java.util.Map<String, PackLibrary.Pack> library() {
        return library;
    }

    PackSet packSet() {
        return packSet;
    }

    /** Reads the word packs again (the jar's and the files in the packs folder) and compiles the chosen ones. */
    void reloadPacks() {
        library = PackLibrary.load(packDir);
        libraryAt = clock.getAsLong();
        packSettings = Presets.read(config);
        packSet = PackSet.build(library, packSettings);
    }

    RuleSet ruleSet() {
        return ruleSet;
    }

    FeatureHost host() {
        return host;
    }

    LongSupplier clock() {
        return clock;
    }

    ChatPlatform platform() {
        return fixedPlatform != null ? fixedPlatform : ChatPlatform.Holder.current();
    }

    Path dbFile() {
        return dbFile;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Chat moderation";
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void onEnable(FeatureHost host) throws Exception {
        this.host = host;
        dash.guide.SetupAssistant.onChange(ID, () -> {
            reload();
            reloadPacks();
        });
        Path dir = host.moduleDataDir(ID);
        this.dbFile = dir.resolve("chatmod.db");
        ChatStore opened;
        try {
            opened = new ChatStore(dbFile, clock, msg -> host.warn(msg, null));
        } catch (SQLException ex) {
            throw new IllegalStateException("The chat moderation log could not be opened: " + ex.getMessage(), ex);
        }
        this.store = opened;
        this.ruleStore = new RuleStore(dir);
        this.packDir = dir.resolve("packs");
        library = PackLibrary.load(packDir);
        libraryAt = clock.getAsLong();
        reload();
        ChatEngine created = new ChatEngine(() -> config, () -> ruleSet, clock, new EngineSink());
        created.setPacks(() -> packSet);
        created.setNames(() -> {
            ChatPlatform p = platform();
            return p == null ? List.of() : p.onlineNames();
        });
        long now = clock.getAsLong();
        created.load(opened.activeMutes(now), opened.automaticMuteTimes(now - config.ladderMemoryMillis()));
        this.engine = created;
        this.gdprProvider = new ChatGdprProvider(opened, () -> (long) config.integer("log-days"), uuid -> created.forget(uuid));
        GdprRegistry.shared().register(gdprProvider);
        current = this;
        ChatPlatform.Hooks.install(this);
    }

    @Override
    public void onDisable() {
        ChatPlatform.Hooks.uninstall(this);
        if (current == this) {
            current = null;
        }
        if (gdprProvider != null) {
            GdprRegistry.shared().unregister(gdprProvider);
        }
        ChatStore s = store;
        if (s != null) {
            s.close();
        }
    }

    /** Reads the settings and the rules again (after a change, and once a minute for edits of config.yml). */
    void reload() {
        FeatureHost h = host;
        if (h == null) {
            return;
        }
        config = ChatConfig.parse(key -> {
            String v = h.configString(ChatConfig.PREFIX + key, "");
            return v == null || v.isBlank() ? null : v;
        });
        ChatStore s = store;
        if (s != null) {
            s.setMaxRows(config.integer("log-max-rows"));
        }
        RuleStore rs = ruleStore;
        ruleSet = new RuleSet(rs == null ? List.of() : rs.list());
        Presets.Settings chosen = Presets.read(config);
        if (packSettings == null || !chosen.equals(packSettings)) {
            packSettings = chosen;
            packSet = PackSet.build(library, chosen);
        }
    }

    private void maintenance(FeatureHost h) {
        reload();
        ChatEngine e = engine;
        if (e != null) {
            e.cleanup();
        }
        long now = clock.getAsLong();
        if (now - libraryAt > 3_600_000L) {
            reloadPacks(); // picks up a pack file that was dropped into the packs folder
        }
        ChatStore s = store;
        if (s != null && now - lastRetention > 3_600_000L) {
            lastRetention = now;
            int removed = s.applyRetention(config.logRetentionMillis());
            if (removed > 0) {
                h.audit("CHAT_MOD_RETENTION", "removed=" + removed + " keep_days=" + config.integer("log-days"), "chat moderation");
            }
        }
    }

    // ------------------------------------------------------------------ the chat path

    /** Called from the (asynchronous) chat thread. */
    ChatEngine.Verdict check(ChatEngine.Msg msg) {
        ChatEngine e = engine;
        if (e == null) {
            return new ChatEngine.Verdict(true, msg.text(), List.of(), "", null, false);
        }
        ChatEngine.Verdict verdict = e.check(msg);
        if (!verdict.tell().isEmpty()) {
            ChatPlatform p = platform();
            if (p != null) {
                p.tell(msg.name(), verdict.tell());
            }
        }
        return verdict;
    }

    void joined(UUID uuid, String name, String ip) {
        ChatEngine e = engine;
        if (e != null && config.enabled()) {
            e.recordJoin(uuid, name, ip);
        }
    }

    private static final java.util.Set<String> TARGETED = java.util.Set.of("msg", "tell", "w", "whisper", "t", "pm", "m");

    String commandText(String line) {
        ChatConfig cfg = config;
        if (!cfg.enabled() || !cfg.bool("commands.filter") || line == null) {
            return null;
        }
        String text = line.strip();
        if (text.startsWith("/")) {
            text = text.substring(1);
        }
        int space = text.indexOf(' ');
        if (space <= 0) {
            return null;
        }
        String command = text.substring(0, space).toLowerCase(Locale.ROOT);
        int colon = command.indexOf(':');
        if (colon >= 0) {
            command = command.substring(colon + 1);
        }
        if (!cfg.commands().contains(command)) {
            return null;
        }
        String rest = text.substring(space + 1).strip();
        if (TARGETED.contains(command)) {
            int next = rest.indexOf(' ');
            if (next <= 0) {
                return null;
            }
            rest = rest.substring(next + 1).strip();
        }
        return rest.isEmpty() ? null : rest;
    }

    // ------------------------------------------------------------------ sink: everything with I/O

    private final class EngineSink implements ChatEngine.Sink {
        private final Limiter noticeLimiter = new Limiter(1000, 60_000L, clock);

        @Override
        public void hit(long time, ChatEngine.Msg msg, ChatEngine.Hit hit, String text) {
            ChatStore s = store;
            if (s == null) {
                return;
            }
            String ip = s.codeIp(config.ipMode(), msg.ip());
            s.logHit(time, msg.uuid(), msg.name(), ip, hit.category().name(), hit.rule(), hit.action().name(), text);
        }

        @Override
        public void mute(ChatEngine.Mute mute) {
            ChatStore s = store;
            if (s != null) {
                s.saveMute(mute);
            }
            FeatureHost h = host;
            if (h != null && mute.automatic()) {
                h.audit("CHAT_MOD_AUTO_MUTE", "player=" + mute.name() + " minutes=" + mute.minutes() + " reason=" + mute.reason(), "chat moderation");
            }
        }

        @Override
        public void unmute(UUID uuid, String by, long time) {
            ChatStore s = store;
            if (s != null) {
                s.endMute(uuid);
            }
        }

        @Override
        public void notifyStaff(String title, String message) {
            FeatureHost h = host;
            if (h != null && noticeLimiter.allow()) {
                h.notifyStaff(title, message, FeatureHost.Severity.WARNING); // the host sends Discord and chat lines asynchronously
            }
        }
    }

    // ------------------------------------------------------------------ declaration

    @Override
    public List<Route> routes() {
        return List.of(
                Route.get(PAGE, READ, r -> ChatUi.page(this, r)),
                Route.post(PAGE + "/enable", READ, dash.feature.Manage.guard(this::enable)),
                Route.post(PAGE + "/rule-add", WRITE, this::ruleAdd),
                Route.post(PAGE + "/rule-toggle", WRITE, this::ruleToggle),
                Route.post(PAGE + "/rule-delete", WRITE, this::ruleDelete),
                Route.post(PAGE + "/test", WRITE, r -> ChatUi.testPage(this, r)),
                Route.post(PAGE + "/settings", WRITE, this::settings),
                Route.post(PAGE + "/presets", WRITE, this::presets),
                Route.post(PAGE + "/act", WRITE, this::act));
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(
                ApiEndpoint.get("feed", READ, this::apiFeed),
                ApiEndpoint.get("players", READ, this::apiPlayers),
                ApiEndpoint.get("status", READ, this::apiStatus));
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Chat moderation", PAGE, "forum", READ).inGroup("Community").withBadge(this::badge));
    }

    @Override
    public List<DashboardCard> dashboardCards() {
        return List.of(new DashboardCard("state", "Chat moderation", "forum", READ, () -> ChatUi.card(this)));
    }

    @Override
    public List<BackgroundJob> backgroundJobs() {
        return List.of(new BackgroundJob("chatmod-maintenance", 30_000L, 60_000L, this::maintenance));
    }

    @Override
    public List<String> translations() {
        return ChatUi.TEXTS;
    }

    private int badge() {
        ChatStore s = store;
        if (s == null || !config.enabled()) {
            return 0;
        }
        long now = clock.getAsLong();
        if (now - badgeAt > 15_000L) {
            badgeAt = now;
            badgeValue = (int) Math.min(99, s.countSince(now - 3_600_000L));
        }
        return badgeValue;
    }

    // ------------------------------------------------------------------ actions

    private boolean limited(String user, String kind, int max) {
        return !limiters.computeIfAbsent(user + "|" + kind, k -> new Limiter(max, 60_000L, clock)).allow();
    }

    private FeatureResponse back(String view, String code, boolean error) {
        return FeatureResponse.redirect(PAGE + "?v=" + view + "&m=" + code + (error ? "&e=1" : ""));
    }

    private FeatureResponse backText(String view, String text, boolean error) {
        return FeatureResponse.redirect(PAGE + "?v=" + view + "&t=" + java.net.URLEncoder.encode(text, java.nio.charset.StandardCharsets.UTF_8) + (error ? "&e=1" : ""));
    }

    private FeatureResponse enable(FeatureRequest r) {
        boolean on = "1".equals(r.form("on"));
        host.configSet(KEY_ENABLED, on);
        reload();
        host.audit("CHAT_MOD_" + (on ? "ENABLED" : "DISABLED"), "rules=" + ruleStore.size(), r.user(), r.clientIp());
        host.notifyStaff("Chat moderation " + (on ? "switched on" : "switched off"), "By " + r.user() + ".", FeatureHost.Severity.INFO);
        return back("overview", on ? "enabled" : "disabled", false);
    }

    private FeatureResponse ruleAdd(FeatureRequest r) {
        if (limited(r.user(), "rule", 30)) {
            return back("rules", "toofast", true);
        }
        Rule.Kind kind;
        Rule.Action action;
        try {
            kind = Rule.Kind.valueOf(String.valueOf(r.form("kind")).toUpperCase(Locale.ROOT));
            action = Rule.Action.valueOf(String.valueOf(r.form("action")).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return back("rules", "badrule", true);
        }
        if (kind == Rule.Kind.REGEX && !r.isMainAdmin()) {
            host.audit("FEATURE_BLOCKED", "module=" + ID + " action=regex_rule reason=main_admin_required", r.user(), r.clientIp());
            return back("rules", "regexadmin", true);
        }
        int minutes = 0;
        if (action == Rule.Action.MUTE) {
            try {
                minutes = Integer.parseInt(r.form("minutes") == null ? "" : r.form("minutes").strip());
            } catch (NumberFormatException ex) {
                return back("rules", "badminutes", true);
            }
        }
        String problem = Rule.problem(kind, r.form("pattern"), action, minutes);
        if (problem != null) {
            return backText("rules", problem, true);
        }
        Rule rule = ruleStore.add(kind, r.form("pattern").strip(), action, minutes, "1".equals(r.form("notify")));
        if (rule == null) {
            return back("rules", "full", true);
        }
        reload();
        host.audit("CHAT_MOD_RULE_ADDED", "id=" + rule.id() + " kind=" + kind.name().toLowerCase(Locale.ROOT) + " action=" + action.name().toLowerCase(Locale.ROOT)
                + (action == Rule.Action.MUTE ? " minutes=" + minutes : ""), r.user(), r.clientIp());
        return back("rules", "added", false);
    }

    private FeatureResponse ruleToggle(FeatureRequest r) {
        Rule rule = ruleStore.find(r.form("id") == null ? "" : r.form("id"));
        if (rule == null) {
            return back("rules", "norule", true);
        }
        if (rule.kind() == Rule.Kind.REGEX && !r.isMainAdmin()) {
            return back("rules", "regexadmin", true);
        }
        ruleStore.setEnabled(rule.id(), !rule.enabled());
        reload();
        host.audit("CHAT_MOD_RULE_" + (rule.enabled() ? "DISABLED" : "ENABLED"), "id=" + rule.id(), r.user(), r.clientIp());
        return back("rules", "saved", false);
    }

    private FeatureResponse ruleDelete(FeatureRequest r) {
        Rule rule = ruleStore.find(r.form("id") == null ? "" : r.form("id"));
        if (rule == null) {
            return back("rules", "norule", true);
        }
        if (rule.kind() == Rule.Kind.REGEX && !r.isMainAdmin()) {
            return back("rules", "regexadmin", true);
        }
        ruleStore.remove(rule.id());
        reload();
        host.audit("CHAT_MOD_RULE_REMOVED", "id=" + rule.id() + " kind=" + rule.kind().name().toLowerCase(Locale.ROOT), r.user(), r.clientIp());
        return back("rules", "removed", false);
    }

    private FeatureResponse settings(FeatureRequest r) {
        if (limited(r.user(), "settings", 20)) {
            return back("settings", "toofast", true);
        }
        Map<String, String> clean = new LinkedHashMap<>();
        for (ChatConfig.Def def : ChatConfig.DEFS) {
            String raw = r.form(def.key());
            if (def.type() == ChatConfig.Type.BOOL) {
                raw = raw != null ? "true" : "false";
            }
            if (raw == null) {
                continue;
            }
            String problem = ChatConfig.problem(def, raw);
            if (problem != null) {
                return backText("settings", problem, true);
            }
            clean.put(def.key(), ChatConfig.sanitize(def, raw));
        }
        for (Map.Entry<String, String> e : clean.entrySet()) {
            ChatConfig.Def def = ChatConfig.def(e.getKey());
            Object value = switch (def.type()) {
                case BOOL -> Boolean.valueOf(e.getValue());
                case INT -> Long.valueOf(e.getValue());
                default -> e.getValue();
            };
            host.configSet(ChatConfig.PREFIX + e.getKey(), value);
        }
        reload();
        host.audit("CHAT_MOD_SETTINGS", "ladder=" + config.get("ladder") + " link_protection=" + config.bool("link.enabled") + " ip_mode=" + config.get("ip-mode")
                + " log_days=" + config.integer("log-days"), r.user(), r.clientIp());
        return back("settings", "saved", false);
    }

    /** The chosen preset from the form of the presets page. */
    Presets.Settings proposedPresets(FeatureRequest r) {
        StringBuilder langs = new StringBuilder();
        for (String code : PackLibrary.LANGUAGES.keySet()) {
            if (r.form("lang_" + code) != null) {
                langs.append(langs.length() == 0 ? "" : ",").append(code);
            }
        }
        StringBuilder off = new StringBuilder();
        for (Presets.Category c : Presets.Category.values()) {
            if (r.form("cat_" + c.key()) == null) {
                off.append(off.length() == 0 ? "" : ",").append(c.key());
            }
        }
        String allow = r.form("allow") == null ? "" : r.form("allow");
        return Presets.parse(langs.toString(), r.form("age"), r.form("strictness"), off.toString(), allow.length() > 1500 ? allow.substring(0, 1500) : allow);
    }

    private FeatureResponse presets(FeatureRequest r) {
        if (limited(r.user(), "presets", 30)) {
            return back("presets", "toofast", true);
        }
        Presets.Settings chosen = proposedPresets(r);
        if (!"save".equals(r.form("step"))) {
            return ChatUi.presetsPage(this, r, chosen);
        }
        for (java.util.Map.Entry<String, String> e : Presets.toConfig(chosen).entrySet()) {
            host.configSet(ChatConfig.PREFIX + e.getKey(), e.getValue());
        }
        String allow = r.form("allow") == null ? "" : r.form("allow");
        ChatConfig.Def allowDef = ChatConfig.def("preset.allow");
        host.configSet(ChatConfig.PREFIX + "preset.allow", ChatConfig.sanitize(allowDef, allow.length() > 1500 ? allow.substring(0, 1500) : allow));
        reload();
        reloadPacks();
        host.audit("CHAT_MOD_PRESETS", "languages=" + String.join(",", chosen.languages()) + " age=" + (chosen.age() == 0 ? "off" : chosen.age()) + " strictness="
                + chosen.strictness().key() + " categories_off=" + chosen.disabled().size() + " words_active=" + packSet.termCount(), r.user(), r.clientIp());
        return back("presets", "presets", false);
    }

    /** Staff actions on one player: warn, mute, unmute, kick, ban. */
    private FeatureResponse act(FeatureRequest r) {
        String what = r.form("do") == null ? "" : r.form("do");
        String name = r.form("name") == null ? "" : r.form("name").strip();
        String uuidText = r.form("uuid") == null ? "" : r.form("uuid").strip();
        String reason = r.form("reason") == null ? "" : r.form("reason").strip();
        String view = "1".equals(r.form("from_player")) && !uuidText.isEmpty() ? "player&p=" + uuidText : "mutes";
        if (!name.matches("\\.?[A-Za-z0-9_]{1,16}")) {
            return back(view, "badname", true);
        }
        if (limited(r.user(), "act", 30)) {
            return back(view, "toofast", true);
        }
        ChatPlatform platform = platform();
        ChatEngine e = engine;
        if (e == null) {
            return back(view, "unavailable", true);
        }
        UUID uuid = null;
        if (!uuidText.isEmpty()) {
            try {
                uuid = UUID.fromString(uuidText);
            } catch (IllegalArgumentException ex) {
                return back(view, "badname", true);
            }
        } else if (platform != null) {
            uuid = platform.uuidOf(name);
        }
        if (reason.length() > 160) {
            reason = reason.substring(0, 160);
        }
        switch (what) {
            case "warn" -> {
                if (platform == null || reason.isEmpty()) {
                    return back(view, reason.isEmpty() ? "reasonneeded" : "unavailable", true);
                }
                platform.tell(name, "Warning from staff: " + reason);
                host.audit("CHAT_MOD_WARN", "player=" + name, r.user(), r.clientIp());
                return back(view, "warned", false);
            }
            case "mute" -> {
                if (uuid == null) {
                    return back(view, "unknownplayer", true);
                }
                int minutes;
                try {
                    minutes = Integer.parseInt(r.form("minutes") == null ? "" : r.form("minutes").strip());
                } catch (NumberFormatException ex) {
                    return back(view, "badminutes", true);
                }
                if (minutes < 1 || minutes > 10_080) {
                    return back(view, "badminutes", true);
                }
                FeatureHost.Guard guard = host.checkGuardrails("chat_mute", r.user(), reason, Map.of("player", name, "minutes", String.valueOf(minutes)));
                if (!guard.allowed()) {
                    return backText(view, guard.message(), true);
                }
                e.mute(uuid, name, minutes, reason.isEmpty() ? "staff decision" : reason, r.user());
                host.audit("CHAT_MOD_MUTE", "player=" + name + " minutes=" + minutes + (reason.isEmpty() ? "" : " reason=" + reason), r.user(), r.clientIp());
                if (platform != null) {
                    platform.tell(name, "You were muted for " + minutes + " minute" + (minutes == 1 ? "" : "s") + ".");
                }
                return back(view, "muted", false);
            }
            case "unmute" -> {
                if (uuid == null || !e.unmute(uuid, r.user())) {
                    return back(view, "notmuted", true);
                }
                host.audit("CHAT_MOD_UNMUTE", "player=" + name, r.user(), r.clientIp());
                if (platform != null) {
                    platform.tell(name, "You can chat again.");
                }
                return back(view, "unmuted", false);
            }
            case "kick" -> {
                if (!r.can("dash.web.players.kick")) {
                    return back(view, "nokick", true);
                }
                FeatureHost.Guard guard = host.checkGuardrails("kick", r.user(), reason, Map.of("player", name));
                if (!guard.allowed()) {
                    return backText(view, guard.message(), true);
                }
                if (platform == null || !platform.kick(name, reason.isEmpty() ? "Kicked by staff" : reason)) {
                    return back(view, "offline", true);
                }
                host.audit("CHAT_MOD_KICK", "player=" + name + (reason.isEmpty() ? "" : " reason=" + reason), r.user(), r.clientIp());
                return back(view, "kicked", false);
            }
            case "ban" -> {
                if (!r.can("dash.web.players.ban")) {
                    return back(view, "noban", true);
                }
                if (reason.isEmpty()) {
                    return back(view, "reasonneeded", true);
                }
                FeatureHost.Guard guard = host.checkGuardrails("ban", r.user(), reason, Map.of("player", name));
                if (!guard.allowed()) {
                    return backText(view, guard.message(), true);
                }
                if (platform == null || !platform.ban(name, reason, r.user())) {
                    return back(view, "unavailable", true);
                }
                host.audit("CHAT_MOD_BAN", "player=" + name + " reason=" + reason, r.user(), r.clientIp());
                return back(view, "banned", false);
            }
            default -> {
                return back(view, "badaction", true);
            }
        }
    }

    // ------------------------------------------------------------------ API

    private FeatureResponse apiFeed(FeatureRequest r) {
        ChatStore s = store;
        if (s == null) {
            return FeatureResponse.error(503, "not running");
        }
        long after = parseLong(r.query("after"), 0);
        int limit = (int) Math.min(200, Math.max(1, parseLong(r.query("limit"), 100)));
        List<ChatStore.HitRow> rows = s.recent(limit, blankToNull(r.query("category")), blankToNull(r.query("q")), after);
        return FeatureResponse.json(safeJson(Map.of("rows", rowsJson(rows), "last", rows.isEmpty() ? after : rows.get(0).id())));
    }

    /** JSON text in which "<" is written as a unicode escape, so the answer can never be read as markup. */
    static String safeJson(Object value) {
        return McpJson.write(value).replace("<", "\\u003c");
    }

    static List<Object> rowsJson(List<ChatStore.HitRow> rows) {
        List<Object> out = new ArrayList<>();
        for (ChatStore.HitRow row : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", row.id());
            m.put("time", row.time());
            m.put("uuid", row.uuid());
            m.put("name", row.name());
            m.put("category", row.category());
            m.put("rule", row.rule());
            m.put("action", row.action());
            m.put("text", row.text());
            m.put("address", row.ip());
            out.add(m);
        }
        return out;
    }

    private FeatureResponse apiPlayers(FeatureRequest r) {
        return FeatureResponse.json(safeJson(Map.of("players", suspicious((int) parseLong(r.query("min"), 1), 100, blankToNull(r.query("q"))))));
    }

    private FeatureResponse apiStatus(FeatureRequest r) {
        return FeatureResponse.json(safeJson(describe()));
    }

    /** Counts and settings without any message text or player names. */
    public Map<String, Object> describe() {
        Map<String, Object> m = new LinkedHashMap<>();
        ChatStore s = store;
        m.put("enabled", config.enabled());
        m.put("rules", ruleStore == null ? 0L : (long) ruleStore.size());
        m.put("activeMutes", engine == null ? 0L : (long) engine.activeMutes().size());
        if (s != null) {
            long now = clock.getAsLong();
            m.put("hits24h", s.countSince(now - 86_400_000L));
            m.put("hitsStored", s.countHits());
            m.put("droppedWrites", s.dropped());
        }
        return m;
    }

    /** Suspicious players (score at least {@code minScore}), highest first, as JSON-ready maps. */
    public List<Object> suspicious(int minScore, int limit, String search) {
        ChatStore s = store;
        List<Object> out = new ArrayList<>();
        if (s == null) {
            return out;
        }
        long now = clock.getAsLong();
        Map<String, String> names = new LinkedHashMap<>();
        Map<String, List<Scoring.Event>> events = s.eventsByPlayer(now - 7L * 86_400_000L, names);
        List<Map<String, Object>> rows = new ArrayList<>();
        String q = search == null ? "" : search.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, List<Scoring.Event>> e : events.entrySet()) {
            String name = names.getOrDefault(e.getKey(), "");
            if (!q.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            Scoring.Score score = Scoring.compute(e.getValue(), now);
            if (score.points() < minScore) {
                continue;
            }
            long last = 0;
            for (Scoring.Event ev : e.getValue()) {
                last = Math.max(last, ev.time());
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("uuid", e.getKey());
            m.put("name", name);
            m.put("score", (long) score.points());
            m.put("level", Scoring.label(score.level()));
            m.put("blocked", (long) score.blocked());
            m.put("mutes", (long) score.mutes());
            m.put("rapidJoins", (long) score.rapidJoins());
            m.put("lastHit", last);
            rows.add(m);
        }
        rows.sort((a, b) -> Long.compare((Long) b.get("score"), (Long) a.get("score")));
        for (int i = 0; i < rows.size() && i < limit; i++) {
            out.add(rows.get(i));
        }
        return out;
    }

    static long parseLong(String text, long fallback) {
        try {
            return text == null ? fallback : Long.parseLong(text.strip());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
