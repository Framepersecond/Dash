package dash;

import dash.playeredit.AttributeCatalog;
import dash.playeredit.ItemCatalog;
import dash.playeredit.ItemDraft;
import dash.playeredit.PlayerEditPlatform;
import dash.playeredit.PlayerEditRules;
import dash.playeredit.RichText;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;

/**
 * Paper adapter of the player editing and entity modules. Items are parsed with the server's own item parser
 * ({@code ItemFactory#createItemStack}, the /give syntax), slots and stats are changed through the Bukkit API, never through
 * commands. Attribute limits come from the server's attribute registry (the game's RangedAttribute, read reflectively because
 * the API has no getter) or, if that fails, from the vanilla table in {@link PlayerEditRules#vanillaBounds}. Everything runs
 * on the main thread with a bounded wait.
 *
 * <p>The plugin is compiled against an older API than the one it runs on (enums such as Attribute became interfaces), so
 * registry entries are only used through {@link Keyed} and the interfaces that exist in both.
 */
final class PaperPlayerEditPlatform implements PlayerEditPlatform {
    private static final long TIMEOUT_SECONDS = 10;
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private final JavaPlugin plugin;
    private final PaperEntityScanner scanner;
    private final PaperEntityGround ground;

    PaperPlayerEditPlatform(JavaPlugin plugin) {
        this.plugin = plugin;
        this.scanner = new PaperEntityScanner(plugin);
        this.ground = new PaperEntityGround(plugin);
    }

    // ------------------------------------------------------------------ items

    @Override
    public ItemView item(String player, String slot) {
        PlayerEditRules.Slot s = PlayerEditRules.parseSlot(slot);
        if (s == null) {
            return null;
        }
        return onMain(() -> {
            Player p = Bukkit.getPlayerExact(player);
            return p == null ? null : view(s.id(), get(p, s));
        }, null);
    }

    @Override
    public Change setSlot(String player, String slot, String spec, int amount) {
        PlayerEditRules.Slot s = PlayerEditRules.parseSlot(slot);
        if (s == null) {
            return Change.fail("Unknown slot.");
        }
        return onMain(() -> {
            Player p = Bukkit.getPlayerExact(player);
            if (p == null) {
                return Change.fail("Player is not online.");
            }
            ItemStack old = get(p, s);
            String before = summary(old);
            if (spec == null) {
                put(p, s, null);
                return Change.ok("Slot cleared.", before, "empty");
            }
            if (spec.isEmpty()) {
                if (old == null || old.getType().isAir()) {
                    return Change.fail("The slot is empty.");
                }
                String problem = PlayerEditRules.slotAmountProblem(amount, old.getMaxStackSize());
                if (problem != null) {
                    return Change.fail(problem);
                }
                ItemStack changed = old.clone();
                changed.setAmount(amount);
                put(p, s, changed);
                return Change.ok("Amount changed.", before, summary(changed));
            }
            ItemStack created;
            try {
                created = parse(spec);
            } catch (IllegalArgumentException ex) {
                return Change.fail(parseMessage(ex));
            }
            String problem = PlayerEditRules.slotAmountProblem(amount, created.getMaxStackSize());
            if (problem != null) {
                return Change.fail(problem);
            }
            created.setAmount(amount);
            put(p, s, created);
            return Change.ok("Item set.", before, summary(created));
        }, Change.fail("The server did not answer."));
    }

    @Override
    public GiveResult give(String player, boolean enderChest, String spec, int amount, boolean dropRest) {
        String amountProblem = PlayerEditRules.giveAmountProblem(amount);
        if (amountProblem != null) {
            return GiveResult.fail(amountProblem);
        }
        return onMain(() -> {
            Player p = Bukkit.getPlayerExact(player);
            if (p == null) {
                return GiveResult.fail("Player is not online.");
            }
            ItemStack template;
            try {
                template = parse(spec);
            } catch (IllegalArgumentException ex) {
                return GiveResult.fail(parseMessage(ex));
            }
            List<ItemStack> stacks = new ArrayList<>();
            for (int size : PlayerEditRules.splitStacks(amount, template.getMaxStackSize())) {
                ItemStack stack = template.clone();
                stack.setAmount(size);
                stacks.add(stack);
            }
            Inventory target = enderChest ? p.getEnderChest() : p.getInventory();
            Map<Integer, ItemStack> rest = target.addItem(stacks.toArray(new ItemStack[0]));
            int left = 0;
            int dropped = 0;
            for (ItemStack r : rest.values()) {
                left += r.getAmount();
                if (dropRest && !enderChest && !dash.pumpkin.Pumpkin.active()) {
                    p.getWorld().dropItemNaturally(p.getLocation(), r);
                    dropped += r.getAmount();
                }
            }
            int notGiven = left - dropped;
            int given = amount - left;
            return new GiveResult(given > 0 || dropped > 0, PlayerEditRules.giveMessage(given, dropped, notGiven, enderChest), key(template.getType()), given, dropped, notGiven);
        }, GiveResult.fail("The server did not answer."));
    }

    /** The game's own parser (the /give syntax); amount 1, air refused. */
    private static ItemStack parse(String spec) {
        ItemStack stack = Bukkit.getItemFactory().createItemStack(spec);
        if (stack == null || stack.getType().isAir()) {
            throw new IllegalArgumentException("Unknown item.");
        }
        stack.setAmount(1);
        return stack;
    }

    private static String parseMessage(IllegalArgumentException ex) {
        String m = PlayerEditRules.plain(ex.getMessage(), 300);
        return m.isEmpty() ? "Unknown item." : "The game refused the item: " + m;
    }

    private static ItemStack get(Player p, PlayerEditRules.Slot s) {
        PlayerInventory inv = p.getInventory();
        return switch (s.area()) {
            case INVENTORY -> inv.getItem(s.index());
            case ENDER -> p.getEnderChest().getItem(s.index());
            case OFFHAND -> inv.getItemInOffHand();
            case ARMOR -> switch (s.armorPart()) {
                case "head" -> inv.getHelmet();
                case "chest" -> inv.getChestplate();
                case "legs" -> inv.getLeggings();
                default -> inv.getBoots();
            };
        };
    }

    private static void put(Player p, PlayerEditRules.Slot s, ItemStack item) {
        PlayerInventory inv = p.getInventory();
        switch (s.area()) {
            case INVENTORY -> inv.setItem(s.index(), item);
            case ENDER -> p.getEnderChest().setItem(s.index(), item);
            case OFFHAND -> inv.setItemInOffHand(item);
            case ARMOR -> {
                switch (s.armorPart()) {
                    case "head" -> inv.setHelmet(item);
                    case "chest" -> inv.setChestplate(item);
                    case "legs" -> inv.setLeggings(item);
                    default -> inv.setBoots(item);
                }
            }
        }
    }

    private static String summary(ItemStack item) {
        return item == null || item.getType().isAir() ? "empty" : key(item.getType()) + " x" + item.getAmount();
    }

    private static ItemView view(String slot, ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return ItemView.empty(slot);
        }
        String id = key(item.getType());
        String customName = "";
        List<String> lore = new ArrayList<>();
        List<String> components = new ArrayList<>();
        List<RichText.Run> nameRuns = new ArrayList<>();
        List<List<RichText.Run>> loreRuns = new ArrayList<>();
        boolean unbreakable = false;
        int damage = 0;
        int maxDamage = item.getType().getMaxDurability();
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            try {
                if (meta.hasDisplayName()) {
                    customName = plain(Compat.displayName(meta), 200);
                    nameRuns = runsOf(Compat.displayName(meta));
                }
                List<Component> lines = Compat.lore(meta);
                if (lines != null) {
                    for (Component line : lines) {
                        if (lore.size() >= 64) {
                            break;
                        }
                        lore.add(plain(line, 300));
                        loreRuns.add(runsOf(line));
                    }
                }
            } catch (RuntimeException | LinkageError ignored) {
                // a name or lore the serializer cannot read is left out
            }
            try {
                unbreakable = meta.isUnbreakable();
            } catch (RuntimeException | LinkageError ignored) {
                // optional
            }
            if (meta instanceof Damageable d) {
                try {
                    damage = d.getDamage();
                    if (d.hasMaxDamage()) {
                        maxDamage = d.getMaxDamage();
                    }
                } catch (RuntimeException | LinkageError ignored) {
                    // older servers without max_damage
                }
            }
            try {
                components.addAll(PlayerEditRules.splitComponents(meta.getAsComponentString()));
            } catch (RuntimeException | LinkageError ignored) {
                // the component string is optional
            }
        }
        List<String> enchantments = new ArrayList<>();
        List<EnchantView> enchants = new ArrayList<>();
        try {
            for (Map.Entry<?, Integer> e : item.getEnchantments().entrySet()) {
                Object ench = e.getKey();
                String name = ench instanceof Keyed k ? k.getKey().toString() : String.valueOf(ench);
                enchantments.add(name + " " + e.getValue());
                enchants.add(new EnchantView(name, enchantName(ench, name), e.getValue()));
            }
        } catch (RuntimeException | LinkageError ignored) {
            // enchantments are optional
        }
        return new ItemView(slot, false, id, translate(Compat.translationKey(item.getType()), id), customName, lore, item.getAmount(), item.getMaxStackSize(),
                enchantments, damage, maxDamage, components, nameRuns, loreRuns, enchants, unbreakable);
    }

    private static String enchantName(Object enchantment, String id) {
        try {
            return translate(String.valueOf(enchantment.getClass().getMethod("translationKey").invoke(enchantment)), id);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            return PlayerEditRules.prettyName(id);
        }
    }

    private static String key(Object keyed) {
        return keyed instanceof Keyed k ? k.getKey().toString() : String.valueOf(keyed).toLowerCase(java.util.Locale.ROOT);
    }

    private static String plain(Component c, int max) {
        return c == null ? "" : PlayerEditRules.plain(PLAIN.serialize(c), max);
    }

    // ------------------------------------------------------------------ item builder

    @Override
    public Snapshot snapshot(String player, boolean enderChest) {
        return onMain(() -> {
            Player p = Bukkit.getPlayerExact(player);
            if (p == null) {
                return null;
            }
            List<ItemView> slots = new ArrayList<>();
            if (enderChest) {
                for (int i = 0; i < PlayerEditRules.ENDER_SLOTS; i++) {
                    slots.add(view("ender." + i, p.getEnderChest().getItem(i)));
                }
            } else {
                PlayerInventory inv = p.getInventory();
                for (int i = 0; i < PlayerEditRules.INVENTORY_SLOTS; i++) {
                    slots.add(view("inv." + i, inv.getItem(i)));
                }
                slots.add(view("armor.head", inv.getHelmet()));
                slots.add(view("armor.chest", inv.getChestplate()));
                slots.add(view("armor.legs", inv.getLeggings()));
                slots.add(view("armor.feet", inv.getBoots()));
                slots.add(view("offhand", inv.getItemInOffHand()));
            }
            return new Snapshot(p.getName(), p.getUniqueId().toString(), Worlds.name(p.getWorld()), slots);
        }, null);
    }

    @Override
    public String gameVersion() {
        try {
            return Compat.minecraftVersion();
        } catch (RuntimeException | LinkageError ex) {
            return "";
        }
    }

    @Override
    public List<ItemCatalog.ItemInfo> itemCatalog() {
        return onMain(() -> {
            List<ItemCatalog.ItemInfo> out = new ArrayList<>();
            for (Material m : Material.values()) {
                try {
                    if (m.isLegacy() || !m.isItem() || m.isAir()) {
                        continue;
                    }
                    String id = m.getKey().toString();
                    out.add(new ItemCatalog.ItemInfo(id, translate(Compat.translationKey(m), id), m.getMaxStackSize(), m.isBlock(), m.isEdible(), m.getMaxDurability()));
                } catch (RuntimeException | LinkageError ignored) {
                    // an entry the server cannot describe is left out
                }
            }
            return out;
        }, List.of());
    }

    @Override
    public List<ItemCatalog.EnchantInfo> enchantmentCatalog() {
        return onMain(() -> {
            List<ItemCatalog.EnchantInfo> out = new ArrayList<>();
            for (Object o : (Iterable<?>) Registry.ENCHANTMENT) {
                try {
                    String id = ((Keyed) o).getKey().toString();
                    int max = ((Number) o.getClass().getMethod("getMaxLevel").invoke(o)).intValue();
                    out.add(new ItemCatalog.EnchantInfo(id, enchantName(o, id), max));
                } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                    // an entry the server cannot describe is left out
                }
            }
            return out;
        }, List.of());
    }

    /** The game's English text for a translation key, else the readable id. */
    private static String translate(String key, String id) {
        try {
            String text = PLAIN.serialize(Component.translatable(key)).trim();
            if (!text.isEmpty() && !text.equals(key)) {
                return PlayerEditRules.plain(text, 80);
            }
        } catch (RuntimeException | LinkageError ignored) {
            // fall through to the id
        }
        return PlayerEditRules.prettyName(id);
    }

    /** The game's own parser for {@link ItemDraft#spec()}, then name, lore, enchantments, unbreakable and stack size through typed calls. */
    private static ItemStack build(ItemDraft draft) {
        ItemStack stack = parse(draft.spec());
        if (draft.isPlain()) {
            return stack;
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            throw new IllegalArgumentException("This item cannot be customized.");
        }
        if (!draft.name().isEmpty()) {
            Compat.displayName(meta, component(draft.nameRuns()));
        }
        if (!draft.lore().isEmpty()) {
            List<Component> lines = new ArrayList<>();
            for (List<RichText.Run> line : draft.loreRuns()) {
                lines.add(component(line));
            }
            Compat.lore(meta, lines);
        }
        for (Map.Entry<String, Integer> e : draft.enchants().entrySet()) {
            Enchantment enchantment = null;
            NamespacedKey key = NamespacedKey.fromString(e.getKey());
            if (key != null) {
                enchantment = Registry.ENCHANTMENT.get(key);
            }
            if (enchantment == null) {
                throw new IllegalArgumentException("Unknown enchantment.");
            }
            meta.addEnchant(enchantment, e.getValue(), draft.unsafe());
        }
        if (draft.unbreakable()) {
            meta.setUnbreakable(true);
        }
        if (draft.stackSize() != null) {
            meta.setMaxStackSize(draft.stackSize());
        }
        try {
            stack.setItemMeta(meta);
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException(parseMessage(new IllegalArgumentException(ex.getMessage())));
        }
        if (draft.stackSize() != null && stack.getMaxStackSize() != draft.stackSize()) {
            throw new IllegalArgumentException("The game refused the item: this item cannot have a different stack size.");
        }
        return stack;
    }

    private static Component component(List<RichText.Run> runs) {
        net.kyori.adventure.text.TextComponent.Builder root = Component.text();
        for (RichText.Run r : runs) {
            net.kyori.adventure.text.format.Style.Builder style = net.kyori.adventure.text.format.Style.style();
            if (!r.color().isEmpty()) {
                net.kyori.adventure.text.format.TextColor color = net.kyori.adventure.text.format.TextColor.fromHexString(r.color());
                if (color != null) {
                    style.color(color);
                }
            }
            if (r.bold()) {
                style.decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, true);
            }
            if (r.italic() != null) {
                style.decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, r.italic());
            }
            if (r.underlined()) {
                style.decoration(net.kyori.adventure.text.format.TextDecoration.UNDERLINED, true);
            }
            if (r.strikethrough()) {
                style.decoration(net.kyori.adventure.text.format.TextDecoration.STRIKETHROUGH, true);
            }
            if (r.obfuscated()) {
                style.decoration(net.kyori.adventure.text.format.TextDecoration.OBFUSCATED, true);
            }
            root.append(Component.text(r.text(), style.build()));
        }
        return root.build();
    }

    @Override
    public Preview preview(String player, boolean enderChest, ItemDraft draft) {
        return onMain(() -> {
            ItemStack stack;
            try {
                stack = build(draft);
            } catch (IllegalArgumentException ex) {
                return Preview.fail(ex.getMessage());
            }
            ItemView view = view("preview", stack);
            int capacity = -1;
            if (!player.isEmpty()) {
                Player p = Bukkit.getPlayerExact(player);
                if (p != null) {
                    capacity = capacity(enderChest ? p.getEnderChest() : p.getInventory(), enderChest ? PlayerEditRules.ENDER_SLOTS : PlayerEditRules.INVENTORY_SLOTS, stack);
                }
            }
            return new Preview(true, "", view.id(), view.name(), stack.getMaxStackSize(), stack.getType().getMaxDurability() > 0, view.nameRuns(),
                    view.loreRuns(), view.enchants(), view.components(), capacity);
        }, Preview.fail("The server did not answer."));
    }

    /** How many of {@code template} fit: empty slots hold a full stack, matching partial stacks hold what is left. */
    private static int capacity(Inventory inventory, int slots, ItemStack template) {
        int max = Math.max(1, template.getMaxStackSize());
        long total = 0;
        for (int i = 0; i < slots; i++) {
            ItemStack s = inventory.getItem(i);
            if (s == null || s.getType().isAir()) {
                total += max;
            } else if (s.isSimilar(template) && s.getAmount() < max) {
                total += max - s.getAmount();
            }
        }
        return (int) Math.min(Integer.MAX_VALUE, total);
    }

    @Override
    public GiveResult give(String player, boolean enderChest, ItemDraft draft, int amount, boolean dropRest) {
        String amountProblem = PlayerEditRules.giveAmountProblem(amount);
        if (amountProblem != null) {
            return GiveResult.fail(amountProblem);
        }
        return onMain(() -> {
            Player p = Bukkit.getPlayerExact(player);
            if (p == null) {
                return GiveResult.fail("Player is not online.");
            }
            ItemStack template;
            try {
                template = build(draft);
            } catch (IllegalArgumentException ex) {
                return GiveResult.fail(ex.getMessage());
            }
            return giveStacks(p, enderChest, template, amount, dropRest);
        }, GiveResult.fail("The server did not answer."));
    }

    @Override
    public Change setSlot(String player, String slot, ItemDraft draft, int amount) {
        PlayerEditRules.Slot s = PlayerEditRules.parseSlot(slot);
        if (s == null) {
            return Change.fail("Unknown slot.");
        }
        return onMain(() -> {
            Player p = Bukkit.getPlayerExact(player);
            if (p == null) {
                return Change.fail("Player is not online.");
            }
            ItemStack created;
            try {
                created = build(draft);
            } catch (IllegalArgumentException ex) {
                return Change.fail(ex.getMessage());
            }
            String problem = PlayerEditRules.slotAmountProblem(amount, created.getMaxStackSize());
            if (problem != null) {
                return Change.fail(problem);
            }
            String before = summary(get(p, s));
            created.setAmount(amount);
            put(p, s, created);
            return Change.ok("Item set.", before, summary(created));
        }, Change.fail("The server did not answer."));
    }

    @Override
    public Change swapSlots(String player, String slotA, String slotB) {
        PlayerEditRules.Slot a = PlayerEditRules.parseSlot(slotA);
        PlayerEditRules.Slot b = PlayerEditRules.parseSlot(slotB);
        if (a == null || b == null) {
            return Change.fail("Unknown slot.");
        }
        return onMain(() -> {
            Player p = Bukkit.getPlayerExact(player);
            if (p == null) {
                return Change.fail("Player is not online.");
            }
            ItemStack first = get(p, a);
            ItemStack second = get(p, b);
            String before = a.id() + "=" + summary(first) + "," + b.id() + "=" + summary(second);
            put(p, a, second == null || second.getType().isAir() ? null : second.clone());
            put(p, b, first == null || first.getType().isAir() ? null : first.clone());
            return Change.ok("Slots swapped.", before, a.id() + "=" + summary(get(p, a)) + "," + b.id() + "=" + summary(get(p, b)));
        }, Change.fail("The server did not answer."));
    }

    @Override
    public Change setAttributes(String player, Map<String, Double> values) {
        return onMain(() -> {
            Player p = Bukkit.getPlayerExact(player);
            if (p == null) {
                return Change.fail("Player is not online.");
            }
            List<Object[]> plan = new ArrayList<>();
            for (Map.Entry<String, Double> e : values.entrySet()) {
                Object found = null;
                for (Object o : attributes()) {
                    if (PlayerEditRules.sameAttribute(((Keyed) o).getKey().toString(), e.getKey())) {
                        found = o;
                        break;
                    }
                }
                String label = AttributeCatalog.meta(e.getKey()).name();
                AttributeInstance instance = found == null ? null : instance(p, found);
                if (instance == null) {
                    return Change.fail(label + ": The player does not have this attribute.");
                }
                String key = ((Keyed) found).getKey().toString();
                double[] bounds = bounds(found, key);
                if (bounds == null) {
                    return Change.fail(label + ": The limits of this attribute are unknown, so it cannot be changed here.");
                }
                String problem = PlayerEditRules.attributeProblem(e.getValue(), bounds[0], bounds[1]);
                if (problem != null) {
                    return Change.fail(label + ": " + problem);
                }
                plan.add(new Object[] {key, instance, e.getValue()});
            }
            StringBuilder before = new StringBuilder();
            StringBuilder after = new StringBuilder();
            for (Object[] step : plan) {
                AttributeInstance instance = (AttributeInstance) step[1];
                if (before.length() > 0) {
                    before.append(',');
                    after.append(',');
                }
                before.append(step[0]).append('=').append(instance.getBaseValue());
                instance.setBaseValue((Double) step[2]);
                after.append(step[0]).append('=').append(instance.getBaseValue());
            }
            for (Object[] step : plan) {
                if (PlayerEditRules.sameAttribute((String) step[0], "max_health") && p.getHealth() > ((AttributeInstance) step[1]).getValue()) {
                    p.setHealth(Math.max(0.5, ((AttributeInstance) step[1]).getValue()));
                }
            }
            return Change.ok("Attributes changed.", before.toString(), after.toString());
        }, Change.fail("The server did not answer."));
    }

    /** Hands out {@code amount} of {@code template} in stacks of its own maximum; the rest is dropped or reported. */
    private static GiveResult giveStacks(Player p, boolean enderChest, ItemStack template, int amount, boolean dropRest) {
        List<ItemStack> stacks = new ArrayList<>();
        for (int size : PlayerEditRules.splitStacks(amount, template.getMaxStackSize())) {
            ItemStack stack = template.clone();
            stack.setAmount(size);
            stacks.add(stack);
        }
        Inventory target = enderChest ? p.getEnderChest() : p.getInventory();
        Map<Integer, ItemStack> rest = target.addItem(stacks.toArray(new ItemStack[0]));
        int left = 0;
        int dropped = 0;
        for (ItemStack r : rest.values()) {
            left += r.getAmount();
            if (dropRest && !enderChest && !dash.pumpkin.Pumpkin.active()) {
                p.getWorld().dropItemNaturally(p.getLocation(), r);
                dropped += r.getAmount();
            }
        }
        int notGiven = left - dropped;
        int given = amount - left;
        return new GiveResult(given > 0 || dropped > 0, PlayerEditRules.giveMessage(given, dropped, notGiven, enderChest), key(template.getType()), given, dropped, notGiven);
    }

    /** The colors of a game text as runs; each piece carries the style it inherits from its parents. */
    private static void runs(Component c, net.kyori.adventure.text.format.Style inherited, List<RichText.Run> out) {
        if (c == null || out.size() >= 200) {
            return;
        }
        net.kyori.adventure.text.format.Style style = c.style().merge(inherited, net.kyori.adventure.text.format.Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        String text = c instanceof net.kyori.adventure.text.TextComponent t ? t.content() : PLAIN.serialize(c.children(List.of()));
        text = safe(text);
        if (!text.isEmpty()) {
            net.kyori.adventure.text.format.TextColor color = style.color();
            Boolean italic = switch (style.decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC)) {
                case TRUE -> Boolean.TRUE;
                case FALSE -> Boolean.FALSE;
                default -> null;
            };
            out.add(new RichText.Run(text, color == null ? "" : String.format("#%06x", color.value()),
                    style.decoration(net.kyori.adventure.text.format.TextDecoration.BOLD) == net.kyori.adventure.text.format.TextDecoration.State.TRUE, italic,
                    style.decoration(net.kyori.adventure.text.format.TextDecoration.UNDERLINED) == net.kyori.adventure.text.format.TextDecoration.State.TRUE,
                    style.decoration(net.kyori.adventure.text.format.TextDecoration.STRIKETHROUGH) == net.kyori.adventure.text.format.TextDecoration.State.TRUE,
                    style.decoration(net.kyori.adventure.text.format.TextDecoration.OBFUSCATED) == net.kyori.adventure.text.format.TextDecoration.State.TRUE));
        }
        for (Component child : c.children()) {
            runs(child, style, out);
        }
    }

    /** Text for the panel: control characters become spaces, at most 400 characters. */
    private static String safe(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder b = new StringBuilder(Math.min(text.length(), 400));
        for (int i = 0; i < text.length() && b.length() < 400; i++) {
            char c = text.charAt(i);
            b.append(Character.isISOControl(c) ? ' ' : c);
        }
        return b.toString();
    }

    private static List<RichText.Run> runsOf(Component c) {
        List<RichText.Run> out = new ArrayList<>();
        runs(c, net.kyori.adventure.text.format.Style.empty(), out);
        return out;
    }

    // ------------------------------------------------------------------ stats

    @Override
    public Stats stats(String player) {
        return onMain(() -> {
            Player p = Bukkit.getPlayerExact(player);
            if (p == null) {
                return null;
            }
            List<AttributeView> attributes = new ArrayList<>();
            for (Object o : attributes()) {
                AttributeInstance instance = instance(p, o);
                if (instance == null) {
                    continue;
                }
                String key = ((Keyed) o).getKey().toString();
                double[] bounds = bounds(o, key);
                List<String> modifiers = new ArrayList<>();
                for (AttributeModifier m : instance.getModifiers()) {
                    if (modifiers.size() >= 32) {
                        break;
                    }
                    modifiers.add(modifierText(m));
                }
                double def = playerDefault(o);
                if (Double.isNaN(def) && !AttributeCatalog.meta(key).known()) {
                    def = instance.getDefaultValue(); // the registry default: right for attributes the player supplier does not override
                }
                attributes.add(new AttributeView(key, instance.getBaseValue(), instance.getValue(),
                        bounds == null ? Double.NaN : bounds[0], bounds == null ? Double.NaN : bounds[1], modifiers, def));
            }
            attributes.sort((a, b) -> a.key().compareTo(b.key()));
            return new Stats(p.getHealth(), maxHealth(p), p.getFoodLevel(), p.getSaturation(), attributes);
        }, null);
    }

    @Override
    public Change setStats(String player, Double health, Integer food, Double saturation) {
        return onMain(() -> {
            Player p = Bukkit.getPlayerExact(player);
            if (p == null) {
                return Change.fail("Player is not online.");
            }
            String before = text(p.getHealth(), p.getFoodLevel(), p.getSaturation());
            if (health != null) {
                String problem = PlayerEditRules.healthProblem(health, maxHealth(p));
                if (problem != null) {
                    return Change.fail(problem);
                }
            }
            int newFood = food != null ? food : p.getFoodLevel();
            if (food != null) {
                String problem = PlayerEditRules.foodProblem(food);
                if (problem != null) {
                    return Change.fail(problem);
                }
            }
            double newSaturation = saturation != null ? saturation : Math.min(p.getSaturation(), newFood);
            String problem = PlayerEditRules.saturationProblem(newSaturation, newFood);
            if (problem != null) {
                return Change.fail(problem);
            }
            if (health != null) {
                p.setHealth(health);
            }
            p.setFoodLevel(newFood);
            p.setSaturation((float) newSaturation);
            return Change.ok("Stats changed.", before, text(p.getHealth(), p.getFoodLevel(), p.getSaturation()));
        }, Change.fail("The server did not answer."));
    }

    @Override
    public Change setAttribute(String player, String attribute, double base) {
        return onMain(() -> {
            Player p = Bukkit.getPlayerExact(player);
            if (p == null) {
                return Change.fail("Player is not online.");
            }
            for (Object o : attributes()) {
                String key = ((Keyed) o).getKey().toString();
                if (!PlayerEditRules.sameAttribute(key, attribute)) {
                    continue;
                }
                AttributeInstance instance = instance(p, o);
                if (instance == null) {
                    return Change.fail("The player does not have this attribute.");
                }
                double[] bounds = bounds(o, key);
                if (bounds == null) {
                    return Change.fail("The limits of this attribute are unknown, so it cannot be changed here.");
                }
                String problem = PlayerEditRules.attributeProblem(base, bounds[0], bounds[1]);
                if (problem != null) {
                    return Change.fail(problem);
                }
                double old = instance.getBaseValue();
                instance.setBaseValue(base);
                if (PlayerEditRules.sameAttribute(key, "max_health") && p.getHealth() > instance.getValue()) {
                    p.setHealth(Math.max(0.5, instance.getValue()));
                }
                return Change.ok("Attribute changed.", key + "=" + old, key + "=" + instance.getBaseValue());
            }
            return Change.fail("Unknown attribute.");
        }, Change.fail("The server did not answer."));
    }

    private static Iterable<?> attributes() {
        return Registry.ATTRIBUTE;
    }

    private static AttributeInstance instance(Player p, Object attribute) {
        try {
            return p.getAttribute((Attribute) attribute);
        } catch (RuntimeException | LinkageError ex) {
            return null;
        }
    }

    private static double maxHealth(Player p) {
        for (Object o : attributes()) {
            if (PlayerEditRules.sameAttribute(((Keyed) o).getKey().toString(), "max_health")) {
                AttributeInstance instance = instance(p, o);
                if (instance != null) {
                    return instance.getValue();
                }
            }
        }
        return 20.0;
    }

    private static String modifierText(AttributeModifier m) {
        String name;
        try {
            name = String.valueOf(m.getKey());
        } catch (RuntimeException | LinkageError ex) {
            name = "modifier";
        }
        return PlayerEditRules.plain(name + " " + m.getOperation().name().toLowerCase(java.util.Locale.ROOT) + " " + m.getAmount(), 200);
    }

    private static String text(double health, int food, double saturation) {
        return "health=" + Math.round(health * 100) / 100.0 + ",food=" + food + ",saturation=" + Math.round(saturation * 100) / 100.0;
    }

    /** The game's own object behind a Bukkit attribute (a Holder, or the attribute itself on older servers); null when not reachable. */
    private static Object handleOf(Object attribute) {
        Object handle = null;
        try {
            Method m = attribute.getClass().getMethod("getHandle");
            handle = m.invoke(attribute);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // enum based servers: CraftAttribute.bukkitToMinecraft below
        }
        if (handle == null) {
            try {
                Class<?> craft = Class.forName(Bukkit.getServer().getClass().getPackageName() + ".attribute.CraftAttribute");
                Method m = craft.getMethod("bukkitToMinecraft", Attribute.class);
                handle = m.invoke(null, attribute);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                // no handle
            }
        }
        return handle;
    }

    private static volatile Object cachedSupplier;

    /** The game's attribute supplier of a player: what a fresh player starts with ({@code Player.createAttributes()}). */
    private static Object playerSupplier() throws ReflectiveOperationException {
        Object supplier = cachedSupplier;
        if (supplier == null) {
            Object builder = Class.forName("net.minecraft.world.entity.player.Player").getMethod("createAttributes").invoke(null);
            supplier = builder.getClass().getMethod("build").invoke(builder);
            cachedSupplier = supplier;
        }
        return supplier;
    }

    private static volatile boolean defaultsFailed;

    /** The base value a player starts with (the game's own default for the player entity); NaN when it cannot be read. */
    private static double playerDefault(Object attribute) {
        try {
            Object handle = handleOf(attribute);
            if (handle == null) {
                return Double.NaN;
            }
            Class<?> holderClass = Class.forName("net.minecraft.core.Holder");
            if (!holderClass.isInstance(handle)) {
                // Paper hands out the attribute itself; the supplier is asked with the registry's holder of it
                Object registry = Class.forName("net.minecraft.core.registries.BuiltInRegistries").getField("ATTRIBUTE").get(null);
                for (Method m : registry.getClass().getMethods()) {
                    if (m.getName().equals("wrapAsHolder") && m.getParameterCount() == 1 && m.getParameterTypes()[0].isInstance(handle)) {
                        handle = m.invoke(registry, handle);
                        break;
                    }
                }
            }
            Object supplier = playerSupplier();
            for (Method m : supplier.getClass().getMethods()) {
                if (m.getName().equals("hasAttribute") && m.getParameterCount() == 1 && m.getParameterTypes()[0].isInstance(handle) && !((Boolean) m.invoke(supplier, handle))) {
                    return Double.NaN;
                }
            }
            for (Method m : supplier.getClass().getMethods()) {
                if (m.getName().equals("getBaseValue") && m.getParameterCount() == 1 && m.getParameterTypes()[0].isInstance(handle)) {
                    return ((Number) m.invoke(supplier, handle)).doubleValue();
                }
            }
            throw new NoSuchMethodException(supplier.getClass().getName() + ".getBaseValue(" + handle.getClass().getName() + ")");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            if (!defaultsFailed) {
                defaultsFailed = true;
                Bukkit.getLogger().warning("[Dash] Player attribute defaults could not be read from the game (" + error + "); the built-in table is used.");
            }
        }
        return Double.NaN;
    }

    /** {min, max} from the game's RangedAttribute behind the Bukkit attribute, else the vanilla table, else null. */
    private static double[] bounds(Object attribute, String key) {
        Object handle = handleOf(attribute);
        if (handle != null) {
            try {
                if (handle.getClass().getName().contains("Holder")) {
                    handle = handle.getClass().getMethod("value").invoke(handle);
                }
                Object min = handle.getClass().getMethod("getMinValue").invoke(handle);
                Object max = handle.getClass().getMethod("getMaxValue").invoke(handle);
                if (min instanceof Number a && max instanceof Number b) {
                    return new double[] {a.doubleValue(), b.doubleValue()};
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                // not a ranged attribute or other mappings: table
            }
        }
        return PlayerEditRules.vanillaBounds(key);
    }

    // ------------------------------------------------------------------ entities

    @Override
    public EntityScan entities(String world, String type, int cap) {
        return scanner.scan(world, type, cap);
    }

    @Override
    public BulkRemove removeEntities(List<String> ids) {
        return scanner.remove(ids);
    }

    @Override
    public Change teleportToEntity(String player, String entityId) {
        return onMain(() -> {
            Player p = Bukkit.getPlayerExact(player);
            if (p == null) {
                return Change.fail("Player is not online.");
            }
            Entity e = Bukkit.getEntity(UUID.fromString(entityId));
            if (e == null) {
                return Change.fail("Entity not found.");
            }
            String before = where(p.getLocation());
            Location target = e.getLocation();
            target.setYaw(p.getLocation().getYaw());
            target.setPitch(p.getLocation().getPitch());
            if (!Worlds.teleport(p, target)) {
                return Change.fail("The server refused the teleport.");
            }
            return Change.ok("Teleported.", before, where(target));
        }, Change.fail("The server did not answer."));
    }

    @Override
    public Change removeEntity(String entityId) {
        return onMain(() -> {
            Entity e = Bukkit.getEntity(UUID.fromString(entityId));
            if (e == null) {
                return Change.fail("Entity not found.");
            }
            if (dash.pumpkin.Pumpkin.active()) {
                return Change.fail(dash.pumpkin.PumpkinItems.NO_REMOVE);
            }
            if (e instanceof Player) {
                return Change.fail("Players cannot be removed.");
            }
            String before = key(e.getType()) + "@" + where(e.getLocation());
            e.remove();
            return Change.ok("Entity removed.", before, "removed");
        }, Change.fail("The server did not answer."));
    }

    @Override
    public EntityView entity(String entityId) {
        return onMain(() -> scanner.one(entityId), null);
    }

    @Override
    public boolean visitEntities(String world, java.util.function.Consumer<EntityView> visitor) {
        return scanner.visit(world, visitor);
    }

    @Override
    public Batch removeBatch(List<String> ids, java.util.function.Predicate<EntityView> allowed, long budgetNanos) {
        return onMain(() -> scanner.removeBatch(ids, allowed, budgetNanos), null);
    }

    @Override
    public long[] loadedChunks(String world) {
        return ground.loaded(world);
    }

    @Override
    public List<dash.playeredit.EntityMapTiles.Ground> ground(String world, int chunkX, int chunkZ, int size) {
        return ground.read(world, chunkX, chunkZ, size);
    }

    @Override
    public Integer standing(String world, int x, int z) {
        return ground.standing(world, x, z);
    }

    @Override
    public List<DeathSpot> deathSpots() {
        return onMain(() -> {
            List<DeathSpot> out = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                Location l = p.getLastDeathLocation();
                if (l != null && l.getWorld() != null) {
                    out.add(new DeathSpot(p.getName(), Worlds.name(l.getWorld()), l.getX(), l.getY(), l.getZ()));
                }
            }
            return out;
        }, List.of());
    }

    private static String where(Location l) {
        return (l.getWorld() == null ? "?" : Worlds.name(l.getWorld())) + "," + Math.round(l.getX()) + "," + Math.round(l.getY()) + "," + Math.round(l.getZ());
    }

    // ------------------------------------------------------------------ thread hop

    private <T> T onMain(Callable<T> task, T fallback) {
        if (!plugin.isEnabled()) {
            return fallback;
        }
        try {
            if (Bukkit.isPrimaryThread()) {
                return task.call();
            }
            return Bukkit.getScheduler().callSyncMethod(plugin, task).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return fallback;
        } catch (Exception ex) {
            return fallback;
        }
    }
}
