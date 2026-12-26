package dash.graphs;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.function.LongToIntFunction;

/**
 * The recorded history: a week, bounded in size, and finer the younger it is. Platform free and thread safe.
 *
 * <p>In memory the last day keeps every ten-second sample, older ones are folded to a minute (at most about 17,300 points). The
 * saved file keeps an hour of samples, a day of minutes and a week of five-minute points (about 3,500 points, well under 1 MB).
 * Folding uses fixed time slots, so folding the same data again changes nothing.</p>
 */
public final class GraphHistory {
    public static final long HOUR = 3_600_000L;
    public static final long DAY = 24 * HOUR;
    public static final long KEEP = 7 * DAY;
    private static final long MINUTE = 60_000L;
    /** A silence longer than this belongs to nobody: the server was off (or hung so long that nothing is known). */
    public static final int MAX_SAMPLE_SECONDS = 600;

    private final ArrayDeque<GraphPoint> points = new ArrayDeque<>();
    private int sinceFold;

    public synchronized void add(GraphPoint p) {
        points.addLast(p);
        if (++sinceFold >= 360) {
            sinceFold = 0;
            replace(fold(points, p.timestamp, DAY, DAY));
        }
    }

    public synchronized List<GraphPoint> all() {
        return new ArrayList<>(points);
    }

    public synchronized List<GraphPoint> since(long from) {
        List<GraphPoint> out = new ArrayList<>();
        for (GraphPoint p : points) {
            if (p.timestamp >= from) out.add(p);
        }
        return out;
    }

    public synchronized GraphPoint latest() {
        return points.peekLast();
    }

    public synchronized boolean isEmpty() {
        return points.isEmpty();
    }

    /** Puts saved points in front of what was recorded since. */
    public synchronized void restore(List<GraphPoint> older) {
        List<GraphPoint> all = new ArrayList<>(older);
        all.addAll(points);
        all.sort(Comparator.comparingLong(p -> p.timestamp));
        replace(all);
    }

    /**
     * Fills in how many players were online for points that were recorded before Dash counted them. {@code count} answers -1 when it
     * does not know either.
     */
    public synchronized int fillPlayers(LongToIntFunction count) {
        List<GraphPoint> out = new ArrayList<>(points.size());
        int filled = 0;
        for (GraphPoint p : points) {
            int n = p.players >= 0 ? -1 : count.applyAsInt(p.timestamp);
            if (n >= 0) filled++;
            out.add(n >= 0 ? p.withPlayers(n) : p);
        }
        if (filled > 0) replace(out);
        return filled;
    }

    private void replace(Collection<GraphPoint> next) {
        points.clear();
        points.addAll(next);
    }

    /** Points younger than {@code rawFor} stay as they are, up to {@code minuteFor} they become minutes, then five minutes. */
    static List<GraphPoint> fold(Collection<GraphPoint> in, long now, long rawFor, long minuteFor) {
        List<GraphPoint> out = new ArrayList<>();
        List<GraphPoint> group = new ArrayList<>();
        long groupKey = Long.MIN_VALUE;
        for (GraphPoint p : in) {
            long age = now - p.timestamp;
            if (age > KEEP) continue;
            // in memory (rawFor == minuteFor) everything older than a day becomes minutes; in the file it becomes five minutes
            long slot = age <= rawFor ? 0 : rawFor == minuteFor || age <= minuteFor ? MINUTE : 5 * MINUTE;
            long key = slot == 0 ? Long.MIN_VALUE : Math.floorDiv(p.timestamp - 1, slot) * 8 + (slot == MINUTE ? 1 : 5);
            if (!group.isEmpty() && (key != groupKey || slot == 0)) {
                out.add(merge(group));
                group.clear();
            }
            if (slot == 0) {
                out.add(p);
            } else {
                group.add(p);
                groupKey = key;
            }
        }
        if (!group.isEmpty()) out.add(merge(group));
        return out;
    }

    /** Folds neighbours into one point: worst values, time-weighted averages. */
    public static GraphPoint merge(List<GraphPoint> g) {
        GraphPoint last = g.get(g.size() - 1);
        if (g.size() == 1) return last;
        double tps = last.tps, mspt = last.mspt, p95 = -1, cpu = last.cpuUsage;
        double tpsSum = 0, msptSum = 0, cpuSum = 0, ownSum = 0, playerSum = 0;
        long ram = last.ramUsed, gc = -1;
        int sec = 0, lag = 0, players = -1, ownSec = 0, playerSec = 0;
        for (GraphPoint p : g) {
            tps = Math.min(tps, p.tps);
            mspt = Math.max(mspt, p.mspt);
            p95 = Math.max(p95, p.msptP95);
            cpu = Math.max(cpu, p.cpuUsage);
            ram = Math.max(ram, p.ramUsed);
            if (p.ramAfterGc >= 0) gc = p.ramAfterGc;
            sec += p.seconds;
            lag += p.lagSeconds;
            tpsSum += p.tpsAvg * p.seconds;
            msptSum += p.msptAvg * p.seconds;
            cpuSum += p.cpuAvg * p.seconds;
            if (p.cpuOwn >= 0) {
                ownSum += p.cpuOwn * p.seconds;
                ownSec += p.seconds;
            }
            if (p.players >= 0) {
                players = Math.max(players, p.players);
                playerSum += p.playersAvg * p.seconds;
                playerSec += p.seconds;
            }
        }
        return new GraphPoint(last.timestamp, sec, tps, tpsSum / sec, mspt, msptSum / sec, p95, ram, gc, last.ramMax, cpu, cpuSum / sec,
                ownSec == 0 ? -1 : ownSum / ownSec, players, playerSec == 0 ? -1 : playerSum / playerSec, last.overworldChunks,
                last.netherChunks, last.endChunks, lag);
    }

    /** At most {@code limit} points since {@code from}, each group of neighbours keeping its worst values (history API). */
    public static List<GraphPoint> thin(List<GraphPoint> samples, int limit) {
        int step = Math.max(1, (int) Math.ceil(samples.size() / (double) Math.max(1, limit)));
        if (step == 1) return samples;
        List<GraphPoint> out = new ArrayList<>();
        for (int i = 0; i < samples.size(); i += step) {
            out.add(merge(samples.subList(i, Math.min(samples.size(), i + step))));
        }
        return out;
    }

    /** The content of {@code server-graphs.json}: the same array of objects as ever, so an older Dash can still read it. */
    public String toFile(long now, String dashVersion) {
        List<GraphPoint> folded = fold(all(), now, HOUR, DAY);
        StringBuilder b = new StringBuilder(folded.size() * 200 + 2).append('[');
        for (int i = 0; i < folded.size(); i++) {
            if (i > 0) b.append(',');
            b.append(folded.get(i).toJson(dashVersion));
        }
        return b.append(']').toString();
    }

    /** Reads a saved file, including files of older versions; broken entries are skipped. */
    public static List<GraphPoint> fromFile(String text, long now) {
        JsonElement root = JsonParser.parseString(text);
        List<JsonObject> rows = new ArrayList<>();
        if (root.isJsonArray()) {
            JsonArray arr = root.getAsJsonArray();
            for (JsonElement e : arr) {
                if (e.isJsonObject()) rows.add(e.getAsJsonObject());
            }
        }
        rows.sort(Comparator.comparingLong(o -> (long) num(o, "t", 0)));
        List<GraphPoint> out = new ArrayList<>(rows.size());
        long prev = 0;
        for (JsonObject o : rows) {
            long t = (long) num(o, "t", 0);
            if (t < now - KEEP || t > now + HOUR) continue;
            double tps = num(o, "tps", 0), mspt = num(o, "mspt", 0), cpu = num(o, "cpuUsage", 0);
            // old files do not say how long a point lasted: it reached back to its neighbour, at most five minutes
            boolean known = o.has("sec");
            int sec = known ? clamp((int) num(o, "sec", GraphPoint.RAW_SECONDS), 1, 3600)
                    : clamp((int) Math.round((t - prev) / 1000.0), GraphPoint.RAW_SECONDS, GraphPoint.LEGACY_MAX_SECONDS);
            prev = t;
            int players = (int) num(o, "players", -1);
            int lag = known ? (int) num(o, "lagSec", 0) : GraphPoint.lagging(tps, mspt) ? Math.min(sec, 60) : 0;
            out.add(new GraphPoint(t, sec, tps, num(o, "tpsAvg", tps), mspt, num(o, "msptAvg", mspt), num(o, "msptP95", -1),
                    (long) num(o, "ram", 0), (long) num(o, "ramAfterGc", -1), (long) num(o, "ramMax", 0), cpu, num(o, "cpuAvg", cpu),
                    num(o, "cpuOwn", -1), players, num(o, "playersAvg", players), (int) num(o, "ow", 0), (int) num(o, "nether", 0),
                    (int) num(o, "end", 0), lag));
        }
        return out;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static double num(JsonObject o, String key, double fallback) {
        try {
            JsonElement e = o.get(key);
            double v = e != null && e.isJsonPrimitive() ? e.getAsDouble() : fallback;
            return Double.isFinite(v) ? v : fallback;
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
