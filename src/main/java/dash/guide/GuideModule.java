package dash.guide;

import dash.community.AdminUi;
import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.guide.GuideModel.Cause;
import dash.guide.GuideModel.Goal;
import dash.guide.GuideModel.Preview;
import dash.guide.GuideModel.Rated;
import dash.guide.GuideModel.Step;
import dash.community.AdmKit;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * "Setup guide": what is done, what is open and what is optional, in the words of a beginner, with a short guide for every goal whose
 * steps open the right page and field and are ticked off by reading the real state. It never changes a setting. Also the
 * "Set up Dash" card on the dashboard (until everything important is done, or hidden per user) and, through {@link GuideHook}, the
 * "How does this work?" button on the pages that have a guide. Platform free; the few facts only a platform knows come from {@link GuideFacts}.
 */
public final class GuideModule implements FeatureModule {
    public static final String ID = "setup-guide";
    public static final String READ = "dash.web.guide.read";
    static final String PAGE = GuideView.PAGE;

    private static volatile GuideModule active;
    private volatile FeatureHost host;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Setup guide";
    }

    @Override
    public void onEnable(FeatureHost featureHost) {
        this.host = featureHost;
        active = this;
    }

    @Override
    public List<Route> routes() {
        return List.of(Route.get(PAGE, READ, this::page), Route.get(PAGE + "/steps", READ, this::steps), Route.get(News.PAGE, READ, r -> FeatureResponse.page("What's new", News.page(r::can))),
                Route.post(PAGE + "/dismiss", READ, this::dismiss), Route.post(PAGE + "/news-seen", READ, this::newsSeen),
                Route.post(PAGE + "/plan", READ, r -> assistant(r, SetupAssistant::planJson)), Route.post(PAGE + "/apply", READ, r -> assistant(r, SetupAssistant::apply)),
                Route.post(PAGE + "/preview", READ, r -> host == null ? FeatureResponse.error(503, "The guide is not available.")
                        : FeatureResponse.html(SetupAssistant.preview(r, context(r.user()))).withHeader("Cache-Control", "no-store")),
                Route.post(PAGE + "/undo", READ, r -> assistant(r, SetupAssistant::undo)));
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Setup guide", PAGE, "checklist", READ).inGroup("Admin"));
    }

    @Override
    public List<String> translations() {
        return texts();
    }

    // ------------------------------------------------------------------ routes

    private GuideContext context(String user) {
        return new GuideContext(host, user, GuideFacts.Holder.current());
    }

    private FeatureResponse page(FeatureRequest r) {
        if (host == null) {
            return FeatureResponse.error(503, "The guide is not available.");
        }
        GuideContext c = context(r.user());
        List<Rated> rated = GuideService.rateAll(c);
        String id = r.query("g");
        String run = r.query("run");
        if (run != null) {
            return FeatureResponse.page("Setup", GuideView.assistant(run, r.query("back"), c));
        }
        if (id != null && !id.isBlank()) {
            for (Rated x : rated) {
                if (x.goal().id().equals(id)) {
                    return FeatureResponse.page("Setup guide", AdminUi.notice(r) + GuideView.goal(x, rated, c));
                }
            }
        }
        boolean hidden = GuideService.isDismissed(host.moduleDataDir(ID), r.user());
        return FeatureResponse.page("Setup guide", GuideView.overview(rated, c, hidden, AdminUi.notice(r)));
    }

    /** The steps of one goal for the guided setup card ({@code web/dash-guide-hook.js}): texts, page to open and what is done already. */
    private FeatureResponse steps(FeatureRequest r) {
        if (host != null) {
            for (Goal g : GuideCatalog.all()) {
                if (g.id().equals(r.query("g"))) {
                    return FeatureResponse.json(GuideView.stepsJson(GuideService.rate(g, context(r.user()))));
                }
            }
        }
        return FeatureResponse.error(404, "This guide does not exist.");
    }

    /** The setup assistant: every section checks the rights of the person by itself, a POST without rights changes nothing. */
    private FeatureResponse assistant(FeatureRequest r, java.util.function.BiFunction<FeatureRequest, GuideContext, String> work) {
        return host == null ? FeatureResponse.error(503, "The guide is not available.") : FeatureResponse.json(work.apply(r, context(r.user())));
    }

    private FeatureResponse newsSeen(FeatureRequest r) {
        try {
            GuideService.markNewsSeen(host.moduleDataDir(ID), r.user(), GuideHook.version());
        } catch (IOException ex) {
            return FeatureResponse.error(500, "The choice could not be saved.");
        }
        return FeatureResponse.json("{\"ok\":true}");
    }

    /** True when the news of this version may open by itself for the person whose page is being drawn. */
    static boolean newsOpen(GuideContext c) {
        return c != null && !GuideService.newsSeen(c.host().moduleDataDir(ID), c.user(), GuideHook.version());
    }

    private FeatureResponse dismiss(FeatureRequest r) {
        boolean hide = "1".equals(r.form("hide"));
        try {
            GuideService.setDismissed(host.moduleDataDir(ID), r.user(), hide);
        } catch (IOException ex) {
            return AdminUi.back(PAGE, "The choice could not be saved.", true);
        }
        return AdminUi.back(PAGE, hide ? "Hidden. You can show the card again on the setup guide page." : "The card is back on your dashboard.", false);
    }

    /** The context of the person whose page is being drawn, or null. */
    static GuideContext contextOf() {
        GuideModule m = active;
        String user = m == null || m.host == null ? null : m.host.currentUser();
        return user == null || user.isBlank() ? null : m.context(user);
    }

    /** The invitation at the top of the dashboard: until the assistant ran once or this person hid it. */
    public static String invitation() {
        try {
            GuideContext c = contextOf();
            if (c == null || c.host().configBoolean(SetupAssistant.DONE, false) || !SetupAssistant.any(c) || GuideService.isDismissed(c.host().moduleDataDir(ID), c.user())) {
                return "";
            }
            return GuideView.invitation();
        } catch (RuntimeException ex) {
            return "";
        }
    }

    // ------------------------------------------------------------------ texts for translation

    /** Every English sentence the guide shows: the view, the catalog and the scripts. */
    static List<String> texts() {
        Set<String> out = new LinkedHashSet<>(GuideView.texts());
        for (Goal g : GuideCatalog.all()) {
            out.add(g.title());
            out.add(g.lead());
            out.add(g.why());
            for (Step s : g.steps()) {
                out.add(s.title());
                out.add(s.detail());
                if (!s.linkLabel().isEmpty()) {
                    out.add(s.linkLabel());
                }
            }
            for (Preview p : g.previews()) {
                out.add(p.label());
            }
            for (Cause c : g.causes()) {
                out.add(c.title());
                out.add(c.check());
            }
        }
        out.addAll(News.texts());
        out.addAll(AdmKit.scriptTexts("guide", "assistant"));
        return new ArrayList<>(out);
    }
}
