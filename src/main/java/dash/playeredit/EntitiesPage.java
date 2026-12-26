package dash.playeredit;

import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.web.M3;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

/**
 * The markup of the entity page: a mount point plus the page's own stylesheet and script, which are real files below
 * {@code web/entities/} in the jar (read once) and served by the module's {@code asset} endpoint with a content hash in the
 * query, so a new build never meets an old cached copy. The scripts are one file for the browser, because the panel's soft
 * navigation re-inserts scripts as async ones and separate files could run in any order. The script draws everything from the
 * JSON endpoints of {@link EntitiesModule}; the server never puts an entity name into HTML here.
 */
final class EntitiesPage {
    static final String CSS_RESOURCE = "web/entities/entities.css";
    /** The script sources in the order they run: the models, the renderer, the map, the tools and the page itself. */
    static final List<String> SCRIPTS = List.of("web/entities/ent-models.js", "web/entities/ent-render.js", "web/entities/ent-map.js", "web/entities/ent-tools.js",
            "web/entities/entities.js");
    static final String TEXTS_RESOURCE = "web/entities/entities-texts.txt";

    private static final String CSS = read(CSS_RESOURCE);
    private static final String JS = script(SCRIPTS);
    private static final String CSS_HASH = hash(CSS);
    private static final String JS_HASH = hash(JS);
    private static final Pattern TEXT_CALL = Pattern.compile("\\b(?:t|tf)\\('((?:[^'\\\\]|\\\\.)*)'");

    private EntitiesPage() {
    }

    static String html(boolean manage, boolean teleport, String user) {
        return "<link rel=\"stylesheet\" href=\"/api/entities/asset?f=entities.css&amp;v=" + CSS_HASH + "\">"
                + "<div id=\"ent-root\" class=\"ent\" data-manage=\"" + (manage ? "1" : "0") + "\" data-teleport=\"" + (teleport ? "1" : "0")
                + "\" data-me=\"" + M3.esc(user == null ? "" : user) + "\" data-max-bulk=\"" + EntityRules.MAX_BULK
                + "\" data-max-radius=\"" + EntitySelection.MAX_RADIUS + "\" data-scan-cap=\"" + PlayerEditRules.ENTITY_SCAN_CAP + "\"><noscript>"
                + M3.banner("info", "The entity list needs JavaScript.", "info") + "</noscript></div>"
                + "<script src=\"/api/entities/asset?f=entities.js&amp;v=" + JS_HASH + "\" defer></script>";
    }

    static FeatureResponse asset(FeatureRequest r) {
        String f = r.query("f") == null ? "" : r.query("f");
        boolean css = f.equals("entities.css");
        if (!css && !f.equals("entities.js")) {
            return PlayerEditModule.fail(404, "Unknown file.");
        }
        FeatureResponse out = FeatureResponse.binary((css ? CSS : JS).getBytes(StandardCharsets.UTF_8), css ? "text/css; charset=utf-8" : "text/javascript; charset=utf-8");
        // only the address with the right hash may be kept: it changes with the content
        return (css ? CSS_HASH : JS_HASH).equals(r.query("v")) ? out.withHeader("cache-control", "private, max-age=31536000, immutable") : out;
    }

    /** The stylesheet and script as shipped (tests check them). */
    static String css() {
        return CSS;
    }

    static String script() {
        return JS;
    }

    /** The English UI texts of the page: the file next to the script plus the messages the server itself sends. */
    static List<String> texts() {
        return read(TEXTS_RESOURCE).lines().map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#")).toList();
    }

    /** Every text literal the script passes to {@code t(...)} / {@code tf(...)}. */
    static List<String> scriptTexts() {
        List<String> out = new java.util.ArrayList<>();
        Matcher m = TEXT_CALL.matcher(JS);
        while (m.find()) {
            out.add(m.group(1).replace("\\'", "'").replace("\\\\", "\\"));
        }
        return out;
    }

    private static String script(List<String> files) {
        StringBuilder b = new StringBuilder();
        for (String f : files) {
            b.append(read(f)).append('\n');
        }
        return b.toString();
    }

    private static String hash(String s) {
        CRC32 crc = new CRC32();
        crc.update(s.getBytes(StandardCharsets.UTF_8));
        return Long.toHexString(crc.getValue());
    }

    private static String read(String resource) {
        try (InputStream in = EntitiesPage.class.getClassLoader().getResourceAsStream(resource)) {
            return in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException ex) {
            return "";
        }
    }
}
