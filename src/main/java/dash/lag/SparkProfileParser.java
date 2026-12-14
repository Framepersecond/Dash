package dash.lag;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Reads a spark sampler profile ({@code .sparkprofile}: the protobuf message {@code SamplerData}) and reduces it to a
 * {@link SparkProfile}: which plugins and which parts of the server spent how much of the server thread's busy time. A
 * tiny protobuf reader is included, so no dependency is needed. Only the fields the summary uses are read (SamplerData:
 * metadata 1, threads 2, class_sources 3; ThreadNode: name 1, children 3, times 4, children_refs 5; StackTraceNode:
 * class_name 3, method_name 4, times 8, children_refs 9; metadata: start_time 2, end_time 11, number_of_ticks 12), so a
 * newer spark that adds fields still parses. Malformed input throws {@link IllegalArgumentException}; it never loops or
 * allocates without bound (size, depth and node counts are limited).
 */
public final class SparkProfileParser {
    static final int MAX_BYTES = 64 * 1024 * 1024;
    static final int MAX_NODES = 2_000_000;
    static final int MAX_DEPTH = 600;
    private static final double MIN_REPORT_PERCENT = 0.5;

    private SparkProfileParser() {
    }

    /** Parses a profile; accepts the raw protobuf bytes or a gzip-compressed copy. */
    public static SparkProfile parse(byte[] data) {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("The profile is empty.");
        }
        byte[] raw = data;
        if (data.length > 2 && (data[0] & 0xff) == 0x1f && (data[1] & 0xff) == 0x8b) {
            raw = gunzip(data);
        }
        if (raw.length > MAX_BYTES) {
            throw new IllegalArgumentException("The profile is too large.");
        }
        try {
            return summarize(raw);
        } catch (IndexOutOfBoundsException | NegativeArraySizeException ex) {
            throw new IllegalArgumentException("The profile is damaged.");
        }
    }

    private static byte[] gunzip(byte[] data) {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(data))) {
            byte[] out = in.readNBytes(MAX_BYTES + 1);
            if (out.length > MAX_BYTES) {
                throw new IllegalArgumentException("The profile is too large.");
            }
            return out;
        } catch (IOException ex) {
            throw new IllegalArgumentException("The profile could not be unpacked.");
        }
    }

    // ------------------------------------------------------------------ message structure

    private static final class Node {
        String className = "";
        String methodName = "";
        double total;
        int[] children = new int[0];
    }

    private static final class ThreadData {
        String name = "";
        double total;
        boolean totalKnown;
        final List<Node> nodes = new ArrayList<>();
        int[] roots = new int[0];
    }

    private static SparkProfile summarize(byte[] raw) {
        Reader top = new Reader(raw, 0, raw.length);
        long start = 0;
        long end = 0;
        int ticks = 0;
        List<ThreadData> threads = new ArrayList<>();
        Map<String, String> sources = new HashMap<>();
        int totalNodes = 0;
        while (top.more()) {
            int tag = top.tag();
            switch (tag) {
                case 1 << 3 | 2 -> {
                    Reader meta = top.message();
                    while (meta.more()) {
                        int t = meta.tag();
                        if (t == (2 << 3)) {
                            start = meta.varint();
                        } else if (t == (11 << 3)) {
                            end = meta.varint();
                        } else if (t == (12 << 3)) {
                            ticks = (int) meta.varint();
                        } else {
                            meta.skip(t);
                        }
                    }
                }
                case 2 << 3 | 2 -> {
                    ThreadData thread = readThread(top.message());
                    totalNodes += thread.nodes.size();
                    if (totalNodes > MAX_NODES) {
                        throw new IllegalArgumentException("The profile has too many entries.");
                    }
                    threads.add(thread);
                }
                case 3 << 3 | 2 -> {
                    Reader entry = top.message();
                    String key = "";
                    String value = "";
                    while (entry.more()) {
                        int t = entry.tag();
                        if (t == (1 << 3 | 2)) {
                            key = entry.string();
                        } else if (t == (2 << 3 | 2)) {
                            value = entry.string();
                        } else {
                            entry.skip(t);
                        }
                    }
                    if (!key.isEmpty() && !value.isEmpty() && sources.size() < 200_000) {
                        sources.put(key, value);
                    }
                }
                default -> top.skip(tag);
            }
        }
        if (threads.isEmpty()) {
            throw new IllegalArgumentException("The profile has no thread data.");
        }
        ThreadData main = threads.get(0);
        for (ThreadData t : threads) {
            if (t.name.toLowerCase(Locale.ROOT).contains("server thread")) {
                main = t;
                break;
            }
            if (t.total > main.total) {
                main = t;
            }
        }
        return analyse(main, sources, Math.max(0, end - start), ticks);
    }

    private static ThreadData readThread(Reader in) {
        ThreadData thread = new ThreadData();
        List<int[]> refs = new ArrayList<>();
        while (in.more()) {
            int tag = in.tag();
            switch (tag) {
                case 1 << 3 | 2 -> thread.name = in.string();
                case 3 << 3 | 2 -> thread.nodes.add(readNode(in.message()));
                case 4 << 3 | 2, 4 << 3 | 1 -> {
                    thread.total += tag == (4 << 3 | 2) ? in.packedDoubleSum() : in.fixed64Double();
                    thread.totalKnown = true;
                }
                case 5 << 3 | 2 -> refs.add(in.packedInts());
                case 5 << 3 -> refs.add(new int[] {(int) in.varint()});
                default -> in.skip(tag);
            }
        }
        thread.roots = concat(refs);
        return thread;
    }

    /** Roots of a thread whose profile has no explicit root list: the nodes nobody else points to. */
    private static int[] unreferenced(List<Node> nodes) {
        boolean[] referenced = new boolean[nodes.size()];
        for (Node n : nodes) {
            for (int c : n.children) {
                if (c >= 0 && c < referenced.length) {
                    referenced[c] = true;
                }
            }
        }
        int[] out = new int[nodes.size()];
        int count = 0;
        for (int i = 0; i < referenced.length; i++) {
            if (!referenced[i]) {
                out[count++] = i;
            }
        }
        return java.util.Arrays.copyOf(out, count);
    }

    private static Node readNode(Reader in) {
        Node node = new Node();
        List<int[]> refs = new ArrayList<>();
        while (in.more()) {
            int tag = in.tag();
            switch (tag) {
                case 3 << 3 | 2 -> node.className = in.string();
                case 4 << 3 | 2 -> node.methodName = in.string();
                case 8 << 3 | 2 -> node.total += in.packedDoubleSum();
                case 8 << 3 | 1 -> node.total += in.fixed64Double();
                case 9 << 3 | 2 -> refs.add(in.packedInts());
                case 9 << 3 -> refs.add(new int[] {(int) in.varint()});
                default -> in.skip(tag);
            }
        }
        node.children = concat(refs);
        return node;
    }

    private static int[] concat(List<int[]> parts) {
        int n = 0;
        for (int[] p : parts) {
            n += p.length;
        }
        int[] out = new int[n];
        int at = 0;
        for (int[] p : parts) {
            System.arraycopy(p, 0, out, at, p.length);
            at += p.length;
        }
        return out;
    }

    // ------------------------------------------------------------------ analysis

    private static final Map<String, String> CATEGORY_LABELS = new LinkedHashMap<>();

    static {
        CATEGORY_LABELS.put("entities", "Entities (mobs, items, vehicles)");
        CATEGORY_LABELS.put("block-entities", "Block entities (hoppers, furnaces, chests)");
        CATEGORY_LABELS.put("redstone", "Redstone and block updates");
        CATEGORY_LABELS.put("chunks", "Chunk loading and generation");
        CATEGORY_LABELS.put("lighting", "Lighting");
        CATEGORY_LABELS.put("network", "Network and packets");
        CATEGORY_LABELS.put("other", "Other server work");
    }

    /** The category of a server frame, or null when the frame does not tell. */
    static String categoryOf(String cls, String method) {
        if (cls.startsWith("net.minecraft.world.level.block.entity") || method.equals("tickBlockEntities") || cls.contains("HopperBlockEntity")) {
            return "block-entities";
        }
        if (cls.startsWith("net.minecraft.world.entity") || cls.contains("EntityTickList") || method.equals("tickNonPassenger")
                || cls.startsWith("net.minecraft.world.level.entity")) {
            return "entities";
        }
        if (cls.contains("NeighborUpdater") || cls.contains("RedStoneWire") || cls.startsWith("net.minecraft.world.level.redstone")
                || cls.contains("ObserverBlock") || cls.contains("PistonBase")) {
            return "redstone";
        }
        if (cls.contains("LightEngine") || cls.toLowerCase(Locale.ROOT).contains("starlight") || cls.contains("LightChunk")) {
            return "lighting";
        }
        if (cls.contains("ChunkMap") || cls.contains("ServerChunkCache") || cls.contains("ChunkHolder") || cls.contains("ChunkGenerator")
                || cls.contains("ChunkStatus") || cls.startsWith("ca.spottedleaf.moonrise") || cls.contains("ChunkLoad")
                || cls.startsWith("net.minecraft.world.level.chunk") || cls.contains("ChunkTask")) {
            return "chunks";
        }
        if (cls.startsWith("net.minecraft.network") || cls.contains("ServerGamePacketListenerImpl") || cls.contains("ServerConnectionListener")) {
            return "network";
        }
        return null;
    }

    /** Frames where the thread only waits for the next tick: their time is not work. */
    static boolean idle(String cls, String method) {
        return method.equals("parkNanos") || method.equals("park") || method.equals("sleep") || method.equals("waitForTasks")
                || (method.equals("wait") && (cls.equals("java.lang.Object") || cls.endsWith(".Object")))
                || method.equals("onSpinWait");
    }

    private static SparkProfile analyse(ThreadData thread, Map<String, String> sources, long durationMillis, int ticks) {
        List<Node> nodes = thread.nodes;
        if (thread.roots.length == 0 && !nodes.isEmpty()) {
            thread.roots = unreferenced(nodes);
        }
        double total = thread.totalKnown ? thread.total : 0;
        if (!thread.totalKnown) {
            for (int root : thread.roots) {
                if (root >= 0 && root < nodes.size()) {
                    total += nodes.get(root).total;
                }
            }
        }
        double[] idleBox = new double[1];
        Map<String, Double> plugins = new HashMap<>();
        Map<String, Double> categories = new HashMap<>();
        Map<String, double[]> hotspots = new HashMap<>();
        Map<String, Map<String, double[]>> pluginHot = new HashMap<>();
        // iterative walk: frame = {node index, depth}; plugin and category context travel in parallel stacks
        int[] stackNode = new int[nodes.size() + thread.roots.length + 8];
        int[] stackDepth = new int[stackNode.length];
        String[] stackPlugin = new String[stackNode.length];
        String[] stackCat = new String[stackNode.length];
        int sp = 0;
        boolean[] seen = new boolean[nodes.size()];
        for (int root : thread.roots) {
            if (root >= 0 && root < nodes.size() && sp < stackNode.length) {
                stackNode[sp] = root;
                stackDepth[sp] = 0;
                stackPlugin[sp] = null;
                stackCat[sp] = null;
                sp++;
            }
        }
        while (sp > 0) {
            sp--;
            int index = stackNode[sp];
            int depth = stackDepth[sp];
            String pluginCtx = stackPlugin[sp];
            String catCtx = stackCat[sp];
            if (seen[index] || depth > MAX_DEPTH) {
                continue;
            }
            seen[index] = true;
            Node node = nodes.get(index);
            if (idle(node.className, node.methodName)) {
                idleBox[0] += node.total;
                continue;
            }
            String source = sources.get(node.className);
            String plugin = pluginCtx;
            if (plugin == null && source != null && !source.isBlank()) {
                plugin = source;
                plugins.merge(source, node.total, Double::sum);
            }
            if (catCtx == null || plugin == null) {
                String own = categoryOf(node.className, node.methodName);
                if (own != null) {
                    catCtx = own;
                }
            }
            double childSum = 0;
            for (int child : node.children) {
                if (child >= 0 && child < nodes.size()) {
                    childSum += nodes.get(child).total;
                    if (sp < stackNode.length && !seen[child]) {
                        stackNode[sp] = child;
                        stackDepth[sp] = depth + 1;
                        stackPlugin[sp] = plugin;
                        stackCat[sp] = catCtx;
                        sp++;
                    }
                }
            }
            double self = Math.max(0, node.total - childSum);
            if (self > 0) {
                String key = node.className + "." + node.methodName;
                hotspots.computeIfAbsent(key + "\u0000" + (plugin == null ? "" : plugin), k -> new double[1])[0] += self;
                if (plugin != null) {
                    pluginHot.computeIfAbsent(plugin, k -> new HashMap<>()).computeIfAbsent(key, k -> new double[1])[0] += self;
                } else {
                    categories.merge(catCtx == null ? "other" : catCtx, self, Double::sum);
                }
            }
        }
        double busy = total - idleBox[0];
        if (busy <= 0) {
            busy = total;
        }
        final double base = busy > 0 ? busy : 1;
        List<SparkProfile.PluginCost> pluginList = new ArrayList<>();
        for (Map.Entry<String, Double> e : plugins.entrySet()) {
            double percent = e.getValue() * 100.0 / base;
            if (percent < MIN_REPORT_PERCENT) {
                continue;
            }
            List<SparkProfile.Hotspot> top = new ArrayList<>();
            Map<String, double[]> hot = pluginHot.getOrDefault(e.getKey(), Map.of());
            hot.entrySet().stream().sorted((a, b) -> Double.compare(b.getValue()[0], a.getValue()[0])).limit(3)
                    .forEach(h -> top.add(new SparkProfile.Hotspot(h.getKey(), e.getKey(), h.getValue()[0], h.getValue()[0] * 100.0 / base)));
            pluginList.add(new SparkProfile.PluginCost(e.getKey(), e.getValue(), percent, top));
        }
        pluginList.sort(Comparator.comparingDouble(SparkProfile.PluginCost::millis).reversed());
        List<SparkProfile.Category> categoryList = new ArrayList<>();
        for (Map.Entry<String, String> label : CATEGORY_LABELS.entrySet()) {
            double millis = categories.getOrDefault(label.getKey(), 0.0);
            double percent = millis * 100.0 / base;
            if (percent >= MIN_REPORT_PERCENT) {
                categoryList.add(new SparkProfile.Category(label.getKey(), label.getValue(), millis, percent));
            }
        }
        categoryList.sort(Comparator.comparingDouble(SparkProfile.Category::millis).reversed());
        List<SparkProfile.Hotspot> hot = new ArrayList<>();
        hotspots.entrySet().stream().sorted((a, b) -> Double.compare(b.getValue()[0], a.getValue()[0])).limit(8).forEach(h -> {
            String[] parts = h.getKey().split("\u0000", -1);
            hot.add(new SparkProfile.Hotspot(parts[0], parts.length > 1 ? parts[1] : "", h.getValue()[0], h.getValue()[0] * 100.0 / base));
        });
        return new SparkProfile(durationMillis, ticks, thread.name, total, busy, pluginList, categoryList, hot);
    }

    // ------------------------------------------------------------------ protobuf reader

    /** Reads one protobuf message (a slice of the buffer); every length is checked against the slice. */
    static final class Reader {
        private final byte[] buf;
        private int pos;
        private final int end;

        Reader(byte[] buf, int start, int end) {
            this.buf = buf;
            this.pos = start;
            this.end = end;
        }

        boolean more() {
            return pos < end;
        }

        int tag() {
            long value = varint();
            if (value <= 0 || value > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("The profile is damaged.");
            }
            return (int) value;
        }

        long varint() {
            long result = 0;
            for (int shift = 0; shift < 70; shift += 7) {
                if (pos >= end) {
                    throw new IllegalArgumentException("The profile is damaged.");
                }
                int b = buf[pos++] & 0xff;
                result |= (long) (b & 0x7f) << shift;
                if ((b & 0x80) == 0) {
                    return result;
                }
            }
            throw new IllegalArgumentException("The profile is damaged.");
        }

        private int length() {
            long len = varint();
            if (len < 0 || len > end - pos) {
                throw new IllegalArgumentException("The profile is damaged.");
            }
            return (int) len;
        }

        Reader message() {
            int len = length();
            Reader sub = new Reader(buf, pos, pos + len);
            pos += len;
            return sub;
        }

        String string() {
            int len = length();
            String s = new String(buf, pos, len, StandardCharsets.UTF_8);
            pos += len;
            return s;
        }

        double fixed64Double() {
            if (end - pos < 8) {
                throw new IllegalArgumentException("The profile is damaged.");
            }
            long bits = 0;
            for (int i = 7; i >= 0; i--) {
                bits = (bits << 8) | (buf[pos + i] & 0xffL);
            }
            pos += 8;
            double d = Double.longBitsToDouble(bits);
            return Double.isNaN(d) || Double.isInfinite(d) || d < 0 ? 0 : d;
        }

        double packedDoubleSum() {
            int len = length();
            if (len % 8 != 0) {
                throw new IllegalArgumentException("The profile is damaged.");
            }
            double sum = 0;
            int stop = pos + len;
            while (pos < stop) {
                sum += fixed64Double();
            }
            return sum;
        }

        int[] packedInts() {
            int len = length();
            int stop = pos + len;
            int[] out = new int[Math.min(len, 1 << 20)];
            int n = 0;
            Reader sub = new Reader(buf, pos, stop);
            while (sub.more()) {
                long v = sub.varint();
                if (n == out.length) {
                    throw new IllegalArgumentException("The profile has too many entries.");
                }
                out[n++] = (int) v;
            }
            pos = stop;
            return java.util.Arrays.copyOf(out, n);
        }

        void skip(int tag) {
            switch (tag & 7) {
                case 0 -> varint();
                case 1 -> advance(8);
                case 2 -> advance(length());
                case 5 -> advance(4);
                default -> throw new IllegalArgumentException("The profile is damaged.");
            }
        }

        private void advance(int n) {
            if (n < 0 || n > end - pos) {
                throw new IllegalArgumentException("The profile is damaged.");
            }
            pos += n;
        }
    }
}
