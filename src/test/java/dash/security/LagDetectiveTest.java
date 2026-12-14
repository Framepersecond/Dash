package dash.security;

import dash.feature.FeatureModule;
import dash.feature.FeatureRegistry;
import dash.feature.FeatureResponse;
import dash.lag.LagCollector;
import dash.lag.LagDetective;
import dash.lag.LagDetectiveModule;
import dash.lag.LagDiagnosis;
import dash.lag.LagEvidence;
import dash.lag.LagRanker;
import dash.lag.SparkProfile;
import dash.lag.SparkProfileParser;
import dash.mcp.McpJson;
import dash.mcp.McpResult;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;

/** Tests of the lag detective: spark profile parsing (built with a test encoder), ranking, the engine with a fake collector, the page and the MCP tool. */
final class LagDetectiveTest {
    private static final String S = "LagDetectiveTest";

    private LagDetectiveTest() {
    }

    static void run() throws Exception {
        parsing();
        parserRobustness();
        ranking();
        engine();
        autoTrigger();
        module();
        System.out.println("LagDetectiveTest: all checks passed");
    }

    private static void check(boolean c, String m) {
        OpsTestKit.check(S, c, m);
    }

    // ------------------------------------------------------------------ protobuf test encoder

    private static final class Out {
        final ByteArrayOutputStream b = new ByteArrayOutputStream();

        Out varint(long v) {
            while ((v & ~0x7FL) != 0) {
                b.write((int) ((v & 0x7F) | 0x80));
                v >>>= 7;
            }
            b.write((int) v);
            return this;
        }

        Out tag(int field, int wire) {
            return varint((long) field << 3 | wire);
        }

        Out bytes(int field, byte[] data) {
            tag(field, 2).varint(data.length);
            b.write(data, 0, data.length);
            return this;
        }

        Out string(int field, String s) {
            return bytes(field, s.getBytes(StandardCharsets.UTF_8));
        }

        Out message(int field, Out inner) {
            return bytes(field, inner.b.toByteArray());
        }

        Out raw(int count) {
            for (int i = 0; i < count; i++) {
                b.write(0);
            }
            return this;
        }

        Out varintField(int field, long v) {
            return tag(field, 0).varint(v);
        }

        Out packedDoubles(int field, double... values) {
            Out p = new Out();
            for (double d : values) {
                long bits = Double.doubleToRawLongBits(d);
                for (int i = 0; i < 8; i++) {
                    p.b.write((int) (bits >>> (8 * i)) & 0xff);
                }
            }
            return bytes(field, p.b.toByteArray());
        }

        Out packedInts(int field, int... values) {
            Out p = new Out();
            for (int v : values) {
                p.varint(v);
            }
            return bytes(field, p.b.toByteArray());
        }

        byte[] done() {
            return b.toByteArray();
        }
    }

    private static Out node(String cls, String method, double total, int... children) {
        Out n = new Out().string(3, cls).string(4, method).packedDoubles(8, total / 2, total / 2);
        if (children.length > 0) {
            n.packedInts(9, children);
        }
        return n;
    }

    /** A profile of the server thread: 2000 ms thread time, 1000 ms of it waiting; plugin HeavyPlugin 600 ms, entities 250, chunks 100, rest 50. */
    private static byte[] sample() {
        Out thread = new Out().string(1, "Server thread").packedDoubles(4, 1000, 1000);
        thread.message(3, node("net.minecraft.server.MinecraftServer", "runServer", 2000, 1, 5));                       // 0
        thread.message(3, node("net.minecraft.server.MinecraftServer", "tickServer", 1000, 2, 3, 4));                  // 1
        thread.message(3, node("net.minecraft.world.entity.Entity", "tick", 250));                                      // 2
        thread.message(3, node("org.bukkit.craftbukkit.scheduler.CraftScheduler", "mainThreadHeartbeat", 600, 6));      // 3
        thread.message(3, node("net.minecraft.world.level.chunk.LevelChunk", "tick", 100));                             // 4
        thread.message(3, node("net.minecraft.server.MinecraftServer", "waitUntilNextTick", 1000, 8));                  // 5
        thread.message(3, node("com.example.heavy.HeavyTask", "run", 600, 7));                                          // 6
        thread.message(3, node("com.example.heavy.Util", "scan", 500));                                                 // 7
        thread.message(3, node("java.util.concurrent.locks.LockSupport", "parkNanos", 1000));                           // 8
        thread.packedInts(5, 0);
        Out meta = new Out().varintField(2, 1_000_000).varintField(11, 1_020_000).varintField(12, 400);
        Out data = new Out().message(1, meta).message(2, thread);
        data.message(3, new Out().string(1, "com.example.heavy.HeavyTask").string(2, "HeavyPlugin"));
        data.message(3, new Out().string(1, "com.example.heavy.Util").string(2, "HeavyPlugin"));
        return data.done();
    }

    // ------------------------------------------------------------------ parsing

    private static void parsing() throws Exception {
        SparkProfile p = SparkProfileParser.parse(sample());
        check(p.threadName().equals("Server thread") && p.durationMillis() == 20_000 && p.ticks() == 400, "metadata: " + p);
        check(Math.abs(p.totalMillis() - 2000) < 0.01 && Math.abs(p.busyMillis() - 1000) < 0.01, "busy time excludes the wait: " + p.busyMillis());
        check(p.plugins().size() == 1 && p.plugins().get(0).plugin().equals("HeavyPlugin") && Math.abs(p.plugins().get(0).millis() - 600) < 0.01
                && Math.abs(p.plugins().get(0).percent() - 60.0) < 0.01, "plugin attribution: " + p.plugins());
        check(p.plugins().get(0).top().get(0).method().equals("com.example.heavy.Util.scan") && Math.abs(p.plugins().get(0).top().get(0).millis() - 500) < 0.01, "top method of the plugin");
        Map<String, Double> cats = new java.util.HashMap<>();
        p.categories().forEach(c -> cats.put(c.id(), c.percent()));
        check(Math.abs(cats.get("entities") - 25.0) < 0.01 && Math.abs(cats.get("chunks") - 10.0) < 0.01 && Math.abs(cats.get("other") - 5.0) < 0.01 && cats.size() == 3, "server categories (plugin time is not counted twice): " + cats);
        check(p.hotspots().get(0).method().equals("com.example.heavy.Util.scan") && p.hotspots().get(0).plugin().equals("HeavyPlugin") && p.hotspots().get(1).method().equals("net.minecraft.world.entity.Entity.tick") && p.hotspots().get(1).plugin().isEmpty(), "hotspots: " + p.hotspots());
        check(Math.abs(p.msPerTick(600) - 1.5) < 0.001, "ms per tick");
        // gzip is accepted
        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        try (java.util.zip.GZIPOutputStream out = new java.util.zip.GZIPOutputStream(gz)) {
            out.write(sample());
        }
        check(SparkProfileParser.parse(gz.toByteArray()).plugins().size() == 1, "gzip copy parses");
        // unknown fields of every wire type and extra threads are skipped; the server thread is chosen by name
        Out odd = new Out().varintField(99, 5).tag(98, 1).raw(8).tag(97, 5).raw(4).string(96, "ignored");
        Out other = new Out().string(1, "Netty IO #1").packedDoubles(4, 99999).message(3, node("io.netty.X", "y", 99999)).packedInts(5, 0);
        byte[] raw = sample();
        Out all = new Out();
        all.message(2, other);
        all.b.write(raw, 0, raw.length);
        all.b.write(odd.done(), 0, odd.done().length);
        SparkProfile chosen = SparkProfileParser.parse(all.done());
        check(chosen.threadName().equals("Server thread") && chosen.plugins().size() == 1, "extra threads and unknown fields: " + chosen.threadName());
        // without a server thread the biggest thread is used
        Out noName = new Out().message(2, other);
        check(SparkProfileParser.parse(noName.done()).threadName().equals("Netty IO #1"), "largest thread when none is the server thread");
        // a thread without a root list: unreferenced nodes are the roots
        Out flat = new Out().string(1, "Server thread").packedDoubles(4, 100).message(3, node("a.B", "c", 100, 1)).message(3, node("net.minecraft.world.entity.Entity", "tick", 100));
        SparkProfile fp = SparkProfileParser.parse(new Out().message(2, flat).done());
        check(fp.categories().size() == 1 && fp.categories().get(0).id().equals("entities"), "roots found without a root list");
        // plugin cost below the reporting threshold is left out
        Out tiny = new Out().string(1, "Server thread").packedDoubles(4, 10000).message(3, node("net.minecraft.server.MinecraftServer", "tickServer", 10000, 1)).message(3, node("x.Y", "z", 10)).packedInts(5, 0);
        SparkProfile tp = SparkProfileParser.parse(new Out().message(2, tiny).message(3, new Out().string(1, "x.Y").string(2, "Tiny")).done());
        check(tp.plugins().isEmpty(), "0.1 percent is not reported");
        // an idle-only profile: busy falls back to total, no division by zero
        Out idle = new Out().string(1, "Server thread").packedDoubles(4, 500).message(3, node("java.lang.Thread", "sleep", 500)).packedInts(5, 0);
        SparkProfile ip = SparkProfileParser.parse(new Out().message(2, idle).done());
        check(ip.busyMillis() > 0 && ip.plugins().isEmpty(), "idle-only profile");
    }

    private static void parserRobustness() throws Exception {
        for (byte[] bad : new byte[][] {null, new byte[0], {1}, {(byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, 1},
                {0x12, (byte) 0x7f, 1, 2, 3}, {0x1a, 0x05, 0x0a, 0x01}, new Out().message(1, new Out().varintField(2, 1)).done()}) {
            boolean refused = false;
            try {
                SparkProfileParser.parse(bad);
            } catch (IllegalArgumentException ex) {
                refused = true;
            }
            check(refused, "malformed input is refused with IllegalArgumentException");
        }
        // truncations of a good profile never throw anything else
        byte[] good = sample();
        for (int cut = 1; cut < good.length; cut += 3) {
            try {
                SparkProfileParser.parse(java.util.Arrays.copyOf(good, cut));
            } catch (IllegalArgumentException expected) {
                // fine
            }
        }
        // random garbage and bit flips
        Random random = new Random(42);
        long start = System.currentTimeMillis();
        for (int i = 0; i < 3000; i++) {
            byte[] data = i % 2 == 0 ? new byte[random.nextInt(200) + 1] : good.clone();
            if (i % 2 == 0) {
                random.nextBytes(data);
            } else {
                data[random.nextInt(data.length)] ^= (byte) (1 << random.nextInt(8));
            }
            try {
                SparkProfileParser.parse(data);
            } catch (IllegalArgumentException expected) {
                // fine
            }
        }
        check(System.currentTimeMillis() - start < 10_000, "fuzzing finishes quickly");
        // a node that points to itself and to a missing node does not loop
        Out cyc = new Out().string(1, "Server thread").packedDoubles(4, 100)
                .message(3, node("a.B", "c", 100, 0, 7, -1)).packedInts(5, 0, 0, 9);
        SparkProfile cp = SparkProfileParser.parse(new Out().message(2, cyc).done());
        check(cp.busyMillis() > 0, "cycles and bad references are harmless");
        // a huge claimed length
        Out huge = new Out().tag(2, 2).varint(Integer.MAX_VALUE);
        boolean refused = false;
        try {
            SparkProfileParser.parse(huge.done());
        } catch (IllegalArgumentException ex) {
            refused = true;
        }
        check(refused, "a length beyond the data is refused");
        // a very deep chain is cut, not a stack overflow
        Out deep = new Out().string(1, "Server thread").packedDoubles(4, 1000);
        for (int i = 0; i < 5000; i++) {
            deep.message(3, node("a.B" + i, "m", 1000 - i * 0.1, i + 1));
        }
        deep.message(3, node("a.End", "m", 1));
        deep.packedInts(5, 0);
        check(SparkProfileParser.parse(new Out().message(2, deep).done()).busyMillis() > 0, "a deep chain is handled without recursion");
    }

    // ------------------------------------------------------------------ ranking

    private static LagEvidence evidence(SparkProfile profile) {
        List<LagEvidence.TpsPoint> history = new ArrayList<>();
        long t = 1_700_000_000_000L;
        for (int i = 0; i < 10; i++) {
            history.add(new LagEvidence.TpsPoint(t + i * 60_000L, i < 5 ? 20.0 : 11.0, i < 5 ? 20 : 88, 60));
        }
        return new LagEvidence(t + 600_000L, "manual", "Paper 1.21.3", 12, history,
                List.of(new LagEvidence.WorldStat("world", 900, 400, 200, 12)), List.of(), List.of(), List.of(), List.of(),
                profile == null ? LagEvidence.SparkStatus.absent() : LagEvidence.SparkStatus.done(profile));
    }

    private static void ranking() throws Exception {
        SparkProfile profile = SparkProfileParser.parse(sample());
        LagDiagnosis d = LagRanker.rank(evidence(profile), "id1", 5L);
        check(d.sparkUsed() && d.severity().equals(LagDiagnosis.CRITICAL), "critical: tps 11, mspt 88: " + d.severity());
        check(d.suspects().get(0).kind().equals("plugin") && d.suspects().get(0).name().equals("HeavyPlugin") && d.suspects().get(0).impact() == 60 && d.suspects().get(0).confidence() == 85,
                "the plugin is the top suspect: " + d.suspects().get(0));
        check(d.headline().startsWith("Most likely cause: HeavyPlugin uses 60%"), "headline: " + d.headline());
        check(d.suspects().get(0).recommendation().contains("alone can slow the whole server") && !d.suspects().get(0).evidence().isEmpty()
                && d.suspects().get(0).explanation().contains("measured"), "plain explanation, advice and evidence");
        check(d.suspects().stream().anyMatch(s -> s.kind().equals("entities") && s.impact() == 25), "the entity share of the server is the next suspect");
        check(d.suspects().stream().noneMatch(s -> s.kind().equals("chunks")), "10 percent is below the report threshold");
        for (int i = 1; i < d.suspects().size(); i++) {
            check(d.suspects().get(i - 1).score() >= d.suspects().get(i).score(), "ranked by score");
        }
        check(d.facts().stream().anyMatch(f -> f.contains("TPS now 11.0") && f.contains("MSPT 88.0")) && d.facts().stream().anyMatch(f -> f.contains("lowest TPS")) && d.facts().stream().anyMatch(f -> f.contains("since")), "facts about the history: " + d.facts());
        check(d.facts().stream().anyMatch(f -> f.contains("spark profile") && f.contains("ms of work per tick")), "profile fact");
        check(LagRanker.rank(evidence(profile), "id1", 5L).toJson().equals(d.toJson()), "same evidence, same answer");

        // no spark: crowded chunk, many dropped items, memory, tasks, listeners, chunks per player
        List<LagEvidence.TpsPoint> hist = List.of(new LagEvidence.TpsPoint(1000, 14.0, 52, 95), new LagEvidence.TpsPoint(2000, 13.0, 55, 96), new LagEvidence.TpsPoint(3000, 14.5, 51, 97));
        LagEvidence fallback = new LagEvidence(4000, "manual", "Paper", 5, hist,
                List.of(new LagEvidence.WorldStat("world", 6000, 2400, 500, 5), new LagEvidence.WorldStat("nether", 100, 10, 5, 0)),
                List.of(new LagEvidence.ChunkStat("world", 10, -4, 320, List.of(new LagEvidence.TypeCount("CHICKEN", 300), new LagEvidence.TypeCount("ITEM", 20)))),
                List.of(new LagEvidence.TypeCount("ITEM", 1500), new LagEvidence.TypeCount("COW", 100)),
                List.of(new LagEvidence.PluginLoad("TimerPlugin", 400, "380 on the server thread, 20 asynchronous"), new LagEvidence.PluginLoad("Small", 3, "")),
                List.of(new LagEvidence.PluginLoad("MoveWatcher", 9, "PlayerMoveEvent x4")), LagEvidence.SparkStatus.absent());
        LagDiagnosis f = LagRanker.rank(fallback, "id2", 1L);
        check(!f.sparkUsed() && f.severity().equals(LagDiagnosis.CRITICAL), "fallback is critical with 14 TPS and 52 MSPT");
        check(f.facts().stream().anyMatch(x -> x.contains("spark is not installed")), "says that spark is missing: " + f.facts());
        Map<String, LagDiagnosis.Suspect> byKind = new java.util.LinkedHashMap<>();
        f.suspects().forEach(s -> byKind.putIfAbsent(s.kind(), s));
        check(byKind.containsKey("entities") && byKind.containsKey("memory") && byKind.containsKey("chunks") && byKind.containsKey("tasks") && byKind.containsKey("listeners"), "all heuristic kinds: " + byKind.keySet());
        LagDiagnosis.Suspect crowded = f.suspects().stream().filter(s -> s.title().startsWith("Crowded chunk")).findFirst().get();
        check(crowded.title().contains("x 168, z -56") && crowded.title().contains("320") && crowded.explanation().contains("300 chicken") && crowded.confidence() == 55 && crowded.recommendation().contains("does not remove anything"), "crowded chunk: " + crowded);
        check(f.suspects().stream().anyMatch(s -> s.title().startsWith("Many item entities")) && f.suspects().stream().filter(s -> s.title().startsWith("Many item")).findFirst().get().recommendation().contains("Dropped items"), "dominant entity type");
        check(f.suspects().stream().noneMatch(s -> s.name().equals("Small")), "a plugin with three tasks is not a suspect");
        check(f.suspects().stream().filter(s -> s.kind().equals("memory")).findFirst().get().title().contains("96%"), "memory suspect");
        check(f.headline().startsWith("Most likely cause:"), "headline " + f.headline());
        // a spark profile makes the heuristics for tasks and listeners unnecessary
        LagDiagnosis withProfile = LagRanker.rank(fallback.withSpark(LagEvidence.SparkStatus.done(profile)), "id3", 1L);
        check(withProfile.suspects().stream().noneMatch(s -> s.kind().equals("tasks") || s.kind().equals("listeners")), "no weak hints beside a measurement");
        check(withProfile.suspects().stream().filter(s -> s.title().startsWith("Crowded")).findFirst().get().confidence() == 80, "entities confirmed by the profile raise the confidence");
        // spark failed
        LagDiagnosis failed = LagRanker.rank(fallback.withSpark(LagEvidence.SparkStatus.failed("Another profile may be running")), "id4", 1L);
        check(!failed.sparkUsed() && failed.facts().stream().anyMatch(x -> x.contains("spark could not give a profile") && x.contains("Another profile")) && failed.sparkNote().contains("Another"), "failure is explained");

        // calm server, nothing to see
        LagEvidence calm = new LagEvidence(1, "manual", "Paper", 2, List.of(new LagEvidence.TpsPoint(1, 20, 12, 40), new LagEvidence.TpsPoint(2, 20, 11, 41)),
                List.of(new LagEvidence.WorldStat("world", 300, 120, 60, 2)), List.of(), List.of(), List.of(), List.of(), LagEvidence.SparkStatus.absent());
        LagDiagnosis ok = LagRanker.rank(calm, "id5", 1L);
        check(ok.severity().equals(LagDiagnosis.OK) && ok.suspects().isEmpty() && ok.headline().startsWith("No lag right now"), "calm server: " + ok.headline());
        LagDiagnosis empty = LagRanker.rank(new LagEvidence(1, null, null, 0, null, null, null, null, null, null, null), "id6", 1L);
        check(empty.facts().stream().anyMatch(x -> x.contains("no performance history")) && empty.suspects().isEmpty() && empty.severity().equals(LagDiagnosis.OK), "no data at all");
        // a mild problem on a healthy server: headline stays calm
        LagEvidence mild = new LagEvidence(1, "manual", "Paper", 2, List.of(new LagEvidence.TpsPoint(1, 20, 12, 40)),
                List.of(new LagEvidence.WorldStat("world", 300, 1600, 60, 2)), List.of(), List.of(), List.of(), List.of(), LagEvidence.SparkStatus.absent());
        LagDiagnosis m = LagRanker.rank(mild, "id7", 1L);
        check(m.severity().equals(LagDiagnosis.OK) && m.headline().startsWith("No lag right now") && m.headline().contains("Closest thing"), "healthy TPS with many entities: " + m.headline());
        // JSON round trip, also of hostile text
        LagDiagnosis hostile = new LagDiagnosis("abc", 7, "auto", "warn", "h\"\\\n<b>", 19.5, 44.1, true, "n", List.of(new LagDiagnosis.Suspect("plugin", "<img onerror=x>", 40, 80, "t", "e", "r", List.of("a", "b\n"))), List.of("fact"));
        LagDiagnosis back = LagDiagnosis.fromMap(McpJson.parseObject(hostile.toJson()));
        check(back != null && back.headline().equals(hostile.headline()) && back.suspects().get(0).name().equals("<img onerror=x>") && back.suspects().get(0).evidence().equals(List.of("a", "b\n"))
                && back.toJson().equals(hostile.toJson()), "JSON round trip");
        check(LagDiagnosis.fromMap(Map.of("x", 1)) == null && LagDiagnosis.fromMap(Map.of("id", "a", "suspects", "nope")) != null, "damaged entries");
    }

    // ------------------------------------------------------------------ engine

    private static final class FakeCollector implements LagCollector {
        volatile boolean spark = true;
        volatile SparkRun run = new SparkRun(true, "", sample());
        volatile Optional<LagEvidence.TpsPoint> current = Optional.empty();
        volatile CountDownLatch gate;
        final List<Integer> profiled = new ArrayList<>();
        volatile int collects;

        @Override
        public LagEvidence collect(String trigger) {
            collects++;
            CountDownLatch g = gate;
            if (g != null) {
                try {
                    g.await();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
            return evidence(null).withTrigger(trigger);
        }

        @Override
        public boolean sparkInstalled() {
            return spark;
        }

        @Override
        public SparkRun profile(int seconds) {
            profiled.add(seconds);
            return run;
        }

        @Override
        public Optional<LagEvidence.TpsPoint> current() {
            return current;
        }
    }

    private static void engine() throws Exception {
        OpsTestKit.Host h = new OpsTestKit.Host();
        try {
            FakeCollector c = new FakeCollector();
            AtomicLong clock = new AtomicLong(1_700_000_000_000L);
            LagDetective d = new LagDetective(h.host, () -> c, clock::get, Runnable::run, h.host.moduleDataDir("lag-detective"));
            check(d.latest().isEmpty() && d.history().isEmpty() && !d.running() && d.progress() == null, "empty at the start");
            LagDetective.Result started = d.start("manual", "alice");
            check(started.ok() && !d.running() && d.latest().isPresent(), "a diagnosis ran (direct executor): " + started);
            LagDiagnosis first = d.latest().get();
            check(first.sparkUsed() && first.trigger().equals("manual") && first.suspects().get(0).name().equals("HeavyPlugin") && c.profiled.equals(List.of(15)), "with the spark profile, 15 seconds by default");
            check(h.audited("LAG_DIAGNOSIS_STARTED") && h.audit.stream().anyMatch(a -> a.startsWith("LAG_DIAGNOSIS|id=" + first.id()) && a.contains("top=plugin:HeavyPlugin") && a.endsWith("|alice")), "audited: " + h.audit);
            check(d.byId(first.id()).isPresent() && d.byId("nope").isEmpty(), "by id");
            // settings
            h.config.put(LagDetective.KEY_SECONDS, 99L);
            check(d.settings().profileSeconds() == 60, "profile length is capped");
            h.config.put(LagDetective.KEY_SECONDS, 20L);
            d.start("api", "bob");
            check(c.profiled.get(1) == 20, "configured profile length");
            // spark switched off in the settings: heuristics, with the reason
            h.config.put(LagDetective.KEY_SPARK, false);
            d.start("manual", "alice");
            check(!d.latest().get().sparkUsed() && d.latest().get().sparkNote().contains("switched off") && c.profiled.size() == 2, "spark off in the settings");
            h.config.put(LagDetective.KEY_SPARK, true);
            // no spark installed
            c.spark = false;
            d.start("manual", "alice");
            check(!d.latest().get().sparkUsed() && d.latest().get().sparkNote().contains("not installed") && c.profiled.size() == 2, "no spark: says so, falls back");
            c.spark = true;
            // spark failed / unreadable profile
            c.run = LagCollector.SparkRun.failed("spark did not save a profile in time.");
            d.start("manual", "alice");
            check(!d.latest().get().sparkUsed() && d.latest().get().sparkNote().contains("did not save"), "failed profile: heuristics, reason shown");
            c.run = new LagCollector.SparkRun(true, "", new byte[] {1, 2, 3});
            d.start("manual", "alice");
            check(!d.latest().get().sparkUsed() && d.latest().get().sparkNote().contains("could not be read"), "unreadable profile: " + d.latest().get().sparkNote());
            c.run = null;
            d.start("manual", "alice");
            check(!d.latest().get().sparkUsed(), "a collector that returns nothing is survived");
            c.run = new LagCollector.SparkRun(true, "", sample());
            // history is capped at 20, newest first, ids unique, persisted
            for (int i = 0; i < 25; i++) {
                clock.addAndGet(1000);
                d.start("manual", "alice");
            }
            check(d.history().size() == 20 && d.history().stream().map(LagDiagnosis::id).distinct().count() == 20, "twenty entries, unique ids");
            for (int i = 1; i < 20; i++) {
                check(d.history().get(i - 1).time() >= d.history().get(i).time(), "newest first");
            }
            LagDetective reloaded = new LagDetective(h.host, () -> c, clock::get, Runnable::run, h.host.moduleDataDir("lag-detective"));
            check(reloaded.history().size() == 20 && reloaded.latest().get().id().equals(d.latest().get().id()) && reloaded.latest().get().toJson().equals(d.latest().get().toJson()), "history survives a restart");
            Files.writeString(h.host.moduleDataDir("lag-detective").resolve("history.json"), "[{\"id\":\"a\",\"suspects\":[1,{\"name\":2}]},{\"x\":1},7,");
            check(new LagDetective(h.host, () -> c, clock::get, Runnable::run, h.host.moduleDataDir("lag-detective")).history().isEmpty(), "a damaged history file is ignored");
            Files.writeString(h.host.moduleDataDir("lag-detective").resolve("history.json"), "[{\"id\":\"a\",\"suspects\":[1,{\"name\":2}]},{\"x\":1},7]");
            check(new LagDetective(h.host, () -> c, clock::get, Runnable::run, h.host.moduleDataDir("lag-detective")).history().size() == 1, "damaged entries are skipped, good ones kept");
            // no collector
            LagDetective none = new LagDetective(h.host, () -> null, clock::get, Runnable::run, h.host.moduleDataDir("lag-none"));
            check(!none.start("manual", "x").ok() && none.runNow("manual", "x") == null, "not available without a collector");
            // single flight with a real worker thread
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newSingleThreadExecutor();
            try {
                FakeCollector slow = new FakeCollector();
                slow.gate = new CountDownLatch(1);
                LagDetective async = new LagDetective(h.host, () -> slow, clock::get, pool, h.host.moduleDataDir("lag-async"));
                check(async.start("manual", "alice").ok() && async.running(), "starts in the background");
                check(!async.start("manual", "bob").ok() && async.start("manual", "bob").message().contains("already running") && async.runNow("manual", "x") == null, "only one at a time");
                long wait = System.currentTimeMillis();
                while (async.progress() == null && System.currentTimeMillis() - wait < 2000) {
                    Thread.sleep(10);
                }
                check(async.progress() != null && async.progress().step().length() > 3 && async.progress().trigger().equals("manual"), "progress is visible");
                slow.gate.countDown();
                wait = System.currentTimeMillis();
                while (async.running() && System.currentTimeMillis() - wait < 5000) {
                    Thread.sleep(10);
                }
                check(!async.running() && async.latest().isPresent() && async.progress() == null, "finished");
                check(async.start("manual", "alice").ok(), "can start again");
                wait = System.currentTimeMillis();
                while (async.running() && System.currentTimeMillis() - wait < 5000) {
                    Thread.sleep(10);
                }
            } finally {
                pool.shutdownNow();
            }
            // an exception in the collector is contained and releases the lock
            LagCollector boom = new LagCollector() {
                @Override
                public LagEvidence collect(String trigger) {
                    throw new IllegalStateException("boom");
                }

                @Override
                public boolean sparkInstalled() {
                    return false;
                }

                @Override
                public SparkRun profile(int seconds) {
                    return null;
                }

                @Override
                public Optional<LagEvidence.TpsPoint> current() {
                    return Optional.empty();
                }
            };
            LagDetective bad = new LagDetective(h.host, () -> boom, clock::get, Runnable::run, h.host.moduleDataDir("lag-boom"));
            bad.start("manual", "alice");
            check(!bad.running() && bad.latest().isEmpty() && h.audited("LAG_DIAGNOSIS_FAILED") && !h.warnings.isEmpty(), "a failing collector is contained");
        } finally {
            h.close();
        }
    }

    private static void autoTrigger() throws Exception {
        OpsTestKit.Host h = new OpsTestKit.Host();
        try {
            FakeCollector c = new FakeCollector();
            AtomicLong clock = new AtomicLong(1_700_000_000_000L);
            LagDetective d = new LagDetective(h.host, () -> c, clock::get, Runnable::run, h.host.moduleDataDir("lag-detective"));
            long t = clock.get();
            c.current = Optional.of(new LagEvidence.TpsPoint(t, 10, 90, 50));
            for (int i = 0; i < 5; i++) {
                c.current = Optional.of(new LagEvidence.TpsPoint(t + i * 10_000L, 10, 90, 50));
                d.autoCheck();
            }
            check(d.history().isEmpty(), "off by default");
            c.current = Optional.of(new LagEvidence.TpsPoint(t + 60_000L, 10, 90, 50));
            h.config.put(LagDetective.KEY_AUTO, true);
            h.config.put(LagDetective.KEY_SAMPLES, 4L);
            d.autoCheck();
            d.autoCheck();
            d.autoCheck();
            check(d.history().isEmpty(), "the same sample is not counted twice");
            h.config.put(LagDetective.KEY_SAMPLES, 3L);
            c.current = Optional.of(new LagEvidence.TpsPoint(t + 70_000L, 20, 20, 50));
            d.autoCheck();
            long base = t + 100_000L;
            clock.set(base);
            c.current = Optional.of(new LagEvidence.TpsPoint(base, 10, 90, 50));
            d.autoCheck();
            c.current = Optional.of(new LagEvidence.TpsPoint(base + 10_000, 10, 90, 50));
            d.autoCheck();
            check(d.history().isEmpty(), "two bad checks are not enough (three needed)");
            c.current = Optional.of(new LagEvidence.TpsPoint(base + 20_000, 19.9, 20, 50));
            d.autoCheck();
            c.current = Optional.of(new LagEvidence.TpsPoint(base + 30_000, 10, 90, 50));
            d.autoCheck();
            c.current = Optional.of(new LagEvidence.TpsPoint(base + 40_000, 10, 90, 50));
            d.autoCheck();
            check(d.history().isEmpty(), "a good sample in between resets the count");
            c.current = Optional.of(new LagEvidence.TpsPoint(base + 50_000, 10, 90, 50));
            d.autoCheck();
            check(d.history().size() == 1 && d.latest().get().trigger().equals("auto") && h.notes.stream().anyMatch(n -> n.startsWith("Lag detective ran by itself")), "three bad checks in a row start a diagnosis, staff are told");
            check(h.audit.stream().anyMatch(a -> a.startsWith("LAG_DIAGNOSIS|") && a.endsWith("|lag-detective")), "audited as the detective itself");
            // cool-down of 30 minutes
            for (int i = 0; i < 10; i++) {
                c.current = Optional.of(new LagEvidence.TpsPoint(base + 60_000L + i * 10_000L, 10, 90, 50));
                clock.set(base + 60_000L + i * 10_000L);
                d.autoCheck();
            }
            check(d.history().size() == 1, "no second diagnosis within the cool-down");
            clock.set(base + 31 * 60_000L);
            for (int i = 0; i < 3; i++) {
                c.current = Optional.of(new LagEvidence.TpsPoint(base + 31 * 60_000L + i * 10_000L, 10, 90, 50));
                d.autoCheck();
            }
            check(d.history().size() == 2, "after the cool-down it runs again");
            // MSPT alone counts; unknown TPS (0) does not
            h.config.put(LagDetective.KEY_COOLDOWN, 1L);
            clock.addAndGet(5 * 60_000L);
            for (int i = 0; i < 3; i++) {
                c.current = Optional.of(new LagEvidence.TpsPoint(clock.get() + i * 10_000L, 0, 90, 50));
                d.autoCheck();
            }
            check(d.history().size() == 2, "an unknown TPS (0) is not 'bad'");
            for (int i = 0; i < 3; i++) {
                c.current = Optional.of(new LagEvidence.TpsPoint(clock.get() + 100_000L + i * 10_000L, 19.8, 80, 50));
                d.autoCheck();
            }
            check(d.history().size() == 3, "high MSPT with fine TPS counts");
            // nothing without a current value
            c.current = Optional.empty();
            d.autoCheck();
        } finally {
            h.close();
        }
    }

    // ------------------------------------------------------------------ module

    private static void module() throws Exception {
        OpsTestKit.Host h = new OpsTestKit.Host();
        try {
            FakeCollector c = new FakeCollector();
            AtomicLong clock = new AtomicLong(1_700_000_000_000L);
            LagDetectiveModule module = new LagDetectiveModule(() -> c, clock::get, Runnable::run);
            module.onEnable(h.host);
            check(LagDetective.Holder.current() == module.engine(), "installed for the MCP tool and the Intelligence page");
            FeatureRegistry registry = new FeatureRegistry(List.<java.util.function.Supplier<FeatureModule>>of(() -> new LagDetectiveModule(() -> c, clock::get, Runnable::run)), name -> false);
            check(registry.problems().isEmpty(), "registry accepts the module: " + registry.problems());
            check(module.routes().get(0).permission().equals("dash.web.lag.read") && module.routes().stream().filter(r -> r.methods().contains("POST")).allMatch(r -> r.permission().equals("dash.web.lag.write")), "permissions");
            check(module.routes().stream().filter(FeatureModule.Route::mainAdminOnly).map(FeatureModule.Route::path).toList().equals(List.of("/lag-detective/settings")), "settings are main-admin-only");
            check(module.apiEndpoints().size() == 3 && module.apiEndpoints().stream().filter(e -> e.methods().contains("POST")).allMatch(e -> e.permission().equals("dash.web.lag.write") && e.scope().equals("write")), "API endpoints and scopes");
            check(module.backgroundJobs().get(0).periodMillis() == 10_000 && !module.translations().isEmpty() && module.navItems().size() == 1, "job, texts, nav");

            // empty page
            String page = OpsTestKit.call(module, "GET", "/lag-detective", Map.of(), Map.of()).body();
            check(page.contains("No diagnosis yet") && page.contains("Why is it lagging now?") && page.contains("spark available") && page.contains("/intelligence"), "empty page");
            String api = OpsTestKit.api(module, "GET", "diagnosis", Map.of()).body();
            check(api.contains("\"diagnosis\":null") && api.contains("\"running\":false"), "API without a diagnosis: " + api);
            check(McpJson.asObject(McpJson.parseObject(McpAnswer(Map.of()).text()).get("diagnosis")) == null && McpAnswer(Map.of()).text().contains("note"), "MCP says there is none yet");

            // run
            FeatureResponse run = OpsTestKit.call(module, "POST", "/lag-detective/run", Map.of(), Map.of());
            check(!run.body().contains("e=1") && module.engine().latest().isPresent(), "run through the page: " + run.body());
            page = OpsTestKit.call(module, "GET", "/lag-detective", Map.of(), Map.of()).body();
            check(page.contains("Latest diagnosis") && page.contains("HeavyPlugin uses 60%") && page.contains("Recommended action:") && page.contains("Facts behind it") && page.contains("measured with spark")
                    && page.contains("Impact 60") && page.contains("Last diagnoses"), "page with the diagnosis");
            String id = module.engine().latest().get().id();
            check(OpsTestKit.call(module, "GET", "/lag-detective", Map.of("id", id), Map.of()).body().contains("Earlier diagnosis"), "an older diagnosis by id");
            check(OpsTestKit.call(module, "GET", "/lag-detective", Map.of("id", "x".repeat(100)), Map.of()).body().contains("No diagnosis yet"), "an unknown or oversized id shows nothing and does not crash");
            api = OpsTestKit.api(module, "GET", "diagnosis", Map.of()).body();
            check(api.contains("\"sparkUsed\":true") && api.contains("HeavyPlugin") && api.contains("recommendation"), "API with the diagnosis");
            check(OpsTestKit.api(module, "GET", "diagnosis", Map.of("id", "nope")).body().contains("\"diagnosis\":null"), "API unknown id");
            String hist = OpsTestKit.api(module, "GET", "history", Map.of()).body();
            check(hist.contains(id) && hist.contains("\"headline\"") && !hist.contains("recommendation"), "history API lists without details");
            check(OpsTestKit.api(module, "POST", "run", Map.of()).body().contains("\"ok\":true"), "API run");
            // rate limit
            int refused = 0;
            for (int i = 0; i < 12; i++) {
                if (OpsTestKit.call(module, "POST", "/lag-detective/run", Map.of(), Map.of()).body().contains("m=rate")) {
                    refused++;
                }
            }
            check(refused >= 3 && h.audited("LAG_DIAGNOSIS_REFUSED"), "runs are rate limited: " + refused);
            clock.addAndGet(11 * 60_000L);
            check(!OpsTestKit.call(module, "POST", "/lag-detective/run", Map.of(), Map.of()).body().contains("m=rate"), "a window");

            // hostile plugin name is escaped
            c.run = new LagCollector.SparkRun(true, "", sampleWithPlugin("<img src=x onerror=alert(1)>"));
            clock.addAndGet(11 * 60_000L);
            OpsTestKit.call(module, "POST", "/lag-detective/run", Map.of(), Map.of());
            page = OpsTestKit.call(module, "GET", "/lag-detective", Map.of(), Map.of()).body();
            check(!page.contains("<img src=x") && page.contains("&lt;img src=x"), "plugin names are escaped");

            // settings
            Map<String, String> good = new java.util.LinkedHashMap<>(Map.of("auto", "1", "tps", "16", "mspt", "55", "samples", "4", "cooldown", "20", "spark", "1", "seconds", "12"));
            FeatureResponse saved = OpsTestKit.call(module, "POST", "/lag-detective/settings", Map.of(), good);
            check(saved.body().contains("m=saved") && h.config.get(LagDetective.KEY_AUTO).equals(true) && h.config.get(LagDetective.KEY_SAMPLES).equals(4L) && h.audited("LAG_SETTINGS_CHANGED") && !h.notes.isEmpty(), "settings saved");
            for (Map.Entry<String, String> bad : Map.of("tps", "0", "mspt", "5", "samples", "100", "cooldown", "-1", "seconds", "2").entrySet()) {
                Map<String, String> form = new java.util.LinkedHashMap<>(good);
                form.put(bad.getKey(), bad.getValue());
                FeatureResponse r = OpsTestKit.call(module, "POST", "/lag-detective/settings", Map.of(), form);
                check(r.body().contains("e=1") && h.config.get(LagDetective.KEY_SAMPLES).equals(4L), "bad " + bad.getKey() + " refused");
            }
            // the job runs the automatic check
            c.current = Optional.of(new LagEvidence.TpsPoint(1, 5, 99, 1));
            module.backgroundJobs().get(0).task().run(h.host);
            // MCP
            McpResult latest = McpAnswer(Map.of());
            check(!latest.error() && latest.structured().get("diagnosis") != null, "MCP latest");
            McpResult list = McpAnswer(Map.of("view", "history"));
            check(!list.error() && McpJson.asArray(list.structured().get("history")).size() >= 3, "MCP history");
            McpResult one = McpAnswer(Map.of("id", id));
            check(Map.class.isInstance(one.structured().get("diagnosis")), "MCP by id");
            check(McpAnswer(Map.of("id", "nope")).structured().get("note").toString().contains("No diagnosis with that id"), "MCP unknown id");
            check(!McpAnswer(Map.of()).text().contains("<script"), "MCP text is JSON");
            module.onDisable();
            check(LagDetective.Holder.current() == null && McpAnswer(Map.of()).error(), "holder cleared; the tool says not running");
        } finally {
            h.close();
        }
    }

    private static McpResult McpAnswer(Map<String, Object> args) {
        return LagDetectiveModule.mcpDiagnosis(args);
    }

    private static byte[] sampleWithPlugin(String plugin) {
        Out thread = new Out().string(1, "Server thread").packedDoubles(4, 1000);
        thread.message(3, node("net.minecraft.server.MinecraftServer", "tickServer", 1000, 1));
        thread.message(3, node("com.example.Evil", "run", 900));
        thread.packedInts(5, 0);
        Out data = new Out().message(1, new Out().varintField(2, 0).varintField(11, 10000).varintField(12, 200)).message(2, thread);
        data.message(3, new Out().string(1, "com.example.Evil").string(2, plugin));
        return data.done();
    }
}
