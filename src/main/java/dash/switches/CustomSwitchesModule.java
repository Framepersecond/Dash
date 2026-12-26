package dash.switches;

import dash.api.ApiCommandDenyList;
import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRegistry;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.security.ConsoleCommandPolicy;
import dash.security.InputRules;
import dash.web.M3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Custom switches: admin-defined toggles that run one console command list when turned on and another when turned off
 * (for example to flip a setting of another plugin). Shown on their own page and as a card on the settings page.
 *
 * <p>Security: only {@link #MANAGE} may create or edit switches, and only with the console right
 * ({@code dash.web.console.command}) plus every extra right the commands need (ban, whitelist, server control, as in
 * the web console). Commands that are never allowed through the API (stop, op, deop, reload, permission plugins ...,
 * {@link ApiCommandDenyList}) are refused outright, because people with {@link #TOGGLE} may run them later. A toggle runs
 * the commands as the console on the server thread through {@link FeatureHost#runConsoleCommand} under the account that
 * saved the switch, so a switch can never do more than its editor may do today (an editor who lost the console right
 * disables their switches). The person toggling additionally needs the switch's own permission (when set) and the
 * extra rights of its commands. Every toggle and edit is audited; toggles are rate limited.
 */
public final class CustomSwitchesModule implements FeatureModule {
    public static final String ID = "switches";
    /** Use (turn on/off) custom switches. */
    public static final String TOGGLE = "dash.web.switches.toggle";
    /** Create, edit and delete custom switches (additionally needs the console right). */
    public static final String MANAGE = "dash.web.switches.manage";
    public static final String CONSOLE = "dash.web.console.command";
    public static final int MAX_LABEL = 48;
    public static final int MAX_DESCRIPTION = 200;
    public static final int MAX_COMMANDS = 8;
    /** Minimum time between two toggles of one switch. */
    public static final long SWITCH_COOLDOWN_MILLIS = 3_000L;
    /** Toggles per user per minute. */
    public static final int USER_TOGGLES_PER_MINUTE = 20;
    private static final Pattern PERMISSION = Pattern.compile("dash\\.[a-z0-9_.-]{1,80}");

    private volatile FeatureHost host;
    private volatile SwitchStore store;
    private final Map<Integer, Long> lastToggle = new HashMap<>();
    private final Map<String, Deque<Long>> userToggles = new HashMap<>();

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Custom switches";
    }

    @Override
    public void onEnable(FeatureHost featureHost) {
        this.host = featureHost;
        this.store = new SwitchStore(featureHost.moduleDataDir(ID).resolve("switches.tsv"));
    }

    /** The store in use (null before {@link #onEnable}); for tests. */
    public SwitchStore store() {
        return store;
    }

    @Override
    public List<Route> routes() {
        return List.of(Route.get("/switches", TOGGLE, this::page));
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Custom switches", "/switches", "toggle_on", TOGGLE).inGroup("Server"));
    }

    @Override
    public List<Action> actions() {
        return List.of(
                Action.of("switches_toggle", TOGGLE, this::toggle),
                Action.of("switches_save", MANAGE, this::save),
                Action.of("switches_delete", MANAGE, this::delete));
    }

    @Override
    public List<String> translations() {
        return List.of("Custom switches", "Custom switch", "New switch", "Label", "Description (optional)",
                "Commands when turned on", "Commands when turned off", "Permission (optional)", "Create switch", "Save switch",
                "Switch created", "Switch saved", "Switch deleted", "Switch turned on", "Switch turned off", "Delete switch?",
                "The switch is removed. Its commands are not run.", "No custom switches yet",
                dash.web.Words.pick("A switch runs one command list when turned on and another when turned off, for example to change a setting of another plugin.", "A switch runs one command list when turned on and another when turned off, for example to change a setting of another mod."),
                "Manage switches", "Edit", "Last change",
                "One console command per line, up to 8, without a slash. Commands run as the server console under the account that saved the switch. Leave the permission empty to allow everyone who may use switches.",
                "Switch not found.",
                "Custom switches are not available right now.", "Enter a label (up to 48 characters).",
                "The description can have up to 200 characters.", "A switch can run up to 8 commands per state.",
                "The permission must look like dash.something.", "Saving a switch needs the console command permission.",
                "You do not have access to this switch.", "Too many switch changes. Wait a moment and try again.",
                "The admin who saved this switch can no longer run console commands. Ask an admin to save it again.",
                "Some commands were refused; the switch keeps its old state.", "The limit of 50 switches is reached.",
                "Toggle", "Delete");
    }

    // ------------------------------------------------------------------ settings page card

    /**
     * The "Custom switches" card of the settings page for the current user ({@code can} = the user's rights), or an
     * empty string when the module is off or the user may not use switches.
     */
    public static String settingsCard(String user, Predicate<String> can) {
        FeatureRegistry registry = FeatureRegistry.current();
        if (registry == null || can == null || !can.test(TOGGLE)) {
            return "";
        }
        Optional<FeatureRegistry.Entry> entry = registry.entry(ID);
        if (entry.isEmpty() || !entry.get().serving() || !(entry.get().module() instanceof CustomSwitchesModule module)) {
            return "";
        }
        return module.card(can);
    }

    String card(Predicate<String> can) {
        SwitchStore s = store;
        if (s == null) {
            return "";
        }
        List<SwitchStore.Switch> visible = visible(s.list(), can);
        boolean manage = can.test(MANAGE);
        if (visible.isEmpty() && !manage) {
            return "";
        }
        StringBuilder html = new StringBuilder(4_000);
        html.append("<section id=\"custom-switches\" style=\"break-inside:avoid;margin-bottom:16px;background:var(--scl);border-radius:32px;padding:20px 8px 8px\">")
                .append("<div style=\"display:flex;align-items:center;gap:10px;padding:0 12px 8px\"><span class=\"material-symbols-rounded\" style=\"color:var(--p)\">toggle_on</span><span style=\"font-size:16px;font-weight:600;flex:1\">Custom switches</span>")
                .append("<a href=\"/switches\" style=\"font-size:13px;font-weight:600;color:var(--p);text-decoration:none\">").append(manage ? "Manage switches" : "Custom switches").append("</a></div>");
        if (visible.isEmpty()) {
            html.append("<div style=\"padding:0 12px 12px;font-size:13px;color:var(--onv);text-wrap:pretty\">A switch runs one command list when turned on and another when turned off, for example to change a setting of another " + dash.web.Words.pick("plugin", "mod") + ".</div>");
        }
        for (SwitchStore.Switch sw : visible) {
            html.append(toggleRow(sw, "/settings"));
        }
        return html.append("</section>").toString();
    }

    private static List<SwitchStore.Switch> visible(List<SwitchStore.Switch> all, Predicate<String> can) {
        List<SwitchStore.Switch> out = new ArrayList<>();
        for (SwitchStore.Switch sw : all) {
            if (sw.permission().isEmpty() || can.test(sw.permission())) {
                out.add(sw);
            }
        }
        return out;
    }

    private static String toggleRow(SwitchStore.Switch sw, String returnTo) {
        String id = String.valueOf(sw.id());
        StringBuilder html = new StringBuilder(800);
        html.append("<div style=\"display:flex;align-items:center;gap:12px;padding:10px 12px;border-radius:20px\" style-hover=\"background:var(--sch)\">")
                .append("<div style=\"flex:1;min-width:0\"><div style=\"font-size:14px;font-weight:500;overflow-wrap:anywhere\" translate=\"no\">").append(M3.esc(sw.label())).append("</div>");
        if (!sw.description().isEmpty()) {
            html.append("<div style=\"font-size:12px;color:var(--onv);overflow-wrap:anywhere\" translate=\"no\">").append(M3.esc(sw.description())).append("</div>");
        }
        html.append("</div>")
                .append(M3.actionForm("switches_toggle", "data-toast=\"" + (sw.on() ? "Switch turned off" : "Switch turned on") + "\"",
                        M3.switchButton(sw.on(), "Toggle " + sw.label(), "data-m3-nobusy", true),
                        "id", id, "on", String.valueOf(!sw.on()), "return_to", returnTo))
                .append("</div>");
        return html.toString();
    }

    // ------------------------------------------------------------------ validation

    /** Parses a command list (one per line); returns the problem or null and fills {@code out}. */
    public static String parseCommands(String text, List<String> out) {
        String raw = text == null ? "" : text;
        for (String line : raw.split("\r\n|\r|\n")) {
            String command = line.trim();
            while (command.startsWith("/")) {
                command = command.substring(1).trim();
            }
            if (command.isEmpty()) {
                continue;
            }
            if (out.size() >= MAX_COMMANDS) {
                return "A switch can run up to 8 commands per state.";
            }
            String problem = commandProblem(command);
            if (problem != null) {
                return problem;
            }
            out.add(command);
        }
        return null;
    }

    /** Null when the command may be part of a switch: console policy plus the never-allowed roots of the API. */
    public static String commandProblem(String command) {
        String problem = ConsoleCommandPolicy.problem(command);
        if (problem != null) {
            return problem;
        }
        if (ApiCommandDenyList.problem(command) != null) {
            List<String> candidates = ConsoleCommandPolicy.commandCandidates(command);
            // innermost first, so "execute ... run op x" names "op", not "execute"
            for (int i = candidates.size() - 1; i >= 0; i--) {
                String candidate = candidates.get(i);
                if (ApiCommandDenyList.problem(candidate) != null) {
                    return "The command \"" + ConsoleCommandPolicy.rootOf(candidate) + "\" cannot be used in a custom switch.";
                }
            }
            return "The command \"" + ConsoleCommandPolicy.rootOf(command) + "\" cannot be used in a custom switch.";
        }
        return null;
    }

    /** The first right from {@code commands} that {@code user} lacks (console right first), or null. */
    private String missingRight(String user, List<String> commands, boolean needConsole) {
        FeatureHost h = host;
        if (h == null) {
            return CONSOLE;
        }
        if (needConsole && !h.hasPermission(user, CONSOLE)) {
            return CONSOLE;
        }
        for (String command : commands) {
            String extra = ConsoleCommandPolicy.requiredExtraPermission(command);
            if (extra != null && !h.hasPermission(user, extra)) {
                return extra;
            }
        }
        return null;
    }

    private static String clean(String text) {
        return text == null ? "" : text.trim();
    }

    // ------------------------------------------------------------------ actions

    private ActionResult save(FeatureRequest r) {
        SwitchStore s = store;
        FeatureHost h = host;
        if (s == null || h == null) {
            return ActionResult.failed("Custom switches are not available right now.");
        }
        if (!h.hasPermission(r.user(), CONSOLE)) {
            audit(r, "SWITCH_BLOCKED", "reason=console_permission_missing");
            return ActionResult.failed("Saving a switch needs the console command permission.");
        }
        int id = parseId(r.param("id", "0"));
        String label = clean(r.param("label", ""));
        String description = clean(r.param("description", ""));
        String permission = clean(r.param("permission", "")).toLowerCase(Locale.ROOT);
        if (label.isEmpty() || label.length() > MAX_LABEL || InputRules.hasControlChars(label)) {
            return ActionResult.failed("Enter a label (up to 48 characters).");
        }
        if (description.length() > MAX_DESCRIPTION || InputRules.hasControlChars(description)) {
            return ActionResult.failed("The description can have up to 200 characters.");
        }
        if (!permission.isEmpty() && !PERMISSION.matcher(permission).matches()) {
            return ActionResult.failed("The permission must look like dash.something.");
        }
        List<String> on = new ArrayList<>();
        List<String> off = new ArrayList<>();
        String problem = parseCommands(r.param("on_commands", ""), on);
        if (problem == null) {
            problem = parseCommands(r.param("off_commands", ""), off);
        }
        if (problem != null) {
            audit(r, "SWITCH_BLOCKED", "reason=" + problem.replace(' ', '_'));
            return ActionResult.failed(problem);
        }
        List<String> all = new ArrayList<>(on);
        all.addAll(off);
        String missing = missingRight(r.user(), all, true);
        if (missing != null) {
            audit(r, "SWITCH_BLOCKED", "missing=" + missing);
            return ActionResult.failed("This command needs the additional permission " + missing + ".");
        }
        if (id > 0 && s.find(id).isEmpty()) {
            return ActionResult.failed("Switch not found.");
        }
        Optional<SwitchStore.Switch> saved;
        try {
            saved = s.save(id, label, description, on, off, permission, r.user(), System.currentTimeMillis());
        } catch (IllegalStateException ex) {
            return ActionResult.failed("Custom switches are not available right now.");
        }
        if (saved.isEmpty()) {
            return ActionResult.failed("The limit of 50 switches is reached.");
        }
        SwitchStore.Switch sw = saved.get();
        audit(r, id > 0 ? "SWITCH_UPDATE" : "SWITCH_CREATE", "id=" + sw.id() + " label=" + sw.label()
                + (sw.permission().isEmpty() ? "" : " permission=" + sw.permission())
                + " on=" + masked(sw.onCommands()) + " off=" + masked(sw.offCommands()));
        return ActionResult.ok(id > 0 ? "Switch saved" : "Switch created");
    }

    private ActionResult delete(FeatureRequest r) {
        SwitchStore s = store;
        if (s == null) {
            return ActionResult.failed("Custom switches are not available right now.");
        }
        int id = parseId(r.param("id", ""));
        Optional<SwitchStore.Switch> sw = s.find(id);
        if (sw.isEmpty() || !s.delete(id)) {
            return ActionResult.failed("Switch not found.");
        }
        audit(r, "SWITCH_DELETE", "id=" + id + " label=" + sw.get().label());
        return ActionResult.ok("Switch deleted");
    }

    private ActionResult toggle(FeatureRequest r) {
        SwitchStore s = store;
        FeatureHost h = host;
        if (s == null || h == null) {
            return ActionResult.failed("Custom switches are not available right now.");
        }
        int id = parseId(r.param("id", ""));
        Optional<SwitchStore.Switch> found = s.find(id);
        if (found.isEmpty()) {
            return ActionResult.failed("Switch not found.");
        }
        SwitchStore.Switch sw = found.get();
        if (!sw.permission().isEmpty() && !h.hasPermission(r.user(), sw.permission())) {
            audit(r, "SWITCH_DENIED", "id=" + id + " missing=" + sw.permission());
            return ActionResult.failed("You do not have access to this switch.");
        }
        String wanted = clean(r.param("on", ""));
        boolean turnOn = "true".equals(wanted) || "1".equals(wanted) || "on".equals(wanted);
        if (!"false".equals(wanted) && !"0".equals(wanted) && !"off".equals(wanted) && !turnOn) {
            turnOn = !sw.on();
        }
        if (turnOn == sw.on()) {
            return ActionResult.ok(turnOn ? "Switch turned on" : "Switch turned off");
        }
        List<String> commands = turnOn ? sw.onCommands() : sw.offCommands();
        for (String command : commands) {
            String problem = commandProblem(command);
            if (problem != null) {
                audit(r, "SWITCH_BLOCKED", "id=" + id + " reason=policy command=" + ConsoleCommandPolicy.maskForLog(command));
                return ActionResult.failed(problem);
            }
        }
        String missing = missingRight(r.user(), commands, false);
        if (missing != null) {
            audit(r, "SWITCH_DENIED", "id=" + id + " missing=" + missing);
            return ActionResult.failed("This command needs the additional permission " + missing + ".");
        }
        if (!commands.isEmpty() && !h.hasPermission(sw.editor(), CONSOLE)) {
            audit(r, "SWITCH_BLOCKED", "id=" + id + " reason=editor_lost_console editor=" + sw.editor());
            return ActionResult.failed("The admin who saved this switch can no longer run console commands. Ask an admin to save it again.");
        }
        long now = System.currentTimeMillis();
        if (!allowToggle(id, r.user(), now)) {
            audit(r, "SWITCH_RATE_LIMITED", "id=" + id);
            return ActionResult.failed("Too many switch changes. Wait a moment and try again.");
        }
        String reason = "Custom switch \"" + sw.label() + "\" turned " + (turnOn ? "on" : "off") + " by " + r.user();
        int accepted = 0;
        String refused = null;
        for (String command : commands) {
            FeatureHost.CommandResult result = h.runConsoleCommand(command, sw.editor(), reason);
            if (result == null || !result.accepted()) {
                refused = result == null ? "" : result.message();
                break;
            }
            accepted++;
        }
        if (refused != null) {
            audit(r, "SWITCH_TOGGLE", "id=" + id + " label=" + sw.label() + " state=" + (turnOn ? "on" : "off")
                    + " ok=false sent=" + accepted + "/" + commands.size() + " message=" + refused);
            return ActionResult.failed(accepted == 0 && !refused.isEmpty() ? refused
                    : "Some commands were refused; the switch keeps its old state.");
        }
        s.setState(id, turnOn, r.user(), now);
        audit(r, "SWITCH_TOGGLE", "id=" + id + " label=" + sw.label() + " state=" + (turnOn ? "on" : "off")
                + " ok=true commands=" + commands.size() + " editor=" + sw.editor());
        return ActionResult.ok(turnOn ? "Switch turned on" : "Switch turned off");
    }

    /** Per-switch cooldown and per-user budget; records the toggle when allowed. */
    public synchronized boolean allowToggle(int id, String user, long now) {
        Long last = lastToggle.get(id);
        if (last != null && now - last < SWITCH_COOLDOWN_MILLIS) {
            return false;
        }
        Deque<Long> times = userToggles.computeIfAbsent(user == null ? "" : user, u -> new ArrayDeque<>());
        while (!times.isEmpty() && now - times.peekFirst() >= 60_000L) {
            times.pollFirst();
        }
        if (times.size() >= USER_TOGGLES_PER_MINUTE) {
            return false;
        }
        times.addLast(now);
        lastToggle.put(id, now);
        return true;
    }

    private static int parseId(String text) {
        try {
            return Integer.parseInt(clean(text));
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private static String masked(List<String> commands) {
        List<String> out = new ArrayList<>();
        for (String c : commands) {
            out.add(ConsoleCommandPolicy.maskForLog(c));
        }
        return "[" + String.join(" | ", out) + "]";
    }

    private void audit(FeatureRequest r, String action, String detail) {
        FeatureHost h = host != null ? host : r.host();
        if (h != null) {
            h.audit(action, detail, r.user(), r.clientIp());
        }
    }

    // ------------------------------------------------------------------ page

    private FeatureResponse page(FeatureRequest r) {
        SwitchStore s = store;
        boolean manage = r.can(MANAGE);
        List<SwitchStore.Switch> visible = s == null ? List.of() : visible(s.list(), r::can);
        StringBuilder html = new StringBuilder(8_000);
        html.append("<div data-screen-label=\"Custom switches\" style=\"display:flex;flex-direction:column;gap:16px\">");
        if (s == null) {
            html.append(M3.banner("info", "Custom switches are not available right now.", "warn"));
        }
        StringBuilder rows = new StringBuilder();
        for (int i = 0; i < visible.size(); i++) {
            SwitchStore.Switch sw = visible.get(i);
            rows.append("<div style=\"display:flex;flex-direction:column;gap:8px;padding:6px;border-radius:").append(M3.stackRadius(i, visible.size()))
                    .append(";background:var(--bg)\">").append(toggleRow(sw, "/switches"));
            StringBuilder meta = new StringBuilder();
            if (!sw.permission().isEmpty()) {
                meta.append("Needs permission ").append(sw.permission());
            }
            if (manage && !sw.editor().isEmpty()) {
                meta.append(meta.length() > 0 ? " · " : "").append("Saved by ").append(sw.editor());
            }
            if (!sw.toggledBy().isEmpty()) {
                meta.append(meta.length() > 0 ? " · " : "").append("Last change ").append(sw.toggledBy());
            }
            if (meta.length() > 0) {
                rows.append("<div style=\"padding:0 12px 6px;font-size:12px;color:var(--onv);overflow-wrap:anywhere\">").append(M3.esc(meta.toString())).append("</div>");
            }
            if (manage) {
                rows.append("<details style=\"padding:0 12px 8px\"><summary style=\"cursor:pointer;color:var(--p);font-weight:600;font-size:13px\">Edit</summary>")
                        .append(form(sw)).append("</details>");
            }
            rows.append("</div>");
        }
        html.append(M3.section("toggle_on", "Custom switches", null, visible.isEmpty()
                ? M3.empty("toggle_on", "No custom switches yet", dash.web.Words.pick("A switch runs one command list when turned on and another when turned off, for example to change a setting of another plugin.", "A switch runs one command list when turned on and another when turned off, for example to change a setting of another mod."))
                : "<div style=\"display:flex;flex-direction:column;gap:4px\">" + rows + "</div>"));
        if (manage && s != null) {
            html.append(M3.section("add_circle", "New switch", null, form(null)));
        }
        html.append("</div>");
        return FeatureResponse.page("Custom switches", html.toString());
    }

    private static String form(SwitchStore.Switch sw) {
        boolean edit = sw != null;
        String id = edit ? String.valueOf(sw.id()) : "0";
        StringBuilder f = new StringBuilder(3_000);
        f.append("<form action=\"/action\" method=\"post\" data-toast=\"").append(edit ? "Switch saved" : "Switch created")
                .append("\" style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(min(240px,100%),1fr));gap:16px 8px;align-items:start;margin:12px 0 0\">")
                .append(M3.hidden("action", "switches_save")).append(M3.hidden("id", id)).append(M3.hidden("return_to", "/switches"))
                .append(M3.field("Label", "<input name=\"label\" required maxlength=\"" + MAX_LABEL + "\" autocomplete=\"off\" value=\"" + (edit ? M3.esc(sw.label()) : "") + "\" placeholder=\"PvP arena open\">", null))
                .append(M3.field("Permission (optional)", "<input name=\"permission\" maxlength=\"85\" autocomplete=\"off\" value=\"" + (edit ? M3.esc(sw.permission()) : "") + "\" placeholder=\"dash.switch.arena\">", null))
                .append("<div style=\"grid-column:1/-1\">").append(M3.field("Description (optional)", "<input name=\"description\" maxlength=\"" + MAX_DESCRIPTION + "\" autocomplete=\"off\" value=\"" + (edit ? M3.esc(sw.description()) : "") + "\">", null)).append("</div>")
                .append(M3.field("Commands when turned on", "<textarea name=\"on_commands\" rows=\"3\" spellcheck=\"false\" translate=\"no\" placeholder=\"say Arena is open\">" + (edit ? M3.esc(String.join("\n", sw.onCommands())) : "") + "</textarea>", null))
                .append(M3.field("Commands when turned off", "<textarea name=\"off_commands\" rows=\"3\" spellcheck=\"false\" translate=\"no\" placeholder=\"say Arena is closed\">" + (edit ? M3.esc(String.join("\n", sw.offCommands())) : "") + "</textarea>", null))
                .append("<div style=\"grid-column:1/-1;font-size:12px;color:var(--onv);text-wrap:pretty\">One console command per line, up to 8, without a slash. Commands run as the server console under the account that saved the switch. Leave the permission empty to allow everyone who may use switches.</div>")
                .append("<div style=\"grid-column:1/-1;display:flex;justify-content:flex-end;gap:8px;flex-wrap:wrap\">")
                .append(M3.button("filled", edit ? "save" : "add", edit ? "Save switch" : "Create switch", null)).append("</div></form>");
        if (edit) {
            f.append("<div style=\"display:flex;justify-content:flex-end;margin-top:8px\">")
                    .append(M3.actionForm("switches_delete", M3.confirm("delete", "Delete switch?", "The switch is removed. Its commands are not run.", "Delete", true),
                            M3.button("danger", "delete", "Delete", null), "id", id, "return_to", "/switches"))
                    .append("</div>");
        }
        return f.toString();
    }
}
