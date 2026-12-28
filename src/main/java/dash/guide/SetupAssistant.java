package dash.guide;

import dash.chatmod.ChatConfig;
import dash.chatmod.PackLibrary;
import dash.chatmod.Presets;
import dash.community.PageOptions;
import dash.community.StatusModule;
import dash.feature.FeatureHost;
import dash.feature.FeatureRequest;
import dash.feature.PublicAddress;
import dash.feature.PublicSite;
import dash.mcp.McpJson;
import dash.restart.RestartEngine;
import dash.restart.RestartSchedule;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The setup assistant: a few questions in plain words, a list of what will change, and one button that really changes it. The
 * answers come from the browser, everything else is decided here: which sections a person may use, whether an answer is valid,
 * what differs from the current state (only that is changed), and how to undo it. The last run can be undone until the server stops.
 */
public final class SetupAssistant {
    /** The sections in the order they are asked; "kind" only exists in the browser, it picks the suggestions. */
    public static final List<String> SECTIONS = List.of("menu", "join", "web", "address", "chat", "backup", "restart", "discord");
    private static final List<String> WEB = List.of("community-status", "public-support", "ban-appeals");
    private static final Set<String> EVENTS = Set.of("server_start_stop", "security", "autopilot", "console_warnings", "chat", "audit");
    private static final List<Integer> HOURS = List.of(0, 1, 6, 12, 24);

    /** Modules that keep a prepared copy of their settings say here how to read them again. */
    private static final Map<String, Runnable> RELOAD = new ConcurrentHashMap<>();
    /** Set when the assistant ran once; the invitation on the dashboard is gone then. */
    static final String DONE = "setup.assistant-done";
    /** The screens somebody answered and applied, separated by commas; the full run leaves them out. */
    static final String ANSWERED = "setup.assistant-answered";
    /** Every screen of the browser and the section it belongs to. */
    private static final Map<String, String> SCREENS = Map.ofEntries(Map.entry("menu", "menu"), Map.entry("join", "join"), Map.entry("form", "join"), Map.entry("rules", "join"),
            Map.entry("after", "join"), Map.entry("web", "web"), Map.entry("community-status", "web"), Map.entry("public-support", "web"), Map.entry("ban-appeals", "web"),
            Map.entry("look", "address"), Map.entry("address", "address"), Map.entry("chat", "chat"), Map.entry("backup", "backup"), Map.entry("restart", "restart"), Map.entry("discord", "discord"));
    private static volatile List<Step> lastUndo = List.of();
    private static volatile String answeredBefore = "";

    private SetupAssistant() {
    }

    public static void onChange(String moduleId, Runnable reload) {
        RELOAD.put(moduleId, reload);
    }

    private static void reload(String moduleId) {
        Runnable r = RELOAD.get(moduleId);
        if (r != null) {
            r.run();
        }
    }

    /** Something to do; returns null when it worked, else one sentence. */
    @FunctionalInterface
    interface Work {
        String run() throws Exception;
    }

    private record Step(String title, List<String> args, Work work) {
    }

    /** One line of the plan. {@code title} may hold {0}-style places for {@code args}; {@code warn} is a sentence or ""; {@code parts} names what changes on a page. */
    record Item(String section, String icon, String title, List<String> args, String warn, Work work, Work undo, List<String> parts) {
        Item(String section, String icon, String title, List<String> args, String warn, Work work, Work undo) {
            this(section, icon, title, args, warn, work, undo, List.of());
        }
    }

    /** The plan, or the first problem with the answers and the section it belongs to. */
    record Plan(List<Item> items, String problem, String section) {
    }

    // ------------------------------------------------------------------ rights

    static boolean allowed(String section, GuideContext c) {
        GuideFacts f = c.facts();
        return switch (section) {
            case "menu" -> f.menu() != null && c.can("dash.web.settings.write");
            case "join" -> f.whitelistEnforced() != null && c.can("dash.web.whitelist.manage");
            case "web", "chat" -> c.manager();
            case "address" -> StatusModule.mayEditAddress(c.host(), c.user());
            case "backup" -> f.backupHours() >= 0 && c.can("dash.web.backups.schedule");
            case "restart" -> c.manager() && RestartEngine.Holder.current() != null;
            case "discord" -> f.discordWebhooks() >= 0 && c.can("dash.web.pluginsettings.write");
            default -> false;
        };
    }

    /** True when this person may use at least one section. */
    static boolean any(GuideContext c) {
        return c != null && SECTIONS.stream().anyMatch(s -> !s.equals("address") && allowed(s, c));
    }

    // ------------------------------------------------------------------ what is set now

    /** Everything the browser needs: which sections are open, the current answers and which sections nobody has touched yet. */
    static String state(GuideContext c) {
        FeatureHost h = c.host();
        GuideFacts f = c.facts();
        List<Object> sections = new ArrayList<>();
        for (String s : SECTIONS) {
            if (allowed(s, c)) {
                sections.add(s);
            }
        }
        Presets.Settings chat = chat(c);
        PublicSite site = c.site();
        PublicAddress.Info address = PublicAddress.info(h);
        RestartEngine restart = RestartEngine.Holder.current();
        int plans = restart == null ? 0 : restart.schedules().size();
        int hours = Math.max(0, f.backupHours());
        List<Object> web = new ArrayList<>();
        for (String id : WEB) {
            if (c.featureOn(id)) {
                web.add(id);
            }
        }
        List<Object> untouched = new ArrayList<>();
        if (web.isEmpty()) {
            untouched.add("web");
        }
        if (!c.featureOn("chat-moderation")) {
            untouched.add("chat");
        }
        if (hours == 0) {
            untouched.add("backup");
        }
        if (plans == 0) {
            untouched.add("restart");
        }
        if ("open".equals(join(c)) && web.isEmpty()) {
            untouched.add("join");
        }
        Map<String, Object> now = new LinkedHashMap<>();
        now.put("menu", f.menu() == null ? "" : f.menu());
        now.put("join", join(c));
        now.put("web", web);
        now.put("where", c.siteOn() ? "own" : "panel");
        now.put("port", site == null ? 8081 : site.settings().port());
        now.put("address", address.manual());
        now.put("chat", c.featureOn("chat-moderation") ? "on" : "off");
        now.put("langs", new ArrayList<Object>(chat.languages()));
        now.put("age", chat.age());
        now.put("backup", hours);
        now.put("restart", plans > 0 ? "keep" : "off");
        now.putAll(PageOptions.now(h));
        List<Object> languages = new ArrayList<>();
        PackLibrary.LANGUAGES.forEach((code, name) -> languages.add(McpJson.obj("id", code, "name", name)));
        return McpJson.write(McpJson.obj("sections", sections, "untouched", untouched, "answered", new ArrayList<Object>(answered(c)), "now", now, "languages", languages, "detected", address.detected(),
                "webhooks", f.discordWebhooks(), "plans", plans, "stopOnly", "stop-only".equals(f.restartMode()), "canApply", c.manager(), "undo", canUndo(c)));
    }

    /** The screens that are set up already: answered here before, or switched on somewhere else in the panel. */
    static Set<String> answered(GuideContext c) {
        FeatureHost h = c.host();
        Set<String> out = new java.util.TreeSet<>();
        for (String s : h.configString(ANSWERED, "").split(",")) {
            if (SCREENS.containsKey(s)) {
                out.add(s);
            }
        }
        if (out.isEmpty() && h.configBoolean(DONE, false)) { // ran before Dash kept this list
            out.addAll(List.of("menu", "join", "web"));
        }
        // a page that is open counts as set up, whoever opened it; one that is closed is asked about again
        boolean open = false;
        for (String id : WEB) {
            if (c.featureOn(id)) {
                open = true;
                out.addAll(List.of("web", id));
            } else {
                out.remove(id);
            }
        }
        if (c.featureOn("whitelist-apply")) {
            open = true;
            out.addAll(List.of("form", "rules", "after"));
        } else {
            out.removeAll(List.of("form", "rules", "after"));
        }
        if (open) {
            out.addAll(List.of("look", "address"));
        }
        if (!"open".equals(join(c))) {
            out.add("join");
        }
        if (c.featureOn("chat-moderation")) {
            out.add("chat");
        }
        if (c.facts().backupHours() > 0) {
            out.add("backup");
        }
        RestartEngine e = RestartEngine.Holder.current();
        if (e != null && !e.schedules().isEmpty()) {
            out.add("restart");
        }
        if (c.facts().discordWebhooks() > 0) {
            out.add("discord");
        }
        return out;
    }

    /** Remembers the screens the browser says were answered, without the ones of a section that failed or is not open to this person. */
    private static void remember(FeatureRequest r, GuideContext c, Set<String> failed) {
        String before = c.host().configString(ANSWERED, "");
        Set<String> all = new java.util.TreeSet<>(answered(c));
        for (String s : value(r, "answered").split(",")) {
            String section = SCREENS.get(s);
            if (section != null && !failed.contains(section) && (allowed(section, c) || section.equals("address") && c.manager())) {
                all.add(s);
            }
        }
        answeredBefore = before;
        c.host().configSet(ANSWERED, String.join(",", all));
    }

    private static String join(GuideContext c) {
        if (!Boolean.TRUE.equals(c.facts().whitelistEnforced())) {
            return "open";
        }
        return c.featureOn("whitelist-apply") ? "apply" : "list";
    }

    private static Presets.Settings chat(GuideContext c) {
        String p = ChatConfig.PREFIX + "preset.";
        return Presets.parse(c.str(p + "languages"), c.str(p + "age"), c.str(p + "strictness"), c.str(p + "categories-off"), c.str(p + "allow"));
    }

    // ------------------------------------------------------------------ the plan

    /** What the answers of {@code r} would change. Only sections named in the field "sections" and open to this person count. */
    static Plan plan(FeatureRequest r, GuideContext c) {
        Set<String> asked = new LinkedHashSet<>(Arrays.asList(value(r, "sections").split(",")));
        List<Item> items = new ArrayList<>();
        for (String s : SECTIONS) {
            if (!asked.contains(s)) {
                continue;
            }
            if (!allowed(s, c)) {
                return new Plan(List.of(), "You may not change this part.", s);
            }
            String problem = switch (s) {
                case "menu" -> menu(r, c, items);
                case "join" -> joinItems(r, c, items);
                case "web" -> webItems(r, c, items);
                case "address" -> addressItems(r, c, items);
                case "chat" -> chatItems(r, c, items);
                case "backup" -> backupItems(r, c, items);
                case "restart" -> restartItems(r, c, items);
                default -> discordItems(r, c, items);
            };
            if (problem != null) {
                return new Plan(List.of(), problem, s);
            }
        }
        if (c.manager() && (asked.contains("web") || asked.contains("join"))) {
            String problem = options(PageOptions.LOOK, "web", "language", "Name your website", r, c, items);
            if (problem != null) {
                return new Plan(List.of(), problem, "web");
            }
        }
        return new Plan(items, null, "");
    }

    private static String menu(FeatureRequest r, GuideContext c, List<Item> out) {
        String want = value(r, "menu");
        String before = c.facts().menu();
        if (want.equals("keep") || want.equals(before)) {
            return null;
        }
        String title = switch (want) {
            case "minimal" -> "Show only the most important pages";
            case "normal" -> "Show the usual pages";
            case "full" -> "Show all pages";
            default -> "";
        };
        if (title.isEmpty()) {
            return "Choose one of the answers.";
        }
        // the page selection also sets feature switches, so undo puts every one of them back
        Map<String, Boolean> flags = c.facts().menuFlags();
        out.add(new Item("menu", "dashboard_customize", title, List.of(), "", () -> {
            c.facts().menu(want);
            return null;
        }, () -> {
            c.facts().menu(before);
            flags.forEach((id, on) -> c.host().configSet("features." + id + ".enabled", on));
            return null;
        }));
        return null;
    }

    private static String joinItems(FeatureRequest r, GuideContext c, List<Item> out) {
        String want = value(r, "join");
        if (!Set.of("open", "list", "apply").contains(want)) {
            return "Choose one of the answers.";
        }
        boolean on = !want.equals("open");
        boolean was = Boolean.TRUE.equals(c.facts().whitelistEnforced());
        boolean applied = c.featureOn("whitelist-apply");
        if (want.equals("apply") != applied) {
            if (!c.manager()) {
                return "Your account may not change these settings.";
            }
            out.add(want.equals("apply")
                    ? flag("join", "how_to_reg", "Open the application form for new players", "", "whitelist-apply", true, c)
                    : flag("join", "how_to_reg", "Close the application form", "", "whitelist-apply", false, c));
        }
        if (want.equals("apply") && c.manager()) {
            String problem = options(PageOptions.APPLY, "join", "edit_note", "Set up the application form", r, c, out);
            if (problem != null) {
                return problem;
            }
        }
        if (on != was) {
            out.add(new Item("join", on ? "lock" : "lock_open", on ? "Let only players on the whitelist join" : "Let everyone join", List.of(),
                    on ? "Players who are not on the whitelist cannot join any more. Add your friends on the page Players." : "", () -> {
                        c.facts().whitelist(on);
                        return null;
                    }, () -> {
                        c.facts().whitelist(was);
                        return null;
                    }));
        }
        return null;
    }

    private static String webItems(FeatureRequest r, GuideContext c, List<Item> out) {
        Set<String> want = new LinkedHashSet<>(Arrays.asList(value(r, "web").split(",")));
        String[][] text = {{"monitor_heart", "Open the status page", "Close the status page", "Set up the status page"}, {"support_agent", "Open the help and report form", "Close the help and report form", "Set up the help and report form"},
                {"gavel", "Open the form for banned players", "Close the form for banned players", "Set up the form for banned players"}};
        for (int i = 0; i < WEB.size(); i++) {
            boolean on = want.contains(WEB.get(i));
            if (on != c.featureOn(WEB.get(i))) {
                out.add(flag("web", text[i][0], on ? text[i][1] : text[i][2], "", WEB.get(i), on, c));
            }
            String problem = on ? options(WEB.get(i), "web", text[i][0], text[i][3], r, c, out) : null;
            if (problem != null) {
                return problem;
            }
        }
        return null;
    }

    /** One line for everything that changes on a page. Only answers the browser sent count; a wrong one stops the run. */
    private static String options(String page, String section, String icon, String title, FeatureRequest r, GuideContext c, List<Item> out) {
        Map<String, Object> after = new LinkedHashMap<>();
        Map<String, Object> before = new LinkedHashMap<>();
        Set<String> parts = new LinkedHashSet<>();
        for (PageOptions.Option o : PageOptions.of(page)) {
            if (r.form(o.name()) == null) {
                continue;
            }
            Object wanted = o.parse(r.form(o.name()));
            if (wanted == null) {
                return "One of the answers does not fit. Look at this page again.";
            }
            Object now = o.read(c.host());
            if (!wanted.equals(now)) {
                after.put(o.key(), wanted);
                before.put(o.key(), now);
                parts.add(o.label());
            }
        }
        if (!after.isEmpty()) {
            out.add(new Item(section, icon, title, List.of(), "", () -> write(c.host(), page, after), () -> write(c.host(), page, before), List.copyOf(parts)));
        }
        return null;
    }

    private static String write(FeatureHost h, String page, Map<String, Object> values) {
        PageOptions.write(h, values);
        reload(page);
        return null;
    }

    /** The page as visitors would see it with these answers; "" for people without the right or an unknown page. */
    static String preview(FeatureRequest r, GuideContext c) {
        String html = c.manager() ? PageOptions.preview(value(r, "page"), r, c.host()) : null;
        return html == null ? "" : html;
    }

    private static String addressItems(FeatureRequest r, GuideContext c, List<Item> out) {
        PublicSite site = c.site();
        FeatureHost h = c.host();
        String typed = value(r, "address");
        String clean = PublicAddress.clean(typed);
        if (!typed.isEmpty() && clean.isEmpty()) {
            return "This does not look like an address. Use the form https://paper.example.de";
        }
        String where = value(r, "where");
        String before = h.configString(PublicSite.K + "base-url", "");
        if (site != null && c.manager()) {
            PublicSite.Settings s = site.settings();
            boolean own = where.equals("own");
            int port = own ? number(value(r, "port")) : s.port();
            if (own && (port < 1024 || port > 65535)) {
                return "The port must be a number between 1024 and 65535.";
            }
            if (own && port == h.configLong("port", -1)) {
                return "This port already belongs to the panel. Choose another one.";
            }
            if (own != s.enabled() || own && port != s.port()) {
                String bind = s.enabled() ? s.bind() : own ? "0.0.0.0" : s.bind();
                out.add(new Item("address", "door_front", own ? "Give the player pages their own port {0}" : "Show the player pages on the port of the panel",
                        own ? List.of(Integer.toString(port)) : List.of(), own ? "Open this port at your host or in your firewall, otherwise players cannot reach the pages." : "",
                        () -> result(site.save(own, Integer.toString(port), bind, s.alsoOnPanel(), s.title(), s.tagline(), clean, Map.of())),
                        () -> result(site.save(s.enabled(), Integer.toString(s.port()), s.bind(), s.alsoOnPanel(), s.title(), s.tagline(), before, Map.of()))));
            }
        }
        if (!clean.equals(PublicAddress.clean(before))) {
            out.add(new Item("address", "link", clean.isEmpty() ? "Find the address for players automatically" : "Use {0} in links for players",
                    clean.isEmpty() ? List.of() : List.of(clean), "", () -> address(h, clean), () -> address(h, before)));
        }
        return null;
    }

    private static String address(FeatureHost h, String value) {
        h.configSet(PublicSite.K + "base-url", value);
        reload("community-status");
        return null;
    }

    private static String result(PublicSite.Result r) {
        return r.ok() ? null : r.message();
    }

    private static String chatItems(FeatureRequest r, GuideContext c, List<Item> out) {
        boolean on = value(r, "chat").equals("on");
        boolean was = c.featureOn("chat-moderation");
        FeatureHost h = c.host();
        if (on) {
            Presets.Settings old = chat(c);
            String langs = value(r, "langs");
            String age = value(r, "age");
            Presets.Settings next = Presets.parse(langs, age, old.languages().isEmpty() ? "balanced" : old.strictness().key(),
                    c.str(ChatConfig.PREFIX + "preset.categories-off"), c.str(ChatConfig.PREFIX + "preset.allow"));
            if (next.languages().isEmpty()) {
                return "Choose at least one language.";
            }
            if (next.age() == 0) {
                return "Choose how old your players are.";
            }
            if (!next.languages().equals(old.languages()) || next.age() != old.age()) {
                Map<String, String> before = Presets.toConfig(old);
                List<String> names = next.languages().stream().map(l -> PackLibrary.LANGUAGES.getOrDefault(l, l)).toList();
                out.add(new Item("chat", "translate", "Block bad words in: {0}", List.of(String.join(", ", names)), "",
                        () -> presets(h, Presets.toConfig(next)), () -> presets(h, before)));
            }
        }
        if (on != was) {
            out.add(flag("chat", "forum", on ? "Switch the chat filter on" : "Switch the chat filter off", "", "chat-moderation", on, c));
        }
        return null;
    }

    private static String presets(FeatureHost h, Map<String, String> values) {
        values.forEach((k, v) -> h.configSet(ChatConfig.PREFIX + k, v));
        reload("chat-moderation");
        return null;
    }

    private static String backupItems(FeatureRequest r, GuideContext c, List<Item> out) {
        int want = number(value(r, "backup"));
        int before = c.facts().backupHours();
        if (want == before) {
            return null;
        }
        if (!HOURS.contains(want)) {
            return "Choose one of the answers.";
        }
        String title = want == 0 ? "Stop the automatic backups" : want == 24 ? "Make a backup every day" : want == 1 ? "Make a backup every hour" : "Make a backup every {0} hours";
        out.add(new Item("backup", "inventory_2", title, want == 6 || want == 12 ? List.of(Integer.toString(want)) : List.of(), "", () -> {
            c.facts().backupHours(want);
            return null;
        }, () -> {
            c.facts().backupHours(before);
            return null;
        }));
        return null;
    }

    private static String restartItems(FeatureRequest r, GuideContext c, List<Item> out) {
        String want = value(r, "restart");
        RestartEngine e = RestartEngine.Holder.current();
        FeatureHost h = c.host();
        boolean wasOn = h.configBoolean(RestartEngine.KEY_ENABLED, false);
        if (want.equals("keep") || want.equals("off") && !wasOn) {
            return null;
        }
        if (want.equals("off")) {
            out.add(new Item("restart", "restart_alt", "Stop the planned restarts", List.of(), "", () -> message(e.setEnabled(false, c.user())),
                    () -> message(e.setEnabled(true, c.user()))));
            return null;
        }
        String time = value(r, "time");
        if (!time.matches("([01][0-9]|2[0-3]):[0-5][0-9]")) {
            return "Choose a time for the restart.";
        }
        String zone = value(r, "zone");
        String zoneBefore = h.configString(RestartEngine.KEY_ZONE, "");
        boolean zoneOk = !zone.isEmpty() && RestartSchedule.validZone(zone) && zoneBefore.isEmpty() && e.schedules().isEmpty();
        String day = want.equals("weekly") ? value(r, "day") : "";
        if (want.equals("weekly") && !Set.of("mon", "tue", "wed", "thu", "fri", "sat", "sun").contains(day)) {
            return "Choose a day for the restart.";
        }
        if (!want.equals("daily") && !want.equals("weekly")) {
            return "Choose one of the answers.";
        }
        List<String> added = new ArrayList<>();
        out.add(new Item("restart", "restart_alt", want.equals("daily") ? "Restart every day at {0}" : "Restart once a week at {0}", List.of(time),
                "stop-only".equals(c.facts().restartMode()) ? "Dash can only stop this server. Your host or start script has to start it again." : "", () -> {
                    Set<String> known = ids(e);
                    if (zoneOk) {
                        h.configSet(RestartEngine.KEY_ZONE, zone);
                    }
                    RestartEngine.Result x = e.addDaily(time, day, "", c.user());
                    if (!x.ok()) {
                        return x.message();
                    }
                    ids(e).stream().filter(id -> !known.contains(id)).forEach(added::add);
                    return wasOn ? null : message(e.setEnabled(true, c.user()));
                }, () -> {
                    for (String id : added) {
                        e.removeSchedule(id, c.user());
                    }
                    if (zoneOk) {
                        h.configSet(RestartEngine.KEY_ZONE, zoneBefore);
                    }
                    return wasOn ? null : message(e.setEnabled(false, c.user()));
                }));
        return null;
    }

    private static Set<String> ids(RestartEngine e) {
        Set<String> out = new LinkedHashSet<>();
        e.schedules().forEach(s -> out.add(s.id()));
        return out;
    }

    private static String message(RestartEngine.Result r) {
        return r.ok() ? null : r.message();
    }

    private static String discordItems(FeatureRequest r, GuideContext c, List<Item> out) {
        String url = value(r, "hook");
        if (url.isEmpty()) {
            return null;
        }
        if (!c.facts().webhookAllowed(url)) {
            return "This is not a Discord webhook address. It starts with https://discord.com/api/webhooks/";
        }
        List<String> events = Arrays.stream(value(r, "events").split(",")).filter(EVENTS::contains).distinct().toList();
        if (events.isEmpty()) {
            return "Choose at least one message for Discord.";
        }
        out.add(new Item("discord", "webhook", "Send messages to your Discord channel", List.of(), "",
                () -> c.facts().addWebhook(url, events) ? null : "This Discord channel is already connected.", () -> {
                    c.facts().removeWebhook(url);
                    return null;
                }));
        return null;
    }

    private static Item flag(String section, String icon, String title, String warn, String moduleId, boolean on, GuideContext c) {
        return new Item(section, icon, title, List.of(), warn, () -> flag(c.host(), moduleId, on), () -> flag(c.host(), moduleId, !on));
    }

    private static String flag(FeatureHost h, String moduleId, boolean on) {
        h.configSet("features." + moduleId + ".enabled", on);
        reload(moduleId);
        return null;
    }

    // ------------------------------------------------------------------ answers

    static String planJson(FeatureRequest r, GuideContext c) {
        Plan p = plan(r, c);
        List<Object> items = new ArrayList<>();
        for (Item i : p.items()) {
            items.add(McpJson.obj("section", i.section(), "icon", i.icon(), "title", i.title(), "args", new ArrayList<Object>(i.args()), "warn", i.warn(), "parts", new ArrayList<Object>(i.parts())));
        }
        return McpJson.write(McpJson.obj("ok", p.problem() == null, "problem", p.problem() == null ? "" : p.problem(), "section", p.section(), "items", items));
    }

    /** Does what the plan says, in order. A line that fails does not stop the others; every line reports what happened. */
    static synchronized String apply(FeatureRequest r, GuideContext c) {
        Plan p = plan(r, c);
        if (p.problem() != null) {
            return planJson(r, c);
        }
        List<Object> done = new ArrayList<>();
        List<Step> undo = new ArrayList<>();
        Set<String> failed = new LinkedHashSet<>();
        for (Item i : p.items()) {
            String problem = run(i.work(), c, i.title());
            if (problem != null) {
                failed.add(i.section());
            }
            if (problem == null) {
                undo.add(0, new Step(i.title(), i.args(), i.undo()));
            }
            c.host().audit("SETUP_ASSISTANT", i.section() + ": " + fill(i.title(), i.args()) + (problem == null ? "" : " (failed)"), r.user(), r.clientIp());
            done.add(McpJson.obj("section", i.section(), "icon", i.icon(), "title", i.title(), "args", new ArrayList<Object>(i.args()), "warn", i.warn(), "parts", new ArrayList<Object>(i.parts()), "ok", problem == null,
                    "problem", problem == null ? "" : problem));
        }
        remember(r, c, failed);
        if (c.manager()) {
            c.host().configSet(DONE, true);
        }
        if (!undo.isEmpty()) {
            lastUndo = List.copyOf(undo);
        }
        return McpJson.write(McpJson.obj("ok", true, "items", done, "links", links(c), "port", c.site() == null || c.site().servedOnPanel() ? 0 : c.site().settings().port(), "todo", todo(c), "undo", canUndo(c)));
    }

    static boolean canUndo(GuideContext c) {
        return c.manager() && !lastUndo.isEmpty();
    }

    /** Puts back what the last run changed, newest first. */
    static synchronized String undo(FeatureRequest r, GuideContext c) {
        if (!canUndo(c)) {
            return McpJson.write(McpJson.obj("ok", false, "problem", "There is nothing to undo."));
        }
        List<Step> steps = lastUndo;
        lastUndo = List.of();
        int failed = 0;
        for (Step s : steps) {
            if (run(s.work(), c, s.title()) != null) {
                failed++;
            }
        }
        c.host().configSet(DONE, false);
        c.host().configSet(ANSWERED, answeredBefore);
        c.host().audit("SETUP_ASSISTANT_UNDO", "changes=" + steps.size() + " failed=" + failed, r.user(), r.clientIp());
        return McpJson.write(McpJson.obj("ok", failed == 0, "problem", failed == 0 ? "" : "Some changes could not be undone. Look at the audit log."));
    }

    private static String run(Work work, GuideContext c, String title) {
        try {
            return work.run();
        } catch (Exception ex) {
            c.host().warn("Setup assistant: " + title, ex);
            return "This did not work. The server log says why.";
        }
    }

    /** The public pages that are open now, with the address to give to players. */
    private static List<Object> links(GuideContext c) {
        List<Object> out = new ArrayList<>();
        for (GuideModel.Goal g : GuideCatalog.all()) {
            for (GuideModel.Preview p : g.previews()) {
                String id = p.key().endsWith("-report") ? p.key().substring(0, p.key().length() - "-report".length()) : p.key();
                if (c.featureOn(id)) {
                    out.add(McpJson.obj("label", p.label(), "url", GuideView.previewUrl(p, c)));
                }
            }
        }
        return out;
    }

    /** What only a person can do; just the things that are really open and that this person may do. */
    private static List<Object> todo(GuideContext c) {
        List<Object> out = new ArrayList<>();
        if (!c.twoFactor().hasAnyMethod(c.user()) && c.can("dash.web.account.security")) {
            out.add(McpJson.obj("icon", "shield_lock", "title", "Protect your account with a second step", "text", "Scan a code with your phone. Takes one minute.", "href", "/security"));
        }
        if (c.accounts() <= 1 && c.can("dash.web.users.manage")) {
            out.add(McpJson.obj("icon", "group_add", "title", "Invite your team", "text", "Create a code for everyone who helps you.", "href", "/users"));
        }
        if (Boolean.TRUE.equals(c.facts().whitelistEnforced()) && c.can("dash.web.whitelist.manage")) {
            out.add(McpJson.obj("icon", "person_add", "title", "Add players to the whitelist", "text", "Only these players can join.", "href", "/players"));
        }
        if (c.mainAdmin() && !c.featureOn("offsite")) {
            out.add(McpJson.obj("icon", "cloud_upload", "title", "Keep a copy of your backups somewhere else", "text", "Then a broken disk is no problem.", "href", "/offsite"));
        }
        return out;
    }

    private static String fill(String text, List<String> args) {
        String out = text;
        for (int i = 0; i < args.size(); i++) {
            out = out.replace("{" + i + "}", args.get(i));
        }
        return out;
    }

    private static String value(FeatureRequest r, String name) {
        String v = r.form(name);
        return v == null ? "" : v.length() > 600 ? "" : v.strip();
    }

    private static int number(String v) {
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException ex) {
            return -1;
        }
    }
}
