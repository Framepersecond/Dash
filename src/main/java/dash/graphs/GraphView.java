package dash.graphs;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Turns the recorded history into what the graphs page draws: evenly spaced columns (a column without data is null and stays a
 * gap), the times with lag and what was going on then, the usual level at that hour and a few facts per value. Platform free;
 * the page writes the sentences, so times appear in the reader's own time zone and language.
 */
public final class GraphView {
    /** Column widths in seconds; the chosen one gives at most {@link #MAX_COLUMNS} columns. */
    private static final int[] STEPS = {10, 20, 30, 60, 120, 180, 300, 600, 900, 1800, 3600, 7200};
    static final int MAX_COLUMNS = 170;
    /** The usual level needs this many different days with data at that hour. */
    static final int USUAL_DAYS = 3;
    /** Lag that ended less than this ago belongs to the same episode. */
    private static final long EPISODE_GAP = 3 * 60_000L;
    /** A single slow sample is a hiccup, not an episode. */
    private static final int EPISODE_MIN_SECONDS = 20;
    /** Every server is slow while it starts. */
    private static final long WARM_UP = 3 * 60_000L;
    private static final int MAX_EPISODES = 60;
    private static final long HOUR = GraphHistory.HOUR;
    private static final long DAY = GraphHistory.DAY;

    /** One stretch of lag. {@code cause} is empty when nothing else stands out. */
    public record Episode(long from, long to, long seconds, long worstAt, double tps, double mspt, int players, String cause) {
    }

    /** How the tick time follows the player count: {@code ms = idle + perPlayer * players}. */
    public record Load(double idle, double perPlayer, int maxPlayers) {
        /** Players at which a tick would take 50 ms, or -1 when that is too far from anything ever seen here. */
        public int room() {
            double at = (GraphPoint.LAG_MSPT - idle) / perPlayer;
            return at > 0 && at <= maxPlayers * 2.5 ? (int) at : -1;
        }
    }

    private GraphView() {
    }

    public static long rangeMillis(String range) {
        return switch (range == null ? "" : range) {
            case "7d" -> 7 * DAY;
            case "24h" -> DAY;
            case "6h" -> 6 * HOUR;
            default -> HOUR;
        };
    }

    public static JsonObject build(List<GraphPoint> all, List<GraphEvents.Event> events, String range, long now) {
        long span = rangeMillis(range);
        long wanted = now - span;
        long first = all.isEmpty() ? now : all.get(0).start();
        // a young server: do not draw a week with one busy pixel at the end
        long shown = Math.max(Math.min(span, 10 * 60_000L), Math.min(span, now - first));
        int step = step(shown);
        long stepMs = step * 1000L;
        long to = Math.floorDiv(now + stepMs - 1, stepMs) * stepMs;
        int n = (int) Math.max(2, Math.ceil(shown / (double) stepMs));
        long from = to - n * stepMs;

        List<GraphPoint> in = new ArrayList<>();
        for (GraphPoint p : all) {
            if (p.timestamp > from) in.add(p);
        }
        JsonObject o = new JsonObject();
        o.addProperty("range", range);
        o.addProperty("now", now);
        o.addProperty("from", from);
        o.addProperty("step", step);
        o.addProperty("count", n);
        o.addProperty("samples", in.size());
        o.addProperty("complete", first <= wanted + Math.max(stepMs, span / 50));
        o.add("cols", columns(in, from, stepMs, n));
        List<Episode> lag = episodes(in, events);
        o.add("lag", lagJson(lag));
        o.add("events", eventsJson(events, from));
        o.add("stats", stats(in));
        usual(o, all, "7d".equals(range) ? Long.MAX_VALUE : from, from, stepMs, n);
        hours(o, all);
        Load load = load(all);
        if (load != null) {
            JsonObject l = new JsonObject();
            l.addProperty("idle", round(load.idle, 1));
            l.addProperty("perPlayer", round(load.perPlayer, 2));
            if (load.room() > 0) l.addProperty("room", load.room());
            o.add("load", l);
        }
        return o;
    }

    static int step(long shownMs) {
        for (int s : STEPS) {
            if (shownMs / (s * 1000L) <= MAX_COLUMNS) return s;
        }
        return STEPS[STEPS.length - 1];
    }

    // ------------------------------------------------------------------ columns

    private static final class Column {
        double sec, tps, mspt, cpu, own, ownSec, players, playerSec;
        double tpsLo = Double.MAX_VALUE, msptHi = -1, cpuHi = -1;
        long ram = -1, gc = -1, ramMax = -1;
        int most = -1, chunks = -1;

        void add(GraphPoint p, double seconds) {
            sec += seconds;
            tps += p.tpsAvg * seconds;
            mspt += p.msptAvg * seconds;
            cpu += p.cpuAvg * seconds;
            tpsLo = Math.min(tpsLo, p.tps);
            msptHi = Math.max(msptHi, Math.max(p.mspt, p.msptP95));
            cpuHi = Math.max(cpuHi, p.cpuUsage);
            ram = Math.max(ram, p.ramUsed);
            ramMax = p.ramMax;
            if (p.ramAfterGc >= 0) gc = p.ramAfterGc;
            if (p.cpuOwn >= 0) {
                own += p.cpuOwn * seconds;
                ownSec += seconds;
            }
            if (p.players >= 0) {
                players += p.playersAvg * seconds;
                playerSec += seconds;
                most = Math.max(most, p.players);
            }
            if (p.chunks() > 0) chunks = p.chunks();
        }
    }

    private static JsonObject columns(List<GraphPoint> in, long from, long stepMs, int n) {
        Column[] cols = new Column[n];
        for (GraphPoint p : in) {
            long a = Math.max(from, p.start());
            int i = (int) ((a - from) / stepMs);
            int last = (int) Math.min(n - 1L, (p.timestamp - 1 - from) / stepMs);
            for (int c = Math.max(0, i); c <= last; c++) {
                long lo = Math.max(a, from + c * stepMs);
                long hi = Math.min(p.timestamp, from + (c + 1) * stepMs);
                // a sliver of a sample is not enough to say that the server was up in that column
                if (hi - lo < Math.min(1000, stepMs / 20)) continue;
                if (cols[c] == null) cols[c] = new Column();
                cols[c].add(p, (hi - lo) / 1000.0);
            }
        }
        String[] keys = {"tps", "tpsLo", "mspt", "msptHi", "players", "ram", "ramGc", "ramMax", "cpu", "cpuHi", "cpuOwn", "chunks"};
        Map<String, JsonArray> out = new HashMap<>();
        JsonObject o = new JsonObject();
        for (String k : keys) {
            JsonArray a = new JsonArray();
            out.put(k, a);
            o.add(k, a);
        }
        for (Column c : cols) {
            boolean no = c == null;
            put(out.get("tps"), no ? -1 : c.tps / c.sec, 2);
            put(out.get("tpsLo"), no ? -1 : c.tpsLo, 2);
            put(out.get("mspt"), no ? -1 : c.mspt / c.sec, 2);
            put(out.get("msptHi"), no ? -1 : c.msptHi, 1);
            put(out.get("players"), no ? -1 : c.most, 0);
            put(out.get("ram"), no ? -1 : c.ram, 0);
            put(out.get("ramGc"), no ? -1 : c.gc, 0);
            put(out.get("ramMax"), no ? -1 : c.ramMax, 0);
            put(out.get("cpu"), no ? -1 : c.cpu / c.sec, 1);
            put(out.get("cpuHi"), no ? -1 : c.cpuHi, 1);
            put(out.get("cpuOwn"), no || c.ownSec == 0 ? -1 : c.own / c.ownSec, 1);
            put(out.get("chunks"), no ? -1 : c.chunks, 0);
        }
        return o;
    }

    private static void put(JsonArray a, double v, int decimals) {
        if (v < 0 || Double.isNaN(v) || Double.isInfinite(v)) a.add(JsonNull.INSTANCE);
        else if (decimals == 0) a.add(Math.round(v));
        else a.add(round(v, decimals));
    }

    private static double round(double v, int decimals) {
        double f = Math.pow(10, decimals);
        return Math.round(v * f) / f;
    }

    // ------------------------------------------------------------------ lag

    /** Stretches of lag, oldest first. */
    static List<Episode> episodes(List<GraphPoint> in, List<GraphEvents.Event> events) {
        List<Episode> out = new ArrayList<>();
        int calmMost = busiestWithoutLag(in);
        double typical = typicalPlayers(in);
        int i = 0;
        while (i < in.size()) {
            if (in.get(i).lagSeconds == 0) {
                i++;
                continue;
            }
            int last = i;
            long sec = 0;
            GraphPoint worst = in.get(i);
            int j = i;
            for (; j < in.size(); j++) {
                GraphPoint p = in.get(j);
                if (p.lagSeconds == 0) {
                    if (p.timestamp - in.get(last).timestamp > EPISODE_GAP) break;
                    continue;
                }
                if (p.start() - in.get(last).timestamp > EPISODE_GAP) break;
                last = j;
                sec += p.lagSeconds;
                if (worse(p, worst)) worst = p;
            }
            GraphPoint a = in.get(i);
            GraphPoint z = in.get(last);
            if (sec >= EPISODE_MIN_SECONDS) {
                long from = Math.max(a.start(), a.timestamp - a.seconds * 1000L);
                out.add(new Episode(from, z.timestamp, sec, worst.timestamp, worst.tps, worst.mspt, worst.players,
                        cause(from, z.timestamp, worst, typical, calmMost, events)));
            }
            i = Math.max(j, last + 1);
        }
        return out.size() <= MAX_EPISODES ? out : out.subList(out.size() - MAX_EPISODES, out.size());
    }

    private static boolean worse(GraphPoint a, GraphPoint b) {
        return Math.abs(a.tps - b.tps) > 0.05 ? a.tps < b.tps : a.mspt > b.mspt;
    }

    /** One thing that stood out while it lagged; only what was recorded, never a guess about what is to blame. */
    private static String cause(long from, long to, GraphPoint worst, double typical, int calmMost, List<GraphEvents.Event> events) {
        String near = "";
        for (GraphEvents.Event e : events) {
            switch (e.kind()) {
                case START, RESTART, CRASH, RELOAD -> {
                    if (from >= e.at() - 60_000L && from <= e.at() + WARM_UP) return "start";
                }
                // the time of a backup is the time it was finished
                case BACKUP -> {
                    if (e.at() >= from && e.at() <= to + 5 * 60_000L) near = "backup";
                }
                case PLUGIN, SETTING -> {
                    if (near.isEmpty() && from >= e.at() && from <= e.at() + 15 * 60_000L) near = "change";
                }
                default -> {
                }
            }
        }
        if (!near.isEmpty()) return near;
        if (worst.ramAfterGc > 0 && worst.ramMax > 0 && worst.ramAfterGc > worst.ramMax * 0.85) return "memory";
        if (worst.cpuUsage >= 90 && worst.cpuOwn >= 0 && worst.cpuOwn < worst.cpuUsage / 2) return "machine";
        if (worst.players >= 0 && calmMost >= worst.players + 3 && calmMost >= worst.players * 1.25) return "other";
        if (worst.players >= 5 && worst.players >= typical * 1.5) return "players";
        return "";
    }

    /** The highest player count that was online for a while (at least five minutes altogether) without any lag. */
    private static int busiestWithoutLag(List<GraphPoint> in) {
        TreeMap<Integer, Integer> seconds = new TreeMap<>(java.util.Comparator.reverseOrder());
        for (GraphPoint p : in) {
            if (p.lagSeconds == 0 && p.players >= 0) seconds.merge((int) Math.floor(p.playersAvg), p.seconds, Integer::sum);
        }
        int sum = 0;
        for (Map.Entry<Integer, Integer> e : seconds.entrySet()) {
            sum += e.getValue();
            if (sum >= 300) return e.getKey();
        }
        return -1;
    }

    private static double typicalPlayers(List<GraphPoint> in) {
        double sum = 0, sec = 0;
        for (GraphPoint p : in) {
            if (p.players >= 0) {
                sum += p.playersAvg * p.seconds;
                sec += p.seconds;
            }
        }
        return sec == 0 ? 0 : sum / sec;
    }

    private static JsonArray lagJson(List<Episode> lag) {
        JsonArray arr = new JsonArray();
        for (Episode e : lag) {
            JsonObject o = new JsonObject();
            o.addProperty("from", e.from);
            o.addProperty("to", e.to);
            o.addProperty("sec", e.seconds);
            o.addProperty("at", e.worstAt);
            o.addProperty("tps", round(e.tps, 1));
            o.addProperty("mspt", round(e.mspt, 1));
            if (e.players >= 0) o.addProperty("players", e.players);
            if (!e.cause.isEmpty()) o.addProperty("cause", e.cause);
            arr.add(o);
        }
        return arr;
    }

    private static JsonArray eventsJson(List<GraphEvents.Event> events, long from) {
        JsonArray arr = new JsonArray();
        for (GraphEvents.Event e : events) {
            if (e.at() < from) continue;
            JsonObject o = new JsonObject();
            o.addProperty("t", e.at());
            o.addProperty("kind", e.kind().id());
            if (!e.detail().isEmpty()) o.addProperty("name", e.detail());
            if (e.seconds() > 0) o.addProperty("sec", e.seconds());
            if (e.count() > 1) o.addProperty("count", e.count());
            arr.add(o);
        }
        return arr;
    }

    // ------------------------------------------------------------------ facts

    private static JsonObject stats(List<GraphPoint> in) {
        JsonObject o = new JsonObject();
        if (in.isEmpty()) return o;
        GraphPoint tps = in.get(0), mspt = tps, ram = tps, cpu = tps, most = tps, gc = null, ticks = null;
        double sec = 0, own = 0, ownSec = 0;
        for (GraphPoint p : in) {
            sec += p.seconds;
            if (p.tps < tps.tps) tps = p;
            if (p.mspt > mspt.mspt) mspt = p;
            if (p.ramUsed > ram.ramUsed) ram = p;
            if (p.cpuUsage > cpu.cpuUsage) cpu = p;
            if (p.players > most.players) most = p;
            if (p.ramAfterGc >= 0) gc = p;
            if (p.msptP95 >= 0 && (ticks == null || p.msptP95 > ticks.msptP95)) ticks = p;
            if (p.cpuOwn >= 0) {
                own += p.cpuOwn * p.seconds;
                ownSec += p.seconds;
            }
        }
        stat(o, "tps", median(in, p -> p.tpsAvg), tps.tps, tps.timestamp, 1);
        stat(o, "mspt", median(in, p -> p.msptAvg), mspt.mspt, mspt.timestamp, 1);
        if (ticks != null) {
            o.getAsJsonObject("mspt").addProperty("slow", round(ticks.msptP95, 1));
            o.getAsJsonObject("mspt").addProperty("slowAt", ticks.timestamp);
        }
        stat(o, "ram", median(in, p -> p.ramUsed), ram.ramUsed, ram.timestamp, 0);
        JsonObject r = o.getAsJsonObject("ram");
        GraphPoint last = in.get(in.size() - 1);
        r.addProperty("max", last.ramMax);
        if (gc != null) r.addProperty("afterGc", gc.ramAfterGc);
        stat(o, "cpu", median(in, p -> p.cpuAvg), cpu.cpuUsage, cpu.timestamp, 0);
        if (ownSec > 0) o.getAsJsonObject("cpu").addProperty("own", round(own / ownSec, 1));
        if (cpu.cpuOwn >= 0) o.getAsJsonObject("cpu").addProperty("ownAtPeak", round(cpu.cpuOwn, 1));
        if (most.players >= 0) stat(o, "players", median(in, p -> p.players < 0 ? Double.NaN : p.playersAvg), most.players, most.timestamp, 0);
        o.addProperty("seconds", Math.round(sec));
        return o;
    }

    private static void stat(JsonObject o, String key, double typical, double worst, long at, int decimals) {
        JsonObject s = new JsonObject();
        s.addProperty("typical", round(typical, decimals));
        s.addProperty("worst", round(worst, decimals));
        s.addProperty("at", at);
        o.add(key, s);
    }

    /** Time-weighted median: half of the time the value was below it. NaN values do not count. */
    static double median(List<GraphPoint> in, java.util.function.ToDoubleFunction<GraphPoint> f) {
        double[][] v = new double[in.size()][];
        int n = 0;
        double total = 0;
        for (GraphPoint p : in) {
            double x = f.applyAsDouble(p);
            if (Double.isNaN(x)) continue;
            v[n++] = new double[]{x, p.seconds};
            total += p.seconds;
        }
        if (n == 0) return 0;
        v = Arrays.copyOf(v, n);
        Arrays.sort(v, java.util.Comparator.comparingDouble(a -> a[0]));
        double seen = 0;
        for (double[] a : v) {
            seen += a[1];
            if (seen >= total / 2) return a[0];
        }
        return v[n - 1][0];
    }

    // ------------------------------------------------------------------ the usual level at this hour

    /** Average per hour of the day, one map per day. Hours are UTC hours: the page shows them in the reader's time zone. */
    private static List<TreeMap<Long, double[]>> byHour(List<GraphPoint> all, long before, java.util.function.ToDoubleFunction<GraphPoint> f) {
        List<TreeMap<Long, double[]>> hours = new ArrayList<>();
        for (int h = 0; h < 24; h++) hours.add(new TreeMap<>());
        for (GraphPoint p : all) {
            double v = f.applyAsDouble(p);
            if (Double.isNaN(v) || p.timestamp > before) continue;
            long hour = Math.floorDiv(p.timestamp - 1, HOUR);
            double[] a = hours.get((int) Math.floorMod(hour, 24L)).computeIfAbsent(Math.floorDiv(hour, 24L), k -> new double[2]);
            a[0] += v * p.seconds;
            a[1] += p.seconds;
        }
        // a few minutes do not speak for an hour
        for (TreeMap<Long, double[]> h : hours) h.values().removeIf(a -> a[1] < 900);
        return hours;
    }

    /** Median over the days, or NaN for an hour with fewer than {@code minDays} days. */
    private static double[] usualByHour(List<TreeMap<Long, double[]>> hours, int minDays) {
        double[] out = new double[24];
        for (int h = 0; h < 24; h++) {
            double[] v = hours.get(h).values().stream().mapToDouble(a -> a[0] / a[1]).sorted().toArray();
            out[h] = v.length < minDays ? Double.NaN : v.length % 2 == 1 ? v[v.length / 2] : (v[v.length / 2 - 1] + v[v.length / 2]) / 2;
        }
        return out;
    }

    private static void usual(JsonObject o, List<GraphPoint> all, long before, long from, long stepMs, int n) {
        JsonObject u = new JsonObject();
        Map<String, java.util.function.ToDoubleFunction<GraphPoint>> what = new java.util.LinkedHashMap<>();
        what.put("players", p -> p.players < 0 ? Double.NaN : p.playersAvg);
        what.put("mspt", p -> p.msptAvg);
        what.put("cpu", p -> p.cpuAvg);
        for (Map.Entry<String, java.util.function.ToDoubleFunction<GraphPoint>> e : what.entrySet()) {
            double[] hour = usualByHour(byHour(all, before, e.getValue()), USUAL_DAYS);
            JsonArray a = new JsonArray();
            int known = 0;
            for (int i = 0; i < n; i++) {
                double v = at(hour, from + i * stepMs + stepMs / 2);
                if (!Double.isNaN(v)) known++;
                put(a, Double.isNaN(v) ? -1 : v, 2);
            }
            // a comparison for a tenth of the chart would confuse more than it tells
            if (known >= n / 2) u.add(e.getKey(), a);
        }
        if (u.size() > 0) o.add("usual", u);
    }

    /** Between two hours the level moves in a straight line, from the middle of one hour to the middle of the next. */
    private static double at(double[] hour, long t) {
        double pos = (t - HOUR / 2) / (double) HOUR;
        long base = (long) Math.floor(pos);
        double part = pos - base;
        double a = hour[(int) Math.floorMod(base, 24L)];
        double b = hour[(int) Math.floorMod(base + 1, 24L)];
        if (Double.isNaN(a)) return part > 0.5 ? b : Double.NaN;
        if (Double.isNaN(b)) return part <= 0.5 ? a : Double.NaN;
        return a + (b - a) * part;
    }

    /** Average players for every hour of the day over the whole week; index = UTC hour. */
    private static void hours(JsonObject o, List<GraphPoint> all) {
        List<TreeMap<Long, double[]>> by = byHour(all, Long.MAX_VALUE, p -> p.players < 0 ? Double.NaN : p.playersAvg);
        TreeSet<Long> days = new TreeSet<>();
        JsonArray arr = new JsonArray();
        int known = 0;
        for (TreeMap<Long, double[]> h : by) {
            days.addAll(h.keySet());
            double avg = h.values().stream().mapToDouble(a -> a[0] / a[1]).average().orElse(-1);
            if (h.size() >= USUAL_DAYS) known++;
            put(arr, h.size() >= USUAL_DAYS ? avg : -1, 2);
        }
        if (known < 18) return;
        JsonObject h = new JsonObject();
        h.addProperty("days", days.size());
        h.add("avg", arr);
        o.add("hours", h);
    }

    // ------------------------------------------------------------------ tick time per player

    /**
     * Least squares over the recorded week, without lag (which has other causes). Null unless there is enough data and the player
     * count really explains the tick time.
     */
    static Load load(List<GraphPoint> all) {
        double w = 0, sx = 0, sy = 0, sxx = 0, sxy = 0, syy = 0;
        int max = 0, min = Integer.MAX_VALUE, n = 0;
        for (GraphPoint p : all) {
            if (p.players < 0 || p.lagSeconds > 0) continue;
            double x = p.playersAvg, y = p.msptAvg, s = p.seconds;
            w += s;
            sx += x * s;
            sy += y * s;
            sxx += x * x * s;
            sxy += x * y * s;
            syy += y * y * s;
            max = Math.max(max, p.players);
            min = Math.min(min, p.players);
            n++;
        }
        if (n < 60 || w < 6 * 3600 || max - min < 5) return null;
        double vx = sxx / w - sx / w * sx / w, vy = syy / w - sy / w * sy / w, cov = sxy / w - sx / w * sy / w;
        if (vx <= 0 || vy <= 0) return null;
        double slope = cov / vx, r2 = cov * cov / (vx * vy);
        double idle = sy / w - slope * sx / w;
        return slope < 0.05 || r2 < 0.4 ? null : new Load(Math.max(0, idle), slope, max);
    }
}
