package dash.consolelog;

import dash.community.AdmKit;
import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.web.M3;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Settings tab "Server console": the main admin chooses which panel actions are also written to the Minecraft console ({@link ConsoleLog}). */
public final class ConsoleLogModule implements FeatureModule {
    public static final String ID = "console-log";
    static final String PERMISSION = "dash.web.pluginsettings.write";
    static final String SAVE = "/console-log/save";
    private static final String LEAD = "Choose what Dash writes to the Minecraft console. Everything is still kept in the audit log.";
    private static final String ONLY = "Only the main admin can change this.";
    private static final String SAVED = "Console messages saved.";

    private volatile FeatureHost host;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Server console";
    }

    @Override
    public void onEnable(FeatureHost featureHost) {
        host = featureHost;
        ConsoleLog.load(featureHost);
    }

    @Override
    public void onDisable() {
        ConsoleLog.reset();
    }

    @Override
    public List<Route> routes() {
        return List.of(Route.post(SAVE, PERMISSION, this::save).adminOnly());
    }

    @Override
    public List<SettingsSection> settingsSections() {
        return List.of(new SettingsSection("messages", "Server console", "terminal", PERMISSION, this::form));
    }

    String form() {
        boolean may = host != null && host.isMainAdmin(host.currentUser());
        StringBuilder b = new StringBuilder("<div class=\"cm-note\"><span class=\"mi\">info</span><span>").append(M3.esc(may ? LEAD : ONLY)).append("</span></div>");
        if (may) {
            b.append("<div class=\"cm-quick\">").append(quick("important", "Only important")).append(quick("all", "Everything")).append(quick("none", "Nothing")).append("</div>");
        }
        StringBuilder rows = new StringBuilder("<div class=\"cm-swlist\">");
        for (ConsoleLog.Kind k : ConsoleLog.KINDS) {
            rows.append("<div data-cl").append(k.important() ? "=\"1\">" : "=\"\">").append(AdmKit.switchRow(k.id(), k.icon(), k.title(), k.hint(), ConsoleLog.on(k.id()), !may)).append("</div>");
        }
        b.append(rows).append("</div>");
        String body = "<form class=\"cm-form\" data-cm-form action=\"" + SAVE + "\" method=\"post\">" + b + (may ? AdmKit.saveBar(true) : "") + "</form>";
        return AdmKit.root("consolelog", AdmKit.Role.PRIMARY, null, body, "console-log");
    }

    private static String quick(String id, String label) {
        return "<button type=\"button\" class=\"cm-rchip\" aria-pressed=\"false\" data-cl-set=\"" + id + "\"><span>" + M3.esc(label) + "</span></button>";
    }

    private FeatureResponse save(FeatureRequest r) {
        List<String> shown = new ArrayList<>();
        for (ConsoleLog.Kind k : ConsoleLog.KINDS) {
            boolean on = "1".equals(r.form(k.id()));
            host.configSet(ConsoleLog.PREFIX + k.id(), on);
            if (on) {
                shown.add(k.id());
            }
        }
        ConsoleLog.load(host);
        host.audit(ConsoleLog.CHANGED, "shown=" + (shown.isEmpty() ? "none" : String.join(",", shown)), r.user(), r.clientIp());
        return FeatureResponse.redirect("/plugin-settings?msg=" + URLEncoder.encode(SAVED, StandardCharsets.UTF_8) + "#feature-" + ID + "-messages");
    }

    @Override
    public List<String> translations() {
        List<String> out = new ArrayList<>(List.of("Server console", LEAD, ONLY, SAVED, "Only important", "Everything", "Nothing"));
        for (ConsoleLog.Kind k : ConsoleLog.KINDS) {
            out.add(k.title());
            out.add(k.hint());
        }
        return out;
    }
}
