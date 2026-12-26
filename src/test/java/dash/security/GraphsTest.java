package dash.security;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dash.graphs.GraphEvents;
import dash.graphs.GraphHistory;
import dash.graphs.GraphPoint;
import dash.graphs.GraphView;
import dash.graphs.SessionCounter;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The graphs: old and new saved history, bounded size, gaps that stay gaps, lag episodes, the usual level, events and what a
 * viewer without audit rights gets to see. Platform free: copied byte-identically to the mods.
 */
public final class GraphsTest {
    private static final String S = "GraphsTest";
    private static final long NOW = 1_798_000_000_000L;
    private static final long MIN = 60_000L;
    private static final long H = 60 * MIN;
    private static final long D = 24 * H;

    private GraphsTest() {
    }

    public static void main(String[] args) throws Exception {
        run();
    }

    public static void run() throws Exception {
        legacyFile();
        roundTrip();
        bounded();
        gapsAndColumns();
        episodes();
        youngServer();
        usualAndLoad();
        events();
        audit();
        sessions();
        texts();
        System.out.println(S + " passed");
    }

    private static GraphPoint raw(long t, double tps, double mspt, int players) {
        return GraphPoint.sample(t, 10, tps, mspt, mspt * 1.5, 1000, 700, 4096, 20, 12, players, 300, 20, 5);
    }

    private static void legacyFile() {
        String old = "[{\"t\":" + (NOW - 10 * MIN) + ",\"tps\":20.0,\"mspt\":3.1,\"ram\":575,\"ramMax\":3072,\"cpuUsage\":20.17,\"ow\":289,\"nether\":49,\"end\":4,\"dashVersion\":\"5.0.0\"},"
                + "{\"t\":" + (NOW - 5 * MIN) + ",\"tps\":15.0,\"mspt\":61.0,\"ram\":600,\"ramMax\":3072,\"cpuUsage\":30,\"ow\":1,\"nether\":0,\"end\":0},"
                + "\"rubbish\",{\"t\":\"x\"},{\"t\":" + (NOW - 9 * D) + ",\"tps\":1}]";
        List<GraphPoint> p = GraphHistory.fromFile(old, NOW);
        check(p.size() == 2, "old entries load, broken and too old ones do not: " + p.size());
        check(p.get(1).seconds == 300 && p.get(1).players == -1 && p.get(1).ramAfterGc == -1, "an old point reaches back to its neighbour, unknown stays unknown");
        check(p.get(1).lagSeconds > 0 && p.get(0).lagSeconds == 0, "lag is recognised in old points");
        check(p.get(0).tpsAvg == 20.0 && p.get(0).chunks() == 342, "old values are kept");
        check(GraphHistory.fromFile("{}", NOW).isEmpty(), "a file that is not a list is empty");
    }

    private static void roundTrip() {
        GraphHistory h = new GraphHistory();
        for (long t = NOW - 2 * H; t <= NOW; t += 10_000) h.add(raw(t, t == NOW - 90 * MIN ? 9.5 : 20, 8, 3));
        String file = h.toFile(NOW, "5.1.2");
        List<GraphPoint> back = GraphHistory.fromFile(file, NOW);
        check(back.size() < 450 && back.size() > 360, "an hour of samples plus an hour of minutes: " + back.size());
        check(back.stream().mapToDouble(p -> p.tps).min().orElse(0) == 9.5, "a short spike survives the folding");
        GraphPoint spike = back.stream().filter(p -> p.tps == 9.5).findFirst().orElseThrow();
        check(spike.tpsAvg > 17 && spike.seconds == 60 && spike.lagSeconds == 10, "average, length and lag time are kept");
        GraphHistory again = new GraphHistory();
        again.restore(back);
        check(again.toFile(NOW, "5.1.2").equals(file), "saving twice changes nothing");
        check(file.startsWith("[{\"t\":") && file.contains("\"cpuUsage\"") && file.contains("\"ramMax\""), "older versions still find their keys");
    }

    private static void bounded() {
        GraphHistory h = new GraphHistory();
        for (long t = NOW - 9 * D; t <= NOW; t += 10_000) h.add(raw(t, 20, 8, 2));
        check(h.all().size() < 18_000, "memory is bounded: " + h.all().size());
        String file = h.toFile(NOW, "x");
        check(file.length() < 1_200_000, "the file is bounded: " + file.length());
        long t0 = System.nanoTime();
        JsonObject v = GraphView.build(h.all(), List.of(), "7d", NOW);
        long took = (System.nanoTime() - t0) / 1_000_000;
        check(v.get("count").getAsInt() <= 171 && v.toString().length() < 40_000, "the week arrives in few columns");
        check(took < 1500, "and quickly: " + took + " ms");
        check(GraphHistory.thin(h.all(), 1200).size() <= 1200, "the history API keeps its limit");
    }

    private static void gapsAndColumns() {
        List<GraphPoint> p = new ArrayList<>();
        for (long t = NOW - 2 * H; t <= NOW; t += 10_000) {
            if (t > NOW - 30 * MIN && t < NOW - 20 * MIN) continue;
            p.add(raw(t, 20, 8, 3));
        }
        JsonObject v = GraphView.build(p, List.of(), "1h", NOW);
        JsonArray tps = v.getAsJsonObject("cols").getAsJsonArray("tps");
        int nulls = 0;
        for (int i = 0; i < tps.size(); i++) if (tps.get(i).isJsonNull()) nulls++;
        check(nulls >= 18 && nulls <= 21, "ten minutes without data stay a gap: " + nulls);
        check(v.get("complete").getAsBoolean(), "older data exists, so the hour is complete");
        check(v.get("from").getAsLong() % (v.get("step").getAsLong() * 1000) == 0, "columns do not wander between two loads");
        for (String k : v.getAsJsonObject("cols").keySet()) check(v.getAsJsonObject("cols").getAsJsonArray(k).size() == tps.size(), "all values have the same columns: " + k);
    }

    private static void episodes() {
        List<GraphPoint> p = new ArrayList<>();
        for (long t = NOW - 6 * H; t <= NOW; t += 10_000) {
            long ago = (NOW - t) / MIN;
            boolean lag = ago >= 60 && ago < 65 || ago >= 66 && ago < 68 || ago >= 200 && ago < 203;
            boolean blip = t == NOW - 20 * MIN;
            p.add(raw(t, lag ? 12 + ago % 5 * .1 : 20, lag ? 80 : blip ? 70 : 8, ago < 100 ? 12 : 2));
        }
        List<GraphEvents.Event> ev = List.of(new GraphEvents.Event(NOW - 199 * MIN, GraphEvents.Kind.BACKUP, ""));
        JsonArray lag = GraphView.build(p, ev, "6h", NOW).getAsJsonArray("lag");
        check(lag.size() == 2, "two episodes: a short pause does not split one, a single slow sample is none: " + lag.size());
        JsonObject first = lag.get(0).getAsJsonObject(), second = lag.get(1).getAsJsonObject();
        check("backup".equals(first.get("cause").getAsString()), "a backup finished during the lag is named");
        check(second.get("sec").getAsInt() >= 400 && second.get("sec").getAsInt() <= 440, "only time with lag counts: " + second.get("sec"));
        check("players".equals(second.get("cause").getAsString()) && second.get("players").getAsInt() == 12, "more players than typical");
        List<GraphPoint> q = new ArrayList<>();
        for (GraphPoint x : p) q.add(x.lagSeconds > 0 || x.timestamp < NOW - 40 * MIN ? x : raw(x.timestamp, 20, 8, 20));
        check("other".equals(GraphView.build(q, List.of(), "6h", NOW).getAsJsonArray("lag").get(1).getAsJsonObject().get("cause").getAsString()), "more players without lag: they are not the reason");
        List<GraphEvents.Event> start = List.of(new GraphEvents.Event(NOW - 203 * MIN, GraphEvents.Kind.START, ""));
        check("start".equals(GraphView.build(p, start, "6h", NOW).getAsJsonArray("lag").get(0).getAsJsonObject().get("cause").getAsString()), "a slow start is told apart");
    }

    private static void youngServer() {
        JsonObject none = GraphView.build(List.of(), List.of(), "24h", NOW);
        check(none.get("samples").getAsInt() == 0 && none.getAsJsonObject("stats").size() == 0, "no data, no facts");
        List<GraphPoint> p = new ArrayList<>();
        for (long t = NOW - 30 * MIN; t <= NOW; t += 10_000) p.add(raw(t, 20, 8, 0));
        JsonObject v = GraphView.build(p, List.of(), "7d", NOW);
        check(!v.get("complete").getAsBoolean() && v.get("count").getAsInt() * v.get("step").getAsInt() <= 32 * 60, "a young server shows its half hour, not an empty week");
        check(!v.has("usual") && !v.has("hours") && !v.has("load"), "nothing is claimed without enough history");
    }

    private static void usualAndLoad() {
        List<GraphPoint> p = new ArrayList<>();
        for (long t = NOW - 6 * D; t <= NOW; t += MIN) {
            int hour = (int) Math.floorMod(Math.floorDiv(t - 1, H), 24L);
            int n = hour >= 16 && hour < 22 ? 10 : 2;
            p.add(GraphPoint.sample(t, 60, 20, 4 + n * 2, -1, 1000, -1, 4096, 20, -1, n, 1, 1, 1));
        }
        JsonObject v = GraphView.build(p, List.of(), "24h", NOW);
        check(v.getAsJsonObject("usual").has("players") && v.getAsJsonObject("hours").getAsJsonArray("avg").get(18).getAsDouble() == 10, "the usual level per hour");
        JsonObject load = v.getAsJsonObject("load");
        check(Math.abs(load.get("perPlayer").getAsDouble() - 2) < .01 && load.get("room").getAsInt() == 23, "tick time per player and the room left: " + load);
        List<GraphPoint> noise = new ArrayList<>();
        java.util.Random r = new java.util.Random(3);
        for (GraphPoint q : p) noise.add(GraphPoint.sample(q.timestamp, 60, 20, 5 + r.nextDouble() * 10, -1, 1, -1, 2, 1, -1, q.players, 1, 1, 1));
        check(!GraphView.build(noise, List.of(), "24h", NOW).has("load"), "no claim when the players do not explain the tick time");
    }

    private static void events() throws IOException {
        Path dir = Files.createTempDirectory("dash-graphs");
        Path file = dir.resolve("graph-events.json");
        GraphEvents e = new GraphEvents(file);
        e.started(NOW - 5 * H, 1);
        e.stopped(NOW - 4 * H, 1);
        e.started(NOW - 4 * H + 40_000, 2);
        e.started(NOW - 3 * H, 3);
        e.stopped(NOW - 2 * H, 3);
        e.started(NOW - 2 * H + 2_000, 3);
        e.stopped(NOW - H, 3);
        List<GraphEvents.Event> out = new GraphEvents(file).since(NOW - D);
        check(out.stream().map(x -> x.kind().id()).toList().equals(List.of("start", "restart", "crash", "reload", "stop")), "start, restart, crash, reload, stop: " + out);
        check(out.get(1).seconds() == 40, "a restart knows how long it took");
        for (int i = 0; i < 400; i++) e.started(NOW + i, 100 + i);
        check(new GraphEvents(file).since(0).size() == 300, "the file is bounded");
        Files.writeString(file, "[{\"broken\"", StandardCharsets.UTF_8);
        check(new GraphEvents(file).since(0).isEmpty(), "a damaged file costs the markers, not the panel");
        List<GraphEvents.Event> many = new ArrayList<>();
        for (int i = 0; i < 3; i++) many.add(new GraphEvents.Event(NOW + i * MIN, GraphEvents.Kind.PLUGIN, "P" + i));
        List<GraphEvents.Event> tidy = GraphEvents.tidy(many);
        check(tidy.size() == 1 && tidy.get(0).count() == 3 && tidy.get(0).detail().isEmpty(), "changes in a row are one marker");
        Files.deleteIfExists(file);
        Files.deleteIfExists(dir);
    }

    private static void audit() {
        check("Dynmap".equals(name("PLUGIN_DISABLE", "Plugin: Dynmap from 1.2.3.4")), "plugin name");
        check("a b.jar".equals(name("UPLOAD_PLUGIN", "File: a b.jar sha256=00ff from 1.2.3.4")), "uploaded file");
        check("x.jar".equals(name("PLUGIN_BROWSER_INSTALL", "file=x.jar host=cdn result=Installed x.jar. Restart the server to load it.")), "installed file");
        check(GraphEvents.fromAudit(1, "PLUGIN_BROWSER_INSTALL", "file=x.jar host=cdn result=Invalid target file.", true) == null, "a refused install is none");
        check("lithium".equals(name("MOD_DELETE", "user=Alex mod=lithium removed=1 ip=1.2.3.4")), "deleted mod");
        check(GraphEvents.fromAudit(1, "MOD_DELETE", "user=Alex mod=lithium removed=0 ip=1.2.3.4", true) == null, "nothing deleted is none");
        check("a b.jar".equals(name("MOD_UPLOAD", "user=Alex file=a b.jar sha256=00ff (replaced existing jar) ip=1.2.3.4")), "uploaded mod");
        check("y.jar".equals(name("MOD_BROWSER_INSTALL", "user=Alex file=y.jar host=cdn result=Installed y.jar. Restart ip=1.2.3.4")), "installed mod");
        check("my pack".equals(name("DATAPACK_TOGGLE", "user=Alex pack=my pack enable=true ip=1.2.3.4")), "datapack");
        check("keepInventory".equals(name("GAMERULE", "user=Alex rule=keepInventory value=true ip=1.2.3.4")), "game rule");
        check("motd".equals(name("SETTING_CHANGE", "motd = Hello from Mars from 1.2.3.4")), "the setting, not its value");
        check("Old".equals(name("PLUGIN_DELETE", "plugin=Old file=old.jar by Alex success=true from 1.2.3.4")), "deleted plugin");
        check(GraphEvents.fromAudit(1, "PLUGIN_DELETE", "plugin=Old file=o.jar by Alex success=false from 1", true) == null, "a failed change is none");
        check(GraphEvents.fromAudit(1, "FILE_EDIT", "Modified: notes.txt from 1.2.3.4", true) == null, "a note is no configuration");
        check(GraphEvents.fromAudit(1, "LOGIN", "User 'Alex' logged in from 1.2.3.4", true) == null, "logins are not shown");
        check(GraphEvents.fromAudit(1, "PLUGIN_DISABLE", "Plugin: Dynmap from 1.2.3.4", false).detail().isEmpty(), "without audit rights no names");
        for (String action : GraphEvents.auditActions()) {
            GraphEvents.Event e = GraphEvents.fromAudit(1, action, "something odd by Alex from 1.2.3.4", true);
            check(e == null || !e.detail().contains("1.2.3.4") && !e.detail().contains("Alex"), "never a person or an address: " + action);
        }
    }

    private static String name(String action, String details) {
        return GraphEvents.fromAudit(1, action, details, true).detail();
    }

    private static void sessions() {
        var count = SessionCounter.of(List.of(new long[]{100, 200}, new long[]{150, 0}, new long[]{150, 160}), 1000);
        check(count.applyAsInt(50) == -1, "before the first session nothing is known");
        check(count.applyAsInt(100) == 1 && count.applyAsInt(155) == 3 && count.applyAsInt(170) == 2 && count.applyAsInt(500) == 1, "open sessions are counted");
        GraphHistory h = new GraphHistory();
        h.add(raw(170, 20, 1, -1));
        h.add(raw(180, 20, 1, 7));
        check(h.fillPlayers(count) == 1 && h.all().get(0).players == 2 && h.all().get(1).players == 7, "only unknown counts are filled in");
    }

    private static void texts() throws IOException {
        String js = resource("graphs-1.js") + resource("graphs-2.js") + resource("graphs-3.js");
        List<String> listed = resource("graphs-texts.txt").lines().filter(l -> !l.isBlank()).toList();
        check(!js.contains("innerHTML") && !js.toLowerCase().contains("</script"), "server data is only written as text");
        Matcher m = Pattern.compile("\\b(?:T|say|add)\\('((?:[^'\\\\]|\\\\.)*)'").matcher(js);
        int found = 0;
        while (m.find()) {
            found++;
            check(listed.contains(m.group(1)), "text of the script is not in graphs-texts.txt: \"" + m.group(1) + "\"");
        }
        check(found > 60, "the script's texts were found: " + found);
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = GraphsTest.class.getClassLoader().getResourceAsStream("web/graphs/" + name)) {
            if (in == null) throw new AssertionError(S + ": missing " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(S + ": " + what);
    }
}
