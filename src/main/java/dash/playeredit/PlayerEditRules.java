package dash.playeredit;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The checks of the player editing and entity modules, platform free and testable: slot ids, item specs, amounts and how
 * a give is split into stacks, the limits of health, food and saturation, attribute bounds, and filtering, sorting and
 * paging of the entity list. The platforms call the same methods, so the panel and the server agree on every limit.
 */
public final class PlayerEditRules {
    /** The largest amount one give can hand out: a full inventory of stacks of 99 (the game's largest stack size). */
    public static final int MAX_GIVE = 99 * 36;
    /** Item specs (id plus components) longer than this are refused before the game parser sees them. */
    public static final int MAX_SPEC = 4096;
    /** The game's own upper limit of the max_stack_size component. */
    public static final int MAX_STACK_LIMIT = 99;
    public static final int MAX_FOOD = 20;
    /** Entities one scan hands to the panel at most (the list is filtered and paged from these). */
    public static final int ENTITY_SCAN_CAP = 20_000;
    public static final int MAX_PAGE_SIZE = 100;
    public static final int DEFAULT_PAGE_SIZE = 50;
    public static final int INVENTORY_SLOTS = 36;
    public static final int ENDER_SLOTS = 27;

    public static final List<String> SORTS = List.of("type", "name", "world", "age", "health", "chunk");

    private static final Pattern ID = Pattern.compile("[a-z0-9_.-]{1,64}:[a-z0-9_./-]{1,128}");
    private static final Pattern PLAYER = Pattern.compile("[A-Za-z0-9_.\\-]{1,32}");
    private static final Pattern ATTRIBUTE = Pattern.compile("[a-z0-9_.-]{1,64}(:[a-z0-9_./-]{1,128})?");
    private static final Pattern WORLD = Pattern.compile("[A-Za-z0-9_.:/\\-]{1,128}");

    private PlayerEditRules() {
    }

    // ------------------------------------------------------------------ slots

    /** Where a slot lives. */
    public enum Area { INVENTORY, ARMOR, OFFHAND, ENDER }

    /** A parsed slot id: {@code inv.0..35} (0-8 hotbar), {@code armor.head|chest|legs|feet}, {@code offhand}, {@code ender.0..26}. */
    public record Slot(Area area, int index, String armorPart) {
        public String id() {
            return switch (area) {
                case INVENTORY -> "inv." + index;
                case ENDER -> "ender." + index;
                case ARMOR -> "armor." + armorPart;
                case OFFHAND -> "offhand";
            };
        }
    }

    /** The slot named by {@code id}, or null when the id is not a valid slot. */
    public static Slot parseSlot(String id) {
        if (id == null) {
            return null;
        }
        String s = id.trim().toLowerCase(Locale.ROOT);
        if (s.equals("offhand")) {
            return new Slot(Area.OFFHAND, 0, null);
        }
        if (s.startsWith("armor.")) {
            String part = s.substring(6);
            return switch (part) {
                case "head", "chest", "legs", "feet" -> new Slot(Area.ARMOR, 0, part);
                default -> null;
            };
        }
        Area area;
        String number;
        int max;
        if (s.startsWith("inv.")) {
            area = Area.INVENTORY;
            number = s.substring(4);
            max = INVENTORY_SLOTS;
        } else if (s.startsWith("ender.")) {
            area = Area.ENDER;
            number = s.substring(6);
            max = ENDER_SLOTS;
        } else {
            return null;
        }
        if (number.isEmpty() || number.length() > 2 || !number.chars().allMatch(Character::isDigit)) {
            return null;
        }
        int index = Integer.parseInt(number);
        return index < max ? new Slot(area, index, null) : null;
    }

    // ------------------------------------------------------------------ items

    /**
     * Normalises an item spec in {@code /give} syntax: trims it, lower-cases the id, turns spaces in the id into
     * underscores and adds {@code minecraft:} when no namespace is given. The component part ({@code [...]}, {@code {...}})
     * is kept as typed; the game's parser checks it. Returns null for an empty, too long or malformed spec, or one with
     * control characters.
     */
    public static String normalizeSpec(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.isEmpty() || s.length() > MAX_SPEC) {
            return null;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isISOControl(c) || c == '\u00a7') {
                return null;
            }
        }
        int cut = s.length();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '[' || c == '{') {
                cut = i;
                break;
            }
        }
        String id = s.substring(0, cut).trim().toLowerCase(Locale.ROOT).replace(' ', '_');
        String rest = s.substring(cut);
        if (!id.contains(":")) {
            id = "minecraft:" + id;
        }
        if (!ID.matcher(id).matches()) {
            return null;
        }
        if (!rest.isEmpty() && !(rest.endsWith("]") || rest.endsWith("}"))) {
            return null;
        }
        return id + rest;
    }

    /** The id part of a normalised spec ({@code minecraft:dirt} of {@code minecraft:dirt[...]}). */
    public static String specId(String spec) {
        if (spec == null) {
            return "";
        }
        int cut = spec.length();
        for (int i = 0; i < spec.length(); i++) {
            char c = spec.charAt(i);
            if (c == '[' || c == '{') {
                cut = i;
                break;
            }
        }
        return spec.substring(0, cut);
    }

    /** Parses a whole number in {@code [min, max]}; null when it is missing, malformed or outside. */
    public static Integer intIn(String value, int min, int max) {
        if (value == null) {
            return null;
        }
        String v = value.trim();
        if (v.isEmpty() || v.length() > 9 || !v.chars().allMatch(Character::isDigit)) {
            return null;
        }
        int n = Integer.parseInt(v);
        return n < min || n > max ? null : n;
    }

    /**
     * Rounds the values of a {@code key=value,key=value} list to 8 decimals (the precision {@link #decimal} accepts), so that float
     * based attribute values such as 0.10000000149011612 come back as 0.1 and an undo list can be sent in again.
     */
    public static String tidyValues(String list) {
        if (list == null || list.isBlank()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (String pair : list.split(",")) {
            int eq = pair.lastIndexOf('=');
            if (eq < 1) {
                continue;
            }
            String text = pair.substring(eq + 1).trim();
            try {
                text = new java.math.BigDecimal(text).setScale(8, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
            } catch (NumberFormatException ignored) {
                // left as it is
            }
            if (out.length() > 0) {
                out.append(',');
            }
            out.append(pair, 0, eq).append('=').append(text);
        }
        return out.toString();
    }

    /** Parses a finite decimal number; null when it is missing or malformed. */
    public static Double decimal(String value) {
        if (value == null) {
            return null;
        }
        String v = value.trim();
        if (v.isEmpty() || v.length() > 24 || !v.matches("-?[0-9]{1,12}(\\.[0-9]{1,8})?")) {
            return null;
        }
        double d = Double.parseDouble(v);
        return Double.isFinite(d) ? d : null;
    }

    /** The problem with a give amount, or null when 1 to {@link #MAX_GIVE}. */
    public static String giveAmountProblem(int amount) {
        if (amount < 1) {
            return "The amount must be at least 1.";
        }
        if (amount > MAX_GIVE) {
            return "At most " + MAX_GIVE + " items can be given at once.";
        }
        return null;
    }

    /** The problem with the amount of one slot, or null when 1 to the item's own stack size. */
    public static String slotAmountProblem(int amount, int maxStack) {
        int limit = Math.max(1, Math.min(MAX_STACK_LIMIT, maxStack));
        if (amount < 1) {
            return "The amount must be at least 1.";
        }
        if (amount > limit) {
            return "This item stacks to " + limit + " at most.";
        }
        return null;
    }

    /** Splits {@code amount} into stacks of at most {@code maxStack} (1 to 99); the last stack holds the rest. */
    public static List<Integer> splitStacks(int amount, int maxStack) {
        int size = Math.max(1, Math.min(MAX_STACK_LIMIT, maxStack));
        int left = Math.max(0, Math.min(MAX_GIVE, amount));
        List<Integer> out = new ArrayList<>();
        while (left > 0) {
            int take = Math.min(size, left);
            out.add(take);
            left -= take;
        }
        return out;
    }

    /** The operator text after a give. */
    public static String giveMessage(int given, int dropped, int notGiven, boolean enderChest) {
        StringBuilder b = new StringBuilder();
        b.append("Given: ").append(given).append('.');
        if (dropped > 0) {
            b.append(" Dropped at the player's feet: ").append(dropped).append('.');
        }
        if (notGiven > 0) {
            b.append(" Did not fit ").append(enderChest ? "into the ender chest" : "into the inventory").append(": ").append(notGiven).append('.');
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ stats

    /** The problem with a health value, or null when above 0 and at most {@code maxHealth}. */
    public static String healthProblem(double health, double maxHealth) {
        if (!Double.isFinite(health) || health <= 0) {
            return "Health must be above 0.";
        }
        if (health > maxHealth + 1e-9) {
            return "Health can be at most " + trim(maxHealth) + " (the player's maximum health).";
        }
        return null;
    }

    /** The problem with a food level, or null when 0 to 20. */
    public static String foodProblem(int food) {
        return food < 0 || food > MAX_FOOD ? "The food level must be between 0 and " + MAX_FOOD + "." : null;
    }

    /** The problem with a saturation value, or null when 0 to the food level (the game's own rule). */
    public static String saturationProblem(double saturation, int food) {
        if (!Double.isFinite(saturation) || saturation < 0) {
            return "Saturation must be 0 or more.";
        }
        if (saturation > food + 1e-9) {
            return "Saturation can be at most the food level (" + food + ").";
        }
        return null;
    }

    /** The problem with an attribute base value, or null when inside the attribute's own range. */
    public static String attributeProblem(double value, double min, double max) {
        if (!Double.isFinite(value)) {
            return "The value must be a number.";
        }
        if (value < min - 1e-9 || value > max + 1e-9) {
            return "The value must be between " + trim(min) + " and " + trim(max) + ".";
        }
        return null;
    }

    /** Whether {@code key} looks like an attribute key ({@code max_health}, {@code minecraft:scale}, {@code generic.armor}). */
    public static boolean validAttributeKey(String key) {
        return key != null && ATTRIBUTE.matcher(key).matches();
    }

    /** Whether the two attribute keys name the same attribute ("minecraft:max_health" = "max_health" = "generic.max_health"). */
    public static boolean sameAttribute(String a, String b) {
        return a != null && b != null && attributeCore(a).equals(attributeCore(b));
    }

    private static String attributeCore(String key) {
        String k = key.toLowerCase(Locale.ROOT);
        int colon = k.indexOf(':');
        if (colon >= 0) {
            k = k.substring(colon + 1);
        }
        for (String prefix : List.of("generic.", "player.", "zombie.", "horse.")) {
            if (k.startsWith(prefix)) {
                k = k.substring(prefix.length());
            }
        }
        return k;
    }

    // ------------------------------------------------------------------ names and ids

    public static boolean validPlayer(String name) {
        return name != null && PLAYER.matcher(name).matches();
    }

    public static boolean validWorld(String name) {
        return name != null && WORLD.matcher(name).matches();
    }

    /** The UUID in {@code id} as text, or null when it is not a UUID. */
    public static String entityId(String id) {
        if (id == null || id.length() != 36) {
            return null;
        }
        try {
            return UUID.fromString(id).toString();
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /** A type filter: lower case, {@code [a-z0-9_:.-]}, at most 64 characters; empty for none, null when invalid. */
    public static String typeFilter(String raw) {
        if (raw == null) {
            return "";
        }
        String t = raw.trim().toLowerCase(Locale.ROOT);
        if (t.length() > 64 || !t.matches("[a-z0-9_:./-]*")) {
            return null;
        }
        return t;
    }

    /** Whether an entity type matches the filter: an exact id ("minecraft:zombie") matches exactly, a plain word by substring. */
    public static boolean typeMatches(String type, String filter) {
        if (filter == null || filter.isEmpty()) {
            return true;
        }
        String t = type == null ? "" : type.toLowerCase(Locale.ROOT);
        return filter.contains(":") ? t.equals(filter) : t.contains(filter);
    }

    // ------------------------------------------------------------------ entity list

    /** What the list shows: filters, sort and page. */
    public record EntityQuery(String world, String type, String name, String sort, boolean desc, int page, int size) {
    }

    /** Builds a query from request values; invalid values fall back to the defaults (no filter, sort by type, page 1). */
    public static EntityQuery query(String world, String type, String name, String sort, String dir, String page, String size) {
        String w = world == null ? "" : world.trim();
        if (!w.isEmpty() && !validWorld(w)) {
            w = "";
        }
        String t = typeFilter(type);
        if (t == null) {
            t = "";
        }
        String n = name == null ? "" : name.trim();
        if (n.length() > 64) {
            n = n.substring(0, 64);
        }
        String s = sort == null ? "type" : sort.trim().toLowerCase(Locale.ROOT);
        if (!SORTS.contains(s)) {
            s = "type";
        }
        Integer p = intIn(page, 1, 100_000);
        Integer z = intIn(size, 1, MAX_PAGE_SIZE);
        return new EntityQuery(w, t, n, s, "desc".equalsIgnoreCase(dir), p == null ? 1 : p, z == null ? DEFAULT_PAGE_SIZE : z);
    }

    /** One page of the filtered and sorted list. */
    public record EntityPage(List<PlayerEditPlatform.EntityView> items, int total, int page, int pages) {
    }

    /** Filters (world exact, type, custom name by substring), sorts and pages {@code all}. */
    public static EntityPage page(List<PlayerEditPlatform.EntityView> all, EntityQuery q) {
        String name = q.name().toLowerCase(Locale.ROOT);
        List<PlayerEditPlatform.EntityView> list = new ArrayList<>();
        for (PlayerEditPlatform.EntityView e : all) {
            if (!q.world().isEmpty() && !q.world().equals(e.world())) {
                continue;
            }
            if (!typeMatches(e.type(), q.type())) {
                continue;
            }
            if (!name.isEmpty() && !e.name().toLowerCase(Locale.ROOT).contains(name)) {
                continue;
            }
            list.add(e);
        }
        Comparator<PlayerEditPlatform.EntityView> order = switch (q.sort()) {
            case "name" -> Comparator.comparing((PlayerEditPlatform.EntityView e) -> e.name().isEmpty() ? "\uffff" : e.name().toLowerCase(Locale.ROOT));
            case "world" -> Comparator.comparing(PlayerEditPlatform.EntityView::world);
            case "age" -> Comparator.comparingLong(PlayerEditPlatform.EntityView::ageTicks);
            case "health" -> Comparator.comparingDouble((PlayerEditPlatform.EntityView e) -> Double.isNaN(e.health()) ? -1 : e.health());
            case "chunk" -> Comparator.comparing(PlayerEditPlatform.EntityView::world).thenComparingInt(PlayerEditPlatform.EntityView::chunkX)
                    .thenComparingInt(PlayerEditPlatform.EntityView::chunkZ);
            default -> Comparator.comparing(PlayerEditPlatform.EntityView::type);
        };
        order = order.thenComparing(PlayerEditPlatform.EntityView::id);
        list.sort(q.desc() ? order.reversed() : order);
        int total = list.size();
        int pages = Math.max(1, (total + q.size() - 1) / q.size());
        int page = Math.min(q.page(), pages);
        int from = (page - 1) * q.size();
        int to = Math.min(total, from + q.size());
        return new EntityPage(List.copyOf(list.subList(from, to)), total, page, pages);
    }

    /** Whether x/z is within {@code radius} blocks (horizontal) of the centre. */
    public static boolean inRadius(double x, double z, double cx, double cz, double radius) {
        double dx = x - cx;
        double dz = z - cz;
        return dx * dx + dz * dz <= radius * radius;
    }

    // ------------------------------------------------------------------ display helpers

    /**
     * Splits a component string ({@code [minecraft:max_stack_size=99,minecraft:lore=['a','b']]}) into its top-level
     * entries; brackets, braces and quoted text are respected. At most 64 entries of at most 600 characters each.
     */
    public static List<String> splitComponents(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        String s = text.trim();
        if (s.startsWith("[") && s.endsWith("]")) {
            s = s.substring(1, s.length() - 1);
        }
        int depth = 0;
        char quote = 0;
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                cur.append(c);
                if (c == '\\' && i + 1 < s.length()) {
                    cur.append(s.charAt(++i));
                } else if (c == quote) {
                    quote = 0;
                }
                continue;
            }
            if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '[' || c == '{' || c == '(') {
                depth++;
            } else if (c == ']' || c == '}' || c == ')') {
                depth = Math.max(0, depth - 1);
            } else if (c == ',' && depth == 0) {
                addPart(out, cur);
                cur.setLength(0);
                continue;
            }
            cur.append(c);
        }
        addPart(out, cur);
        return out;
    }

    private static void addPart(List<String> out, StringBuilder part) {
        String p = plain(part.toString(), 600);
        if (!p.isEmpty() && out.size() < 64) {
            out.add(p);
        }
    }

    /** "minecraft:diamond_sword" gives "Diamond Sword". */
    public static String prettyName(String id) {
        String path = id == null ? "" : id.substring(id.indexOf(':') + 1);
        StringBuilder b = new StringBuilder();
        for (String part : path.split("[_/]")) {
            if (part.isEmpty()) {
                continue;
            }
            if (b.length() > 0) {
                b.append(' ');
            }
            b.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return b.toString();
    }

    /**
     * The game's own limits of the vanilla player attributes ({min, max}), for platforms that cannot read them from the
     * registry; null for an unknown attribute.
     */
    public static double[] vanillaBounds(String key) {
        if (key == null) {
            return null;
        }
        String k = attributeCore(key);
        return switch (k) {
            case "armor" -> new double[] {0, 30};
            case "armor_toughness" -> new double[] {0, 20};
            case "attack_damage", "follow_range", "max_absorption", "tempt_range" -> new double[] {0, 2048};
            case "attack_knockback" -> new double[] {0, 5};
            case "attack_speed", "block_break_speed", "burning_time", "flying_speed", "mining_efficiency", "movement_speed", "oxygen_bonus" -> new double[] {0, 1024};
            case "block_interaction_range", "entity_interaction_range" -> new double[] {0, 64};
            case "explosion_knockback_resistance", "knockback_resistance", "movement_efficiency", "sneaking_speed", "spawn_reinforcements",
                    "sweeping_damage_ratio", "water_movement_efficiency" -> new double[] {0, 1};
            case "fall_damage_multiplier" -> new double[] {0, 100};
            case "gravity" -> new double[] {-1, 1};
            case "jump_strength" -> new double[] {0, 32};
            case "luck", "safe_fall_distance" -> new double[] {-1024, 1024};
            case "max_health" -> new double[] {1, 1024};
            case "scale" -> new double[] {0.0625, 16};
            case "step_height" -> new double[] {0, 10};
            case "submerged_mining_speed" -> new double[] {0, 20};
            case "waypoint_transmit_range", "waypoint_receive_range" -> new double[] {0, 6.0E7};
            default -> null;
        };
    }

    /** A plain, short text for the panel and the audit log: control characters and section signs removed. */
    public static String plain(String text, int max) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(text.length(), max));
        for (int i = 0; i < text.length() && out.length() < max; i++) {
            char c = text.charAt(i);
            if (c == '\u00a7') {
                i++;
                continue;
            }
            out.append(Character.isISOControl(c) ? ' ' : c);
        }
        return out.toString().trim();
    }

    static String trim(double d) {
        return d == Math.rint(d) && Math.abs(d) < 1e15 ? String.valueOf((long) d) : String.valueOf(Math.round(d * 1000) / 1000.0);
    }
}
