package dash.guide;

import dash.guide.GuideModel.Goal;
import dash.web.HtmlTemplate;
import dash.web.Words;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * The one shared hook of the setup guide, called from the page frame for every page: the table of pages that have a guide (the
 * "How does this work?" button in the page head) and the script that highlights the field a guide link points at. A page does not
 * need any change to get its button: add its path to the goal in {@link GuideCatalog}.
 */
public final class GuideHook {
    private static final String SCRIPT = load("web/dash-guide-hook.js");
    private static final String STYLE = load("web/dash-guide-hook.css");

    private GuideHook() {
    }

    /** Markup for the end of the page body; empty for people who may not open the guide and on the sign-in pages. */
    public static String tags(String currentPath) {
        if (currentPath == null || currentPath.equals("/login") || currentPath.equals("/setup") || currentPath.equals("/register")) {
            return "";
        }
        try {
            if (!HtmlTemplate.can(GuideModule.READ)) {
                return "";
            }
        } catch (RuntimeException ex) {
            return "";
        }
        return "<template id=\"dash-guide-tpl\" data-href=\"" + GuideView.PAGE + "?g=\"><a id=\"dash-guide-help\" href=\"" + GuideView.PAGE + "\" title=\"How does this work?\" aria-label=\"How does this work?\">"
                + "<span class=\"material-symbols-rounded\" aria-hidden=\"true\">help</span></a>"
                + "<button type=\"button\" id=\"dash-guide-setup\" title=\"Go through the setup of this page step by step\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">checklist</span><b>Set up</b></button></template>"
                + "<style>" + STYLE + "</style><script>window.__dashGuide={base:\"\",map:" + map() + ",run:\"" + String.join(" ", new java.util.TreeSet<>(GuideView.ASSISTED)) + "\",setup:" + SetupAssistant.any(GuideModule.contextOf()) + ",news:" + GuideModule.newsOpen(GuideModule.contextOf()) + ",version:\"" + version() + "\"};" + SCRIPT + "</script>";
    }

    static String version() {
        return HtmlTemplate.dashVersion().replaceAll("[^A-Za-z0-9.-]", "");
    }

    /** {@code {"/path":"goal"}} for every page that has a guide. */
    static String map() {
        StringBuilder b = new StringBuilder("{");
        boolean first = true;
        for (Goal g : GuideCatalog.all()) {
            for (String path : g.helpPaths()) {
                b.append(first ? "" : ",").append('"').append(path).append("\":\"").append(g.id()).append('"');
                first = false;
            }
        }
        return b.append('}').toString();
    }

    private static String load(String resource) {
        try (InputStream in = GuideHook.class.getClassLoader().getResourceAsStream(resource)) {
            return in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n").replace("</script", "<\\/script");
        } catch (IOException ex) {
            return "";
        }
    }

    /** Words for plugin/mod, kept here so the guide stays one source for Paper and the mods. */
    static String settingsPageName() {
        return Words.pick("Plugin Settings", "Mod Settings");
    }
}
