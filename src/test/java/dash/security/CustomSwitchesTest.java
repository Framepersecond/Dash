package dash.security;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRegistry;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.switches.CustomSwitchesModule;
import dash.switches.SwitchStore;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Custom switches: who may create, edit and toggle, which commands are refused, that toggles run as the switch's
 * editor and are rate limited and audited, persistence, the page and the settings card. Own fake host; identical in
 * every project; called from the project's test main.
 */
public final class CustomSwitchesTest {
    private static final String SUITE = "CustomSwitchesTest";

    private CustomSwitchesTest() {
    }

    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        validation();
        module();
        registry();
        System.out.println("CustomSwitchesTest: all checks passed");
    }

    static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(SUITE + ": " + message);
        }
    }

    /** Fake host: rights per user, audit and console commands recorded. */
    static final class Host {
        final Path dir;
        final Map<String, Set<String>> rights = new HashMap<>();
        final List<String> audit = new CopyOnWriteArrayList<>();
        final List<String> commands = new CopyOnWriteArrayList<>();
        volatile boolean refuseCommands;
        final FeatureHost host;

        Host() throws Exception {
            dir = Files.createTempDirectory("dash-switch-test");
            host = (FeatureHost) Proxy.newProxyInstance(FeatureHost.class.getClassLoader(), new Class<?>[] {FeatureHost.class}, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "moduleDataDir" -> {
                        Path p = dir.resolve("features").resolve((String) args[0]);
                        Files.createDirectories(p);
                        return p;
                    }
                    case "dataDir", "serverRoot" -> {
                        return dir;
                    }
                    case "audit" -> {
                        audit.add(args[0] + "|" + args[1] + "|" + args[2]);
                        return null;
                    }
                    case "hasPermission" -> {
                        Set<String> r = rights.get(String.valueOf(args[0]));
                        return r != null && (r.contains("*") || r.contains(String.valueOf(args[1])));
                    }
                    case "runConsoleCommand" -> {
                        if (refuseCommands) {
                            return new FeatureHost.CommandResult(false, "Blocked by a guardrail.");
                        }
                        commands.add(args[1] + ":" + args[0]);
                        return new FeatureHost.CommandResult(true, "Command sent.");
                    }
                    case "checkGuardrails" -> {
                        return FeatureHost.Guard.allow();
                    }
                    case "configString", "configBoolean", "configLong" -> {
                        return args[1];
                    }
                    case "currentUser" -> {
                        return "";
                    }
                    case "onlinePlayers" -> {
                        return List.of();
                    }
                    default -> {
                    }
                }
                Class<?> type = method.getReturnType();
                if (type == boolean.class) {
                    return false;
                }
                if (type == int.class || type == long.class) {
                    return 0;
                }
                return null;
            });
        }

        void grant(String user, String... permissions) {
            rights.computeIfAbsent(user, u -> new HashSet<>()).addAll(List.of(permissions));
        }

        void revoke(String user, String permission) {
            rights.getOrDefault(user, new HashSet<>()).remove(permission);
        }

        long count(String prefix) {
            return audit.stream().filter(a -> a.startsWith(prefix + "|")).count();
        }

        void close() {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            } catch (java.io.IOException ignored) {
                // temp folder
            }
        }
    }

    static FeatureModule.ActionResult action(FeatureModule m, Host h, String name, String user, Map<String, String> form) throws Exception {
        FeatureRequest request = new FeatureRequest("POST", "/action", Map.of(), form, "", Map.of(), user, "198.51.100.7", false, h.host, "");
        for (FeatureModule.Action a : m.actions()) {
            if (a.name().equals(name)) {
                if (!h.host.hasPermission(user, a.permission())) {
                    return FeatureModule.ActionResult.failed("gate:403");
                }
                return a.handler().handle(request);
            }
        }
        throw new AssertionError("no action " + name);
    }

    static FeatureResponse page(FeatureModule m, Host h, String user) throws Exception {
        FeatureRequest request = new FeatureRequest("GET", "/switches", Map.of(), Map.of(), "", Map.of(), user, "198.51.100.7", false, h.host, "");
        return m.routes().get(0).handler().handle(request);
    }

    private static Map<String, String> form(String... kv) {
        Map<String, String> out = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            out.put(kv[i], kv[i + 1]);
        }
        return out;
    }

    private static void validation() {
        List<String> out = new ArrayList<>();
        check(CustomSwitchesModule.parseCommands("/say hi\r\n\n  gamerule pvp false  \n", out) == null && out.equals(List.of("say hi", "gamerule pvp false")), "lines parsed");
        for (String bad : List.of("stop", "op Steve", "minecraft:deop Steve", "execute as @a run op Steve", "reload confirm", "lp user x permission set *", "dash reload")) {
            check(CustomSwitchesModule.commandProblem(bad) != null, "refused: " + bad);
        }
        check(CustomSwitchesModule.commandProblem("execute as @a run op Steve").contains("\"op\""), "wrapped root named");
        check(CustomSwitchesModule.commandProblem("say hi") == null && CustomSwitchesModule.commandProblem("whitelist on") == null, "normal commands pass");
        check(CustomSwitchesModule.commandProblem("whitelist off") != null, "whitelist off refused");
        List<String> many = new ArrayList<>();
        check(CustomSwitchesModule.parseCommands("a\nb\nc\nd\ne\nf\ng\nh\ni", many) != null, "more than 8 commands refused");
        check(CustomSwitchesModule.parseCommands("say a\u0007b", new ArrayList<>()) != null, "control characters refused");
    }

    private static void module() throws Exception {
        Host h = new Host();
        try {
            CustomSwitchesModule m = new CustomSwitchesModule();
            m.onEnable(h.host);
            h.grant("admin", CustomSwitchesModule.MANAGE, CustomSwitchesModule.TOGGLE, CustomSwitchesModule.CONSOLE);
            h.grant("manager", CustomSwitchesModule.MANAGE, CustomSwitchesModule.TOGGLE);
            h.grant("mod", CustomSwitchesModule.TOGGLE);

            // create: needs the console right, refuses denied commands and missing extra rights
            check(!action(m, h, "switches_save", "manager", form("label", "Arena", "on_commands", "say open")).ok(), "manager without console right refused");
            check(h.count("SWITCH_BLOCKED") == 1, "refusal audited");
            check(!action(m, h, "switches_save", "admin", form("label", "Evil", "on_commands", "op mod")).ok(), "op refused");
            check(!action(m, h, "switches_save", "admin", form("label", "Ban", "on_commands", "ban Steve")).ok(), "ban needs players.ban");
            check(!action(m, h, "switches_save", "admin", form("label", "", "on_commands", "say x")).ok(), "label required");
            check(!action(m, h, "switches_save", "admin", form("label", "X", "permission", "op.everything")).ok(), "permission syntax");
            check(!action(m, h, "switches_save", "mod", form("label", "X")).ok(), "toggle-only user cannot create");
            FeatureModule.ActionResult created = action(m, h, "switches_save", "admin",
                    form("label", "Arena <open>", "description", "PvP arena", "on_commands", "say open\ngamerule pvp true", "off_commands", "say closed"));
            check(created.ok(), "created: " + created.message());
            check(h.count("SWITCH_CREATE") == 1, "create audited");
            SwitchStore.Switch sw = m.store().list().get(0);
            check(sw.editor().equals("admin") && sw.onCommands().size() == 2 && !sw.on(), "stored with editor");

            // toggle: runs as the editor, audits the toggler, changes state
            FeatureModule.ActionResult on = action(m, h, "switches_toggle", "mod", form("id", String.valueOf(sw.id()), "on", "true"));
            check(on.ok(), "mod may toggle: " + on.message());
            check(h.commands.equals(List.of("admin:say open", "admin:gamerule pvp true")), "commands run as the editor in order: " + h.commands);
            check(m.store().find(sw.id()).get().on() && m.store().find(sw.id()).get().toggledBy().equals("mod"), "state stored");
            check(h.audit.stream().anyMatch(a -> a.startsWith("SWITCH_TOGGLE|") && a.endsWith("|mod") && a.contains("ok=true")), "toggle audited with toggler");
            // cooldown per switch
            FeatureModule.ActionResult tooFast = action(m, h, "switches_toggle", "mod", form("id", String.valueOf(sw.id()), "on", "false"));
            check(!tooFast.ok() && h.count("SWITCH_RATE_LIMITED") == 1, "cooldown applies");
            check(m.store().find(sw.id()).get().on(), "state unchanged when rate limited");
            int allowed = 0;
            for (int i = 0; i < 30; i++) {
                if (m.allowToggle(1000 + i, "spammer", 10_000L + i)) {
                    allowed++;
                }
            }
            check(allowed == CustomSwitchesModule.USER_TOGGLES_PER_MINUTE, "per-user budget: " + allowed);

            // a toggle-only user cannot change commands; an unknown id is refused
            check(!action(m, h, "switches_save", "mod", form("id", String.valueOf(sw.id()), "label", "x", "on_commands", "say x")).ok(), "mod cannot edit");
            check(!action(m, h, "switches_toggle", "mod", form("id", "999", "on", "true")).ok(), "unknown switch");

            // per-switch permission
            check(action(m, h, "switches_save", "admin", form("label", "Secret", "permission", "dash.switch.secret", "on_commands", "say s")).ok(), "second switch");
            SwitchStore.Switch secret = m.store().list().get(1);
            check(!action(m, h, "switches_toggle", "mod", form("id", String.valueOf(secret.id()), "on", "true")).ok(), "own permission required");
            check(h.count("SWITCH_DENIED") == 1, "denial audited");
            h.grant("mod", "dash.switch.secret");

            // editor lost the console right: the switch stops working
            h.revoke("admin", CustomSwitchesModule.CONSOLE);
            int before = h.commands.size();
            check(!action(m, h, "switches_toggle", "mod", form("id", String.valueOf(secret.id()), "on", "true")).ok(), "editor without console right");
            check(h.commands.size() == before && !m.store().find(secret.id()).get().on(), "nothing ran");
            h.grant("admin", CustomSwitchesModule.CONSOLE);

            // a refused command keeps the old state
            h.refuseCommands = true;
            FeatureModule.ActionResult refused = action(m, h, "switches_toggle", "mod", form("id", String.valueOf(secret.id()), "on", "true"));
            check(!refused.ok() && !m.store().find(secret.id()).get().on(), "refused command keeps state");
            h.refuseCommands = false;

            // a command that needs an extra right needs it from the toggler too
            h.grant("admin", "dash.web.whitelist.manage");
            check(action(m, h, "switches_save", "admin", form("label", "Whitelist", "on_commands", "whitelist on", "off_commands", "whitelist list")).ok(), "whitelist switch");
            SwitchStore.Switch wl = m.store().list().get(2);
            check(!action(m, h, "switches_toggle", "mod", form("id", String.valueOf(wl.id()), "on", "true")).ok(), "toggler needs whitelist right");

            // edit keeps state, delete removes
            check(action(m, h, "switches_save", "admin", form("id", String.valueOf(sw.id()), "label", "Arena", "on_commands", "say open", "off_commands", "")).ok(), "edit");
            check(m.store().find(sw.id()).get().on() && m.store().find(sw.id()).get().offCommands().isEmpty(), "edit keeps state");
            check(h.count("SWITCH_UPDATE") == 1, "edit audited");

            // persistence
            SwitchStore reloaded = new SwitchStore(h.dir.resolve("features").resolve(CustomSwitchesModule.ID).resolve("switches.tsv"));
            check(reloaded.list().size() == 3 && reloaded.find(sw.id()).get().on(), "reloaded from disk");
            check(reloaded.find(secret.id()).get().permission().equals("dash.switch.secret"), "permission persisted");

            // page and settings card
            String adminPage = page(m, h, "admin").toString();
            FeatureResponse modResponse = page(m, h, "mod");
            check(modResponse != null, "page renders");
            String card = invokeCard(m, Set.of(CustomSwitchesModule.TOGGLE)::contains);
            check(card.contains("Arena") && !card.contains("Secret"), "card hides switches without their permission");
            check(card.contains("switches_toggle") && !card.contains("Manage switches"), "card toggles only");
            String manageCard = invokeCard(m, Set.of(CustomSwitchesModule.TOGGLE, CustomSwitchesModule.MANAGE, "dash.switch.secret")::contains);
            check(manageCard.contains("Secret") && manageCard.contains("Manage switches"), "manager card");
            check(CustomSwitchesModule.settingsCard("mod", s -> false).isEmpty(), "no card without toggle right");
            check(adminPage != null, "admin page");
            action(m, h, "switches_save", "admin", form("label", "<img src=x onerror=alert(1)>", "on_commands", "say x"));
            String escaped = invokeCard(m, s -> true);
            check(!escaped.contains("<img src=x") && escaped.contains("&lt;img"), "labels escaped");

            check(action(m, h, "switches_delete", "admin", form("id", String.valueOf(wl.id()))).ok(), "delete");
            check(m.store().find(wl.id()).isEmpty() && h.count("SWITCH_DELETE") == 1, "deleted and audited");
            check(!action(m, h, "switches_delete", "mod", form("id", String.valueOf(sw.id()))).ok(), "mod cannot delete");
        } finally {
            h.close();
        }
    }

    private static String invokeCard(CustomSwitchesModule m, java.util.function.Predicate<String> can) throws Exception {
        java.lang.reflect.Method card = CustomSwitchesModule.class.getDeclaredMethod("card", java.util.function.Predicate.class);
        card.setAccessible(true);
        return (String) card.invoke(m, can);
    }

    private static void registry() {
        FeatureRegistry registry = new FeatureRegistry(List.of(CustomSwitchesModule::new), name -> "command".equals(name));
        check(registry.problems().isEmpty(), "module is valid: " + registry.problems());
        check(registry.route("/switches") != null, "page mounted");
        FeatureRegistry production = FeatureRegistry.production(name -> false);
        check(production.entry(CustomSwitchesModule.ID).isPresent(), "module is in the production registry");
    }
}
