package dash;

import dash.playeredit.EntityMapTiles;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Color;
import org.bukkit.HeightMap;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Reads the ground for the entity map on Paper. On the server thread it only copies chunks that are loaded anyway (never loads
 * or generates one) and stops after {@link #BUDGET_NANOS} per tick; finding the top blocks and their map colours runs on the
 * web thread, on the copies.
 */
final class PaperEntityGround {
    static final long BUDGET_NANOS = 2_000_000L;
    private static final long TIMEOUT_SECONDS = 8;
    private static final int NOTHING = -1;

    private final JavaPlugin plugin;

    PaperEntityGround(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    /** The loaded chunks of a world; null when the server thread did not get to it in time. */
    long[] loaded(String world) {
        return hop(done -> {
            World w = Bukkit.getWorld(world);
            Chunk[] chunks = w == null ? new Chunk[0] : w.getLoadedChunks();
            long[] out = new long[chunks.length];
            for (int i = 0; i < out.length; i++) {
                out[i] = EntityMapTiles.pack(chunks[i].getX(), chunks[i].getZ());
            }
            done.complete(out);
        });
    }

    List<EntityMapTiles.Ground> read(String world, int chunkX, int chunkZ, int size) {
        Copy copy = new Copy(world, chunkX, chunkZ, size);
        List<ChunkSnapshot> snapshots = hop(done -> {
            copy.done = done;
            copy.run();
        });
        if (snapshots == null) {
            copy.cancelled = true;
            return null;
        }
        List<EntityMapTiles.Ground> out = new ArrayList<>();
        Map<BlockData, Integer> colours = new IdentityHashMap<>();
        for (ChunkSnapshot s : snapshots) {
            out.add(top(s, copy.minY, copy.maxY, copy.roof, colours));
        }
        return out;
    }

    /** Where somebody can stand in this column; null when its chunk is not loaded or the server thread did not get to it in time. */
    Integer standing(String world, int x, int z) {
        return hop(done -> {
            World w = Bukkit.getWorld(world);
            if (w == null || !w.isChunkLoaded(x >> 4, z >> 4)) {
                done.complete(null);
                return;
            }
            done.complete(EntityMapTiles.standing(w.getMinHeight(), w.getHighestBlockYAt(x, z, HeightMap.WORLD_SURFACE),
                    w.getEnvironment() == World.Environment.NETHER, y -> footing(w.getBlockAt(x, y, z))));
        });
    }

    private static EntityMapTiles.Footing footing(Block b) {
        String name = b.getType().name().toLowerCase(Locale.ROOT);
        if (EntityMapTiles.hurts(name)) {
            return EntityMapTiles.Footing.BAD;
        }
        if (!b.isPassable()) {
            return EntityMapTiles.Footing.GROUND;
        }
        boolean wet = switch (name) {
            case "water", "bubble_column", "kelp", "kelp_plant", "seagrass", "tall_seagrass" -> true;
            default -> b.getBlockData() instanceof Waterlogged l && l.isWaterlogged();
        };
        return wet ? EntityMapTiles.Footing.WATER : EntityMapTiles.Footing.OPEN;
    }

    private interface Task<T> {
        void run(CompletableFuture<T> done);
    }

    private <T> T hop(Task<T> task) {
        if (!plugin.isEnabled()) {
            return null;
        }
        CompletableFuture<T> done = new CompletableFuture<>();
        try {
            Bukkit.getScheduler().runTask(plugin, () -> {
                try {
                    task.run(done);
                } catch (Throwable ex) {
                    done.completeExceptionally(ex);
                }
            });
            return done.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception ex) {
            return null;
        }
    }

    /** Copies the loaded chunks of the square, a few per tick. */
    private final class Copy implements Runnable {
        final String world;
        final int x0;
        final int z0;
        final int size;
        final List<ChunkSnapshot> out = new ArrayList<>();
        volatile boolean cancelled;
        CompletableFuture<List<ChunkSnapshot>> done;
        int pos;
        volatile int minY;
        volatile int maxY;
        volatile boolean roof;

        Copy(String world, int x0, int z0, int size) {
            this.world = world;
            this.x0 = x0;
            this.z0 = z0;
            this.size = size;
        }

        @Override
        public void run() {
            if (cancelled) {
                return;
            }
            try {
                World w = Bukkit.getWorld(world);
                if (w == null) {
                    done.complete(out);
                    return;
                }
                minY = w.getMinHeight();
                maxY = w.getMaxHeight();
                roof = w.getEnvironment() == World.Environment.NETHER;
                long end = System.nanoTime() + BUDGET_NANOS;
                while (pos < size * size) {
                    int cx = x0 + pos % size;
                    int cz = z0 + pos / size;
                    pos++;
                    if (w.isChunkLoaded(cx, cz)) {
                        out.add(w.getChunkAt(cx, cz).getChunkSnapshot(true, false, false));
                    }
                    if (System.nanoTime() >= end && pos < size * size) {
                        Bukkit.getScheduler().runTask(plugin, this);
                        return;
                    }
                }
                done.complete(out);
            } catch (Throwable ex) {
                done.completeExceptionally(ex);
            }
        }
    }

    private static EntityMapTiles.Ground top(ChunkSnapshot s, int minY, int maxY, boolean roof, Map<BlockData, Integer> colours) {
        int[] colour = new int[256];
        int[] height = new int[256];
        int[] water = new int[256];
        for (int i = 0; i < 256; i++) {
            int x = i & 15;
            int z = i >> 4;
            int y = Math.min(maxY - 1, s.getHighestBlockYAt(x, z));
            if (roof) {
                // under the bedrock ceiling: go down to the first open space, then on to the ground below it
                y = Math.min(y, 122);
                while (y > minY && !s.getBlockType(x, y, z).isAir()) {
                    y--;
                }
            }
            colour[i] = NOTHING;
            for (; y >= minY; y--) {
                BlockData b = s.getBlockData(x, y, z);
                int c = colours.computeIfAbsent(b, PaperEntityGround::colour);
                if (c < 0) {
                    continue; // glass, air and the like: look through
                }
                colour[i] = c;
                height[i] = y;
                if (b.getMaterial() == Material.WATER) {
                    int depth = 1;
                    while (depth < 20 && y - depth >= minY && s.getBlockType(x, y - depth, z) == Material.WATER) {
                        depth++;
                    }
                    water[i] = depth;
                }
                break;
            }
        }
        return new EntityMapTiles.Ground(s.getX(), s.getZ(), colour, height, water);
    }

    /** The game's own map colour of a block; negative for blocks a map does not show. */
    private static int colour(BlockData b) {
        try {
            if (b.getMaterial().isAir()) {
                return NOTHING;
            }
            Color c = b.getMapColor();
            return c == null || c.asRGB() == 0 ? NOTHING : c.asRGB();
        } catch (RuntimeException | LinkageError ex) {
            return NOTHING;
        }
    }
}
