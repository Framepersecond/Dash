package dash.security;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRegistry;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.qol.AnnouncementStore;
import dash.qol.AnnouncementsModule;
import dash.qol.ConsoleHistoryStore;
import dash.qol.ConsoleToolsModule;
import dash.qol.PlayerBulkModule;
import dash.qol.QolPlatform;
import dash.qol.QolRules;
import dash.qol.QolUi;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Console history and favourites, bulk player actions and scheduled announcements (the quality-of-life modules). Self
 * contained (own fake host and platform), identical in every project; called from the project's test main.
 */
public final class QolFeaturesTest {
    private static final String SUITE = "QolFeaturesTest";
    private static final ZoneId UTC = ZoneId.of("UTC");

    private QolFeaturesTest() {
    }

    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        rules();
        historyStore();
        consoleApi();
        bulkActions();
        announcementSchedule();
        announcementModule();
        registry();
        ui();
        System.out.println("QolFeaturesTest: all checks passed");
    }

    // ------------------------------------------------------------------ fakes

    /** A fake host: permissions per user, audit recorded, guardrails from a function, a temp module folder. */
    static final class Host {
        final Path dir;
        final Map<String, Set<String>> rights = new HashMap<>();
        final List<String> audit = new CopyOnWriteArrayList<>();
        volatile Function<String, FeatureHost.Guard> guard = a -> FeatureHost.Guard.allow();
        final FeatureHost host;

        Host() throws Exception {
            dir = Files.createTempDirectory("dash-qol-test");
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
                    case "checkGuardrails" -> {
                        return guard.apply((String) args[0]);
                    }
                    case "configString" -> {
                        return args[1];
                    }
                    case "configBoolean" -> {
                        return args[1];
                    }
                    case "configLong" -> {
                        return args[1];
                    }
                    case "currentUser" -> {
                        return "";
                    }
                    case "onlinePlayers" -> {
                        return List.of();
                    }
                    case "userExists" -> {
                        return true;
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

    /** A fake platform: records every call, players in {@code online} are online, scopes "" and "7" for user "ops". */
    static final class Platform implements QolPlatform {
        final List<String> calls = new CopyOnWriteArrayList<>();
        final Set<String> online = new HashSet<>();
        boolean multi;

        @Override
        public String permissionFor(String action) {
            return switch (action) {
                case KICK -> "dash.web.players.kick";
                case WHITELIST_ADD, WHITELIST_REMOVE -> "dash.web.whitelist.manage";
                case MESSAGE -> "dash.web.chat.send";
                default -> null;
            };
        }

        @Override
        public List<Scope> scopes(String user) {
            return multi ? List.of(new Scope("7", "Survival")) : List.of();
        }

        @Override
        public boolean allowsScope(String user, String scope) {
            return multi ? "7".equals(scope) && "ops".equals(user) || scope.isEmpty() && !multi : scope.isEmpty();
        }

        @Override
        public Result kick(String scope, String player, String reason) {
            calls.add("kick:" + scope + ":" + player + ":" + reason);
            return online.contains(player) ? Result.ok("Kicked") : Result.fail("Player is not online.");
        }

        @Override
        public Result whitelist(String scope, String player, boolean add) {
            calls.add((add ? "wl+:" : "wl-:") + scope + ":" + player);
            return Result.ok("ok");
        }

        @Override
        public Result message(String scope, String player, String text) {
            calls.add("msg:" + scope + ":" + player + ":" + text);
            return online.contains(player) ? Result.ok("Message sent") : Result.fail("Player is not online.");
        }

        @Override
        public Result broadcast(String scope, String text) {
            calls.add("say:" + scope + ":" + text);
            return Result.ok("Sent");
        }
    }

    static FeatureResponse api(FeatureModule m, Host h, String method, String suffix, String user, Map<String, String> params) throws Exception {
        Map<String, String> query = "GET".equals(method) ? params : Map.of();
        Map<String, String> form = "GET".equals(method) ? Map.of() : params;
        FeatureRequest request = new FeatureRequest(method, "/api/" + m.id() + "/" + suffix, query, form, "", Map.of(), user, "198.51.100.7", false, h.host, "");
        for (FeatureModule.ApiEndpoint e : m.apiEndpoints()) {
            if (e.path().equals(suffix) && e.methods().contains(method)) {
                if (!h.host.hasPermission(user, e.permission())) {
                    return FeatureResponse.json("{\"gate\":403}").withStatus(403);
                }
                return e.handler().handle(request);
            }
        }
        throw new AssertionError("no api " + method + " " + suffix);
    }

    static FeatureModule.ActionResult action(FeatureModule m, Host h, String name, String user, Map<String, String> form) throws Exception {
        FeatureRequest request = new FeatureRequest("POST", "/action", Map.of(), form, "", Map.of(), user, "198.51.100.7", false, h.host, "");
        for (FeatureModule.Action a : m.actions()) {
            if (a.name().equals(name)) {
                check(h.host.hasPermission(user, a.permission()), "test user lacks " + a.permission());
                return a.handler().handle(request);
            }
        }
        throw new AssertionError("no action " + name);
    }

    static FeatureResponse page(FeatureModule m, Host h, String path, String user) throws Exception {
        FeatureRequest request = new FeatureRequest("GET", path, Map.of(), Map.of(), "", Map.of(), user, "198.51.100.7", false, h.host, "");
        for (FeatureModule.Route r : m.routes()) {
            if (r.path().equals(path)) {
                return r.handler().handle(request);
            }
        }
        throw new AssertionError("no route " + path);
    }

    static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(SUITE + ": " + message);
        }
    }

    // ------------------------------------------------------------------ rules

    private static void rules() {
        check(QolRules.isSecretCommand("login hunter2"), "login is secret");
        check(QolRules.isSecretCommand("/register pw pw"), "register with slash is secret");
        check(QolRules.isSecretCommand("authme:changepassword a b"), "namespaced secret root");
        check(QolRules.isSecretCommand("execute as @a run login hunter2"), "wrapped secret command");
        check(QolRules.isSecretCommand("lp user bob meta set password x"), "luckperms password");
        check(!QolRules.isSecretCommand("say hello"), "say is not secret");
        check(QolRules.storableCommand("  /say hi ").equals("say hi"), "slash and spaces trimmed");
        check(QolRules.storableCommand("say a\u0007b") == null, "control characters not stored");
        check(QolRules.storableCommand("x".repeat(2001)) == null, "over-long command not stored");
        check(QolRules.storableCommand("/l secret") == null, "short login alias not stored");

        List<String> invalid = new ArrayList<>();
        List<String> players = QolRules.parsePlayers("Alex, steve\nALEX;.Bedrock bad-name  Steve", invalid);
        check(players.equals(List.of("Alex", "steve", ".Bedrock")), "players parsed and deduplicated: " + players);
        check(invalid.equals(List.of("bad-name")), "invalid names reported: " + invalid);

        check(QolRules.textProblem("hello", 10, true) == null, "plain text ok");
        check(QolRules.textProblem("", 10, true) != null, "empty refused when required");
        check(QolRules.textProblem("", 10, false) == null, "empty ok when optional");
        check(QolRules.textProblem("x".repeat(11), 10, true) != null, "too long refused");
        check(QolRules.textProblem("a\nb", 10, true) != null, "new line refused");
        check(QolRules.textProblem("a\u001b[31m", 20, true) != null, "escape refused");
        check(QolRules.textProblem("§cred", 20, true) != null, "section sign refused");
        check(QolRules.textProblem("a b", 20, true) != null, "line separator refused");

        check(QolRules.jsonString("a\"b\\c").equals("\"a\\\"b\\\\c\""), "json escaping");
        check(QolRules.tellraw("@a", "hi \"x\"").equals("tellraw @a {\"text\":\"hi \\\"x\\\"\"}"), "tellraw built: " + QolRules.tellraw("@a", "hi \"x\""));
        check(QolRules.validScope("") && QolRules.validScope("12") && !QolRules.validScope("1 2") && !QolRules.validScope("../x"), "scope syntax");
    }

    // ------------------------------------------------------------------ console history

    private static void historyStore() throws Exception {
        Path dir = Files.createTempDirectory("dash-qol-hist");
        try {
            ConsoleHistoryStore store = new ConsoleHistoryStore(dir);
            for (int i = 0; i < 105; i++) {
                check(store.record("alice", "", "say " + i), "record " + i);
            }
            ConsoleHistoryStore.Lists lists = store.get("alice", "");
            check(lists.history().size() == ConsoleHistoryStore.MAX_HISTORY, "history capped at 100: " + lists.history().size());
            check(lists.history().get(0).equals("say 5") && lists.history().get(99).equals("say 104"), "oldest entries dropped");
            check(store.record("alice", "", "/say 50"), "repeat recorded");
            lists = store.get("alice", "");
            check(lists.history().get(99).equals("say 50") && lists.history().size() == 100
                    && lists.history().stream().filter("say 50"::equals).count() == 1, "repeat moved to the end once");

            check(!store.record("alice", "", "login hunter2"), "password command refused");
            check(!store.record("alice", "", "execute run register a a"), "wrapped password command refused");
            check(!store.favourite("alice", "", "changepassword old new", true), "password favourite refused");
            check(store.favourite("alice", "", "list", true) && store.favourite("alice", "", "tps", true), "favourites added");
            check(store.favourite("alice", "", "list", true), "favourite twice is fine");
            check(store.get("alice", "").favourites().equals(List.of("list", "tps")), "favourites kept once, in order");
            check(store.favourite("alice", "", "list", false) && store.get("alice", "").favourites().equals(List.of("tps")), "favourite removed");
            for (int i = 0; i < 40; i++) {
                store.favourite("bob", "", "say fav" + i, true);
            }
            check(store.get("bob", "").favourites().size() == ConsoleHistoryStore.MAX_FAVOURITES, "favourites capped");
            check(!store.favourite("bob", "", "say one more", true), "full favourite list refuses");

            check(store.get("bob", "").history().isEmpty(), "users are separate");
            store.record("alice", "7", "say server seven");
            check(store.get("alice", "7").history().equals(List.of("say server seven")), "scopes are separate");
            check(store.get("ALICE", "").history().size() == 100, "user names are case-insensitive");

            ConsoleHistoryStore reloaded = new ConsoleHistoryStore(dir);
            check(reloaded.get("alice", "").history().equals(store.get("alice", "").history()), "history persisted");
            check(reloaded.get("alice", "").favourites().equals(List.of("tps")), "favourites persisted");
            StringBuilder all = new StringBuilder();
            try (var files = Files.list(dir)) {
                for (Path p : files.toList()) {
                    check(!p.getFileName().toString().toLowerCase().contains("alice"), "file name does not contain the user name");
                    all.append(Files.readString(p, StandardCharsets.UTF_8));
                }
            }
            check(!all.toString().contains("hunter2") && !all.toString().contains("changepassword"), "no password command on disk");

            Path tampered = dir.resolve("tampered");
            Files.createDirectories(tampered);
            ConsoleHistoryStore t = new ConsoleHistoryStore(tampered);
            t.record("eve", "", "say ok");
            Path file = Files.list(tampered).findFirst().orElseThrow();
            Files.writeString(file, "H say ok\nH login secret\nX junk\nF register a b\n", StandardCharsets.UTF_8);
            ConsoleHistoryStore t2 = new ConsoleHistoryStore(tampered);
            check(t2.get("eve", "").history().equals(List.of("say ok")) && t2.get("eve", "").favourites().isEmpty(), "secret lines in a file are ignored on load");

            store.clearHistory("alice", "");
            check(store.get("alice", "").history().isEmpty() && store.get("alice", "").favourites().equals(List.of("tps")), "clear keeps favourites");
        } finally {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private static void consoleApi() throws Exception {
        Host h = new Host();
        Platform platform = new Platform();
        QolPlatform.Holder.install(platform);
        try {
            ConsoleToolsModule m = new ConsoleToolsModule();
            m.onEnable(h.host);
            h.grant("alice", ConsoleToolsModule.PERMISSION);
            check(api(m, h, "GET", "state", "viewer", Map.of()).status() == 403, "no console right, no history");
            FeatureResponse r = api(m, h, "POST", "record", "alice", Map.of("cmd", "/say hi"));
            check(r.body().contains("\"stored\":true"), "command recorded: " + r.body());
            r = api(m, h, "POST", "record", "alice", Map.of("cmd", "login pw123"));
            check(r.body().contains("\"stored\":false"), "password command not recorded");
            r = api(m, h, "POST", "favourite", "alice", Map.of("cmd", "list", "on", "1"));
            check(r.status() == 200 && r.body().contains("\"favourites\":[\"list\"]"), "favourite added: " + r.body());
            r = api(m, h, "POST", "favourite", "alice", Map.of("cmd", "register a a", "on", "1"));
            check(r.status() == 400 && !r.body().contains("register"), "password favourite refused without echo");
            r = api(m, h, "GET", "state", "alice", Map.of());
            check(r.body().equals("{\"ok\":true,\"history\":[\"say hi\"],\"favourites\":[\"list\"]}"), "state: " + r.body());
            check(r.kind() == FeatureResponse.Kind.JSON, "state is JSON");
            check(api(m, h, "GET", "state", "alice", Map.of("server", "7")).status() == 403, "single-server panel refuses a server id");
            check(api(m, h, "GET", "state", "alice", Map.of("server", "../x")).status() == 403, "bad scope refused");
            platform.multi = true;
            h.grant("ops", ConsoleToolsModule.PERMISSION);
            check(api(m, h, "POST", "record", "ops", Map.of("cmd", "say seven", "server", "7")).body().contains("\"stored\":true"), "allowed server records");
            check(api(m, h, "GET", "state", "alice", Map.of("server", "7")).status() == 403, "server without console right refused");
            check(api(m, h, "GET", "state", "ops", Map.of("server", "7")).body().contains("say seven"), "per server history");
            check(!api(m, h, "GET", "state", "ops", Map.of("server", "7")).body().contains("say hi"), "other user's history not shown");
            api(m, h, "POST", "clear", "ops", Map.of("server", "7"));
            check(api(m, h, "GET", "state", "ops", Map.of("server", "7")).body().contains("\"history\":[]"), "history cleared");
        } finally {
            QolPlatform.Holder.uninstall(platform);
            h.close();
        }
    }

    // ------------------------------------------------------------------ bulk actions

    private static Map<String, String> form(String... kv) {
        Map<String, String> out = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            out.put(kv[i], kv[i + 1]);
        }
        return out;
    }

    private static void bulkActions() throws Exception {
        Host h = new Host();
        PlayerBulkModule m = new PlayerBulkModule();
        m.onEnable(h.host);
        h.grant("mod", PlayerBulkModule.PERMISSION, "dash.web.players.kick");
        h.grant("wl", PlayerBulkModule.PERMISSION, "dash.web.whitelist.manage");
        h.grant("chat", PlayerBulkModule.PERMISSION, "dash.web.chat.send");
        h.grant("viewer", PlayerBulkModule.PERMISSION);

        FeatureResponse r = api(m, h, "POST", "run", "mod", form("action", "kick", "players", "Alex"));
        check(r.status() == 503, "no platform: not available");

        Platform platform = new Platform();
        platform.online.addAll(List.of("Alex", "Steve"));
        QolPlatform.Holder.install(platform);
        try {
            check(api(m, h, "POST", "run", "nobody", form("action", "kick", "players", "Alex")).status() == 403, "gate needs players.read");
            r = api(m, h, "POST", "run", "viewer", form("action", "kick", "players", "Alex,Steve"));
            check(r.status() == 403 && platform.calls.isEmpty(), "kick needs players.kick, nothing ran");
            check(h.count("ACCESS_DENIED") == 1, "denial audited");
            r = api(m, h, "POST", "run", "mod", form("action", "whitelist_add", "players", "Alex"));
            check(r.status() == 403 && platform.calls.isEmpty(), "kick right does not allow whitelist");
            r = api(m, h, "POST", "run", "wl", form("action", "kick", "players", "Alex"));
            check(r.status() == 403 && platform.calls.isEmpty(), "whitelist right does not allow kick");
            r = api(m, h, "POST", "run", "mod", form("action", "message", "players", "Alex", "text", "hi"));
            check(r.status() == 403 && platform.calls.isEmpty(), "kick right does not allow messages");
            r = api(m, h, "POST", "run", "mod", form("action", "op", "players", "Alex"));
            check(r.status() == 400 && platform.calls.isEmpty(), "unknown action refused");

            StringBuilder many = new StringBuilder();
            for (int i = 0; i <= QolRules.MAX_BULK_PLAYERS; i++) {
                many.append("p").append(i).append(',');
            }
            r = api(m, h, "POST", "run", "wl", form("action", "whitelist_add", "players", many.toString()));
            check(r.status() == 400 && r.body().contains("limit 100") && platform.calls.isEmpty(), "batch capped at 100");
            r = api(m, h, "POST", "run", "wl", form("action", "whitelist_add", "players", ""));
            check(r.status() == 400 && platform.calls.isEmpty(), "empty selection refused");

            r = api(m, h, "POST", "run", "mod", form("action", "kick", "players", "Alex,Ghost,bad-name", "reason", "Spam"));
            check(r.status() == 200, "kick ran: " + r.body());
            check(r.body().contains("\"done\":1") && r.body().contains("\"failed\":2"), "per-player summary: " + r.body());
            check(r.body().contains("{\"player\":\"Alex\",\"ok\":true,\"message\":\"Kicked\"}"), "result for Alex");
            check(r.body().contains("{\"player\":\"Ghost\",\"ok\":false,\"message\":\"Player is not online.\"}"), "result for Ghost");
            check(r.body().contains("{\"player\":\"bad-name\",\"ok\":false,\"message\":\"Invalid player name.\"}"), "invalid names reported");
            check(platform.calls.equals(List.of("kick::Alex:Spam", "kick::Ghost:Spam")), "only valid names kicked: " + platform.calls);
            check(h.count("BULK_KICK") == 2, "one audit entry per player");
            check(h.audit.stream().anyMatch(a -> a.startsWith("BULK_KICK|player=Alex ok=true reason=Spam|mod")), "audit names player, reason, actor: " + h.audit);
            platform.calls.clear();

            r = api(m, h, "POST", "run", "mod", form("action", "kick", "players", "Alex", "reason", "bad\nreason"));
            check(r.status() == 400 && platform.calls.isEmpty(), "control characters in the reason refused");
            r = api(m, h, "POST", "run", "chat", form("action", "message", "players", "Alex", "text", ""));
            check(r.status() == 400 && platform.calls.isEmpty(), "empty message refused");
            r = api(m, h, "POST", "run", "chat", form("action", "message", "players", "Alex", "text", "x".repeat(QolRules.MAX_MESSAGE + 1)));
            check(r.status() == 400 && platform.calls.isEmpty(), "long message refused");
            r = api(m, h, "POST", "run", "chat", form("action", "message", "players", "Alex Steve", "text", "Hello there"));
            check(r.status() == 200 && platform.calls.size() == 2 && h.count("BULK_MESSAGE") == 2, "message sent per player");
            platform.calls.clear();

            r = api(m, h, "POST", "run", "wl", form("action", "whitelist_remove", "players", "Alex\nSteve"));
            check(r.status() == 200 && platform.calls.equals(List.of("wl-::Alex", "wl-::Steve")) && h.count("BULK_WHITELIST_REMOVE") == 2, "whitelist remove");
            platform.calls.clear();

            List<String> guarded = new CopyOnWriteArrayList<>();
            h.guard = a -> {
                guarded.add(a);
                return new FeatureHost.Guard(false, "A reason is required for kick.", true);
            };
            r = api(m, h, "POST", "run", "mod", form("action", "kick", "players", "Alex"));
            check(r.status() == 428 && r.body().contains("\"reasonRequired\":true") && platform.calls.isEmpty(), "guardrail asks for a reason, nothing ran");
            check(guarded.equals(List.of("kick")), "guardrails of the single action");
            h.guard = a -> FeatureHost.Guard.deny("Dual control required.");
            r = api(m, h, "POST", "run", "chat", form("action", "message", "players", "Alex", "text", "hi"));
            check(r.status() == 403 && platform.calls.isEmpty(), "guardrail denial blocks");
            h.guard = a -> {
                guarded.add(a);
                return FeatureHost.Guard.allow();
            };
            guarded.clear();
            api(m, h, "POST", "run", "chat", form("action", "message", "players", "Alex", "text", "hi"));
            check(guarded.equals(List.of("chat")), "message uses the chat guardrails");
            platform.calls.clear();

            platform.multi = true;
            h.grant("ops", PlayerBulkModule.PERMISSION, "dash.web.players.kick");
            r = api(m, h, "POST", "run", "mod", form("action", "kick", "players", "Alex", "server", "7"));
            check(r.status() == 403 && platform.calls.isEmpty(), "server without access refused");
            r = api(m, h, "POST", "run", "ops", form("action", "kick", "players", "Alex", "server", "7"));
            check(r.status() == 200 && platform.calls.equals(List.of("kick:7:Alex:Kicked by an admin")), "per server kick: " + platform.calls);
            check(h.audit.stream().anyMatch(a -> a.contains("server=7")), "audit names the server");
        } finally {
            QolPlatform.Holder.uninstall(platform);
            h.close();
        }
    }

    // ------------------------------------------------------------------ announcements

    private static long at(String date, int hour, int minute) {
        return LocalDate.parse(date).atTime(hour, minute).atZone(UTC).toInstant().toEpochMilli();
    }

    private static void announcementSchedule() throws Exception {
        Path dir = Files.createTempDirectory("dash-qol-ann");
        try {
            AnnouncementStore store = new AnnouncementStore(dir.resolve("a.tsv"));
            long t0 = at("2026-12-01", 10, 0);
            List<AnnouncementStore.Announcement> made = new ArrayList<>();
            check(store.add("", "interval", 5, "", 0, 0, "", "a", t0, made) != null, "empty text refused");
            check(store.add("x".repeat(QolRules.MAX_ANNOUNCEMENT + 1), "interval", 5, "", 0, 0, "", "a", t0, made) != null, "long text refused");
            check(store.add("a\tb", "interval", 5, "", 0, 0, "", "a", t0, made) != null, "tab refused");
            check(store.add("a\u0000b", "interval", 5, "", 0, 0, "", "a", t0, made) != null, "NUL refused");
            check(store.add("hi", "interval", 0, "", 0, 0, "", "a", t0, made) != null, "interval 0 refused");
            check(store.add("hi", "interval", AnnouncementStore.MAX_INTERVAL + 1, "", 0, 0, "", "a", t0, made) != null, "interval too long refused");
            check(store.add("hi", "daily", 0, "25:00", 0, 0, "", "a", t0, made) != null, "bad time refused");
            check(store.add("hi", "weekly", 5, "", 0, 0, "", "a", t0, made) != null, "unknown mode refused");
            check(store.add("hi", "interval", 5, "", t0 + 10, t0, "", "a", t0, made) != null, "end before start refused");
            check(store.add("hi", "interval", 5, "", 0, 0, "x/y", "a", t0, made) != null, "bad scope refused");
            check(made.isEmpty() && store.list().isEmpty(), "nothing stored for refused input");

            check(store.add("Every five", "interval", 5, "", 0, 0, "", "a", t0, made) == null, "interval stored");
            AnnouncementStore.Announcement every = made.get(0);
            check(!AnnouncementStore.isDue(every, t0 + 4 * 60_000L, UTC), "not due before one interval");
            check(AnnouncementStore.isDue(every, t0 + 5 * 60_000L, UTC), "due after one interval");
            store.markSent(every.id(), t0 + 5 * 60_000L);
            every = store.find(every.id()).orElseThrow();
            check(!AnnouncementStore.isDue(every, t0 + 9 * 60_000L, UTC) && AnnouncementStore.isDue(every, t0 + 10 * 60_000L, UTC), "next interval after the last send");
            check(AnnouncementStore.nextRun(every, t0 + 6 * 60_000L, UTC) == t0 + 10 * 60_000L, "next run shown");

            made.clear();
            check(store.add("Daily", "daily", 0, "18:30", 0, 0, "", "a", t0, made) == null, "daily stored");
            AnnouncementStore.Announcement daily = made.get(0);
            check(!AnnouncementStore.isDue(daily, at("2026-12-01", 18, 29), UTC), "daily not due before the time");
            check(AnnouncementStore.isDue(daily, at("2026-12-01", 18, 30), UTC), "daily due at the time");
            check(AnnouncementStore.isDue(daily, at("2026-12-01", 18, 39), UTC), "daily due within the grace time");
            check(!AnnouncementStore.isDue(daily, at("2026-12-01", 19, 0), UTC), "missed daily time waits for tomorrow");
            store.markSent(daily.id(), at("2026-12-01", 18, 30));
            daily = store.find(daily.id()).orElseThrow();
            check(!AnnouncementStore.isDue(daily, at("2026-12-01", 18, 31), UTC), "daily sent once per day");
            check(AnnouncementStore.isDue(daily, at("2026-12-02", 18, 30), UTC), "daily again the next day");
            check(AnnouncementStore.nextRun(daily, at("2026-12-01", 20, 0), UTC) == at("2026-12-02", 18, 30), "daily next run tomorrow");

            made.clear();
            long start = at("2026-12-05", 0, 0);
            long end = at("2026-12-06", 0, 0);
            check(store.add("Windowed", "interval", 60, "", start, end, "", "a", t0, made) == null, "window stored");
            AnnouncementStore.Announcement window = made.get(0);
            check(!AnnouncementStore.isDue(window, at("2026-12-04", 12, 0), UTC), "not before the start");
            check(!AnnouncementStore.isDue(window, start + 30 * 60_000L, UTC) && AnnouncementStore.isDue(window, start + 60 * 60_000L, UTC), "interval counts from the start");
            check(!AnnouncementStore.isDue(window, end + 60 * 60_000L, UTC), "not after the end");
            check(AnnouncementStore.nextRun(window, end + 1, UTC) == -1L, "ended: no next run");

            check(store.setEnabled(every.id(), false), "pause");
            check(!AnnouncementStore.isDue(store.find(every.id()).orElseThrow(), t0 + 60 * 60_000L, UTC), "paused never due");
            AnnouncementStore reloaded = new AnnouncementStore(dir.resolve("a.tsv"));
            check(reloaded.list().size() == 3 && !reloaded.find(every.id()).orElseThrow().enabled()
                    && reloaded.find(daily.id()).orElseThrow().lastSent() == at("2026-12-01", 18, 30), "announcements persisted");
            made.clear();
            reloaded.add("After reload", "interval", 5, "", 0, 0, "", "a", t0, made);
            check(made.get(0).id() > window.id(), "ids continue after a reload");
            check(reloaded.delete(every.id()) && reloaded.find(every.id()).isEmpty(), "delete");

            Files.writeString(dir.resolve("bad.tsv"), "1\t1\tinterval\t5\t\t0\t0\t\t0\t0\ta\tok text\n2\t1\tinterval\t0\t\t0\t0\t\t0\t0\ta\tbad interval\n"
                    + "3\t1\tinterval\t5\t\t0\t0\t\t0\t0\ta\n", StandardCharsets.UTF_8);
            check(new AnnouncementStore(dir.resolve("bad.tsv")).list().size() == 1, "damaged lines skipped on load");

            check(AnnouncementStore.parseDateTime("", UTC) == 0L && AnnouncementStore.parseDateTime("2026-12-05T00:00", UTC) == start
                    && AnnouncementStore.parseDateTime("2026-13-05T00:00", UTC) == -1L && AnnouncementStore.parseDateTime("tomorrow", UTC) == -1L, "date parsing");
        } finally {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private static void announcementModule() throws Exception {
        Host h = new Host();
        Platform platform = new Platform();
        h.grant("staff", AnnouncementsModule.PERMISSION);
        AnnouncementsModule m = new AnnouncementsModule();
        m.onEnable(h.host);
        try {
            FeatureModule.ActionResult res = action(m, h, "announcements_create", "staff", form("text", "Vote for us!", "mode", "interval", "interval", "1"));
            check(res.ok(), "created without a platform too: " + res.message());
            m.tick(System.currentTimeMillis() + 120_000L);
            check(m.store().list().get(0).lastSent() == 0, "no platform: nothing sent, nothing marked");

            QolPlatform.Holder.install(platform);
            res = action(m, h, "announcements_create", "staff", form("text", "bad\u0007text", "mode", "interval", "interval", "5"));
            check(!res.ok() && m.store().list().size() == 1, "control characters refused");
            res = action(m, h, "announcements_create", "staff", form("text", "x", "mode", "interval", "interval", "5", "start", "yesterday"));
            check(!res.ok(), "bad date refused");
            check(h.count("ANNOUNCEMENT_CREATE") == 1, "creation audited once");

            long now = System.currentTimeMillis();
            m.tick(now + 30_000L);
            check(platform.calls.isEmpty(), "not due yet");
            m.tick(now + 61_000L);
            check(platform.calls.equals(List.of("say::Vote for us!")), "sent through the platform: " + platform.calls);
            m.tick(now + 62_000L);
            check(platform.calls.size() == 1, "not sent twice");
            check(h.count("ANNOUNCEMENT_SENT") == 1, "send audited");

            String id = String.valueOf(m.store().list().get(0).id());
            check(action(m, h, "announcements_toggle", "staff", form("id", id, "enabled", "false")).ok(), "pause");
            m.tick(now + 600_000L);
            check(platform.calls.size() == 1, "paused: not sent");
            check(action(m, h, "announcements_send", "staff", form("id", id)).ok() && platform.calls.size() == 2, "send now");
            check(!action(m, h, "announcements_toggle", "staff", form("id", "999", "enabled", "true")).ok(), "unknown id");

            String body = page(m, h, "/announcements", "staff").body();
            check(body.contains("Vote for us!") && body.contains("announcements_create") && body.contains("Every 1 minutes"), "page lists the announcement");
            res = action(m, h, "announcements_create", "staff", form("text", "<script>alert(1)</script>", "mode", "daily", "time", "08:00"));
            check(res.ok(), "markup is just text");
            body = page(m, h, "/announcements", "staff").body();
            check(!body.contains("<script>alert(1)") && body.contains("&lt;script&gt;alert(1)"), "text escaped on the page");

            platform.multi = true;
            h.grant("ops", AnnouncementsModule.PERMISSION);
            check(!action(m, h, "announcements_create", "staff", form("text", "x", "mode", "interval", "interval", "5", "server", "7")).ok(), "server without access refused");
            check(action(m, h, "announcements_create", "ops", form("text", "Seven", "mode", "interval", "interval", "5", "server", "7")).ok(), "server announcement");
            String sevenId = String.valueOf(m.store().list().stream().filter(a -> a.scope().equals("7")).findFirst().orElseThrow().id());
            check(!action(m, h, "announcements_delete", "staff", form("id", sevenId)).ok(), "other server's announcement cannot be deleted");
            check(!page(m, h, "/announcements", "staff").body().contains("Seven"), "other server's announcement not listed");
            body = page(m, h, "/announcements", "ops").body();
            check(body.contains("Seven") && body.contains("Survival") && body.contains("name=\"server\""), "server picker and name shown");
            check(action(m, h, "announcements_delete", "ops", form("id", sevenId)).ok(), "delete own server's announcement");
            check(h.count("ANNOUNCEMENT_DELETE") == 1, "delete audited");
        } finally {
            QolPlatform.Holder.uninstall(platform);
            h.close();
        }
    }

    // ------------------------------------------------------------------ registry and UI

    private static void registry() {
        List<Supplier<FeatureModule>> factories = List.of(ConsoleToolsModule::new, PlayerBulkModule::new, AnnouncementsModule::new);
        FeatureRegistry registry = new FeatureRegistry(factories, name -> "kick".equals(name) || "chat".equals(name));
        check(registry.problems().isEmpty(), "modules are valid: " + registry.problems());
        check(registry.entries().size() == 3, "three modules registered");
        check(registry.route("/announcements") != null, "announcements page mounted");
        FeatureRegistry production = FeatureRegistry.production(name -> false);
        check(production.entry(ConsoleToolsModule.ID).isPresent() && production.entry(PlayerBulkModule.ID).isPresent()
                && production.entry(AnnouncementsModule.ID).isPresent(), "modules are in the production registry");
    }

    private static void ui() {
        String script = QolUi.consoleScript("</script><script>alert(1)", "m3-cmd");
        check(!script.contains("</script><script>alert(1)"), "scope cannot break out of the script");
        check(script.contains("/api/console-tools/") && script.contains("ArrowUp") && script.contains("dashConsoleTools"), "console script wired");
        check(QolUi.bulkBar("", false, false, false).isEmpty(), "no bar without rights");
        String bar = QolUi.bulkBar("", true, false, false);
        check(bar.contains("id=\"qb-kick\"") && !bar.contains("id=\"qb-wl-add\"") && !bar.contains("id=\"qb-msg\""), "only permitted buttons");
        check(QolUi.bulkCheckbox("a\"<b").contains("data-qb-player=\"a&quot;&lt;b\""), "checkbox escapes the name");
    }
}
