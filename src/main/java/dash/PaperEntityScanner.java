package dash;

import dash.playeredit.EntityRules;
import dash.playeredit.PlayerEditPlatform;
import dash.playeredit.PlayerEditRules;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Reads the loaded entities for the entity page on Paper: the world is walked in batches, one per server tick, of at most
 * {@link #BATCH} entities and {@link #BUDGET_NANOS}, so a scan never stalls a tick; the web thread waits a bounded time for
 * the result.
 * Everything the page shows comes from the game itself: the display name of the type from the game's language
 * ({@code translationKey}), the category from the game's spawn category and the entity interfaces, the spawn egg from the
 * item registry. The plugin is compiled against an older API than the one it runs on, so every optional call is guarded.
 */
final class PaperEntityScanner {
    /** Entities read per server tick. */
    static final int BATCH = 2_500;
    /** Time one batch may take on the server thread. */
    static final long BUDGET_NANOS = 4_000_000L;
    private static final long TIMEOUT_SECONDS = 20;
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    private static final PlayerEditPlatform.EntityScan EMPTY = new PlayerEditPlatform.EntityScan(List.of(), 0, false, List.of());

    private final JavaPlugin plugin;
    private final Map<String, String> labels = new ConcurrentHashMap<>();
    private final Map<String, Boolean> eggs = new ConcurrentHashMap<>();
    private final PaperEntityTraits traits = new PaperEntityTraits();
    private volatile Object maxHealthAttribute;
    private volatile boolean maxHealthLooked;

    PaperEntityScanner(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    PlayerEditPlatform.EntityScan scan(String world, String type, int cap) {
        if (!plugin.isEnabled()) {
            return EMPTY;
        }
        PlayerEditPlatform.EntityScan s = await(new Job(world == null ? "" : world, type == null ? "" : type, Math.max(1, Math.min(PlayerEditRules.ENTITY_SCAN_CAP, cap)), null));
        return s == null ? EMPTY : s;
    }

    /** Hands every loaded entity to {@code visitor}, without a cap; false when the server did not answer in time. */
    boolean visit(String world, Consumer<PlayerEditPlatform.EntityView> visitor) {
        return plugin.isEnabled() && await(new Job(world == null ? "" : world, "", Integer.MAX_VALUE, visitor)) != null;
    }

    PlayerEditPlatform.EntityView one(String id) {
        Entity e = Bukkit.getEntity(UUID.fromString(id));
        return e == null || !e.isValid() ? null : view(e, key(e.getType()), Worlds.name(e.getWorld()));
    }

    private PlayerEditPlatform.EntityScan await(Job job) {
        try {
            if (Bukkit.isPrimaryThread()) {
                while (!job.step()) {
                    // one thread, nothing to yield to
                }
                return job.result();
            }
            Bukkit.getScheduler().runTask(plugin, job);
            return job.future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            job.cancelled = true;
            return null;
        } catch (Exception ex) {
            job.cancelled = true;
            return null;
        }
    }

    /** One scan; {@link #run()} does one batch and schedules itself for the next tick until the world is read. */
    private final class Job implements Runnable {
        final CompletableFuture<PlayerEditPlatform.EntityScan> future = new CompletableFuture<>();
        volatile boolean cancelled;
        private final String world;
        private final String type;
        private final int limit;
        private final Consumer<PlayerEditPlatform.EntityView> visitor;
        private final List<PlayerEditPlatform.EntityView> out = new ArrayList<>();
        private final Set<String> worldNames = new LinkedHashSet<>();
        private Iterator<World> worlds;
        private List<Entity> batch = List.of();
        private int pos;
        private String worldName = "";
        private int seen;
        private boolean truncated;

        Job(String world, String type, int limit, Consumer<PlayerEditPlatform.EntityView> visitor) {
            this.visitor = visitor;
            this.world = world;
            this.type = type;
            this.limit = limit;
        }

        @Override
        public void run() {
            if (cancelled) {
                return;
            }
            try {
                if (step()) {
                    future.complete(result());
                } else {
                    Bukkit.getScheduler().runTask(plugin, this);
                }
            } catch (Throwable ex) {
                future.completeExceptionally(ex);
            }
        }

        PlayerEditPlatform.EntityScan result() {
            return new PlayerEditPlatform.EntityScan(out, seen, truncated, new ArrayList<>(worldNames));
        }

        /** Reads up to {@link #BATCH} entities or for {@link #BUDGET_NANOS}; true when every world is done. */
        boolean step() {
            if (worlds == null) {
                worlds = new ArrayList<>(Worlds.all()).iterator();
            }
            int budget = BATCH;
            long end = System.nanoTime() + BUDGET_NANOS;
            while (budget > 0) {
                if (pos >= batch.size()) {
                    if (!worlds.hasNext()) {
                        return true;
                    }
                    World w = worlds.next();
                    worldNames.add(Worlds.name(w));
                    pos = 0;
                    if (!world.isEmpty() && !world.equals(Worlds.name(w))) {
                        batch = List.of();
                        continue;
                    }
                    worldName = Worlds.name(w);
                    batch = w.getEntities();
                    if (truncated) {
                        // past the cap only the count matters: no need to look at every entity
                        seen += batch.size();
                        batch = List.of();
                    }
                    continue;
                }
                if ((budget & 31) == 0 && budget < BATCH && System.nanoTime() >= end) {
                    return false;
                }
                Entity e = batch.get(pos++);
                budget--;
                if (e.isDead()) { // isValid() also looks up the chunk, which costs more than everything else here
                    continue;
                }
                seen++;
                String t = key(e.getType());
                if (!PlayerEditRules.typeMatches(t, type)) {
                    continue;
                }
                if (visitor != null) {
                    visitor.accept(view(e, t, worldName));
                    continue;
                }
                if (out.size() >= limit) {
                    truncated = true;
                    seen += batch.size() - pos;
                    pos = batch.size();
                    continue;
                }
                out.add(view(e, t, worldName));
            }
            return false;
        }
    }

    // ------------------------------------------------------------------ one entity

    private PlayerEditPlatform.EntityView view(Entity e, String type, String world) {
        Location l = e.getLocation();
        boolean player = e instanceof Player;
        String name = "";
        try {
            name = plain(Compat.customName(e), 100);
        } catch (RuntimeException | LinkageError ignored) {
            // no name
        }
        if (player) {
            name = ((Player) e).getName();
        }
        double health = Double.NaN;
        double max = Double.NaN;
        if (e instanceof LivingEntity le) {
            health = le.getHealth();
            max = maxHealth(le);
        }
        return new PlayerEditPlatform.EntityView(e.getUniqueId().toString(), type, name, world, l.getX(), l.getY(), l.getZ(), e.getTicksLived(),
                health, player, label(e, type), category(e, player), max, detail(e), egg(type), traits.of(e, type));
    }

    private String label(Entity e, String type) {
        return labels.computeIfAbsent(type, k -> {
            try {
                String key = Compat.translationKey(e.getType());
                String text = PlayerEditRules.plain(PLAIN.serialize(Component.translatable(key)), 80);
                if (!text.isBlank() && !text.equals(key) && !text.startsWith("entity.")) {
                    return text;
                }
            } catch (RuntimeException | LinkageError ignored) {
                // fall back to the id below
            }
            return PlayerEditRules.prettyName(type);
        });
    }

    /** The game's own classification: players, item stacks, projectiles, mobs (hostile by spawn category), vehicles, the rest. */
    private static String category(Entity e, boolean player) {
        boolean mob = e instanceof org.bukkit.entity.Mob;
        boolean hostile = false;
        if (mob) {
            try {
                hostile = "MONSTER".equals(e.getSpawnCategory().name());
            } catch (RuntimeException | LinkageError ex) {
                hostile = e instanceof org.bukkit.entity.Enemy;
            }
        }
        return EntityRules.classify(player, e instanceof org.bukkit.entity.Item, e instanceof org.bukkit.entity.Projectile, mob, hostile,
                e instanceof org.bukkit.entity.Vehicle);
    }

    private boolean egg(String type) {
        return eggs.computeIfAbsent(type, k -> {
            try {
                return Material.matchMaterial(k + "_spawn_egg") != null;
            } catch (RuntimeException | LinkageError ex) {
                return Boolean.FALSE;
            }
        });
    }

    private String detail(Entity e) {
        try {
            if (e instanceof org.bukkit.entity.Item item) {
                ItemStack stack = item.getItemStack();
                return itemName(stack) + " \u00d7 " + stack.getAmount();
            }
            if (e instanceof ExperienceOrb orb) {
                return orb.getExperience() + " XP";
            }
        } catch (RuntimeException | LinkageError ignored) {
            // no detail
        }
        return "";
    }

    private String itemName(ItemStack stack) {
        String id = key(stack.getType());
        return labels.computeIfAbsent("item:" + id, k -> {
            try {
                String text = PlayerEditRules.plain(PLAIN.serialize(Component.translatable(Compat.translationKey(stack.getType()))), 80);
                if (!text.isBlank() && !text.startsWith("item.") && !text.startsWith("block.")) {
                    return text;
                }
            } catch (RuntimeException | LinkageError ignored) {
                // fall back to the id below
            }
            return PlayerEditRules.prettyName(id);
        });
    }

    /** The effective maximum health of a living entity from the registry's max_health attribute; NaN when unknown. */
    private double maxHealth(LivingEntity e) {
        try {
            if (!maxHealthLooked) {
                for (Object o : org.bukkit.Registry.ATTRIBUTE) {
                    if (o instanceof Keyed k && PlayerEditRules.sameAttribute(k.getKey().toString(), "max_health")) {
                        maxHealthAttribute = o;
                        break;
                    }
                }
                maxHealthLooked = true;
            }
            Object attribute = maxHealthAttribute;
            if (attribute != null) {
                org.bukkit.attribute.AttributeInstance instance = e.getAttribute((org.bukkit.attribute.Attribute) attribute);
                if (instance != null) {
                    return instance.getValue();
                }
            }
        } catch (RuntimeException | LinkageError ignored) {
            // unknown
        }
        return Double.NaN;
    }

    // ------------------------------------------------------------------ removing a list

    PlayerEditPlatform.BulkRemove remove(List<String> ids) {
        if (!plugin.isEnabled()) {
            return PlayerEditPlatform.BulkRemove.fail("The server did not answer.");
        }
        CompletableFuture<PlayerEditPlatform.BulkRemove> done = new CompletableFuture<>();
        Runnable task = () -> {
            try {
                done.complete(removeNow(ids));
            } catch (Throwable ex) {
                done.completeExceptionally(ex);
            }
        };
        try {
            if (Bukkit.isPrimaryThread()) {
                task.run();
            } else {
                Bukkit.getScheduler().runTask(plugin, task);
            }
            return done.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return PlayerEditPlatform.BulkRemove.fail("The server did not answer.");
        } catch (Exception ex) {
            return PlayerEditPlatform.BulkRemove.fail("The server did not answer.");
        }
    }

    private PlayerEditPlatform.BulkRemove removeNow(List<String> ids) {
        if (dash.pumpkin.Pumpkin.active()) {
            return new PlayerEditPlatform.BulkRemove(false, dash.pumpkin.PumpkinItems.NO_REMOVE, 0, 0, 0, "");
        }
        int removed = 0;
        int missing = 0;
        int players = 0;
        Map<String, Integer> tally = new LinkedHashMap<>();
        for (String id : ids) {
            Entity e = Bukkit.getEntity(UUID.fromString(id));
            if (e == null) {
                missing++;
            } else if (e instanceof Player) {
                players++;
            } else {
                tally.merge(key(e.getType()), 1, Integer::sum);
                e.remove();
                removed++;
            }
        }
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, Integer> t : tally.entrySet()) {
            if (text.length() > 0) {
                text.append(", ");
            }
            text.append(t.getKey()).append(" x").append(t.getValue());
        }
        return new PlayerEditPlatform.BulkRemove(true, "", removed, missing, players, text.toString());
    }

    /** Removes entities in order until the time is used up; runs on the server thread. */
    PlayerEditPlatform.Batch removeBatch(List<String> ids, Predicate<PlayerEditPlatform.EntityView> allowed, long budgetNanos) {
        if (dash.pumpkin.Pumpkin.active()) {
            return new PlayerEditPlatform.Batch(ids.size(), 0, 0, ids.size(), new LinkedHashMap<>());
        }
        long end = System.nanoTime() + budgetNanos;
        int processed = 0;
        int removed = 0;
        int missing = 0;
        int skipped = 0;
        Map<String, Integer> types = new LinkedHashMap<>();
        for (String id : ids) {
            if (processed > 0 && System.nanoTime() >= end) {
                break;
            }
            processed++;
            Entity e = Bukkit.getEntity(UUID.fromString(id));
            if (e == null || !e.isValid()) {
                missing++;
                continue;
            }
            String type = key(e.getType());
            if (e instanceof Player || !allowed.test(view(e, type, Worlds.name(e.getWorld())))) {
                skipped++;
                continue;
            }
            e.remove();
            removed++;
            types.merge(type, 1, Integer::sum);
        }
        return new PlayerEditPlatform.Batch(processed, removed, missing, skipped, types);
    }

    // ------------------------------------------------------------------ helpers

    private static String key(Object keyed) {
        return keyed instanceof Keyed k ? k.getKey().toString() : String.valueOf(keyed).toLowerCase(java.util.Locale.ROOT);
    }

    private static String plain(Component c, int max) {
        return c == null ? "" : PlayerEditRules.plain(PLAIN.serialize(c), max);
    }
}
