package dash.graphs;

import java.util.Locale;

/**
 * One recorded moment of the server, or several moments folded into one. Platform free.
 *
 * <p>The plain fields keep the meaning they always had: the worst value of the span (lowest TPS, highest MSPT, RAM and CPU), so
 * a short lag spike is never thinned away. The {@code *Avg} fields hold the time-weighted average of the same span, which
 * is what "normal" looks like. Values that were not recorded are -1.</p>
 */
public class GraphPoint {
    /** Below this many ticks per second players notice the lag. */
    public static final double LAG_TPS = 18.0;
    /** A tick may take 50 ms; above that the server falls behind. */
    public static final double LAG_MSPT = 50.0;
    /** Raw samples are taken every ten seconds. */
    public static final int RAW_SECONDS = 10;
    /** Files of older versions thinned a week down to 2,000 points: one point stood for up to about five minutes. */
    static final int LEGACY_MAX_SECONDS = 310;

    /** End of the span this point covers (epoch milliseconds). */
    public final long timestamp;
    /** How many seconds before {@link #timestamp} the point covers. */
    public final int seconds;
    public final double tps;
    public final double tpsAvg;
    public final double mspt;
    public final double msptAvg;
    /** 95 % of the ticks were faster than this; -1 when the server does not tell. */
    public final double msptP95;
    public final long ramUsed;
    /** Memory still in use right after the last garbage collection in MB; -1 when unknown. */
    public final long ramAfterGc;
    public final long ramMax;
    public final double cpuUsage;
    public final double cpuAvg;
    /** Share of the whole machine that this server process used (average); -1 when unknown. */
    public final double cpuOwn;
    /** Most players online in the span; -1 when unknown. */
    public final int players;
    public final double playersAvg;
    public final int overworldChunks;
    public final int netherChunks;
    public final int endChunks;
    /** Seconds of the span with lag (TPS below 18 or ticks above 50 ms). */
    public final int lagSeconds;

    @SuppressWarnings("java:S107")
    public GraphPoint(long timestamp, int seconds, double tps, double tpsAvg, double mspt, double msptAvg, double msptP95,
            long ramUsed, long ramAfterGc, long ramMax, double cpuUsage, double cpuAvg, double cpuOwn, int players, double playersAvg,
            int overworldChunks, int netherChunks, int endChunks, int lagSeconds) {
        this.timestamp = timestamp;
        this.seconds = Math.max(1, seconds);
        this.tps = tps;
        this.tpsAvg = tpsAvg;
        this.mspt = mspt;
        this.msptAvg = msptAvg;
        this.msptP95 = msptP95;
        this.ramUsed = ramUsed;
        this.ramAfterGc = ramAfterGc;
        this.ramMax = ramMax;
        this.cpuUsage = cpuUsage;
        this.cpuAvg = cpuAvg;
        this.cpuOwn = cpuOwn;
        this.players = players;
        this.playersAvg = playersAvg;
        this.overworldChunks = overworldChunks;
        this.netherChunks = netherChunks;
        this.endChunks = endChunks;
        this.lagSeconds = Math.min(this.seconds, Math.max(0, lagSeconds));
    }

    protected GraphPoint(GraphPoint o) {
        this(o.timestamp, o.seconds, o.tps, o.tpsAvg, o.mspt, o.msptAvg, o.msptP95, o.ramUsed, o.ramAfterGc, o.ramMax, o.cpuUsage,
                o.cpuAvg, o.cpuOwn, o.players, o.playersAvg, o.overworldChunks, o.netherChunks, o.endChunks, o.lagSeconds);
    }

    /** A single sample. */
    @SuppressWarnings("java:S107")
    public static GraphPoint sample(long timestamp, int seconds, double tps, double mspt, double msptP95, long ramUsed, long ramAfterGc,
            long ramMax, double cpu, double cpuOwn, int players, int ow, int nether, int end) {
        return new GraphPoint(timestamp, seconds, tps, tps, mspt, mspt, msptP95, ramUsed, ramAfterGc, ramMax, cpu, cpu, cpuOwn, players,
                players, ow, nether, end, lagging(tps, mspt) ? seconds : 0);
    }

    public static boolean lagging(double tps, double mspt) {
        return tps < LAG_TPS || mspt > LAG_MSPT;
    }

    public long start() {
        return timestamp - seconds * 1000L;
    }

    public int chunks() {
        return overworldChunks + netherChunks + endChunks;
    }

    GraphPoint withPlayers(int count) {
        return new GraphPoint(timestamp, seconds, tps, tpsAvg, mspt, msptAvg, msptP95, ramUsed, ramAfterGc, ramMax, cpuUsage, cpuAvg,
                cpuOwn, count, count, overworldChunks, netherChunks, endChunks, lagSeconds);
    }

    /** The JSON object of the history API and the saved file. New keys only appear when their value is known. */
    public String toJson(String dashVersion) {
        StringBuilder b = new StringBuilder(220);
        b.append(String.format(Locale.ROOT,
                "{\"t\":%d,\"tps\":%.2f,\"mspt\":%.2f,\"ram\":%d,\"ramMax\":%d,\"cpuUsage\":%.2f,\"ow\":%d,\"nether\":%d,\"end\":%d",
                timestamp, tps, mspt, ramUsed, ramMax, cpuUsage, overworldChunks, netherChunks, endChunks));
        b.append(",\"sec\":").append(seconds);
        if (tpsAvg != tps) b.append(String.format(Locale.ROOT, ",\"tpsAvg\":%.2f", tpsAvg));
        if (msptAvg != mspt) b.append(String.format(Locale.ROOT, ",\"msptAvg\":%.2f", msptAvg));
        if (msptP95 >= 0) b.append(String.format(Locale.ROOT, ",\"msptP95\":%.2f", msptP95));
        if (ramAfterGc >= 0) b.append(",\"ramAfterGc\":").append(ramAfterGc);
        if (cpuAvg != cpuUsage) b.append(String.format(Locale.ROOT, ",\"cpuAvg\":%.2f", cpuAvg));
        if (cpuOwn >= 0) b.append(String.format(Locale.ROOT, ",\"cpuOwn\":%.2f", cpuOwn));
        if (players >= 0) {
            b.append(",\"players\":").append(players);
            if (playersAvg != players) b.append(String.format(Locale.ROOT, ",\"playersAvg\":%.2f", playersAvg));
        }
        if (lagSeconds > 0) b.append(",\"lagSec\":").append(lagSeconds);
        return b.append(",\"dashVersion\":\"").append(escape(dashVersion)).append("\"}").toString();
    }

    private static String escape(String v) {
        return (v == null ? "unknown" : v).replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
