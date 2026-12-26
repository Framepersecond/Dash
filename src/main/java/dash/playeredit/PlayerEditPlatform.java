package dash.playeredit;

import java.util.List;
import java.util.Map;

/**
 * What the player editing and entity modules need from the server software: item details and slot edits, giving items
 * with data components, health/food/attributes and the loaded entities. Installed by the platform through
 * {@link Holder}; without one the modules answer "not available".
 *
 * <p>Every method runs its work on the server thread (bounded wait), validates with {@link PlayerEditRules} and the
 * game's own parsers, never runs a console command and never throws. Slot ids are the ones of
 * {@link PlayerEditRules#parseSlot}; item specs are vanilla {@code /give} syntax ({@code minecraft:dirt[max_stack_size=99]})
 * already normalised by {@link PlayerEditRules#normalizeSpec}.
 */
public interface PlayerEditPlatform {

    /** The item in {@code slot} of an online player; null when the player is not online or the server did not answer. */
    ItemView item(String player, String slot);

    /**
     * Changes one slot of an online player: {@code spec == null} clears it; an empty {@code spec} only sets the amount of
     * the item that is there; otherwise the slot gets a new item parsed from {@code spec} with {@code amount}.
     */
    Change setSlot(String player, String slot, String spec, int amount);

    /**
     * Gives {@code amount} items parsed from {@code spec} (split into stacks of the item's own maximum) to the inventory or
     * the ender chest; what does not fit is dropped at the player's feet when {@code dropRest} is set, else it is reported.
     */
    GiveResult give(String player, boolean enderChest, String spec, int amount, boolean dropRest);

    /** Health, food, saturation and every attribute the player has; null when the player is not online. */
    Stats stats(String player);

    /** Sets any of health, food level and saturation (null = unchanged), checked against the player's own limits. */
    Change setStats(String player, Double health, Integer food, Double saturation);

    /** Sets the base value of one attribute, checked against the attribute's own minimum and maximum. */
    Change setAttribute(String player, String attribute, double base);

    /**
     * Loaded entities, optionally only of one world ({@code world} empty = all) and of types containing {@code type}; at most
     * {@code cap} are returned ({@link EntityScan#truncated()} tells when there were more). Platforms read the world in
     * bounded batches where the server allows it, so a scan of the full cap never stalls a tick.
     */
    EntityScan entities(String world, String type, int cap);

    /**
     * Removes the entities with these UUIDs (players are skipped and counted, unknown ids are counted as missing). At most
     * {@link EntityRules#MAX_BULK} ids; platforms that cannot do it keep this default.
     */
    default BulkRemove removeEntities(List<String> ids) {
        return BulkRemove.fail("Removing the selection is not available on this server.");
    }

    /** Teleports the online player {@code player} to the entity with the UUID {@code entityId}. */
    Change teleportToEntity(String player, String entityId);

    /** Removes one entity (never a player). */
    Change removeEntity(String entityId);

    /** One loaded entity by its UUID, read fresh; null when it is not loaded any more. */
    default EntityView entity(String entityId) {
        return null;
    }

    /**
     * Hands every loaded entity of {@code world} (empty = all worlds) to {@code visitor} on the server thread, in batches with a
     * time budget per tick, without a cap. Returns false when the server did not answer or the walk was not complete.
     */
    default boolean visitEntities(String world, java.util.function.Consumer<EntityView> visitor) {
        EntityScan s = entities(world, "", PlayerEditRules.ENTITY_SCAN_CAP);
        if (s == null) {
            return false;
        }
        s.entities().forEach(visitor);
        return !s.truncated();
    }

    /**
     * Removes the entities with these UUIDs, in order, until {@code budgetNanos} are used up on the server thread (at least one is
     * always handled). {@code allowed} gets the fresh state of each entity; when it says no, and for every player, the entity
     * stays and counts as skipped. Null when the server did not answer.
     */
    default Batch removeBatch(List<String> ids, java.util.function.Predicate<EntityView> allowed, long budgetNanos) {
        return null;
    }

    /** Where the players that are online died last (the game remembers it for the recovery compass); empty when unknown. */
    default List<DeathSpot> deathSpots() {
        return List.of();
    }

    /** The chunks of {@code world} that are loaded right now, packed with {@link EntityMapTiles#pack}; null when the server did not answer. */
    default long[] loadedChunks(String world) {
        return new long[0];
    }

    /**
     * Colour and height of the top blocks of the chunks in the square of {@code size} chunks at {@code chunkX}/{@code chunkZ}. Only
     * chunks that are loaded anyway: a platform must never load or generate one for the map, and it must keep a time budget
     * per tick.
     */
    default List<EntityMapTiles.Ground> ground(String world, int chunkX, int chunkZ, int size) {
        return List.of();
    }

    /**
     * The height for the feet of a player at this block column ({@link EntityMapTiles#standing}); null when the chunk is not loaded
     * or the server did not answer. Never loads a chunk.
     */
    default Integer standing(String world, int x, int z) {
        return null;
    }

    // ------------------------------------------------------------------ item builder, registry, bulk edits (default: not available)

    /** Everything the inventory page shows about one online player (all slots of the inventory or the ender chest), read in one server-thread hop; null when the player is not online. */
    default Snapshot snapshot(String player, boolean enderChest) {
        return null;
    }

    /** The game's own version text ("26.3"), used to pick matching item icons; empty when unknown. */
    default String gameVersion() {
        return "";
    }

    /** Every obtainable item of the running game's registry (cached by the module); empty when the platform cannot list them. */
    default List<ItemCatalog.ItemInfo> itemCatalog() {
        return List.of();
    }

    /** Every enchantment of the running game; empty when the platform cannot list them. */
    default List<ItemCatalog.EnchantInfo> enchantmentCatalog() {
        return List.of();
    }

    /**
     * Builds the item of {@code draft} without giving it, with the game's own parser and typed calls, so the panel can show the
     * result and the problems before anything changes. {@code player} may be empty; with a player the preview also says how many of
     * the item fit into the inventory (or ender chest).
     */
    default Preview preview(String player, boolean enderChest, ItemDraft draft) {
        return Preview.fail("Player editing is not available.");
    }

    /** Like {@link #give(String, boolean, String, int, boolean)} for a structured draft. */
    default GiveResult give(String player, boolean enderChest, ItemDraft draft, int amount, boolean dropRest) {
        return draft.isPlain() ? give(player, enderChest, draft.spec(), amount, dropRest) : GiveResult.fail("Player editing is not available.");
    }

    /** Like {@link #setSlot(String, String, String, int)} for a structured draft (a new item in the slot). */
    default Change setSlot(String player, String slot, ItemDraft draft, int amount) {
        return draft.isPlain() ? setSlot(player, slot, draft.spec(), amount) : Change.fail("Player editing is not available.");
    }

    /** Swaps the items of two slots of one player. */
    default Change swapSlots(String player, String slotA, String slotB) {
        return Change.fail("Player editing is not available.");
    }

    /**
     * Sets the base value of several attributes at once: every value is checked first and nothing changes when one is wrong.
     * {@code Change.before/after} list the changed attributes as {@code key=value} pairs separated by commas.
     */
    default Change setAttributes(String player, Map<String, Double> values) {
        return Change.fail("Player editing is not available.");
    }

    // ------------------------------------------------------------------ data

    /**
     * One slot. {@code empty} slots carry only the slot id. The plain texts ({@code name}, {@code customName}, {@code lore}) are
     * for the audit log and tooltips; {@code nameRuns}/{@code loreRuns} carry the colors the game shows, {@code enchants} the
     * enchantments with their friendly names.
     */
    record ItemView(String slot, boolean empty, String id, String name, String customName, List<String> lore, int amount,
            int maxStack, List<String> enchantments, int damage, int maxDamage, List<String> components,
            List<RichText.Run> nameRuns, List<List<RichText.Run>> loreRuns, List<EnchantView> enchants, boolean unbreakable) {
        public ItemView {
            lore = lore == null ? List.of() : List.copyOf(lore);
            enchantments = enchantments == null ? List.of() : List.copyOf(enchantments);
            components = components == null ? List.of() : List.copyOf(components);
            nameRuns = nameRuns == null ? List.of() : List.copyOf(nameRuns);
            loreRuns = loreRuns == null ? List.of() : List.copyOf(loreRuns);
            enchants = enchants == null ? List.of() : List.copyOf(enchants);
            id = id == null ? "" : id;
            name = name == null ? "" : name;
            customName = customName == null ? "" : customName;
        }

        /** A slot with plain texts only (no colors, enchantments as text). */
        public ItemView(String slot, boolean empty, String id, String name, String customName, List<String> lore, int amount,
                int maxStack, List<String> enchantments, int damage, int maxDamage, List<String> components) {
            this(slot, empty, id, name, customName, lore, amount, maxStack, enchantments, damage, maxDamage, components, null, null, null, false);
        }

        public static ItemView empty(String slot) {
            return new ItemView(slot, true, "", "", "", List.of(), 0, 0, List.of(), 0, 0, List.of());
        }

        /** Short text for the audit log ("minecraft:dirt x12" or "empty"). */
        public String summary() {
            return empty ? "empty" : id + " x" + amount;
        }
    }

    /** The online player and all slots of the inventory ({@code inv.0-35}, {@code armor.*}, {@code offhand}) or the ender chest ({@code ender.0-26}). */
    record Snapshot(String name, String uuid, String world, List<ItemView> slots) {
        public Snapshot {
            slots = slots == null ? List.of() : List.copyOf(slots);
        }

        public ItemView slot(String id) {
            for (ItemView v : slots) {
                if (v.slot().equals(id)) {
                    return v;
                }
            }
            return ItemView.empty(id);
        }
    }

    /** One enchantment on an item: id, the game's name for it and the level. */
    record EnchantView(String id, String name, int level) {
    }

    /**
     * The item a {@link ItemDraft} builds, as the panel previews it. {@code components} is the game's own component text of
     * the result ({@code [custom_name=..., enchantments=...]} split into entries); {@code capacity} says how many of the item fit
     * into the target inventory (-1 when unknown).
     */
    record Preview(boolean ok, String message, String id, String name, int maxStack, boolean damageable, List<RichText.Run> nameRuns,
            List<List<RichText.Run>> loreRuns, List<EnchantView> enchants, List<String> components, int capacity) {
        public Preview {
            message = message == null ? "" : message;
            id = id == null ? "" : id;
            name = name == null ? "" : name;
            nameRuns = nameRuns == null ? List.of() : List.copyOf(nameRuns);
            loreRuns = loreRuns == null ? List.of() : List.copyOf(loreRuns);
            enchants = enchants == null ? List.of() : List.copyOf(enchants);
            components = components == null ? List.of() : List.copyOf(components);
        }

        public static Preview fail(String message) {
            return new Preview(false, message, "", "", 0, false, null, null, null, null, -1);
        }
    }

    /** Outcome of a change; {@code before}/{@code after} are short texts for the audit log. */
    record Change(boolean ok, String message, String before, String after) {
        public Change {
            message = message == null ? "" : message;
            before = before == null ? "" : before;
            after = after == null ? "" : after;
        }

        public static Change ok(String message, String before, String after) {
            return new Change(true, message, before, after);
        }

        public static Change fail(String message) {
            return new Change(false, message, "", "");
        }
    }

    /** Outcome of a give: how many went in, how many were dropped at the feet, how many were not given at all. */
    record GiveResult(boolean ok, String message, String item, int given, int dropped, int notGiven) {
        public GiveResult {
            message = message == null ? "" : message;
            item = item == null ? "" : item;
        }

        public static GiveResult fail(String message) {
            return new GiveResult(false, message, "", 0, 0, 0);
        }
    }

    /** Health and food values plus the attributes. */
    record Stats(double health, double maxHealth, int food, double saturation, List<AttributeView> attributes) {
        public Stats {
            attributes = attributes == null ? List.of() : List.copyOf(attributes);
        }
    }

    /**
     * One attribute: base and effective value, the registry limits, the modifiers as text and the value a reset goes back to
     * ({@code defaultValue}, NaN when the platform does not know it).
     */
    record AttributeView(String key, double base, double value, double min, double max, List<String> modifiers, double defaultValue) {
        public AttributeView {
            modifiers = modifiers == null ? List.of() : List.copyOf(modifiers);
        }

        public AttributeView(String key, double base, double value, double min, double max, List<String> modifiers) {
            this(key, base, value, min, max, modifiers, Double.NaN);
        }
    }

    /**
     * One loaded entity. {@code name} is the custom name (a player's own name for players); {@code label} the game's own
     * display name of the type ("Bat"), {@code category} one of {@link EntityRules#CATEGORIES} as the game classifies the
     * type, {@code health} / {@code maxHealth} are NaN for entities that are not alive in the game's sense, {@code detail}
     * is a short plain text for item stacks and experience orbs, {@code egg} tells that the game has a spawn egg for the type,
     * {@code traits} what the protections, the cleanup suggestions and the model need to know.
     */
    record EntityView(String id, String type, String name, String world, double x, double y, double z, long ageTicks,
            double health, boolean player, String label, String category, double maxHealth, String detail, boolean egg, EntityTraits traits) {
        public EntityView {
            id = id == null ? "" : id;
            type = type == null ? "" : type;
            name = name == null ? "" : name;
            world = world == null ? "" : world;
            label = label == null || label.isBlank() ? PlayerEditRules.prettyName(type) : label;
            category = EntityRules.refine(type, EntityRules.category(category, player));
            detail = detail == null ? "" : detail;
            traits = traits == null ? EntityTraits.NONE : traits;
        }

        /** An entity without traits (a platform that does not read them). */
        public EntityView(String id, String type, String name, String world, double x, double y, double z, long ageTicks,
                double health, boolean player, String label, String category, double maxHealth, String detail, boolean egg) {
            this(id, type, name, world, x, y, z, ageTicks, health, player, label, category, maxHealth, detail, egg, EntityTraits.NONE);
        }

        /** An entity the platform could not classify: the label comes from the id, the category is "other" (players: "player"). */
        public EntityView(String id, String type, String name, String world, double x, double y, double z, long ageTicks,
                double health, boolean player) {
            this(id, type, name, world, x, y, z, ageTicks, health, player, "", "", Double.NaN, "", false);
        }

        public int chunkX() {
            return (int) Math.floor(x) >> 4;
        }

        public int chunkZ() {
            return (int) Math.floor(z) >> 4;
        }
    }

    /** Result of an entity scan: the entities (at most the cap), how many were seen, all world names. */
    record EntityScan(List<EntityView> entities, int seen, boolean truncated, List<String> worlds) {
        public EntityScan {
            entities = entities == null ? List.of() : List.copyOf(entities);
            worlds = worlds == null ? List.of() : List.copyOf(worlds);
        }
    }

    /** Outcome of removing a list of entities by id; {@code tally} is a short "minecraft:zombie x3, minecraft:cow x2" for the audit log. */
    record BulkRemove(boolean ok, String message, int removed, int missing, int players, String tally) {
        public BulkRemove {
            message = message == null ? "" : message;
            tally = tally == null ? "" : tally;
        }

        public static BulkRemove fail(String message) {
            return new BulkRemove(false, message, 0, 0, 0, "");
        }
    }

    /** The last place a player died. */
    record DeathSpot(String player, String world, double x, double y, double z) {
    }

    /** Outcome of one {@link #removeBatch}: how many ids were looked at and what became of them; {@code types} counts the removed ones. */
    record Batch(int processed, int removed, int missing, int skipped, Map<String, Integer> types) {
        public Batch {
            types = types == null ? Map.of() : Map.copyOf(types);
        }
    }

    final class Holder {
        private static volatile PlayerEditPlatform installed;

        private Holder() {
        }

        public static void install(PlayerEditPlatform platform) {
            installed = platform;
        }

        public static void uninstall(PlayerEditPlatform platform) {
            if (installed == platform) {
                installed = null;
            }
        }

        public static PlayerEditPlatform current() {
            return installed;
        }
    }
}
