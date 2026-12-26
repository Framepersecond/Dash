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

    // ------------------------------------------------------------------ the assistant

    /** The goals the assistant can do by itself; the others need a phone, another program or another person and keep their steps. */
    static final java.util.Set<String> ASSISTED = java.util.Set.of("whitelist", "status", "tickets", "appeals", "chat", "backups", "restarts", "discord");

    /** The page of the assistant: {@code run} is "all" or one goal, {@code back} the page to return to. */
    static String assistant(String run, String back, GuideContext c) {
        String goal = ASSISTED.contains(run) ? run : "all";
        String to = back != null && back.matches("/[A-Za-z0-9/_-]{0,80}") && !back.startsWith("//") ? back : "";
        return AdmKit.root("assistant", AdmKit.Role.PRIMARY, "", "<div data-as=\"" + M3.esc(SetupAssistant.state(c)) + "\" data-run=\"" + goal + "\" data-back=\"" + M3.esc(to) + "\"></div>", "assistant");
    }

    // ------------------------------------------------------------------ overview

    public static String overview(List<Rated> rated, GuideContext c, boolean cardHidden, String noticeHtml) {
        int done = GuideService.finishedCount(rated);
        StringBuilder b = new StringBuilder(noticeHtml == null ? "" : noticeHtml);

        b.append("<section class=\"as-in cm-rise\"><div><h1>").append(M3.esc("Let Dash set everything up")).append("</h1><p>")
                .append(M3.esc("Answer a few simple questions. Dash shows you what it will change, then does all of it with one press. You can undo it.")).append("</p>")
                .append(AdmKit.link("solid", "auto_awesome", done == 0 ? "Start" : "Start again", PAGE + "?run=all", null)).append("</div><span class=\"as-in-ico\" aria-hidden=\"true\"><span class=\"mi fill\">auto_awesome</span></span></section>");
        b.append("<h2 class=\"as-or\">").append(M3.esc("Or set up one thing at a time")).append("</h2>");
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
        return AdmKit.root("guide", AdmKit.Role.PRIMARY, "", b.toString(), "guide", "assistant");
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
                + (g.recommended() ? AdmKit.chip("flag", "Important", "glass") : AdmKit.chip("tune", "Optional", "glass"));
        String big = "<h1 class=\"cm-gd-title\">" + M3.esc(g.title()) + "</h1>";
        String actions = (ASSISTED.contains(g.id()) ? AdmKit.link("solid", "auto_awesome", "Let Dash set this up", PAGE + "?run=" + g.id(), null)
                : AdmKit.button("solid", "tune", r.done() > 0 ? "Go through the setup again" : "Start the guided setup", "type=\"button\" data-setup-tour=\"" + M3.esc(g.id()) + "\""))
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

    /** The invitation to the assistant at the top of the dashboard. */
    public static String invitation() {
        return "<section class=\"dash-start\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">auto_awesome</span><div><b>" + M3.esc("Let Dash set everything up") + "</b><p>"
                + M3.esc("Answer a few simple questions. Dash does the rest and you can undo it.") + "</p></div><form method=\"post\" action=\"" + PAGE + "/dismiss\"><input type=\"hidden\" name=\"hide\" value=\"1\"><button type=\"submit\">"
                + M3.esc("Not now") + "</button></form><button type=\"button\" data-dash-sheet=\"" + PAGE + "?run=all\">" + M3.esc("Start setup") + "</button></section>";
    }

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
                "Hidden. You can show the card again on the setup guide page.", "The card is back on your dashboard.", "Setup guide",
                "Let Dash set everything up", "Answer a few simple questions. Dash does the rest and you can undo it.", "Not now", "Start setup",
                "Answer a few simple questions. Dash shows you what it will change, then does all of it with one press. You can undo it.",
                "Or set up one thing at a time", "Let Dash set this up", "Start", "Setup", "Close", "This could not be loaded. Try again.",
                "You find the setup at the top of every page."));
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
