package dash.playeredit;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/**
 * The ground of the entity map as small PNG tiles: one tile covers {@link #CHUNKS} x {@link #CHUNKS} chunks with one pixel per
 * block. The platform only hands over the colour and height of the top blocks of chunks that are loaded anyway; shading,
 * palette and the PNG itself are made here, on the web thread. Chunks that are not loaded stay transparent.
 *
 * <p>Tiles are cached for {@link #TTL_MILLIS} and the cache is bounded, so many viewers cost one sampling.
 */
public final class EntityMapTiles {
    /** Chunks along one edge of a tile. */
    public static final int CHUNKS = 8;
    public static final int SIZE = CHUNKS * 16;
    public static final long TTL_MILLIS = 60_000L;
    private static final int MAX_TILES = 512;

    /**
     * The top blocks of one loaded chunk, row by row (z, then x): colour as 0xRRGGBB (negative: nothing there), height, and how
     * deep the water is (0 for land).
     */
    public record Ground(int chunkX, int chunkZ, int[] colour, int[] height, int[] water) {
    }

    /** What a block means to somebody who is to be put on it: free space, something to stand on, water, or a place that hurts. */
    public enum Footing {
        OPEN, GROUND, WATER, BAD
    }

    /** The answer of {@link #standing} when there is no place to stand in a column. */
    public static final int NO_PLACE = Integer.MIN_VALUE;

    private static final java.util.Set<String> HURTS = java.util.Set.of("lava", "fire", "soul_fire", "campfire", "soul_campfire", "magma_block", "cactus", "powder_snow",
            "sweet_berry_bush", "wither_rose", "pointed_dripstone", "end_portal", "end_gateway", "nether_portal");

    /** Whether nobody should be put into or onto the block with this name (without the namespace); fences and walls count because they are higher than a block. */
    public static boolean hurts(String block) {
        return HURTS.contains(block) || block.endsWith("_fence") || block.endsWith("_wall") || block.endsWith("_fence_gate");
    }

    /**
     * The height for the feet of a player in one column. Under the open sky that is on top of the highest block or on the water;
     * in a world with a {@code roof} it is the highest ground below the ceiling with two free blocks above it.
     *
     * @param top the highest block of the column
     * @return {@link #NO_PLACE} when the ground hurts or there is none
     */
    public static int standing(int minY, int top, boolean roof, java.util.function.IntFunction<Footing> at) {
        int free = roof ? 0 : 2;
        for (int y = roof ? Math.min(top, ROOF_START) : top; y >= minY; y--) {
            Footing f = at.apply(y);
            if (f == Footing.OPEN) {
                free++;
            } else if (free >= 2) {
                return f == Footing.BAD ? NO_PLACE : y + 1;
            } else {
                free = 0; // still in the ceiling, or a gap too low to stand in
            }
        }
        return NO_PLACE;
    }

    /** Below the bedrock ceiling of the nether; the map looks for the ground from here too. */
    private static final int ROOF_START = 122;

    private record Tile(byte[] png, long at) {
    }

    private final Map<String, Tile> cache = new LinkedHashMap<>(64, .75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Tile> eldest) {
            return size() > MAX_TILES;
        }
    };

    public byte[] cached(String world, int tx, int tz, long now) {
        return cached(world, tx, tz, now, TTL_MILLIS);
    }

    /** Like {@link #cached(String, int, int, long)}, for a caller that wants the picture to be younger than {@code maxAge}. */
    public synchronized byte[] cached(String world, int tx, int tz, long now, long maxAge) {
        Tile t = cache.get(key(world, tx, tz));
        return t != null && now - t.at < Math.min(maxAge, TTL_MILLIS) && now >= t.at ? t.png : null;
    }

    public synchronized void store(String world, int tx, int tz, byte[] png, long now) {
        cache.put(key(world, tx, tz), new Tile(png, now));
    }

    private static String key(String world, int tx, int tz) {
        return world + "|" + tx + "|" + tz;
    }

    /** Draws a tile. Land gets the shading maps use (lighter when it rises to the north-west, darker when it falls), water gets darker with its depth. */
    public static byte[] png(int tx, int tz, List<Ground> chunks) {
        int[] rgb = new int[SIZE * SIZE];
        int[] height = new int[SIZE * SIZE];
        int[] water = new int[SIZE * SIZE];
        java.util.Arrays.fill(rgb, -1);
        for (Ground g : chunks) {
            int ox = (g.chunkX() - tx * CHUNKS) * 16;
            int oz = (g.chunkZ() - tz * CHUNKS) * 16;
            if (ox < 0 || oz < 0 || ox >= SIZE || oz >= SIZE || g.colour().length < 256 || g.height().length < 256 || g.water().length < 256) {
                continue;
            }
            for (int i = 0; i < 256; i++) {
                int at = (oz + (i >> 4)) * SIZE + ox + (i & 15);
                rgb[at] = g.colour()[i];
                height[at] = g.height()[i];
                water[at] = g.water()[i];
            }
        }
        Map<Integer, Integer> palette = new LinkedHashMap<>();
        byte[] index = new byte[SIZE * SIZE];
        for (int z = 0; z < SIZE; z++) {
            for (int x = 0; x < SIZE; x++) {
                int at = z * SIZE + x;
                if (rgb[at] < 0) {
                    continue; // index 0: transparent
                }
                int c = shade(rgb[at], factor(rgb, height, water, x, z));
                Integer p = palette.get(c);
                if (p == null) {
                    if (palette.size() >= 255) {
                        c = nearest(palette, c);
                        p = palette.get(c);
                    } else {
                        p = palette.size() + 1;
                        palette.put(c, p);
                    }
                }
                index[at] = (byte) (int) p;
            }
        }
        return encode(index, palette);
    }

    private static double factor(int[] rgb, int[] height, int[] water, int x, int z) {
        int at = z * SIZE + x;
        if (water[at] > 0) {
            return water[at] <= 2 ? 1.0 : water[at] <= 6 ? .9 : water[at] <= 14 ? .8 : .7;
        }
        int slope = delta(rgb, height, at, x, z, 0, 1) * 2 + delta(rgb, height, at, x, z, 1, 0);
        return slope > 3 ? 1.12 : slope > 0 ? 1.06 : slope < -3 ? .74 : slope < 0 ? .86 : .97;
    }

    /** How much higher this block is than its neighbour in the north or west; at the edge of the tile the opposite side is used. */
    private static int delta(int[] rgb, int[] height, int at, int x, int z, int dx, int dz) {
        int n = x - dx >= 0 && z - dz >= 0 ? at - dx - dz * SIZE : -1;
        if (n >= 0 && rgb[n] >= 0) {
            return clamp(height[at] - height[n]);
        }
        int s = x + dx < SIZE && z + dz < SIZE ? at + dx + dz * SIZE : -1;
        return s >= 0 && rgb[s] >= 0 ? clamp(height[s] - height[at]) : 0;
    }

    private static int clamp(int v) {
        return Math.max(-4, Math.min(4, v));
    }

    /** The map colours are meant for paper maps and very strong; a quarter towards grey keeps the entity symbols readable on top. */
    private static int shade(int c, double f) {
        double r = (c >> 16) & 255;
        double g = (c >> 8) & 255;
        double b = c & 255;
        double grey = (r * .3 + g * .59 + b * .11) * .7 + 32;
        return channel(r, grey, f) << 16 | channel(g, grey, f) << 8 | channel(b, grey, f);
    }

    private static int channel(double v, double grey, double f) {
        return Math.max(0, Math.min(255, (int) ((v + (grey - v) * .26) * f)));
    }

    private static int nearest(Map<Integer, Integer> palette, int c) {
        int best = c;
        long dist = Long.MAX_VALUE;
        for (int p : palette.keySet()) {
            long dr = ((p >> 16) & 255) - ((c >> 16) & 255);
            long dg = ((p >> 8) & 255) - ((c >> 8) & 255);
            long db = (p & 255) - (c & 255);
            long d = dr * dr + dg * dg + db * db;
            if (d < dist) {
                dist = d;
                best = p;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ PNG (indexed colour, index 0 transparent)

    private static byte[] encode(byte[] index, Map<Integer, Integer> palette) {
        byte[] raw = new byte[(SIZE + 1) * SIZE];
        for (int z = 0; z < SIZE; z++) {
            System.arraycopy(index, z * SIZE, raw, z * (SIZE + 1) + 1, SIZE);
        }
        byte[] plte = new byte[(palette.size() + 1) * 3];
        palette.forEach((c, i) -> {
            plte[i * 3] = (byte) (c >> 16);
            plte[i * 3 + 1] = (byte) (c >> 8);
            plte[i * 3 + 2] = (byte) (int) c;
        });
        ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
        try {
            DataOutputStream d = new DataOutputStream(out);
            d.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'});
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            DataOutputStream h = new DataOutputStream(head);
            h.writeInt(SIZE);
            h.writeInt(SIZE);
            h.write(new byte[] {8, 3, 0, 0, 0});
            chunk(d, "IHDR", head.toByteArray());
            chunk(d, "PLTE", plte);
            chunk(d, "tRNS", new byte[] {0});
            chunk(d, "IDAT", deflate(raw));
            chunk(d, "IEND", new byte[0]);
        } catch (IOException ex) {
            throw new IllegalStateException(ex); // memory streams do not fail
        }
        return out.toByteArray();
    }

    private static byte[] deflate(byte[] raw) {
        Deflater deflater = new Deflater(6);
        try {
            deflater.setInput(raw);
            deflater.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
            byte[] buf = new byte[4096];
            while (!deflater.finished()) {
                out.write(buf, 0, deflater.deflate(buf));
            }
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }

    private static void chunk(DataOutputStream out, String type, byte[] data) throws IOException {
        byte[] name = type.getBytes(StandardCharsets.US_ASCII);
        out.writeInt(data.length);
        out.write(name);
        out.write(data);
        CRC32 crc = new CRC32();
        crc.update(name);
        crc.update(data);
        out.writeInt((int) crc.getValue());
    }

    /** The tiles that hold at least one of the loaded chunks (pairs x, z packed as the platforms hand them over), nearest to 0,0 first. */
    public static List<int[]> tilesOf(long[] chunks, int max) {
        Map<Long, int[]> tiles = new HashMap<>();
        for (long c : chunks) {
            int tx = Math.floorDiv((int) c, CHUNKS);
            int tz = Math.floorDiv((int) (c >> 32), CHUNKS);
            tiles.computeIfAbsent(pack(tx, tz), k -> new int[] {tx, tz, 0})[2]++;
        }
        return tiles.values().stream().sorted(java.util.Comparator.comparingInt((int[] t) -> Math.abs(t[0]) + Math.abs(t[1])).thenComparingInt(t -> t[0]).thenComparingInt(t -> t[1])).limit(max).toList();
    }

    /** x in the low half, z in the high half. */
    public static long pack(int x, int z) {
        return (x & 0xffffffffL) | ((long) z << 32);
    }
}
