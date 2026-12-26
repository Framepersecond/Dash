package dash.guide;

import dash.community.AdmKit;
import dash.feature.PublicSite;
import dash.guide.GuideModel.Cause;
import dash.guide.GuideModel.Goal;
import dash.guide.GuideModel.Preview;
import dash.guide.GuideModel.Rated;
import dash.guide.GuideModel.Rating;
import dash.guide.GuideModel.State;
import dash.web.M3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The pages of the setup guide: the overview (what is done, what is open, what to do next) and the page of one goal (a stepper with
 * a link for every step, what players will see, what to check when it does not work). Markup comes from {@link AdmKit} plus the
 * classes of {@code web/adm/guide.css}. Every visible sentence is a constant English text so the panel can translate it. Platform free.
 */
public final class GuideView {
    public static final String PAGE = "/setup-guide";
    private static final String[] LANES = {"Players", "Team and safety", "Server"};
    private static final Map<String, String> LANE_ICON = Map.of("Players", "groups", "Team and safety", "verified_user", "Server", "dns");
    private static final Map<String, String> LANE_SUB = Map.of(
            "Players", "What your players see and use.",
            "Team and safety", "Who gets in, and how well the door is locked.",
            "Server", "What keeps the server itself in good shape.");

    private GuideView() {
    }

    public static String href(String goalId) {
        return PAGE + "?g=" + goalId;
    }

    // ------------------------------------------------------------------ overview

    public static String overview(List<Rated> rated, GuideContext c, boolean cardHidden, String noticeHtml) {
        int total = rated.size();
        int done = GuideService.finishedCount(rated);
        List<Rated> next = GuideService.next(rated);
        StringBuilder b = new StringBuilder(noticeHtml == null ? "" : noticeHtml);

        String eyebrow = AdmKit.chip("auto_awesome", "Setup guide", "glass")
                + AdmKit.chip(next.isEmpty() ? "verified" : "flag", next.isEmpty() ? "The important goals are done" : "Start with the highlighted goal", "glass");
        String big = "<div class=\"cm-big\"><span class=\"cm-num\">" + done + "</span><span class=\"cm-label\"><span>" + M3.esc("of") + "</span> <b>" + total + "</b> <span>" + M3.esc("goals done") + "</span></span></div>";
        String lead = "Pick what you want to do, in your own words. Every goal is a short guide with links that open the right page and show you the right field. "
                + "The guide reads your real settings and ticks a step off when it is really done. It never changes anything by itself.";
        String actions = next.isEmpty()
                ? AdmKit.link("solid", "menu_book", "Read the written docs", GuideCatalog.DOCS, "target=\"_blank\" rel=\"noopener noreferrer\"")
                : AdmKit.link("solid", "arrow_forward", "Continue with the next goal", href(next.get(0).goal().id()), null)
                + AdmKit.link("glass", "menu_book", "Read the written docs", GuideCatalog.DOCS, "target=\"_blank\" rel=\"noopener noreferrer\"");
        actions += AdmKit.link("glass", "restart_alt", "Set up the pages again", "/settings?hl=page-setup", null);
        int recommended = 0;
        int recommendedDone = 0;
        for (Rated r : rated) {
            if (r.goal().recommended()) {
                recommended++;
                if (r.finished()) {
                    recommendedDone++;
                }
            }
        }
        String tiles = AdmKit.tiles(
                AdmKit.tile("flag", recommendedDone + "/" + recommended, "Important goals", recommendedDone == recommended ? "ok" : "warn", null),
                AdmKit.tile("check_circle", Integer.toString(done), "Goals done", "ok", null),
                AdmKit.tile("pending", Integer.toString(total - done), "Goals open", "", null));
        b.append(AdmKit.hero("checklist", 4, eyebrow, big, lead, actions, tiles));

        if (!next.isEmpty()) {
            b.append(spotlight(next.get(0), c));
        }
        int i = 2;
        for (String lane : LANES) {
            List<Rated> in = new ArrayList<>();
            for (Rated r : rated) {
                if (r.goal().group().equals(lane)) {
                    in.add(r);
                }
            }
            if (!in.isEmpty()) {
                b.append(lane(lane, in, i++));
            }
        }
        b.append(footer(cardHidden));
        return AdmKit.root("guide", AdmKit.Role.PRIMARY, "", b.toString(), "guide");
    }

    private static String spotlight(Rated r, GuideContext c) {
        Rating open = null;
        for (Rating x : r.steps()) {
            if (x.state() == State.OPEN && !x.step().optional()) {
                open = x;
                break;
            }
        }
        StringBuilder b = new StringBuilder("<a class=\"cm-gd-next cm-rise\" style=\"--i:1\" href=\"" + M3.esc(href(r.goal().id())) + "\">");
        b.append("<span class=\"cm-gd-next-ico\"><span class=\"mi fill\" aria-hidden=\"true\">").append(M3.esc(r.goal().icon())).append("</span></span>");
        b.append("<span class=\"cm-gd-next-txt\"><small>").append(M3.esc("Next for you")).append("</small><b>").append(M3.esc(r.goal().title())).append("</b>");
        if (open != null) {
            b.append("<span>").append(M3.esc(open.step().title())).append("</span>");
        }
        b.append("</span><span class=\"cm-gd-next-go\" aria-hidden=\"true\"><span class=\"mi\">arrow_forward</span></span></a>");
        return b.toString();
    }

    private static String lane(String lane, List<Rated> goals, int index) {
        StringBuilder b = new StringBuilder("<section class=\"cm-gd-lane cm-rise\" style=\"--i:" + index + "\">");
        b.append("<header><span class=\"mi\" aria-hidden=\"true\">").append(M3.esc(LANE_ICON.get(lane))).append("</span><div><h2>").append(M3.esc(lane)).append("</h2><p>")
                .append(M3.esc(LANE_SUB.get(lane))).append("</p></div></header><div class=\"cm-gd-rows\">");
        for (Rated r : goals) {
            b.append(row(r));
        }
        return b.append("</div></section>").toString();
    }

    private static String row(Rated r) {
        Goal g = r.goal();
        String state = r.finished() ? "done" : r.done() > 0 ? "part" : "none";
        StringBuilder b = new StringBuilder("<a class=\"cm-gd-row\" data-state=\"" + state + "\" href=\"" + M3.esc(href(g.id())) + "\">");
        b.append("<span class=\"cm-gd-badge\" aria-hidden=\"true\">").append(M3.shapeSvg(g.shape(), 52, "var(--soft)", null)).append("<span class=\"mi\">")
                .append(r.finished() ? "check" : M3.esc(g.icon())).append("</span></span>");
        b.append("<span class=\"cm-gd-row-txt\"><b>").append(M3.esc(g.title())).append("</b><span>").append(M3.esc(g.lead())).append("</span>");
        b.append("<span class=\"cm-gd-dots\" aria-hidden=\"true\">");
        for (Rating s : r.steps()) {
            if (s.state() != State.INFO || !s.step().optional()) {
                b.append("<i data-s=\"").append(s.state() == State.DONE ? "done" : s.state() == State.OPEN ? "open" : "info").append("\"").append(s.step().optional() ? " data-o" : "").append("></i>");
            }
        }
        b.append("</span></span>");
        b.append("<span class=\"cm-gd-row-end\">");
        if (g.recommended() && !r.finished()) {
            b.append(AdmKit.chip("flag", "Important", "warn"));
        }
        if (r.finished()) {
            b.append(AdmKit.chip("check_circle", "Done", "ok"));
        } else if (r.done() > 0) {
            b.append("<span class=\"cm-gd-count\"><b>").append(r.done()).append("</b><span>/</span><b>").append(r.required()).append("</b></span>");
        } else {
            b.append(AdmKit.chip("circle", "Not started", ""));
        }
        b.append("</span></a>");
        return b.toString();
    }

    private static String footer(boolean cardHidden) {
        return "<footer class=\"cm-gd-foot cm-rise\" style=\"--i:6\"><form method=\"post\" action=\"" + PAGE + "/dismiss\">"
                + "<input type=\"hidden\" name=\"hide\" value=\"" + (cardHidden ? "0" : "1") + "\">"
                + AdmKit.button("text", cardHidden ? "visibility" : "visibility_off", cardHidden ? "Show the guide card on the dashboard again" : "Hide the guide card on the dashboard", null)
                + "</form><span>" + M3.esc("Hiding it only affects your own account.") + "</span></footer>";
    }

    // ------------------------------------------------------------------ one goal

    public static String goal(Rated r, List<Rated> all, GuideContext c) {
        Goal g = r.goal();
        StringBuilder b = new StringBuilder();
        String eyebrow = AdmKit.chip(LANE_ICON.getOrDefault(g.group(), "flag"), g.group(), "glass")
                + (g.recommended() ? AdmKit.chip("flag", "Important", "glass") : AdmKit.chip("tune", "Optional", "glass"))
                + AdmKit.chip("lock_open", "The guide only opens pages and never changes a setting", "glass");
        String big = "<h1 class=\"cm-gd-title\">" + M3.esc(g.title()) + "</h1>";
        String actions = AdmKit.button("solid", "tune", r.done() > 0 ? "Go through the setup again" : "Start the guided setup", "type=\"button\" data-setup-tour=\"" + M3.esc(g.id()) + "\"")
                + AdmKit.link("glass", "arrow_back", "All goals", PAGE, null)
                + AdmKit.link("glass", "menu_book", "Read the full guide", GuideCatalog.DOCS + g.docsPage(), "target=\"_blank\" rel=\"noopener noreferrer\"");
        String tiles = AdmKit.tiles(
                AdmKit.tile("task_alt", r.done() + "/" + r.required(), "Required steps done", r.finished() ? "ok" : "", null),
                AdmKit.tile("format_list_numbered", Integer.toString(g.steps().size()), "Steps", "", null));
        b.append(AdmKit.hero("", null, g.icon(), g.shape(), eyebrow, big, g.lead(), actions, tiles));
        b.append("<section class=\"cm-gd-why cm-rise\" style=\"--i:1\"><span class=\"mi\" aria-hidden=\"true\">lightbulb</span><p>").append(M3.esc(g.why())).append("</p></section>");

        b.append("<ol class=\"cm-gd-steps\">");
        int n = 0;
        for (Rating s : r.steps()) {
            b.append(step(++n, s));
        }
        b.append("</ol>");

        for (Preview p : g.previews()) {
            b.append(preview(p, c));
        }
        if (!g.causes().isEmpty()) {
            b.append("<section class=\"cm-gd-help cm-rise\" style=\"--i:4\"><header><span class=\"mi\" aria-hidden=\"true\">help</span><h2>").append(M3.esc("It does not work")).append("</h2></header>");
            for (Cause cause : g.causes()) {
                b.append("<details><summary>").append(M3.esc(cause.title())).append("<span class=\"mi\" aria-hidden=\"true\">expand_more</span></summary><p>")
                        .append(M3.esc(cause.check())).append("</p></details>");
            }
            b.append("</section>");
        }
        b.append(neighbours(g, all));
        return AdmKit.root("guide", AdmKit.Role.PRIMARY, "data-gd-goal=\"" + M3.esc(g.id()) + "\"", b.toString(), "guide");
    }

    private static String step(int number, Rating s) {
        String state = s.state() == State.DONE ? "done" : s.state() == State.OPEN ? "open" : "info";
        StringBuilder b = new StringBuilder("<li class=\"cm-gd-step cm-rise\" style=\"--i:" + (number + 1) + "\" data-state=\"" + state + "\" data-allowed=\"" + (s.allowed() ? "1" : "0") + "\">");
        b.append("<span class=\"cm-gd-mark\" aria-hidden=\"true\">");
        if (s.state() == State.DONE) {
            b.append("<span class=\"mi\">check</span>");
        } else {
            b.append("<b>").append(number).append("</b>");
        }
        b.append("</span><div class=\"cm-gd-body\"><h3>").append(M3.esc(s.step().title()));
        if (s.step().optional()) {
            b.append(" <em>").append(M3.esc("Optional")).append("</em>");
        }
        b.append("</h3>");
        if (s.state() == State.DONE) {
            b.append("<div class=\"cm-gd-ok\"><span class=\"mi fill\" aria-hidden=\"true\">check_circle</span>").append(M3.esc("Done: Dash found this set up")).append("</div>");
        }
        b.append("<p>").append(M3.esc(s.step().detail())).append("</p>");
        b.append("<div class=\"cm-gd-act\">");
        if (!s.step().href().isEmpty()) {
            if (s.allowed()) {
                b.append(AdmKit.link(s.state() == State.DONE ? "tonal" : "filled", "open_in_new", s.step().linkLabel(), s.step().href(), null));
            } else {
                b.append(who(s.who()));
            }
        } else if (!s.allowed()) {
            b.append(who(s.who()));
        }
        b.append("</div></div></li>");
        return b.toString();
    }

    private static String who(String who) {
        if (who.startsWith("main admin:")) {
            return "<div class=\"cm-gd-who\"><span class=\"mi\" aria-hidden=\"true\">lock</span><span>" + M3.esc("Only the main admin ({0}) can do this.").replace("{0}", M3.esc(who.substring("main admin:".length()))) + "</span></div>";
        }
        if (who.equals("main admin")) {
            return "<div class=\"cm-gd-who\"><span class=\"mi\" aria-hidden=\"true\">lock</span><span>" + M3.esc("Only the main admin can do this.") + "</span></div>";
        }
        return "<div class=\"cm-gd-who\"><span class=\"mi\" aria-hidden=\"true\">lock</span><span>" + M3.esc("Your account lacks the right for this page. Ask an admin.") + "</span><code>"
                + M3.esc(who.substring("right:".length())) + "</code></div>";
    }

    // ------------------------------------------------------------------ what players will see

    /** The public address of one preview: the page path set by the admin, else the default, below the public address. */
    public static String previewUrl(Preview p, GuideContext c) {
        String moduleId = p.key().endsWith("-report") ? p.key().substring(0, p.key().length() - "-report".length()) : p.key();
        String cfgKey = "features." + moduleId + "." + (p.key().endsWith("-report") ? "report-path" : "path");
        String path = PublicSite.normalize(c.str(cfgKey));
        return PublicSite.absolute(c.host(), path.isEmpty() ? p.defaultPath() : path);
    }

    private static String preview(Preview p, GuideContext c) {
        String moduleId = p.key().endsWith("-report") ? p.key().substring(0, p.key().length() - "-report".length()) : p.key();
        boolean on = c.featureOn(moduleId);
        String url = previewUrl(p, c);
        boolean absolute = url.startsWith("http");
        StringBuilder b = new StringBuilder("<section class=\"cm-gd-see cm-rise\" style=\"--i:3\" data-on=\"" + (on ? "1" : "0") + "\">");
        b.append("<header><span class=\"mi\" aria-hidden=\"true\">visibility</span><h2>").append(M3.esc("What players will see")).append("</h2>")
                .append(on ? AdmKit.chip("check_circle", "Switched on", "ok") : AdmKit.chip("block", "Switched off", "warn")).append("</header>");
        b.append("<div class=\"cm-gd-see-row\"><span class=\"cm-gd-see-label\">").append(M3.esc(p.label())).append("</span><code>").append(M3.esc(url)).append("</code>");
        b.append("<span class=\"cm-gd-see-acts\">").append(AdmKit.link("tonal", "open_in_new", "Open", url, "target=\"_blank\" rel=\"noopener noreferrer\""));
        if (absolute) {
            b.append(AdmKit.button("text", "content_copy", "Copy", "type=\"button\" data-m3-copy=\"" + M3.esc(url) + "\""));
        }
        b.append("</span></div>");
        if (!on) {
            b.append("<p>").append(M3.esc("The page answers \"not found\" until the feature is switched on.")).append("</p>");
        } else if (!absolute) {
            b.append("<p>").append(M3.esc("This is a relative link: Dash does not know your public address yet, so it only works from where you are now.")).append("</p>");
        }
        return b.append("</section>").toString();
    }

    private static String neighbours(Goal g, List<Rated> all) {
        int at = -1;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).goal().id().equals(g.id())) {
                at = i;
            }
        }
        StringBuilder b = new StringBuilder("<nav class=\"cm-gd-nav cm-rise\" style=\"--i:5\" aria-label=\"" + M3.esc("More goals") + "\">");
        if (at > 0) {
            b.append(AdmKit.link("text", "arrow_back", all.get(at - 1).goal().title(), href(all.get(at - 1).goal().id()), null));
        } else {
            b.append("<span></span>");
        }
        if (at >= 0 && at < all.size() - 1) {
            b.append(AdmKit.link("text", "arrow_forward", all.get(at + 1).goal().title(), href(all.get(at + 1).goal().id()), null));
        }
        return b.append("</nav>").toString();
    }

    /** One goal as data for the guided setup card on the real pages. */
    static String stepsJson(Rated r) {
        StringBuilder b = new StringBuilder("{\"title\":").append(M3.json(r.goal().title())).append(",\"icon\":").append(M3.json(r.goal().icon())).append(",\"steps\":[");
        String sep = "";
        for (Rating s : r.steps()) {
            b.append(sep).append("{\"title\":").append(M3.json(s.step().title())).append(",\"detail\":").append(M3.json(s.step().detail()))
                    .append(",\"href\":").append(M3.json(s.allowed() ? s.step().href() : "")).append(",\"state\":").append(M3.json(s.state().name().toLowerCase(java.util.Locale.ROOT)))
                    .append(",\"allowed\":").append(s.allowed()).append(",\"mainAdmin\":").append(s.who().startsWith("main admin")).append('}');
            sep = ",";
        }
        return b.append("]}").toString();
    }

    // ------------------------------------------------------------------ dashboard card

    /** The inside of the "Set up Dash" card: how far, what is next, and two ways out. Empty when there is nothing to ask. */
    public static String card(List<Rated> rated) {
        List<Rated> next = GuideService.next(rated);
        if (next.isEmpty()) {
            return "";
        }
        Rated first = next.get(0);
        int total = rated.size();
        int done = GuideService.finishedCount(rated);
        StringBuilder b = new StringBuilder("<div class=\"gd-card\"><style>").append(CARD_CSS).append("</style>");
        b.append("<div class=\"gd-card-bar\" role=\"progressbar\" aria-valuemin=\"0\" aria-valuemax=\"").append(total).append("\" aria-valuenow=\"").append(done).append("\"><i style=\"width:")
                .append(Math.round(100f * done / Math.max(1, total))).append("%\"></i></div>");
        b.append("<div class=\"gd-card-line\"><b>").append(done).append("</b><span>").append(M3.esc("of")).append("</span><b>").append(total).append("</b><span>").append(M3.esc("goals done")).append("</span></div>");
        b.append("<a class=\"gd-card-next\" href=\"").append(M3.esc(href(first.goal().id()))).append("\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">")
                .append(M3.esc(first.goal().icon())).append("</span><span><small>").append(M3.esc("Next for you")).append("</small><b>").append(M3.esc(first.goal().title()))
                .append("</b></span></a>");
        b.append("<div class=\"gd-card-acts\">").append(M3.linkButton("filled", "checklist", "Open the setup guide", PAGE, null))
                .append("<form method=\"post\" action=\"").append(PAGE).append("/dismiss\"><input type=\"hidden\" name=\"hide\" value=\"1\">")
                .append(M3.button("text", "visibility_off", "Hide this card", "type=\"submit\"")).append("</form></div></div>");
        return b.toString();
    }

    private static final String CARD_CSS = ".gd-card{display:flex;flex-direction:column;gap:12px}.gd-card-bar{height:10px;border-radius:5px;background:var(--schh);overflow:hidden}"
            + ".gd-card-bar i{display:block;height:100%;border-radius:5px;background:var(--p);transition:width .6s cubic-bezier(.2,0,0,1)}"
            + ".gd-card-line{display:flex;align-items:baseline;gap:6px;color:var(--onv);font-size:14px}.gd-card-line b{font-size:28px;line-height:32px;color:var(--on);font-variation-settings:\"wdth\" 112}"
            + ".gd-card-next{display:flex;align-items:center;gap:12px;padding:12px 14px;border-radius:20px;background:var(--pc);color:var(--opc);text-decoration:none}"
            + ".gd-card-next small{display:block;font-size:12px;font-weight:650;opacity:.8}.gd-card-next b{font-size:15px;line-height:20px}"
            + ".gd-card-acts{display:flex;flex-wrap:wrap;gap:8px;align-items:center}.gd-card-acts form{margin:0}";

    // ------------------------------------------------------------------ all texts, for translation

    /** Every constant sentence of the view (the catalog adds its own). */
    static List<String> texts() {
        List<String> t = new ArrayList<>(List.of("Setup guide", "The important goals are done", "Start with the highlighted goal", "of", "goals done",
                "Read the written docs", "Continue with the next goal", "Important goals", "Goals done", "Goals open", "Next for you", "Important", "Done", "Not started",
                "Optional", "Show the guide card on the dashboard again", "Hide the guide card on the dashboard", "Hiding it only affects your own account.",
                "Pick what you want to do, in your own words. Every goal is a short guide with links that open the right page and show you the right field. "
                        + "The guide reads your real settings and ticks a step off when it is really done. It never changes anything by itself.",
                "Players", "Team and safety", "Server", "What your players see and use.", "Who gets in, and how well the door is locked.",
                "What keeps the server itself in good shape.",
                "The guide only opens pages and never changes a setting", "All goals", "Read the full guide", "Required steps done", "Steps",
                "It does not work", "Done: Dash found this set up", "Only the main admin ({0}) can do this.", "Only the main admin can do this.",
                "Your account lacks the right for this page. Ask an admin.", "What players will see", "Switched on", "Switched off", "Open", "Copy",
                "The page answers \"not found\" until the feature is switched on.",
                "This is a relative link: Dash does not know your public address yet, so it only works from where you are now.",
                "Guided setup", "End the guided setup", "Already set up. Change it here or go on.", "Changed something? Save it on the page before you go on.",
                "Back", "Next", "Finish", "Setup finished. You can run it again at any time.", "The guided setup could not be loaded.",
                "Go through the setup of this page step by step", "Set up", "Go through the setup again", "Start the guided setup", "Set up the pages again",
                "More goals", "Open the setup guide", "Hide this card", "Set up Dash", "How does this work?",
                "Hidden. You can show the card again on the setup guide page.", "The card is back on your dashboard.", "Setup guide"));
        return t;
    }

    static Map<String, String> laneNames() {
        Map<String, String> m = new LinkedHashMap<>();
        for (String l : LANES) {
            m.put(l, LANE_SUB.get(l));
        }
        return m;
    }
}
