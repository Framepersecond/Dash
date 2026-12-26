package dash.web;

import dash.Dash;
import dash.StatsCollector;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * Server graphs: one story on top (players, lag and events on a shared time axis) and four charts below it. The data comes from
 * {@link dash.graphs.GraphView}; {@code web/graphs/*} draws it and writes the sentences in the reader's time zone.
 */
public final class GraphsPage {
    /** English texts of the scripts, one per line, {0} {1} mark dynamic parts. */
    public static final String TEXTS_RESOURCE = "web/graphs/graphs-texts.txt";
    private static final String CSS = resource("web/graphs/graphs.css");
    private static final String JS = resource("web/graphs/graphs-1.js") + resource("web/graphs/graphs-2.js") + resource("web/graphs/graphs-3.js");
    private static final String FIRST_RANGE = "24h";

    private GraphsPage() { }

    private static StatsCollector collector() {
        return Dash.getStatsCollector();
    }

    /** The texts for the translation run. */
    public static List<String> texts() {
        return resource(TEXTS_RESOURCE).lines().filter(l -> !l.isBlank()).toList();
    }

    public static String render() {
        StatsCollector collector = collector();
        String json = collector == null ? "null" : collector.viewJson(FIRST_RANGE, HtmlTemplate.can("dash.web.audit.read"));
        return HtmlTemplate.page("Graphs", "/graphs", body(collector == null ? null : collector.getLatest(), json));
    }

    static String body(StatsCollector.StatsSample s, String json) {
        StringBuilder html = new StringBuilder(60_000);
        html.append("<style>").append(CSS).append("</style><div class=\"gr\" data-screen-label=\"Graphs\" data-range=\"").append(FIRST_RANGE)
                .append("\" data-changed=\"").append(Words.pick("Plugins changed", "Mods changed")).append("\">")
                .append("<div class=\"gr-bar\"><div id=\"gr-ranges\" role=\"group\" aria-label=\"Time range\" style=\"display:flex;gap:2px\">");
        String[] ranges = {"1h", "6h", "24h", "7d"};
        for (int i = 0; i < ranges.length; i++) {
            boolean on = ranges[i].equals(FIRST_RANGE);
            html.append("<button type=\"button\" data-range=\"").append(ranges[i]).append("\" data-i=\"").append(i).append("\" aria-pressed=\"").append(on)
                    .append("\" style=\"height:48px;min-width:56px;padding:0 14px;border:0;border-radius:").append(M3.segRadius(i, 4, on))
                    .append(";background:").append(M3.segBg(on)).append(";color:").append(M3.segFg(on)).append(";font-weight:600;cursor:pointer\">")
                    .append(ranges[i]).append("</button>");
        }
        html.append("</div><span style=\"flex:1\"></span>")
                .append("<button type=\"button\" id=\"gr-live\" aria-pressed=\"true\" style=\"height:48px;padding:0 18px;border:0;border-radius:24px;background:var(--okc);color:var(--onokc);font-weight:700;cursor:pointer;display:flex;align-items:center;gap:6px\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:18px\">sensors</span><span>Live</span></button>")
                .append("<button type=\"button\" id=\"gr-json\" title=\"Export JSON\" aria-label=\"Export JSON\" style=\"width:48px;height:48px;border-radius:24px;border:1px solid var(--ol);background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">data_object</span></button>")
                .append("<button type=\"button\" id=\"gr-csv\" title=\"Export CSV\" aria-label=\"Export CSV\" style=\"width:48px;height:48px;border-radius:24px;border:1px solid var(--ol);background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">table_view</span></button>")
                .append("</div>")
                .append("<div id=\"gr-empty\" style=\"display:none;padding:56px 24px;flex-direction:column;align-items:center;text-align:center;gap:12px;background:var(--scl);border-radius:32px;color:var(--onv)\"><span class=\"material-symbols-rounded\" style=\"font-size:40px\">monitoring</span><div style=\"font-size:16px;font-weight:600;color:var(--on)\">No samples in this range yet</div><div>Dash records a sample every 10 seconds and draws the charts as telemetry arrives.</div></div>")
                .append("<div id=\"gr-body\" style=\"display:flex;flex-direction:column;gap:12px\">")
                .append(story(s))
                .append("<div id=\"gr-grid\" class=\"gr-grid\">")
                .append(chart("tps", "TPS", s == null ? 20 : Math.min(20, s.tps), 1, ""))
                .append(chart("mspt", "MSPT", s == null ? 0 : s.mspt, 1, " ms"))
                .append(chart("ram", "RAM", s == null ? 0 : s.ramUsed, 0, " MB"))
                .append(chart("cpu", "CPU", s == null ? 0 : Math.round(s.cpuUsage), 0, "%"))
                .append("</div><p id=\"gr-note\" class=\"gr-note\" style=\"margin:0 8px\" hidden></p></div>")
                .append("<div id=\"gr-spoken\" class=\"gr-sr\" role=\"status\" aria-live=\"polite\"></div>")
                .append("<script type=\"application/json\" id=\"gr-data\">").append(json.replace("<", "\\u003c")).append("</script></div>")
                .append("<script>").append(JS).append("</script>");
        return html.toString();
    }

    private static String story(StatsCollector.StatsSample s) {
        return "<article class=\"gr-card gr-story\" data-chart=\"players\" data-tone=\"ok\"><div class=\"gr-head\">"
                + "<div class=\"gr-badge\" aria-hidden=\"true\" style=\"flex:none\"><svg viewBox=\"0 0 100 100\"><use href=\"#m3s0\"></use></svg><span class=\"material-symbols-rounded\">check_circle</span></div>"
                + "<div><h2 class=\"gr-title\"></h2><p class=\"gr-say\" data-say></p></div>"
                + "<div class=\"gr-now\" style=\"flex:none\"><small>Players online</small><span class=\"gr-n\"><m3-count data-num value=\"" + (s == null ? 0 : Math.max(0, s.players)) + "\" decimals=\"0\"></m3-count></span></div></div>"
                + plot() + "<div class=\"gr-lane\"></div>" + axis()
                + "<div class=\"gr-facts\"></div><div class=\"gr-foot\"></div>"
                + "<details class=\"gr-log\"><summary><span class=\"material-symbols-rounded\" aria-hidden=\"true\">expand_more</span><span>What happened</span><span data-n></span></summary><ol></ol></details></article>";
    }

    private static String plot() {
        return "<div class=\"gr-plot\" tabindex=\"0\" role=\"img\"></div>";
    }

    private static String axis() {
        return "<div class=\"gr-axis\" aria-hidden=\"true\"></div>";
    }

    private static String chart(String key, String title, double num, int dec, String unit) {
        return "<article class=\"gr-card\" data-chart=\"" + key + "\"><div class=\"gr-head\"><div><h2 class=\"gr-t\">" + title + "</h2><p class=\"gr-say\" data-say></p></div>"
                + "<span class=\"gr-n\"><m3-count data-num value=\"" + String.format(Locale.ROOT, "%.3f", num) + "\" decimals=\"" + dec + "\"></m3-count>"
                + (unit.isEmpty() ? "" : "<small>" + unit.trim() + "</small>") + "</span></div>"
                + plot() + axis() + "<div class=\"gr-facts\"></div></article>";
    }

    private static String resource(String name) {
        try (InputStream in = GraphsPage.class.getClassLoader().getResourceAsStream(name)) {
            return in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            return "";
        }
    }
}
