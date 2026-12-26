package dash.playeredit;

import java.util.Locale;

/**
 * What a platform knows about one entity besides its type and position: a set of flags, the variant the model uses (a sheep's
 * colour, a horse's coat, a villager's profession), the item it shows or is, an amount (stack size, experience) and a size
 * (slimes, phantoms). The protection switches of the removal tool and the cleanup suggestions only look at this record, never
 * at the game, so they decide the same way on every platform.
 */
public record EntityTraits(int flags, String variant, String item, int amount, int size) {
    public static final int NAMED = 1;
    public static final int TAMED = 1 << 1;
    /** On a lead. */
    public static final int LEASHED = 1 << 2;
    /** Rides something or carries something. */
    public static final int RIDDEN = 1 << 3;
    /** A player is among its passengers. */
    public static final int PLAYER_ABOARD = 1 << 4;
    /** The game was told to never let this mob despawn (name tag, picked up equipment, a plugin). */
    public static final int PERSISTENT = 1 << 5;
    /** A villager with a job or trading experience, or a wandering trader. */
    public static final int TRADES = 1 << 6;
    public static final int BABY = 1 << 7;
    /** A projectile that is stuck in a block. */
    public static final int STUCK = 1 << 8;
    /** A minecart that stands on a rail. */
    public static final int ON_RAIL = 1 << 9;
    /** An item stack with its own data: enchanted, named, damaged, filled. */
    public static final int SPECIAL_ITEM = 1 << 10;
    public static final int SHEARED = 1 << 11;
    /** A golem a player built, a mob without AI, an invulnerable entity: somebody put it there. */
    public static final int PLACED = 1 << 12;

    public static final EntityTraits NONE = new EntityTraits(0, "", "", 0, 0);

    public EntityTraits {
        variant = clean(variant);
        if (variant.equals("none")) {
            variant = ""; // a villager without a profession
        }
        item = clean(item);
    }

    public boolean has(int flag) {
        return (flags & flag) != 0;
    }

    /** Lower case id characters only: these values end up in JSON and choose colours, they are never shown as they are. */
    private static String clean(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        String v = s.toLowerCase(Locale.ROOT);
        return v.length() <= 80 && v.matches("[a-z0-9_:./-]+") ? v : "";
    }
}
