package dash.lag;

import dash.mcp.McpJson;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The result of one lag diagnosis: a headline, the ranked suspects with a plain explanation and a recommended action
 * each, and the facts behind them. Nothing in it is ever executed automatically. JSON round trip for the history file
 * and the API (platform free).
 */
public record LagDiagnosis(String id, long time, String trigger, String severity, String headline, double tps, double mspt, boolean sparkUsed,
        String sparkNote, List<Suspect> suspects, List<String> facts) {

    public static final String OK = "ok";
    public static final String WARN = "warn";
    public static final String CRITICAL = "critical";

    public LagDiagnosis {
        id = id == null ? "" : id;
        trigger = trigger == null ? "manual" : trigger;
        severity = severity == null ? OK : severity;
        headline = headline == null ? "" : headline;
        sparkNote = sparkNote == null ? "" : sparkNote;
        suspects = suspects == null ? List.of() : List.copyOf(suspects);
        facts = facts == null ? List.of() : List.copyOf(facts);
    }

    /**
     * One suspect. {@code impact} (0-100) = how much of the tick time or how much load it explains; {@code confidence} (0-100) =
     * how sure the evidence makes us; the rank is their product. {@code kind}: plugin, entities, chunks, redstone, lighting, network,
     * block-entities, memory, tasks, listeners, server.
     */
    public record Suspect(String kind, String name, int impact, int confidence, String title, String explanation, String recommendation,
            List<String> evidence) {
        public Suspect {
            kind = kind == null ? "server" : kind;
            name = name == null ? "" : name;
            title = title == null ? "" : title;
            explanation = explanation == null ? "" : explanation;
            recommendation = recommendation == null ? "" : recommendation;
            evidence = evidence == null ? List.of() : List.copyOf(evidence);
        }

        public int score() {
            return impact * confidence / 100;
        }
    }

    // ------------------------------------------------------------------ JSON

    public Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("time", time);
        out.put("trigger", trigger);
        out.put("severity", severity);
        out.put("headline", headline);
        out.put("tps", round(tps));
        out.put("mspt", round(mspt));
        out.put("sparkUsed", sparkUsed);
        out.put("sparkNote", sparkNote);
        List<Object> list = new ArrayList<>();
        for (Suspect s : suspects) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", s.kind());
            m.put("name", s.name());
            m.put("impact", (long) s.impact());
            m.put("confidence", (long) s.confidence());
            m.put("score", (long) s.score());
            m.put("title", s.title());
            m.put("explanation", s.explanation());
            m.put("recommendation", s.recommendation());
            m.put("evidence", new ArrayList<Object>(s.evidence()));
            list.add(m);
        }
        out.put("suspects", list);
        out.put("facts", new ArrayList<Object>(facts));
        return out;
    }

    public String toJson() {
        return McpJson.write(toMap());
    }

    /** Reads a stored diagnosis; null when the map is not one (a damaged history entry is dropped, never guessed). */
    public static LagDiagnosis fromMap(Map<String, Object> m) {
        try {
            String id = str(m.get("id"));
            if (id.isEmpty()) {
                return null;
            }
            List<Suspect> suspects = new ArrayList<>();
            for (Object o : arr(m.get("suspects"))) {
                Map<String, Object> s = McpJson.asObject(o);
                if (s == null) {
                    continue;
                }
                List<String> evidence = new ArrayList<>();
                for (Object e : arr(s.get("evidence"))) {
                    evidence.add(str(e));
                }
                suspects.add(new Suspect(str(s.get("kind")), str(s.get("name")), (int) num(s.get("impact")), (int) num(s.get("confidence")),
                        str(s.get("title")), str(s.get("explanation")), str(s.get("recommendation")), evidence));
            }
            List<String> facts = new ArrayList<>();
            for (Object f : arr(m.get("facts"))) {
                facts.add(str(f));
            }
            return new LagDiagnosis(id, (long) num(m.get("time")), str(m.get("trigger")), str(m.get("severity")), str(m.get("headline")), num(m.get("tps")),
                    num(m.get("mspt")), Boolean.TRUE.equals(m.get("sparkUsed")), str(m.get("sparkNote")), suspects, facts);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static List<Object> arr(Object o) {
        List<Object> list = McpJson.asArray(o);
        return list == null ? List.of() : list;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0;
    }

    private static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
