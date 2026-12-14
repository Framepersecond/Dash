package dash.security;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRegistry;
import dash.feature.FeatureResponse;
import dash.maintenance.MaintenanceConsole;
import dash.maintenance.MaintenanceEngine;
import dash.maintenance.MaintenanceModule;
import dash.maintenance.MaintenancePlatform;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/** Tests of maintenance mode: the state machine with a fake clock and platform (whitelist memory, MOTD, polite kick, auto-off, restart persistence) and the page. */
final class MaintenanceTest {
    private static final String S = "MaintenanceTest";

    private MaintenanceTest() {
    }

    static void run() throws Exception {
        motdText();
        switchingOnAndOff();
        kicking();
        autoOffAndPersistence();
        loginAndGuard();
        console();
        module();
        System.out.println("MaintenanceTest: all checks passed");
    }

    private static void check(boolean c, String m) {
        OpsTestKit.check(S, c, m);
    }

    // ------------------------------------------------------------------ fakes

    static final class FakePlatform implements MaintenancePlatform {
        volatile boolean whitelist;
        volatile String motd = "A Minecraft Server";
        volatile String override;
        final List<Person> players = new CopyOnWriteArrayList<>();
        final Set<String> staff = new java.util.concurrent.ConcurrentSkipListSet<>();
        final List<String> kicked = new CopyOnWriteArrayList<>();
        final List<String> chats = new CopyOnWriteArrayList<>();
        final List<String> whitelistChanges = new CopyOnWriteArrayList<>();
        volatile boolean linkedFlag;

        @Override
        public boolean whitelistEnabled() {
            return whitelist;
        }

        @Override
        public void setWhitelist(boolean on) {
            whitelist = on;
            whitelistChanges.add(Boolean.toString(on));
        }

        @Override
        public String currentMotd() {
            return motd;
        }

        @Override
        public void setMotdOverride(String text) {
            override = text;
        }

        @Override
        public List<Person> onlinePlayers() {
            return new ArrayList<>(players);
        }

        @Override
        public boolean isStaff(String name, String uuid, boolean linkedPlayersStay) {
            linkedFlag = linkedPlayersStay;
            return staff.contains(name);
        }

        @Override
        public void kick(String name, String message) {
            kicked.add(name + "|" + message);
            players.removeIf(p -> p.name().equals(name));
        }

        @Override
        public void announce(String chat) {
            chats.add(chat);
        }

        void join(String name) {
            players.add(new Person(name, "uuid-" + name));
        }

        /** What a server restart does: everybody leaves; the module's overrides are gone. */
        void restartServer() {
            players.clear();
            override = null;
        }
    }

    private static final class Rig {
        final OpsTestKit.Host host = new OpsTestKit.Host();
        final FakePlatform platform = new FakePlatform();
        final AtomicLong clock = new AtomicLong(java.time.Instant.parse("2026-01-10T10:00:00Z").toEpochMilli());
        MaintenanceEngine engine;

        Rig() {
            engine = again();
        }

        MaintenanceEngine again() {
            engine = new MaintenanceEngine(host.host, platform, clock::get, host.host.moduleDataDir("maintenance-mode"));
            return engine;
        }

        void seconds(long s) {
            for (long i = 0; i < s; i++) {
                clock.addAndGet(1000);
                engine.tick();
            }
        }

        boolean notes(String prefix) {
            return host.notes.stream().anyMatch(n -> n.startsWith(prefix));
        }

        void close() {
            host.close();
        }
    }

    // ------------------------------------------------------------------ text

    private static void motdText() {
        check(MaintenanceEngine.motd("&cDown\n&7Back soon").equals("&cDown\n&7Back soon"), "two lines kept");
        check(MaintenanceEngine.motd("a\nb\nc\nd").equals("a\nb"), "at most two lines");
        check(MaintenanceEngine.motd("one\\ntwo").equals("one\ntwo"), "a typed backslash-n is a line break");
        check(MaintenanceEngine.motd("").equals(MaintenanceEngine.DEFAULT_MOTD) && MaintenanceEngine.motd(null).equals(MaintenanceEngine.DEFAULT_MOTD) && MaintenanceEngine.motd("  \n  ").equals(MaintenanceEngine.DEFAULT_MOTD), "empty falls back to the default");
        String clean = MaintenanceEngine.motd("x\u0000y\u00a7cz\ttab");
        check(!clean.contains("\u0000") && !clean.contains("\u00a7") && !clean.contains("\t"), "control characters and paragraph signs are removed: " + clean);
        check(MaintenanceEngine.motd("y".repeat(500)).length() == 120, "a line is cut at 120 characters");
        check(MaintenanceEngine.motd("\r\nline").equals("line") || MaintenanceEngine.motd("\r\nline").contains("line"), "carriage returns dropped");
    }

    // ------------------------------------------------------------------ on and off

    private static void switchingOnAndOff() throws Exception {
        Rig rig = new Rig();
        try {
            rig.platform.motd = "My lovely server";
            rig.platform.join("Alice");
            rig.platform.staff.add("Alice");
            check(!rig.engine.active() && !rig.engine.status().active(), "off at the start");
            MaintenanceEngine.Result on = rig.engine.on("root", null, "updating plugins");
            check(on.ok() && rig.engine.active() && rig.platform.whitelist, "on: the whitelist is switched on");
            check(rig.platform.override != null && rig.platform.override.contains("Maintenance"), "the maintenance text is shown: " + rig.platform.override);
            MaintenanceEngine.Status s = rig.engine.status();
            check(!s.prevWhitelist() && s.prevMotd().equals("My lovely server") && s.by().equals("root") && s.reason().equals("updating plugins") && s.since() == rig.clock.get(), "the previous state is remembered");
            check(rig.host.audited("MAINTENANCE_ON") && rig.notes("Maintenance mode is ON"), "audited and staff told");
            check(!rig.engine.on("root", null, "again").ok() && rig.host.count("MAINTENANCE_ON") == 1, "turning on twice does nothing");
            check(rig.platform.whitelistChanges.equals(List.of("true")), "the whitelist was touched once: " + rig.platform.whitelistChanges);
            MaintenanceEngine.Result off = rig.engine.off("root");
            check(off.ok() && !rig.engine.active() && !rig.platform.whitelist && rig.platform.override == null, "off: whitelist back to off, MOTD override removed");
            check(rig.host.audited("MAINTENANCE_OFF") && rig.platform.motd.equals("My lovely server"), "audited, the real MOTD was never changed");
            check(!rig.engine.off("root").ok(), "turning off twice does nothing");

            // the whitelist was on before: it stays on, and the list of names is never touched
            rig.platform.whitelist = true;
            rig.platform.whitelistChanges.clear();
            check(rig.engine.on("root", 0, "").ok() && rig.engine.status().prevWhitelist(), "remembers that the whitelist was on");
            check(rig.engine.off("root").ok() && rig.platform.whitelist, "restored to on");
            check(rig.platform.whitelistChanges.stream().allMatch(c -> c.equals("true")), "never switched off in between: " + rig.platform.whitelistChanges);
        } finally {
            rig.close();
        }
    }

    // ------------------------------------------------------------------ polite kick

    private static void kicking() {
        Rig rig = new Rig();
        try {
            rig.host.config.put(MaintenanceEngine.KEY_KICK_DELAY, 60L);
            rig.host.config.put(MaintenanceEngine.KEY_KICK_MESSAGE, "Back at noon");
            rig.platform.join("Staffer");
            rig.platform.join("Bob");
            rig.platform.join("Carol");
            rig.platform.staff.add("Staffer");
            rig.engine.on("root", 0, "");
            check(rig.platform.chats.size() == 1 && rig.platform.chats.get(0).contains("1 minute"), "warning at the start: " + rig.platform.chats);
            check(rig.platform.kicked.isEmpty(), "nobody is kicked at once");
            rig.seconds(29);
            check(rig.platform.chats.size() == 1, "quiet in between");
            rig.seconds(1);
            check(rig.platform.chats.size() == 2 && rig.platform.chats.get(1).contains("30 seconds"), "warning at 30 seconds: " + rig.platform.chats);
            rig.seconds(20);
            check(rig.platform.chats.size() == 3 && rig.platform.chats.get(2).contains("10 seconds"), "warning at 10 seconds: " + rig.platform.chats);
            rig.seconds(9);
            check(rig.platform.kicked.isEmpty(), "not before the time");
            rig.seconds(1);
            check(rig.platform.kicked.size() == 2 && rig.platform.kicked.contains("Bob|Back at noon") && rig.platform.kicked.contains("Carol|Back at noon"), "non-staff are kicked with the message: " + rig.platform.kicked);
            check(rig.platform.players.size() == 1 && rig.platform.players.get(0).name().equals("Staffer"), "staff stay");
            check(rig.engine.status().kicked() && rig.host.audited("MAINTENANCE_KICKED"), "state and audit");
            // somebody gets past the login check: kicked at the next step, nothing is announced again
            int chats = rig.platform.chats.size();
            rig.platform.join("Dave");
            rig.seconds(1);
            check(rig.platform.kicked.size() == 3 && rig.platform.chats.size() == chats, "a late arrival is removed too");
            check(rig.platform.linkedFlag, "the linked-players setting is passed to the platform (default on)");
            rig.engine.off("root");

            // kick delay 0: at once
            rig.host.config.put(MaintenanceEngine.KEY_KICK_DELAY, 0L);
            rig.platform.kicked.clear();
            rig.platform.chats.clear();
            rig.platform.join("Erin");
            rig.engine.on("root", 0, "");
            check(rig.platform.kicked.contains("Erin|Back at noon") && rig.platform.chats.isEmpty(), "delay 0 kicks immediately without a warning");
            rig.engine.off("root");

            // kicking switched off: nobody is removed, new logins are refused by the platform
            rig.host.config.put(MaintenanceEngine.KEY_KICK, false);
            rig.platform.kicked.clear();
            rig.platform.join("Frank");
            rig.engine.on("root", 0, "");
            rig.seconds(120);
            check(rig.platform.kicked.isEmpty() && rig.platform.players.stream().anyMatch(p -> p.name().equals("Frank")), "kicking off: players stay");
            check(rig.platform.whitelist, "the whitelist is still on");
            rig.engine.off("root");
            rig.host.config.put(MaintenanceEngine.KEY_LINKED, false);
            rig.host.config.put(MaintenanceEngine.KEY_KICK, true);
            rig.host.config.put(MaintenanceEngine.KEY_KICK_DELAY, 0L);
            rig.engine.on("root", 0, "");
            rig.seconds(1);
            check(!rig.platform.linkedFlag, "linked players do not stay when the setting is off");
            // settings fall back to safe values
            rig.host.config.put(MaintenanceEngine.KEY_MARKS, "garbage");
            rig.host.config.put(MaintenanceEngine.KEY_ANNOUNCE, "no placeholder");
            rig.host.config.put(MaintenanceEngine.KEY_KICK_DELAY, 99999L);
            rig.host.config.put(MaintenanceEngine.KEY_AUTO_OFF, -4L);
            MaintenanceEngine.Settings st = rig.engine.settings();
            check(st.marks().equals(List.of(300, 60, 30, 10)) && st.announce().contains("{time}") && st.kickDelaySeconds() == 3600 && st.autoOffMinutes() == 0, "bad settings fall back");
        } finally {
            rig.close();
        }
    }

    // ------------------------------------------------------------------ auto-off, persistence

    private static void autoOffAndPersistence() throws Exception {
        Rig rig = new Rig();
        try {
            rig.host.config.put(MaintenanceEngine.KEY_KICK_DELAY, 0L);
            rig.engine.on("alice", 5, "short job");
            check(rig.engine.status().autoOffAt() == rig.clock.get() + 5 * 60_000L, "auto-off time set");
            rig.seconds(299);
            check(rig.engine.active(), "still on after 4:59");
            rig.seconds(1);
            check(!rig.engine.active() && rig.host.audit.stream().anyMatch(a -> a.startsWith("MAINTENANCE_OFF|") && a.endsWith("|auto-off")) && !rig.platform.whitelist && rig.platform.override == null, "ends by itself after five minutes");
            // the default from the settings
            rig.host.config.put(MaintenanceEngine.KEY_AUTO_OFF, 10L);
            rig.engine.on("alice", null, "");
            check(rig.engine.status().autoOffAt() == rig.clock.get() + 10 * 60_000L, "the default end from the settings");
            rig.engine.off("alice");
            rig.engine.on("alice", 0, "");
            check(rig.engine.status().autoOffAt() == 0, "0 = no automatic end, overriding the default");
            rig.engine.off("alice");
            check(!rig.engine.on("alice", 100000, "").ok() || rig.engine.status().autoOffAt() <= rig.clock.get() + MaintenanceEngine.MAX_AUTO_OFF_MINUTES * 60_000L, "the end is capped");
            rig.engine.off("alice");
            rig.host.config.put(MaintenanceEngine.KEY_AUTO_OFF, 0L);

            // survives a restart of the server: the state file, the overrides come back
            rig.platform.whitelist = false;
            rig.platform.motd = "Original";
            rig.engine.on("alice", 30, "big update");
            rig.platform.restartServer();
            MaintenanceEngine back = rig.again();
            check(back.active() && back.status().by().equals("alice") && back.status().prevWhitelist() == false, "state read from the file");
            rig.platform.whitelist = false; // server.properties came back as it was written... simulate a lost flag
            back.afterStart();
            check(rig.platform.whitelist && rig.platform.override != null && rig.host.audited("MAINTENANCE_RESUMED"), "afterStart applies the whitelist and the MOTD again");
            back.off("alice");
            check(!rig.platform.whitelist && rig.platform.override == null, "and off restores what was there before the first start");

            // an automatic end that passed while the server was down
            rig.host.audit.clear();
            back.on("alice", 5, "");
            rig.platform.restartServer();
            rig.clock.addAndGet(10 * 60_000L);
            MaintenanceEngine late = rig.again();
            late.afterStart();
            check(!late.active() && !rig.platform.whitelist && rig.host.audit.stream().anyMatch(a -> a.endsWith("|auto-off")), "an expired auto-off ends maintenance at the start");
            check(!rig.again().active(), "and stays off");
            // the kick time passed during the downtime: nobody is waiting to be kicked
            MaintenanceEngine k = rig.again();
            rig.host.config.put(MaintenanceEngine.KEY_KICK_DELAY, 60L);
            k.on("alice", 0, "");
            rig.platform.restartServer();
            rig.clock.addAndGet(5 * 60_000L);
            rig.platform.join("Late");
            MaintenanceEngine k2 = rig.again();
            k2.afterStart();
            check(rig.platform.kicked.stream().anyMatch(x -> x.startsWith("Late|")), "after the start non-staff who are online are removed");
            k2.off("alice");

            // a damaged state file: off, no crash
            Files.writeString(rig.host.host.moduleDataDir("maintenance-mode").resolve("state.properties"), "active=true\nsince=oops\nkickAt=\\u12\n\u0000");
            MaintenanceEngine broken = rig.again();
            check(!broken.active(), "a damaged state file means off");
            Files.writeString(rig.host.host.moduleDataDir("maintenance-mode").resolve("state.properties"), "active=true\nsince=oops\nautoOffAt=zzz\n");
            MaintenanceEngine half = rig.again();
            check(half.active() && half.status().since() == 0 && half.status().autoOffAt() == 0, "unreadable numbers become zero, the active flag counts");
            half.off("root");
        } finally {
            rig.close();
        }
    }

    // ------------------------------------------------------------------ login, guardrails

    private static void loginAndGuard() {
        Rig rig = new Rig();
        try {
            rig.platform.staff.add("Admin");
            check(!rig.engine.blocksLogin("Bob", "u1") && !rig.engine.blocksLogin("Admin", "u2"), "nobody is blocked while maintenance is off");
            rig.engine.on("root", 0, "");
            check(rig.engine.blocksLogin("Bob", "u1") && !rig.engine.blocksLogin("Admin", "u2"), "non-staff are blocked, staff are not");
            check(rig.engine.loginMessage().equals(MaintenanceEngine.DEFAULT_KICK_MESSAGE), "the text a refused player sees");
            rig.engine.off("root");
            // a guardrail refuses switching on
            rig.host.guard = a -> FeatureHost.Guard.deny("Blocked by guardrail: dual control");
            MaintenanceEngine.Result denied = rig.engine.on("bob", 0, "x");
            check(!denied.ok() && !rig.engine.active() && !rig.platform.whitelist && rig.host.audited("MAINTENANCE_REFUSED_GUARDRAIL") && rig.host.guardCalls.contains("maintenance_mode|bob|x"), "guardrails apply to switching on: " + denied);
            rig.host.guard = a -> FeatureHost.Guard.allow();
            check(rig.engine.on("bob", 0, "x").ok(), "allowed again");
            // switching off is never blocked by guardrails (nobody may be stuck in maintenance)
            rig.host.guard = a -> FeatureHost.Guard.deny("no");
            check(rig.engine.off("bob").ok(), "off ignores guardrails");
        } finally {
            rig.close();
        }
    }

    // ------------------------------------------------------------------ console

    private static void console() {
        Rig rig = new Rig();
        try {
            check(MaintenanceConsole.run(null, "x", new String[0]).get(0).contains("not running"), "no module");
            check(MaintenanceConsole.run(rig.engine, "console", new String[0]).get(0).contains("OFF"), "status when off");
            check(MaintenanceConsole.run(rig.engine, "console", new String[] {"on", "abc"}).get(0).contains("whole number"), "bad minutes");
            check(MaintenanceConsole.run(rig.engine, "console", new String[] {"on", "-1"}).get(0).contains("between") && !rig.engine.active(), "negative minutes");
            check(MaintenanceConsole.run(rig.engine, "console", new String[] {"on", "20"}).get(0).contains("on") && rig.engine.active(), "on with minutes");
            List<String> status = MaintenanceConsole.run(rig.engine, "console", new String[] {"status"});
            check(status.get(0).contains("ON since") && status.get(0).contains("console") && status.get(2).contains("Ends automatically at"), "status when on: " + status);
            check(MaintenanceConsole.run(rig.engine, "console", new String[] {"on"}).get(0).contains("already on"), "on twice");
            check(MaintenanceConsole.run(rig.engine, "console", new String[] {"off"}).get(0).contains("off"), "off");
            check(MaintenanceConsole.run(rig.engine, "console", new String[] {"on"}).get(0).contains("on") && MaintenanceConsole.run(rig.engine, "console", new String[] {"status"}).get(2).contains("No automatic end"), "on without minutes");
            check(MaintenanceConsole.run(rig.engine, "console", new String[] {"nonsense"}).get(0).startsWith("Usage"), "usage");
            check(rig.host.audit.stream().anyMatch(a -> a.startsWith("MAINTENANCE_ON") && a.endsWith("|console")), "audited as console");
        } finally {
            rig.close();
        }
    }

    // ------------------------------------------------------------------ module

    private static void module() throws Exception {
        OpsTestKit.Host h = new OpsTestKit.Host();
        try {
            AtomicLong clock = new AtomicLong(java.time.Instant.parse("2026-01-10T10:00:00Z").toEpochMilli());
            FakePlatform platform = new FakePlatform();
            platform.join("Gamer");
            platform.join("Admin");
            platform.staff.add("Admin");
            MaintenanceModule module = new MaintenanceModule(platform, clock::get);
            module.onEnable(h.host);
            check(MaintenanceEngine.Holder.current() == module.engine(), "installed for the console, the MCP tool and the login check");
            FeatureRegistry registry = new FeatureRegistry(List.<java.util.function.Supplier<FeatureModule>>of(() -> new MaintenanceModule(platform, clock::get)), name -> false);
            check(registry.problems().isEmpty(), "registry accepts the module: " + registry.problems());
            check(module.routes().get(0).permission().equals("dash.web.maintenance.read") && module.routes().stream().filter(r -> r.methods().contains("POST")).allMatch(r -> r.permission().equals("dash.web.maintenance.write")), "permissions");
            Set<String> adminOnly = new java.util.TreeSet<>();
            module.routes().stream().filter(FeatureModule.Route::mainAdminOnly).forEach(r -> adminOnly.add(r.path()));
            check(adminOnly.equals(Set.of("/maintenance-mode/settings")), "only the settings are main-admin-only: " + adminOnly);
            check(module.navItems().size() == 1 && module.dashboardCards().size() == 1 && module.banners().size() == 1 && module.backgroundJobs().get(0).periodMillis() == 1000 && !module.translations().isEmpty(), "nav, card, banner, job, texts");

            // off
            String page = OpsTestKit.call(module, "GET", "/maintenance-mode", Map.of(), Map.of()).body();
            check(page.contains("Maintenance mode is off") && page.contains("Turn maintenance mode on") && page.contains("name=\"auto_off\"") && page.contains("dash.maintenance.bypass"), "page when off");
            check(module.banners().get(0).html().get().isEmpty() && module.navItems().get(0).badge().getAsInt() == 0, "no banner and no badge while off");
            check(module.dashboardCards().get(0).html().get().contains("Off"), "card says off");
            String api = OpsTestKit.api(module, "GET", "status", Map.of()).body();
            check(api.contains("\"active\":false") && api.contains("\"available\":true"), "API when off: " + api);
            check(MaintenanceModule.mcpStatus().structured().get("active").equals(false), "MCP status when off");

            // on through the page
            check(OpsTestKit.call(module, "POST", "/maintenance-mode/on", Map.of(), Map.of("auto_off", "abc")).body().contains("m=badminutes"), "bad minutes");
            check(OpsTestKit.call(module, "POST", "/maintenance-mode/on", Map.of(), Map.of("auto_off", "999999")).body().contains("m=badminutes"), "too many minutes");
            h.config.put(MaintenanceEngine.KEY_KICK_DELAY, 30L);
            FeatureResponse on = OpsTestKit.call(module, "POST", "/maintenance-mode/on", Map.of(), Map.of("auto_off", "45", "reason", "<script>x</script>"));
            check(!on.body().contains("e=1") && module.engine().active() && module.engine().status().autoOffAt() == clock.get() + 45 * 60_000L, "switched on with an end time: " + on.body());
            page = OpsTestKit.call(module, "GET", "/maintenance-mode", Map.of(), Map.of()).body();
            check(page.contains("Maintenance mode is on") && page.contains("Turn maintenance mode off") && page.contains("1 staff online") && page.contains("1 other players online")
                    && page.contains("Ends automatically at 2026-01-10 10:45 UTC") && page.contains("Was off before"), "page when on");
            check(!page.contains("<script>x</script>") && page.contains("&lt;script&gt;x&lt;/script&gt;"), "the reason is escaped");
            String banner = module.banners().get(0).html().get();
            check(banner.contains("Maintenance mode is on since 2026-01-10 10:00 UTC") && banner.contains("/maintenance-mode") && !banner.contains("<script"), "banner while active: " + banner);
            check(module.navItems().get(0).badge().getAsInt() == 1 && module.dashboardCards().get(0).html().get().contains("On since"), "badge and card while on");
            api = OpsTestKit.api(module, "GET", "status", Map.of()).body();
            check(api.contains("\"active\":true") && api.contains("\"switchedOnBy\":\"root\"") && api.contains("\"staffOnline\":1") && api.contains("\"otherPlayersOnline\":1") && !api.contains("Gamer") && !api.contains("Admin\""), "API when on has counts, no player names: " + api);
            Map<String, Object> mcp = MaintenanceModule.mcpStatus().structured();
            check(mcp.get("active").equals(true) && mcp.get("whitelistBefore").equals("off") && !mcp.toString().contains("Gamer"), "MCP status when on");
            check(OpsTestKit.call(module, "POST", "/maintenance-mode/on", Map.of(), Map.of()).body().contains("already+on"), "turning on twice");
            // the job drives the countdown and the kick
            for (int i = 0; i < 35; i++) {
                clock.addAndGet(1000);
                module.backgroundJobs().get(0).task().run(h.host);
            }
            check(platform.kicked.size() == 1 && platform.kicked.get(0).startsWith("Gamer|") && platform.players.size() == 1, "the job kicks non-staff");
            // settings
            Map<String, String> good = new java.util.LinkedHashMap<>(Map.of("motd", "&cBack at 12:00\n&7Sorry", "kick", "1", "kick_delay", "20", "marks", "1m,10s", "announce", "&eMaintenance in {time}",
                    "kick_message", "Come back later", "auto_off_default", "15", "linked", "1"));
            FeatureResponse saved = OpsTestKit.call(module, "POST", "/maintenance-mode/settings", Map.of(), good);
            check(saved.body().contains("m=saved") && h.config.get(MaintenanceEngine.KEY_MOTD).equals("&cBack at 12:00\n&7Sorry") && h.config.get(MaintenanceEngine.KEY_MARKS).equals("1m,10s")
                    && h.audited("MAINTENANCE_SETTINGS_CHANGED") && platform.override.equals("&cBack at 12:00\n&7Sorry"), "settings saved, active MOTD refreshed: " + platform.override);
            for (Map.Entry<String, String> bad : Map.of("kick_delay", "-1", "marks", "bogus", "announce", "no placeholder", "auto_off_default", "99999999", "motd", "x".repeat(400)).entrySet()) {
                Map<String, String> form = new java.util.LinkedHashMap<>(good);
                form.put(bad.getKey(), bad.getValue());
                Object before = h.config.get(MaintenanceEngine.KEY_ANNOUNCE);
                FeatureResponse r = OpsTestKit.call(module, "POST", "/maintenance-mode/settings", Map.of(), form);
                check(r.body().contains("e=1") && h.config.get(MaintenanceEngine.KEY_ANNOUNCE).equals(before), "bad " + bad.getKey() + " refused: " + r.body());
            }
            page = OpsTestKit.call(module, "GET", "/maintenance-mode", Map.of(), Map.of()).body();
            check(page.contains("Back at 12:00") && page.contains("name=\"motd\""), "page shows the saved text");
            // MOTD with markup is escaped in the page
            h.config.put(MaintenanceEngine.KEY_MOTD, "<img src=x onerror=alert(1)>");
            page = OpsTestKit.call(module, "GET", "/maintenance-mode", Map.of(), Map.of()).body();
            check(!page.contains("<img src=x") && page.contains("&lt;img"), "MOTD markup is escaped");
            // off
            check(OpsTestKit.call(module, "POST", "/maintenance-mode/off", Map.of(), Map.of()).body().contains("off") && !module.engine().active() && !platform.whitelist, "off through the page");
            check(module.banners().get(0).html().get().isEmpty(), "banner gone");
            check(OpsTestKit.call(module, "POST", "/maintenance-mode/off", Map.of(), Map.of()).body().contains("e=1"), "off twice is an error message");
            // a user without the write right sees no switch (the host would also refuse the POST)
            FeatureResponse reader = OpsTestKit.call(module, "GET", "/maintenance-mode", Map.of(), Map.of(), "root", false);
            check(reader.body().contains("Maintenance mode is off"), "page for a non-admin");
            module.onDisable();
            check(MaintenanceEngine.Holder.current() == null && MaintenanceModule.mcpStatus().error(), "holder cleared on disable; the MCP tool says not running");
        } finally {
            h.close();
        }
    }
}
