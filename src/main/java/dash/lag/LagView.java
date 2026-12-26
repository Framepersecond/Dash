package dash.lag;

import dash.ops.OpsUi;
import dash.web.M3;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Markup of the lag detective page: a hero that shows the verdict and the numbers, the suspects as report cards with
 * their evidence, the history as a timeline and the settings in groups. Routes and field names are unchanged.
 */
final class LagView {
    private static final String PAGE = LagDetectiveModule.PAGE;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC);

    private LagView() {
    }

    record Model(LagDetective.Progress progress, boolean spark, LagDiagnosis shown, boolean older, boolean entityLinks, List<LagDiagnosis> history,
            LagDetective.Settings settings, boolean admin, boolean write, long now) {
    }

    private static String tone(LagDiagnosis d) {
        return LagDiagnosis.CRITICAL.equals(d.severity()) ? "err" : LagDiagnosis.WARN.equals(d.severity()) ? "warn" : "ok";
    }

    static String body(Model m) {
        StringBuilder main = new StringBuilder();
        if (m.shown() != null) {
            main.append(diagnosis(m));
        } else {
            main.append(OpsUi.card("search", "Diagnosis", null, OpsUi.empty("troubleshoot", "No diagnosis yet",
                    m.write() ? "Press the button above while the server lags." : "Somebody with the right to run it can start one.", null)));
        }
        StringBuilder side = new StringBuilder();
        side.append(history(m));
        side.append(settings(m));
        return hero(m) + "<div class=\"ops-cols\"><div class=\"ops-main\">" + main + "</div><div class=\"ops-side\">" + side + "</div></div>"
                + (m.progress() != null ? "<span data-lag-running hidden></span>" : "");
    }

    // ------------------------------------------------------------------ hero

    private static String hero(Model m) {
        LagDiagnosis d = m.shown();
        String sparkChip = m.spark() ? OpsUi.hchip("bolt", "spark available") : OpsUi.hchip("bolt", "no spark");
        String run;
        if (m.progress() != null) {
            run = "";
        } else if (m.write()) {
            run = "<form action=\"" + PAGE + "/run\" method=\"post\" style=\"margin:0\">" + M3.button("filled", "troubleshoot", "Why is it lagging now?", null) + "</form>";
        } else {
            run = "";
        }
        run += M3.linkButton("outline", "psychology", "Open Intelligence", "/intelligence", null);
        String intro = "Collects evidence while the server lags: TPS and MSPT history, loaded chunks and entities, the most crowded chunks"
                + (m.spark() ? dash.web.Words.pick(", and a short spark profile that shows which plugin uses the tick time", ", and a short spark profile that shows which mod uses the tick time") : dash.web.Words.pick(". spark is not installed here, so there is no exact plugin attribution", ". spark is not installed here, so there is no exact mod attribution"))
                + ". It ranks the suspects and tells you what to do. It never changes anything by itself.";
        if (m.progress() != null) {
            LagDetective.Progress p = m.progress();
            String sub = M3.esc(p.step()) + " &middot; started " + M3.esc(STAMP.format(Instant.ofEpochMilli(p.startedAt()))) + "<div class=\"ops-wave\" style=\"margin-top:14px;max-width:420px\"></div>";
            return OpsUi.hero("primary", 14, sparkChip + OpsUi.hchip("hourglass_top", "Running"), "hourglass_top", "Lag detective", "Diagnosis running", sub, "", run);
        }
        if (d == null) {
            return OpsUi.hero("tertiary", 14, sparkChip, "troubleshoot", "Lag detective", "No diagnosis yet", intro, "", run);
        }
        String title = LagDiagnosis.CRITICAL.equals(d.severity()) ? "Server is lagging" : LagDiagnosis.WARN.equals(d.severity()) ? "Some slowdown" : "Running smoothly";
        boolean old = m.now() - d.time() > 6L * 3_600_000L;
        if (old) {
            title = "Diagnosis from " + OpsUi.ago(d.time(), m.now());
        }
        String aside = "<div class=\"lg-gauge\"><div><b>" + String.format(Locale.ROOT, "%.1f", d.tps()) + "</b><span>TPS</span></div><div><b>" + String.format(Locale.ROOT, "%.0f", d.mspt()) + "</b><span>ms/tick</span></div></div>";
        String facts = OpsUi.fact("Suspects", String.valueOf(d.suspects().size())) + OpsUi.fact("Taken", OpsUi.ago(d.time(), m.now()))
                + OpsUi.fact("Started by", M3.esc(d.trigger())) + OpsUi.fact("Method", d.sparkUsed() ? "spark profile" : "heuristics");
        return OpsUi.hero(old ? "neutral" : tone(d), 14, (old ? OpsUi.hchip("history_toggle_off", "Outdated, not the state now") : "") + sparkChip + OpsUi.hchip(m.older() ? "history" : "schedule", m.older() ? "Earlier diagnosis" : "Latest"), LagDiagnosis.OK.equals(d.severity()) ? "task_alt" : "speed",
                "Lag detective", title, M3.esc(d.headline()), facts, run, old ? null : aside);
    }

    // ------------------------------------------------------------------ diagnosis

    private static String diagnosis(Model m) {
        LagDiagnosis d = m.shown();
        StringBuilder b = new StringBuilder();
        b.append("<div class=\"ops-note\">").append(M3.esc(STAMP.format(Instant.ofEpochMilli(d.time())))).append(" &middot; started by ").append(M3.esc(d.trigger()))
                .append(d.sparkUsed() ? " &middot; measured with spark" : " &middot; without a spark profile").append("</div>");
        if (d.suspects().isEmpty()) {
            b.append(OpsUi.empty("check_circle", "Nothing stands out", dash.web.Words.pick("No plugin, entity crowd, chunk count or memory use looks like a problem.", "No mod, entity crowd, chunk count or memory use looks like a problem."), null));
        }
        int rank = 0;
        for (LagDiagnosis.Suspect s : d.suspects()) {
            rank++;
            String it = s.impact() >= 40 ? "err" : s.impact() >= 15 ? "warn" : null;
            StringBuilder c = new StringBuilder("<article class=\"lg-card").append(it == null ? "" : " " + it).append("\">");
            c.append("<div class=\"lg-card-h\"><span class=\"lg-rank\">").append(rank).append("</span><div class=\"lg-card-t\"><h3>").append(M3.esc(s.title())).append("</h3>")
                    .append(M3.chip(LagDetectiveModule.kindLabel(s.kind()), "info")).append("</div></div>");
            c.append("<div class=\"lg-meters\"><div class=\"ops-meter\"><span>Impact</span>").append(OpsUi.bar(s.impact(), it, false)).append("<b>").append(s.impact()).append("</b></div>")
                    .append("<div class=\"ops-meter\"><span>Confidence</span>").append(OpsUi.bar(s.confidence(), s.confidence() >= 70 ? "ok" : null, false)).append("<b>").append(s.confidence()).append("</b></div></div>");
            c.append("<span class=\"lg-hidden\">Impact ").append(s.impact()).append(" &middot; Confidence ").append(s.confidence()).append("</span>");
            c.append("<p class=\"lg-expl\">").append(M3.esc(s.explanation())).append("</p>");
            if (!s.evidence().isEmpty()) {
                c.append("<div class=\"lg-ev\"><div class=\"lg-ev-t\">Evidence</div>");
                for (String line : s.evidence()) {
                    c.append("<div class=\"lg-ev-l\">").append(M3.esc(line)).append("</div>");
                }
                c.append("</div>");
            }
            c.append("<div class=\"lg-rec\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">lightbulb</span><div><b>Recommended action:</b> ").append(M3.esc(s.recommendation())).append("</div></div>");
            if (m.entityLinks() && "entities".equals(s.kind())) {
                c.append("<div>").append(M3.linkButton("outline", "pets", "Show these entities", LagDetectiveModule.entityLink(s.name()), null)).append("</div>");
            }
            b.append(c.append("</article>"));
        }
        StringBuilder facts = new StringBuilder("<div class=\"lg-facts\">");
        for (String fact : d.facts()) {
            facts.append("<div>").append(M3.esc(fact)).append("</div>");
        }
        facts.append("</div>");
        b.append(OpsUi.details("fact_check", "Facts behind it", d.facts().size() + " measurements", false, facts.toString()));
        String label = LagDiagnosis.CRITICAL.equals(d.severity()) ? "Server is lagging" : LagDiagnosis.WARN.equals(d.severity()) ? "Some slowdown" : "Running smoothly";
        return OpsUi.card("search", m.older() ? "Earlier diagnosis" : "Latest diagnosis", M3.chip(label, tone(d)), b.toString());
    }

    // ------------------------------------------------------------------ history, settings

    private static String history(Model m) {
        StringBuilder b = new StringBuilder();
        String selected = m.shown() == null ? "" : m.shown().id();
        if (m.history().isEmpty()) {
            b.append(OpsUi.empty("history", "No history yet", null, null));
        } else {
            b.append("<ol class=\"lg-tl\">");
        }
        for (LagDiagnosis d : m.history()) {
            String head = d.headline().length() > 120 ? d.headline().substring(0, 120) + "..." : d.headline();
            b.append("<li class=\"").append(d.id().equals(selected) ? "sel" : "").append("\"><a href=\"").append(PAGE).append("?id=").append(M3.esc(d.id())).append("\" data-m3-soft><i class=\"lg-dot ").append(tone(d)).append("\"></i><div><div class=\"lg-tl-t\">")
                    .append(M3.esc(STAMP.format(Instant.ofEpochMilli(d.time())))).append(" &middot; ").append(M3.esc(d.trigger())).append("</div><div class=\"lg-tl-s\">").append(M3.esc(head)).append("</div><div class=\"lg-tl-c\">")
                    .append(M3.chip(d.sparkUsed() ? "spark" : "heuristic", d.sparkUsed() ? "ok" : "neutral")).append(M3.chip(d.severity(), tone(d))).append("</div></div></a></li>");
        }
        if (!m.history().isEmpty()) {
            b.append("</ol>");
        }
        return OpsUi.card("history", "Last diagnoses", M3.chip(m.history().size() + " of " + LagDetective.HISTORY, "neutral"), b.toString());
    }

    private static String settings(Model m) {
        LagDetective.Settings s = m.settings();
        boolean admin = m.admin();
        String dis = admin ? "" : " disabled";
        StringBuilder f = new StringBuilder();
        if (!admin) {
            f.append("<div class=\"ops-sub\">Only the main admin can change these settings.</div>");
        }
        f.append("<form action=\"").append(PAGE).append("/settings\" method=\"post\" class=\"ops-form\">");
        f.append(OpsUi.details("auto_mode", "Automatic diagnosis", s.auto() ? "On: TPS below " + (int) s.tpsBelow() : "Off", false,
                OpsUi.check("auto", s.auto(), !admin, "Start a diagnosis by itself when the server stays slow", null)
                        + OpsUi.field("TPS below", "<input name=\"tps\" inputmode=\"numeric\" value=\"" + (int) s.tpsBelow() + "\"" + dis + ">")
                        + OpsUi.field("MSPT above (milliseconds per tick)", "<input name=\"mspt\" inputmode=\"numeric\" value=\"" + (int) s.msptAbove() + "\"" + dis + ">")
                        + OpsUi.field("Checks in a row (ten seconds apart)", "<input name=\"samples\" inputmode=\"numeric\" value=\"" + s.samples() + "\"" + dis + ">")
                        + OpsUi.field("Wait at least this many minutes between automatic diagnoses", "<input name=\"cooldown\" inputmode=\"numeric\" value=\"" + s.cooldownMinutes() + "\"" + dis + ">")));
        f.append(OpsUi.details("bolt", "Profile", s.useSpark() ? s.profileSeconds() + " s with spark" : "Without spark", false,
                OpsUi.check("spark", s.useSpark(), !admin, "Take a spark profile (when spark is available)", null)
                        + OpsUi.field("Profile length (seconds)", "<input name=\"seconds\" inputmode=\"numeric\" value=\"" + s.profileSeconds() + "\"" + dis + ">")));
        if (admin) {
            f.append("<div>").append(M3.button("filled", "save", "Save settings", null)).append("</div>");
        }
        f.append("</form>");
        return OpsUi.card("tune", "Settings", null, f.toString());
    }

    static List<String> texts() {
        return List.of("Lag detective", "Diagnosis running", "Outdated, not the state now", "task running", "tasks running", "No diagnosis yet", "spark available", "no spark", "Running", "Earlier diagnosis", "Latest", "Suspects", "Taken", "Started by",
                "Method", "spark profile", "heuristics", "Evidence", "Impact", "Confidence", "Nothing stands out", "Facts behind it", "measurements", "Automatic diagnosis", "Profile",
                "Without spark", "No history yet", "Show these entities", "Open Intelligence", "Why is it lagging now?", "Diagnosis", "Latest diagnosis", "Last diagnoses",
                "Press the button above while the server lags.", "Somebody with the right to run it can start one.", "Server is lagging", "Some slowdown", "Running smoothly",
                "Collects evidence while the server lags: TPS and MSPT history, loaded chunks and entities, the most crowded chunks, and a short spark profile that shows which " + dash.web.Words.pick("plugin", "mod") + " uses the tick time. It ranks the suspects and tells you what to do. It never changes anything by itself.",
                "Collects evidence while the server lags: TPS and MSPT history, loaded chunks and entities, the most crowded chunks. spark is not installed here, so there is no exact " + dash.web.Words.pick("plugin", "mod") + " attribution. It ranks the suspects and tells you what to do. It never changes anything by itself.",
                "ms/tick", "TPS", "warn", "critical", "ok", "heuristic", "spark");
    }
}
