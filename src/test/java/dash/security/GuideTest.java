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
                ok(detail.body().contains("never changes a setting"), g.id() + ": says that the guide changes nothing");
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
            ok(!GuideService.isDismissed(dir, "Alex") && module.dashboardCards().get(0).html() != null, "the card has content for a fresh server");
            OpsTestKit.call(module, "POST", "/setup-guide/dismiss", Map.of(), Map.of("hide", "1"), "Alex", false);
            ok(GuideService.isDismissed(dir, "ALEX"), "hiding is remembered for this user (any case)");
            ok(!GuideService.isDismissed(dir, "Bea"), "other users still see the card");
            OpsTestKit.call(module, "POST", "/setup-guide/dismiss", Map.of(), Map.of("hide", "0"), "Alex", false);
            ok(!GuideService.isDismissed(dir, "Alex"), "the card can be shown again");

            List<Rated> fresh = GuideService.rateAll(ctx(base, "root", true, facts(false, 0, "")));
            String card = dash.guide.GuideView.card(fresh);
            ok(card.contains("gd-card-next") && card.contains("/setup-guide"), "the dashboard card shows the next goal");
            List<Rated> finished = new ArrayList<>();
            for (Rated r : fresh) {
                finished.add(new Rated(r.goal(), r.steps(), r.required(), r.required()));
            }
            ok(dash.guide.GuideView.card(finished).isEmpty(), "the dashboard card disappears when the important goals are done");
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
            html.add(dash.guide.GuideView.card(all));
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
            all.append(dash.guide.GuideView.card(GuideService.rateAll(ctx(base, "root", true, facts(false, 0, "")))));
            ok(!all.toString().contains("TOP-SECRET"), "no secret, key or webhook address ever appears in a guide page");
        } finally {
            base.close();
        }
    }
}
