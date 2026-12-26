package dash.neolink;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.mfa.TwoFactorModule;
import dash.mfa.TwoFactorService;
import dash.sessions.SessionAccess;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Lets the main admin link one NeoDash user with their own account. The card sits on the Security page; the routes here are
 * browser pages for the main admin only (session cookie, same-origin check, no API token and no MCP tool). Platform free.
 */
public final class OwnerLinkModule implements FeatureModule {
    public static final String ID = "neodash-link";

    private volatile FeatureHost host;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Sign in through NeoDash";
    }

    @Override
    public void onEnable(FeatureHost featureHost) {
        this.host = featureHost;
    }

    @Override
    public List<Route> routes() {
        return List.of(
                Route.get(OwnerLinkView.PAGE, TwoFactorModule.PERMISSION, this::confirm).adminOnly(),
                Route.post(OwnerLinkView.PAGE + "/create", TwoFactorModule.PERMISSION, this::create).adminOnly(),
                Route.post(OwnerLinkView.PAGE + "/remove", TwoFactorModule.PERMISSION, this::remove).adminOnly());
    }

    private static OwnerLinkService service(FeatureHost host) {
        OwnerLinkStore store = OwnerLinkStore.Holder.current();
        return store == null ? null : new OwnerLinkService(store, TwoFactorService.forDir(host.dataDir()), SessionAccess.Holder.current(), host);
    }

    private FeatureResponse confirm(FeatureRequest r) {
        OwnerLinkService service = service(host);
        String problem = service == null ? "save" : service.problemBeforeLinking(r.user(), r.sessionId());
        OwnerLinkStore.Candidate account = problem == null ? service.candidate(r.query("user")) : null;
        if (account == null) {
            return card(problem == null ? "account" : problem);
        }
        TwoFactorService twoFactor = TwoFactorService.forDir(host.dataDir());
        return FeatureResponse.page("Link with NeoDash", OwnerLinkView.confirmPage(r.user(), account, twoFactor.hasAnyMethod(r.user()),
                twoFactor.hasTotp(r.user()), OwnerLinkView.isProblem(r.query("p")) ? r.query("p") : null));
    }

    private FeatureResponse create(FeatureRequest r) {
        OwnerLinkService service = service(host);
        String user = r.form("user") == null ? "" : r.form("user");
        String problem = service == null ? "save"
                : service.link(r.user(), r.sessionId(), user, r.form("password"), r.form("code"), r.clientIp());
        if (problem == null) {
            return card("linked");
        }
        return switch (problem) {
            case "password", "locked", "code", "code_locked", "save" -> FeatureResponse.redirect(OwnerLinkView.PAGE + "?user="
                    + URLEncoder.encode(user, StandardCharsets.UTF_8) + "&p=" + problem);
            default -> card(problem);
        };
    }

    private FeatureResponse remove(FeatureRequest r) {
        OwnerLinkService service = service(host);
        String problem = service == null ? "save" : service.unlink(r.user(), r.sessionId(), r.form("password"), r.clientIp());
        return card(problem == null ? "unlinked" : problem);
    }

    private static FeatureResponse card(String code) {
        return FeatureResponse.redirect("/security?link=" + code + "#" + OwnerLinkView.ANCHOR);
    }

    // ------------------------------------------------------------------ parts of the Security page

    /** The notice for {@code /security?link=...}. */
    public static String notice(String code) {
        return OwnerLinkView.notice(code);
    }

    /** The card for the main admin; empty when this server cannot link accounts. */
    public static String card(FeatureHost host, String user, String sessionId) {
        OwnerLinkStore store = OwnerLinkStore.Holder.current();
        if (store == null) {
            return "";
        }
        return OwnerLinkView.card(user, store.ownerLink(), store.ownerLinkCandidates(),
                OwnerLinkService.originOf(SessionAccess.Holder.current(), user, sessionId), host.configBoolean("bridge.enabled", true));
    }
}
