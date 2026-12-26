package dash;

import dash.playeredit.EntityTraits;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.Item;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Phantom;
import org.bukkit.entity.Player;
import org.bukkit.entity.Sheep;
import org.bukkit.entity.Slime;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Villager;
import org.bukkit.entity.WanderingTrader;
import org.bukkit.inventory.ItemStack;

import java.lang.reflect.Method;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reads the {@link EntityTraits} of one entity on Paper. Variants (wool colour, coat, profession ...) are read through the
 * getter the entity's class has: the API changed several of these from enums to registry types, and the plugin runs on both.
 */
final class PaperEntityTraits {
    /** Getters that name a variant, in the order they are tried. */
    private static final String[] VARIANTS = {"getColor", "getVariant", "getCatType", "getRabbitType", "getFoxType", "getMainGene", "getProfession", "getVillagerProfession", "getBodyColor"};

    private final Map<Class<?>, Optional<Method>> variantGetters = new ConcurrentHashMap<>();
    private final Map<Class<?>, Optional<Method>> leashGetters = new ConcurrentHashMap<>();

    EntityTraits of(Entity e, String type) {
        try {
            return read(e, type);
        } catch (RuntimeException | LinkageError ex) {
            return EntityTraits.NONE;
        }
    }

    private EntityTraits read(Entity e, String type) {
        int f = 0;
        String variant = "";
        String item = "";
        int amount = 0;
        int size = 0;
        if (Compat.customName(e) != null) {
            f |= EntityTraits.NAMED;
        }
        if (!e.isEmpty()) {
            f |= EntityTraits.RIDDEN;
            for (Entity p : e.getPassengers()) {
                if (p instanceof Player) {
                    f |= EntityTraits.PLAYER_ABOARD;
                }
            }
        }
        if (e.isInsideVehicle()) {
            f |= EntityTraits.RIDDEN;
        }
        if (e instanceof LivingEntity le) {
            f |= living(le);
            variant = variant(e);
            if (e instanceof Slime s) {
                size = s.getSize();
            } else if (e instanceof Phantom p) {
                size = p.getSize();
            }
        } else if (e instanceof Item i) {
            ItemStack stack = i.getItemStack();
            item = key(stack.getType());
            amount = stack.getAmount();
            if (stack.hasItemMeta() || stack.getType().getMaxDurability() > 0 || !Compat.willAge(i)) {
                f |= EntityTraits.SPECIAL_ITEM;
            }
        } else if (e instanceof ExperienceOrb orb) {
            amount = orb.getExperience();
        } else if (e instanceof AbstractArrow a) {
            f |= a.isInBlock() ? EntityTraits.STUCK : 0;
        } else if (e instanceof ItemFrame frame) {
            ItemStack stack = frame.getItem();
            item = stack.getType() == Material.AIR ? "" : key(stack.getType());
        } else if (e instanceof Minecart) {
            f |= Tag.RAILS.isTagged(e.getLocation().getBlock().getType()) || Tag.RAILS.isTagged(e.getLocation().subtract(0, 1, 0).getBlock().getType()) ? EntityTraits.ON_RAIL : 0;
        } else if (type.endsWith("boat") || type.endsWith("raft")) {
            f |= leashed(e) ? EntityTraits.LEASHED : 0;
        } else if (e instanceof org.bukkit.entity.FallingBlock b) {
            item = key(b.getBlockData().getMaterial());
        } else if (e instanceof org.bukkit.entity.ThrowableProjectile t) {
            item = key(t.getItem().getType());
        }
        return new EntityTraits(f, variant, item, amount, size);
    }

    private int living(LivingEntity e) {
        int f = 0;
        if (e.isLeashed()) {
            f |= EntityTraits.LEASHED;
        }
        if (e instanceof Ageable a && !a.isAdult()) {
            f |= EntityTraits.BABY;
        }
        if (e instanceof Tameable t && t.isTamed()) {
            f |= EntityTraits.TAMED;
        }
        // Paper answers with the mob's own "persistence required" switch here, so a plain cow is not persistent
        if (e instanceof Mob m && !m.getRemoveWhenFarAway()) {
            f |= EntityTraits.PERSISTENT;
        }
        if (e.isInvulnerable() || (e instanceof Mob && !e.hasAI()) || (e instanceof IronGolem g && g.isPlayerCreated())) {
            f |= EntityTraits.PLACED;
        }
        if (e instanceof WanderingTrader || (e instanceof Villager v && trades(v))) {
            f |= EntityTraits.TRADES;
        }
        if (e instanceof Sheep s && s.isSheared()) {
            f |= EntityTraits.SHEARED;
        }
        return f;
    }

    /** A job or experience is enough; asking for the offers would create them. */
    private boolean trades(Villager v) {
        if (v.getVillagerExperience() > 0) {
            return true;
        }
        String p = variant(v);
        return !p.isEmpty() && !p.endsWith("none") && !p.endsWith("nitwit");
    }

    private boolean leashed(Entity e) {
        Method m = getter(leashGetters, e.getClass(), "isLeashed");
        try {
            return m != null && Boolean.TRUE.equals(m.invoke(e));
        } catch (ReflectiveOperationException | RuntimeException ex) {
            return false;
        }
    }

    private String variant(Entity e) {
        Method m = getter(variantGetters, e.getClass(), VARIANTS);
        if (m == null) {
            return "";
        }
        try {
            Object v = m.invoke(e);
            if (v instanceof Enum<?> n) {
                return n.name().toLowerCase(Locale.ROOT);
            }
            if (v instanceof Keyed k) {
                return k.getKey().getKey();
            }
            return "";
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            return "";
        }
    }

    /** The first of the named getters the class has; looked up through its public interfaces, the implementation is not accessible. */
    private static Method getter(Map<Class<?>, Optional<Method>> cache, Class<?> type, String... names) {
        return cache.computeIfAbsent(type, c -> {
            for (String n : names) {
                try {
                    Method m = c.getMethod(n);
                    if (m.getReturnType() != void.class) {
                        return Optional.of(m);
                    }
                } catch (NoSuchMethodException | SecurityException ignored) {
                    // the next name
                }
            }
            return Optional.empty();
        }).orElse(null);
    }

    private static String key(Material m) {
        return m.getKey().toString();
    }
}
