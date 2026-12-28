package dash.security;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRegistry;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.guide.GuideCatalog;
import dash.guide.GuideContext;
import dash.guide.GuideFacts;
import dash.guide.GuideHook;
import dash.guide.GuideModel.Goal;
import dash.guide.GuideModel.Rated;
import dash.guide.GuideModel.Rating;
import dash.guide.GuideModel.State;
import dash.guide.GuideModel.Step;
import dash.guide.GuideModule;
import dash.guide.GuideService;
import dash.mcp.McpJson;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The setup guide: every deep link points at a page and a field that exist, the state of each goal is read from the real settings
 * (fresh and configured), people only get the steps they may do, every sentence is translatable and has a German text, and no secret
 * is ever shown. Runs inside SecurityUtilitiesTest.
 */
public final class GuideTest {
    private static final String S = "GuideTest";

    private GuideTest() {
    }

    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        deepLinks();
        freshAndConfigured();
        rights();
        assistant();
        remembers();
        pagesAndDismissal();
        translations();
        noSecrets();
        System.out.println("GuideTest: all checks passed");
    }

    private static void ok(boolean condition, String message) {
        OpsTestKit.check(S, condition, message);
    }

    // ------------------------------------------------------------------ helpers

    /** The real host of the fake with the rights and the main admin decided by the test. */
    private static FeatureHost host(OpsTestKit.Host base, Predicate<String> allowed, String mainAdmin) {
        return (FeatureHost) Proxy.newProxyInstance(FeatureHost.class.getClassLoader(), new Class<?>[] {FeatureHost.class}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "hasPermission" -> {
                    return allowed.test(String.valueOf(args[1]));
                }
                case "isMainAdmin" -> {
                    return mainAdmin.equalsIgnoreCase(String.valueOf(args[0]));
                }
                case "currentUser" -> {
                    return mainAdmin;
                }
                default -> {
                    try {
                        return method.invoke(base.host, args);
                    } catch (java.lang.reflect.InvocationTargetException ex) {
                        throw ex.getCause();
                    }
                }
            }
        });
    }

    private static GuideContext ctx(OpsTestKit.Host base, String user, boolean main, GuideFacts facts) {
        return new GuideContext(host(base, p -> true, main ? user : "someone-else"), user, facts);
    }

    private static GuideFacts facts(Boolean whitelist, int webhooks, String restart) {
        return new GuideFacts() {
            @Override
            public Boolean whitelistEnforced() {
                return whitelist;
            }

            @Override
            public int discordWebhooks() {
                return webhooks;
            }

            @Override
            public String restartMode() {
                return restart;
            }
        };
    }

    private static Rated rated(List<Rated> all, String goal) {
        for (Rated r : all) {
            if (r.goal().id().equals(goal)) {
                return r;
            }
        }
        throw new IllegalStateException("no goal " + goal);
    }

    private static State state(Rated r, String stepId) {
        for (Rating s : r.steps()) {
            if (s.step().id().equals(stepId)) {
                return s.state();
            }
        }
        throw new IllegalStateException("no step " + stepId);
    }

    // ------------------------------------------------------------------ deep links

    @SuppressWarnings("unchecked")
    private static Set<String> modulePages() throws Exception {
        Field f = FeatureRegistry.class.getDeclaredField("MODULES");
        f.setAccessible(true);
        Set<String> pages = new HashSet<>();
        for (Supplier<FeatureModule> s : (List<Supplier<FeatureModule>>) f.get(null)) {
            FeatureModule m = s.get();
            for (FeatureModule.Route r : m.routes()) {
                if (r.methods().contains("GET")) {
                    pages.add(r.path());
                }
            }
        }
        return pages;
    }

    private static String allSources() throws Exception {
        Path root = Path.of("src", "main", "java");
        StringBuilder b = new StringBuilder();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path p : (Iterable<Path>) files.filter(x -> x.toString().endsWith(".java"))::iterator) {
                b.append(Files.readString(p, StandardCharsets.UTF_8)).append('\n');
            }
        }
        return b.toString();
    }

    private static void deepLinks() throws Exception {
        Set<String> modules = modulePages();
        String server = Files.readString(Path.of("src", "main", "java", "dash", "AdminWebServer.java"), StandardCharsets.UTF_8)
                + Files.readString(Path.of("src", "main", "java", "dash", "web", "HtmlTemplate.java"), StandardCharsets.UTF_8);
        String sources = allSources();
        int checked = 0;
        for (Goal g : GuideCatalog.all()) {
            for (Step s : g.steps()) {
                if (s.href().isEmpty()) {
                    continue;
                }
                checked++;
                String href = s.href();
                String path = href.split("[?#]", 2)[0];
                ok(href.startsWith("/") && !href.startsWith("//"), g.id() + "/" + s.id() + ": the link stays on this panel: " + href);
                boolean core = server.contains("\"" + path + "\"");
                ok(core || modules.contains(path), g.id() + "/" + s.id() + ": the page " + path + " exists");
                Matcher m = Pattern.compile("[?&]hl=([^&#]*)").matcher(href);
                if (m.find()) {
                    String hl = URLDecoder.decode(m.group(1).replace("+", "%2B"), StandardCharsets.UTF_8);
                    if (hl.startsWith("css:")) {
                        String needle = hl.substring(hl.indexOf("'") + 1, hl.lastIndexOf("'"));
                        ok(sources.contains(needle), g.id() + "/" + s.id() + ": the form " + needle + " exists");
                    } else {
                        boolean found = sources.contains("\\\"" + hl + "\\\"") || sources.contains("\"" + hl + "\"") || sources.contains("name='" + hl + "'")
                                || sources.contains("\"" + hl + "\\\"") || sources.contains(hl + "\\\"") || sources.contains("\"" + hl + "\"");
                        ok(found, g.id() + "/" + s.id() + ": the field " + hl + " exists in the page code");
                    }
                }
            }
            for (String help : g.helpPaths()) {
                ok(modules.contains(help) || server.contains("\"" + help + "\""), g.id() + ": the help button page " + help + " exists");
            }
            ok(!g.causes().isEmpty(), g.id() + ": lists the usual causes of \"it does not work\"");
            ok(!g.steps().isEmpty() && g.steps().size() <= 6 && g.steps().size() >= 3, g.id() + ": three to six steps (" + g.steps().size() + ")");
        }
        ok(checked > 30, "deep links were checked: " + checked);
        ok(GuideCatalog.all().size() == 13, "all thirteen goals of the issue exist");
    }

    // ------------------------------------------------------------------ state detection

    private static void freshAndConfigured() throws Exception {
        OpsTestKit.Host base = new OpsTestKit.Host();
        try {
            List<Rated> fresh = GuideService.rateAll(ctx(base, "root", true, facts(false, 0, "stop-only")));
            for (Rated r : fresh) {
                ok(!r.finished() || r.required() == 0, r.goal().id() + " is not finished on a fresh server");
            }
            ok(state(rated(fresh, "whitelist"), "whitelist-on") == State.OPEN, "whitelist: server whitelist off is open");
            ok(state(rated(fresh, "whitelist"), "apply-on") == State.OPEN, "whitelist: feature off is open");
            ok(state(rated(fresh, "discord"), "discord-add") == State.OPEN, "discord: no webhook is open");
            ok(state(rated(fresh, "restarts"), "restart-how") == State.OPEN, "restarts: stop-only is open");
            ok(state(rated(fresh, "neodash"), "neo-on") == State.DONE, "neodash: the bridge is on by default");
            ok(state(rated(fresh, "neodash"), "neo-secret") == State.OPEN, "neodash: no secret yet");
            ok(state(rated(fresh, "mcp"), "mcp-on") == State.OPEN, "mcp: off until switched on");
            ok(state(rated(fresh, "security"), "2fa-totp") == State.OPEN, "security: no second factor yet");
            ok(state(rated(fresh, "backups"), "backup-local") == State.OPEN, "backups: no local backup yet");
            ok(GuideService.next(fresh).size() >= 3, "several important goals are open on a fresh server");

            base.config.put("features.whitelist-apply.enabled", true);
            base.config.put("features.community-status.enabled", true);
            base.config.put("features.ban-appeals.enabled", true);
            base.config.put("features.public-support.enabled", true);
            base.config.put("features.chat-moderation.enabled", true);
            base.config.put("features.chat-moderation.preset.languages", "de,en");
            base.config.put("features.restart-schedule.enabled", true);
            base.config.put("features.offsite.enabled", true);
            base.config.put("features.offsite.target", "folder");
            base.config.put("features.offsite.passphrase-confirmed", true);
            base.config.put("panel-url", "https://panel.example.org");
            base.config.put("public-site.base-url", "https://play.example.org");
            base.config.put("bridge.secret", "do-not-show-me-123");
            base.config.put("bridge.master_url", "https://neodash.example.org");
            base.config.put("api.enabled", true);
            Files.createDirectories(base.dir.resolve("backups"));
            Files.writeString(base.dir.resolve("backups").resolve("one.zip"), "x");
            Path mcp = dash.mcp.McpAccessModule.mcpDir(base.dir);
            dash.mcp.McpState.forDir(mcp).setEnabled(true);
            List<Rated> set = GuideService.rateAll(ctx(base, "root", true, facts(true, 2, "script")));
            ok(state(rated(set, "whitelist"), "whitelist-on") == State.DONE, "whitelist: server whitelist on is done");
            ok(state(rated(set, "whitelist"), "apply-on") == State.DONE, "whitelist: feature on is done");
            ok(state(rated(set, "whitelist"), "address") == State.DONE, "the public address is found");
            ok(rated(set, "whitelist").finished(), "whitelist goal finished when its required steps are done");
            ok(rated(set, "status").finished() && rated(set, "appeals").finished() && rated(set, "tickets").finished(), "status, appeals and tickets finished");
            ok(rated(set, "chat").required() == 2 && state(rated(set, "chat"), "chat-presets") == State.DONE, "chat: presets chosen is done");
            ok(state(rated(set, "discord"), "discord-add") == State.DONE, "discord: a webhook is done");
            ok(rated(set, "restarts").steps().get(0).state() == State.DONE && state(rated(set, "restarts"), "restart-on") == State.DONE, "restarts: script found and switch on");
            ok(state(rated(set, "restarts"), "restart-add") == State.OPEN, "restarts: still no schedule");
            ok(rated(set, "neodash").finished(), "neodash: bridge, secret and address set is finished");
            ok(state(rated(set, "network"), "net-url") == State.DONE, "network: panel URL is done");
            ok(state(rated(set, "backups"), "backup-local") == State.DONE && state(rated(set, "backups"), "backup-pass") == State.DONE, "backups: local copy and passphrase are done");
            ok(state(rated(set, "mcp"), "mcp-api") == State.DONE && state(rated(set, "mcp"), "mcp-on") == State.DONE, "mcp: api and switch are done");
            ok(state(rated(set, "mcp"), "mcp-token") == State.OPEN, "mcp: no token yet");
            ok(GuideService.finishedCount(set) > GuideService.finishedCount(fresh), "more goals are finished after setup");

            List<Rated> unknown = GuideService.rateAll(ctx(base, "root", true, facts(null, -1, "")));
            ok(state(rated(unknown, "whitelist"), "whitelist-on") == State.INFO && state(rated(unknown, "discord"), "discord-add") == State.INFO, "facts a platform cannot tell give no check mark");
        } finally {
            base.close();
        }
    }

    // ------------------------------------------------------------------ rights

    private static void rights() throws Exception {
        OpsTestKit.Host base = new OpsTestKit.Host();
        try {
            GuideContext moderator = new GuideContext(host(base, p -> p.equals("dash.web.players.moderate") || p.equals("dash.web.guide.read"), "Owner"), "Mod", facts(false, 0, ""));
            List<Rated> all = GuideService.rateAll(moderator);
            Rated wl = rated(all, "whitelist");
            for (Rating r : wl.steps()) {
                if (r.step().id().equals("apply-on")) {
                    ok(!r.allowed() && r.who().startsWith("main admin"), "a moderator cannot switch the application form on: " + r.who());
                }
                if (r.step().id().equals("whitelist-on")) {
                    ok(!r.allowed() && r.who().startsWith("right:dash.web.whitelist.manage"), "a missing right is named: " + r.who());
                }
            }
            String html = dash.guide.GuideView.goal(wl, all, moderator);
            ok(!html.contains("href=\"/whitelist-applications?hl=enabled\""), "the page does not offer a link the viewer cannot use");
            ok(html.contains("Only the main admin"), "the page says who can do it");
            for (Rating r : rated(all, "tickets").steps()) {
                if (r.step().id().equals("tickets-answer")) {
                    ok(r.allowed(), "a moderator may answer tickets");
                }
            }
            GuideContext owner = new GuideContext(host(base, p -> true, "Owner"), "Owner", facts(false, 0, ""));
            for (Rating r : rated(GuideService.rateAll(owner), "whitelist").steps()) {
                ok(r.allowed(), "the main admin may do every step: " + r.step().id());
            }
        } finally {
            base.close();
        }
    }

    // ------------------------------------------------------------------ pages and the dashboard card

    private static void pagesAndDismissal() throws Exception {
        OpsTestKit.Host base = new OpsTestKit.Host();
        try {
            GuideModule module = new GuideModule();
            module.onEnable(base.host);
            FeatureResponse overview = OpsTestKit.call(module, "GET", "/setup-guide", Map.of(), Map.of());
            ok(overview.status() == 200 && overview.body().contains("cm-gd-lane") && overview.body().contains("Let players apply for the whitelist"), "the overview lists the goals");
            ok(overview.body().contains("cm-gd-next"), "the overview points at the next goal");
            for (Goal g : GuideCatalog.all()) {
                FeatureResponse detail = OpsTestKit.call(module, "GET", "/setup-guide", Map.of("g", g.id()), Map.of());
                ok(detail.status() == 200 && detail.body().contains("cm-gd-steps") && detail.body().contains(g.title().replace("&", "&amp;")), g.id() + ": the goal page renders");
                ok(detail.body().contains("data-setup-tour=") != detail.body().contains("Let Dash set this up"), g.id() + ": either Dash does it or a guided tour does");
            }
            FeatureResponse wl = OpsTestKit.call(module, "GET", "/setup-guide", Map.of("g", "whitelist"), Map.of());
            ok(wl.body().contains("What players will see") && wl.body().contains("/apply"), "the page shows the public link");
            ok(wl.body().contains("It does not work") && wl.body().contains("<details>"), "the page lists the usual causes");
            FeatureResponse unknown = OpsTestKit.call(module, "GET", "/setup-guide", Map.of("g", "nope"), Map.of());
            ok(unknown.status() == 200 && unknown.body().contains("cm-gd-lane"), "an unknown goal falls back to the overview");

            for (Goal g : GuideCatalog.all()) {
                FeatureResponse steps = OpsTestKit.call(module, "GET", "/setup-guide/steps", Map.of("g", g.id()), Map.of());
                ok(steps.status() == 200 && McpJson.parse(steps.body()) != null && steps.body().split("\"allowed\":", -1).length - 1 == g.steps().size(), g.id() + ": the guided setup gets every step");
            }
            ok(OpsTestKit.call(module, "GET", "/setup-guide/steps", Map.of("g", "nope"), Map.of()).status() == 404, "an unknown goal has no guided setup");

            Path dir = base.dir.resolve("features").resolve("setup-guide");
            ok(!GuideService.isDismissed(dir, "Alex"), "the card is shown at first");
            OpsTestKit.call(module, "POST", "/setup-guide/dismiss", Map.of(), Map.of("hide", "1"), "Alex", false);
            ok(GuideService.isDismissed(dir, "ALEX"), "hiding is remembered for this user (any case)");
            ok(!GuideService.isDismissed(dir, "Bea"), "other users still see the card");
            OpsTestKit.call(module, "POST", "/setup-guide/dismiss", Map.of(), Map.of("hide", "0"), "Alex", false);
            ok(!GuideService.isDismissed(dir, "Alex"), "the card can be shown again");

            FeatureHost owner = host(base, p -> true, "Alex");
            GuideModule live = new GuideModule();
            live.onEnable(owner);
            ok(GuideModule.invitation().contains("data-dash-sheet=\"/setup-guide?run=all\""), "the dashboard of a fresh server invites to the assistant");
            OpsTestKit.call(live, "POST", "/setup-guide/dismiss", Map.of(), Map.of("hide", "1"), "Alex", true);
            ok(GuideModule.invitation().isEmpty(), "Not now hides the invitation");
            OpsTestKit.call(live, "POST", "/setup-guide/dismiss", Map.of(), Map.of("hide", "0"), "Alex", true);
            owner.configSet("setup.assistant-done", true);
            ok(GuideModule.invitation().isEmpty(), "the invitation is gone once the assistant ran");
            owner.configSet("setup.assistant-done", false);
            String news = OpsTestKit.call(live, "GET", "/whats-new", Map.of(), Map.of(), "Alex", true).body();
            ok(news.contains("nw-now") && news.contains("releases/tag/v"), "the news page shows the release and links to all changes");
            ok(GuideHook.tags(null).isEmpty() && GuideHook.tags("/login").isEmpty(), "no hook on the sign-in pages");
        } finally {
            base.close();
        }
    }

    // ------------------------------------------------------------------ translations

    private static List<String> pageTexts(String html) {
        String clean = html.replaceAll("(?s)<style.*?</style>", " ").replaceAll("(?s)<script.*?</script>", " ").replaceAll("(?s)<code.*?</code>", " ")
                .replaceAll("(?s)<svg.*?</svg>", " ");
        List<String> out = new ArrayList<>();
        for (String part : clean.split("<[^>]*>")) {
            String t = part.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").strip();
            if (!t.isEmpty() && !t.matches("[0-9/ %.:,()+-]*") && !t.matches("(check|arrow_forward|arrow_back|open_in_new|expand_more|lock|lightbulb|help|visibility|[a-z_]+)")) {
                out.add(t);
            }
        }
        return out;
    }

    private static boolean known(String text, Set<String> texts, List<Pattern> patterns) {
        if (texts.contains(text)) {
            return true;
        }
        for (Pattern p : patterns) {
            if (p.matcher(text).matches()) {
                return true;
            }
        }
        return false;
    }

    private static void translations() throws Exception {
        List<String> texts = new GuideModule().translations();
        Set<String> set = new HashSet<>(texts);
        List<Pattern> patterns = new ArrayList<>();
        for (String t : texts) {
            if (t.contains("{0}")) {
                patterns.add(Pattern.compile(Pattern.quote(t).replace("{0}", "\\E.+\\Q")));
            }
        }
        Path file = Path.of("src", "test", "resources", "guide-de-add.json");
        Map<String, Object> de = McpJson.parseObject(Files.readString(file, StandardCharsets.UTF_8));
        Map<String, Object> core = McpJson.parseObject(Files.readString(Path.of("src", "main", "resources", "web", "i18n", "de.json"), StandardCharsets.UTF_8));
        int missing = 0;
        for (String t : texts) {
            if (!de.containsKey(t) && !core.containsKey(t)) {
                missing++;
                System.out.println("  no German text for: " + t);
            }
        }
        ok(missing == 0, "every guide text has a German text (" + texts.size() + " texts, " + missing + " missing)");
        for (Map.Entry<String, Object> e : de.entrySet()) {
            String v = String.valueOf(e.getValue());
            ok(!v.isBlank() && !v.equals(e.getKey()) || e.getKey().length() < 12, "the German text differs from the English: " + e.getKey());
            ok(e.getKey().contains("{0}") == v.contains("{0}"), "the placeholder survives the translation: " + e.getKey());
        }

        OpsTestKit.Host base = new OpsTestKit.Host();
        try {
            GuideModule module = new GuideModule();
            module.onEnable(base.host);
            List<Rated> all = GuideService.rateAll(ctx(base, "root", true, facts(false, 0, "")));
            List<String> html = new ArrayList<>();
            html.add(OpsTestKit.call(module, "GET", "/setup-guide", Map.of(), Map.of()).body());
            for (Goal g : GuideCatalog.all()) {
                html.add(OpsTestKit.call(module, "GET", "/setup-guide", Map.of("g", g.id()), Map.of()).body());
            }
            GuideContext moderator = new GuideContext(host(base, p -> p.equals("dash.web.guide.read"), "Owner"), "Mod", facts(false, 0, ""));
            html.add(dash.guide.GuideView.goal(rated(GuideService.rateAll(moderator), "whitelist"), GuideService.rateAll(moderator), moderator));
            html.add(dash.guide.GuideView.invitation());
            html.add(OpsTestKit.call(module, "GET", "/whats-new", Map.of(), Map.of()).body());
            int bad = 0;
            for (String page : html) {
                for (String t : pageTexts(page)) {
                    if (!known(t, set, patterns)) {
                        bad++;
                        System.out.println("  text that cannot be translated: " + t);
                    }
                }
            }
            ok(bad == 0, "every visible sentence of every page is in the translation list (" + bad + " are not)");
        } finally {
            base.close();
        }
    }

    // ------------------------------------------------------------------ the assistant

    /** A server whose whitelist, backups, page selection and webhooks can be changed. */
    private static final class Server implements GuideFacts {
        private boolean whitelist;
        private int hours;
        private String menu = "full";
        private final List<String> hooks = new ArrayList<>();

        @Override
        public Boolean whitelistEnforced() {
            return whitelist;
        }

        @Override
        public void whitelist(boolean on) {
            whitelist = on;
        }

        @Override
        public int discordWebhooks() {
            return hooks.size();
        }

        @Override
        public int backupHours() {
            return hours;
        }

        @Override
        public void backupHours(int value) {
            hours = value;
        }

        @Override
        public String menu() {
            return menu;
        }

        @Override
        public void menu(String profile) {
            menu = profile;
        }

        @Override
        public boolean webhookAllowed(String url) {
            return url.startsWith("https://discord.com/api/webhooks/");
        }

        @Override
        public boolean addWebhook(String url, List<String> events) {
            return hooks.add(url);
        }

        @Override
        public void removeWebhook(String url) {
            hooks.remove(url);
        }

        private String state() {
            return whitelist + " " + hours + " " + menu + " " + hooks.size();
        }
    }

    private static Map<String, Object> ask(FeatureHost host, String path, String user, Map<String, String> form) throws Exception {
        GuideModule module = new GuideModule();
        module.onEnable(host);
        return McpJson.parseObject(OpsTestKit.call(module, "POST", "/setup-guide/" + path, Map.of(), form, user, true).body());
    }

    private static void assistant() throws Exception {
        OpsTestKit.Host base = new OpsTestKit.Host();
        GuideFacts installed = GuideFacts.Holder.current();
        Server server = new Server();
        GuideFacts.Holder.install(server);
        try {
            FeatureHost owner = host(base, p -> true, "Owner");
            Map<String, String> answers = Map.of("sections", "menu,join,web,chat,backup,discord", "menu", "normal", "join", "apply", "web", "community-status,public-support",
                    "chat", "on", "langs", "de,en", "age", "12", "backup", "12", "hook", "https://discord.com/api/webhooks/1/x", "events", "security");
            String before = server.state();
            Map<String, Object> plan = ask(owner, "plan", "Owner", answers);
            ok(Boolean.TRUE.equals(plan.get("ok")) && ((List<?>) plan.get("items")).size() == 9, "the plan lists every change: " + plan.get("items"));
            ok(server.state().equals(before) && !owner.configBoolean("features.whitelist-apply.enabled", false), "showing the plan changes nothing");
            ok(!plan.toString().contains("webhooks/1/x"), "the plan never repeats the webhook address");

            Map<String, Object> done = ask(owner, "apply", "Owner", answers);
            ok(server.state().equals("true 12 normal 1"), "whitelist, backups, pages and Discord are set: " + server.state());
            for (String id : List.of("whitelist-apply", "community-status", "public-support", "chat-moderation")) {
                ok(owner.configBoolean("features." + id + ".enabled", false), id + " is switched on");
            }
            ok(!owner.configBoolean("features.ban-appeals.enabled", false), "a page nobody asked for stays off");
            ok(((List<?>) done.get("links")).size() >= 3 && Boolean.TRUE.equals(done.get("undo")), "the result has links and can be undone");
            ok(((List<?>) ask(owner, "plan", "Owner", answers).get("items")).size() <= 1, "a second run with the same answers has nothing left but the webhook");
            ok(base.audit.stream().noneMatch(a -> a.contains("webhooks/1/x")) && base.audit.stream().anyMatch(a -> a.contains("SETUP_ASSISTANT")), "every change is in the audit log, without the secret address");

            FeatureHost noAdmin = host(base, p -> !p.equals("dash.web.settings.write"), "Owner");
            ok(Boolean.FALSE.equals(ask(noAdmin, "undo", "Mod", Map.of()).get("ok")) && server.state().equals("true 12 normal 1"), "somebody without the admin right cannot undo");
            owner.configSet(dash.feature.Manage.KEY, false);
            ok(Boolean.FALSE.equals(ask(owner, "undo", "Mod", Map.of()).get("ok")) && server.state().equals("true 12 normal 1"), "no admin can undo once the main admin reserved the setup");
            for (Map<String, String> no : List.of(Map.of("sections", "web", "web", "community-status"), Map.of("sections", "chat", "chat", "off"), Map.of("sections", "join", "join", "open"))) {
                ok(Boolean.FALSE.equals(ask(owner, "apply", "Mod", no).get("ok")), "reserved for the main admin: " + no.get("sections"));
            }
            owner.configSet(dash.feature.Manage.KEY, true);
            ok(Boolean.TRUE.equals(ask(owner, "undo", "Owner", Map.of()).get("ok")) && server.state().equals(before), "undo puts everything back: " + server.state());
            ok(!owner.configBoolean("features.whitelist-apply.enabled", false) && !owner.configBoolean("features.chat-moderation.enabled", false), "undo switches the features off again");
            ok(Boolean.FALSE.equals(ask(owner, "undo", "Owner", Map.of()).get("ok")), "undo works once");

            // an admin who is not the main admin, with the answers about the pages
            String form = "features.whitelist-apply.";
            Map<String, String> pages = Map.of("sections", "join,web", "join", "apply", "web", "ban-appeals", "a_title", "Come and play", "a_questions", "How old are you?\n\nWhy us?", "a_discord", "required",
                    "a_rules", "Chat:\n- Be nice", "a_keep", "90", "b_wait", "7", "l_title", "Oak Village");
            Map<String, Object> set = ask(owner, "apply", "Mod", pages);
            ok(Boolean.TRUE.equals(set.get("ok")) && set.toString().contains("Questions"), "an admin may use the whole setup and sees what changes: " + set.get("items"));
            ok(owner.configString(form + "title", "").equals("Come and play") && owner.configString(form + "questions", "").equals("How old are you?\nWhy us?")
                    && owner.configString(form + "discord", "").equals("required") && owner.configLong(form + "retention-days", 0) == 90 && owner.configLong("features.ban-appeals.cooldown-days", 0) == 7
                    && owner.configString("public-site.title", "").equals("Oak Village"), "the answers about the pages are stored");
            ok(owner.configBoolean(form + "notify", true), "an answer that was not sent stays as it was");
            ok(((List<?>) ask(owner, "plan", "Mod", pages).get("items")).isEmpty(), "the same answers change nothing more");
            ok(Boolean.TRUE.equals(ask(owner, "undo", "Mod", Map.of()).get("ok")) && owner.configString(form + "title", "").equals("Apply for the whitelist") && owner.configLong(form + "retention-days", 0) == 30
                    && !owner.configBoolean(form + "enabled", false), "undo puts the page answers back");
            for (Map<String, String> bad : List.of(Map.of("a_discord", "maybe"), Map.of("a_keep", "-1"), Map.of("a_keep", "x"), Map.of("a_must", "yes"))) {
                Map<String, String> with = new java.util.HashMap<>(Map.of("sections", "join", "join", "apply"));
                with.putAll(bad);
                ok(Boolean.FALSE.equals(ask(owner, "apply", "Mod", with).get("ok")) && !owner.configBoolean(form + "enabled", false), "a wrong page answer stops the run: " + bad);
            }

            for (Map<String, String> wrong : List.of(Map.of("sections", "backup", "backup", "7"), Map.of("sections", "backup", "backup", "x"), Map.of("sections", "join", "join", "all"),
                    Map.of("sections", "menu", "menu", "../full"), Map.of("sections", "address", "where", "panel", "address", "javascript:alert(1)"),
                    Map.of("sections", "discord", "hook", "https://example.com/hook", "events", "security"), Map.of("sections", "chat", "chat", "on", "langs", "", "age", "12"))) {
                ok(Boolean.FALSE.equals(ask(owner, "apply", "Owner", wrong).get("ok")) && server.state().equals(before), "a wrong answer changes nothing: " + wrong);
            }

            FeatureHost limited = host(base, p -> p.equals("dash.web.guide.read") || p.equals("dash.web.backups.schedule"), "Owner");
            for (Map<String, String> no : List.of(Map.of("sections", "web", "web", "community-status"), Map.of("sections", "chat", "chat", "on"), Map.of("sections", "join", "join", "list"),
                    Map.of("sections", "menu", "menu", "minimal"), Map.of("sections", "restart", "restart", "daily", "time", "04:00"),
                    Map.of("sections", "backup,discord", "backup", "6", "hook", "https://discord.com/api/webhooks/2/x", "events", "security"))) {
                ok(Boolean.FALSE.equals(ask(limited, "apply", "Mod", no).get("ok")) && server.state().equals(before), "a missing right stops the whole run: " + no.get("sections"));
            }
            ok(Boolean.TRUE.equals(ask(limited, "apply", "Mod", Map.of("sections", "backup", "backup", "6")).get("ok")) && server.hours == 6, "what the account may do works");
        } finally {
            GuideFacts.Holder.install(installed);
            base.close();
        }
    }

    // ------------------------------------------------------------------ what the assistant and the news remember

    /** What the page of the full setup leaves out. */
    private static java.util.Set<String> answered(FeatureHost h) throws Exception {
        GuideModule module = new GuideModule();
        module.onEnable(h);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("answered&quot;:\\[(.*?)]").matcher(OpsTestKit.call(module, "GET", "/setup-guide", Map.of("run", "all"), Map.of()).body());
        ok(m.find(), "the page says what is set up");
        String list = m.group(1).replace("&quot;", "");
        return list.isEmpty() ? java.util.Set.of() : new java.util.TreeSet<>(List.of(list.split(",")));
    }

    private static void remembers() throws Exception {
        OpsTestKit.Host base = new OpsTestKit.Host();
        GuideFacts installed = GuideFacts.Holder.current();
        GuideFacts.Holder.install(new Server());
        try {
            FeatureHost owner = host(base, p -> true, "Owner");
            ok(answered(owner).isEmpty(), "a fresh server has nothing set up: " + answered(owner));
            Map<String, String> one = Map.of("sections", "web", "web", "ban-appeals", "b_wait", "7", "answered", "ban-appeals,look,address,nonsense");
            ok(Boolean.TRUE.equals(ask(owner, "apply", "Owner", one).get("ok")), "the setup of one page works");
            ok(owner.configBoolean("features.ban-appeals.enabled", false) && !owner.configBoolean("features.community-status.enabled", false)
                    && !owner.configBoolean("features.public-support.enabled", false), "only that page is switched on");
            ok(answered(owner).equals(java.util.Set.of("web", "ban-appeals", "look", "address")), "exactly this page is remembered: " + answered(owner));
            owner.configSet("features.ban-appeals.enabled", false);
            ok(!answered(owner).contains("ban-appeals"), "a page that was switched off is asked about again");
            owner.configSet("features.ban-appeals.enabled", true);

            FeatureHost limited = host(base, p -> p.equals("dash.web.guide.read") || p.equals("dash.web.backups.schedule"), "Owner");
            ask(limited, "apply", "Mod", Map.of("sections", "backup", "backup", "6", "answered", "backup,chat,discord"));
            ok(answered(owner).contains("backup") && !answered(owner).contains("chat"), "nobody can tick off what they may not set up: " + answered(owner));

            java.nio.file.Path dir = base.dir.resolve("news");
            ok(!GuideService.newsSeen(dir, "Mod", "5.2.4"), "the news of a new version is unread");
            GuideService.markNewsSeen(dir, "Mod", "5.2.4");
            GuideService.markNewsSeen(dir, "Weird = na:me", "5.2.4");
            ok(GuideService.newsSeen(dir, "mod", "5.2.4") && GuideService.newsSeen(dir, "Weird = na:me", "5.2.4"), "read once is read for good");
            ok(!GuideService.newsSeen(dir, "Mod", "5.2.5") && !GuideService.newsSeen(dir, "Other", "5.2.4"), "the next version and other people are not affected");
        } finally {
            GuideFacts.Holder.install(installed);
            base.close();
        }
    }

    // ------------------------------------------------------------------ no secrets

    private static void noSecrets() throws Exception {
        OpsTestKit.Host base = new OpsTestKit.Host();
        try {
            base.config.put("bridge.secret", "TOP-SECRET-BRIDGE-VALUE");
            base.config.put("features.offsite.s3.access-key", "TOP-SECRET-S3-KEY");
            base.config.put("setup-discord-webhook-url", "https://discord.com/api/webhooks/123/TOP-SECRET-HOOK");
            base.config.put("panel-url", "https://panel.example.org");
            Files.createDirectories(base.dir);
            GuideModule module = new GuideModule();
            module.onEnable(base.host);
            StringBuilder all = new StringBuilder(OpsTestKit.call(module, "GET", "/setup-guide", Map.of(), Map.of()).body());
            for (Goal g : GuideCatalog.all()) {
                all.append(OpsTestKit.call(module, "GET", "/setup-guide", Map.of("g", g.id()), Map.of()).body());
            }
            ok(!all.toString().contains("TOP-SECRET"), "no secret, key or webhook address ever appears in a guide page");
        } finally {
            base.close();
        }
    }
}
