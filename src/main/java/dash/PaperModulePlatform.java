package dash;

import dash.modules.ModuleExpr;
import dash.modules.ModuleExpr.Problem;
import dash.modules.ModulePlatform;
import dash.modules.ModuleText;
import dash.modules.ModuleWords;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.command.CommandMap;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerBedEnterEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.lang.reflect.Field;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/** Dash modules on Paper, Spigot and CraftBukkit: commands, events and everything a module can do to players. */
final class PaperModulePlatform implements ModulePlatform, org.bukkit.event.Listener {
    private static final int SPREAD_TRIES = 16;

    private final JavaPlugin plugin;
    private final Runnable tick;
    private Listener engine;
    private org.bukkit.event.Listener chat;
    private BukkitTask task;
    private int ticks;

    private final Map<String, org.bukkit.command.Command> ours = new LinkedHashMap<>();
    /** What was behind a command name before (a command of the game), to give it back. */
    private final Map<String, org.bukkit.command.Command> replaced = new HashMap<>();
    /** effect → players a module gave it to */
    private final Map<String, Set<UUID>> given = new HashMap<>();
    /** vanished player → module that hides them */
    private final Map<UUID, String> vanished = new HashMap<>();
    private final Map<UUID, Board> boards = new HashMap<>();
    private final Map<UUID, Seen> seen = new HashMap<>();

    /** player → the menu of a module they look at */
    private final Map<UUID, Menu> menus = new HashMap<>();
    private VaultMoney vault;

    /** Marks our own inventories, so no other one is ever locked. */
    private static final class Menu implements org.bukkit.inventory.InventoryHolder {
        private org.bukkit.inventory.Inventory inventory;
        private String title;

        @Override
        public org.bukkit.inventory.Inventory getInventory() {
            return inventory;
        }
    }

    private record Seen(Location at, long since) {
    }

    private record Board(Scoreboard board, Objective objective, List<String> lines, String[] title) {
    }

    PaperModulePlatform(JavaPlugin plugin, Runnable tick) {
        this.plugin = plugin;
        this.tick = tick;
    }

    @Override
    public void start(Listener listener) {
        engine = listener;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        vault = new VaultMoney(plugin, listener);
        chat = Compat.PAPER ? new PaperChatListener() : new SpigotChatListener();
        Bukkit.getPluginManager().registerEvents(chat, plugin);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 5L, 5L);
    }

    @Override
    public void stop() {
        if (task != null) {
            task.cancel();
        }
        for (UUID id : new ArrayList<>(menus.keySet())) {
            menu(id, "", null);
        }
        if (vault != null) {
            vault.stop();
        }
        HandlerList.unregisterAll(this);
        if (chat != null) {
            HandlerList.unregisterAll(chat);
        }
        for (UUID id : new ArrayList<>(vanished.keySet())) {
            vanish(id, null);
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            for (String effect : List.of("god", "freeze", "fly", "speed", "sidebar", "tablist", "tabname")) {
                effect(p.getUniqueId(), effect, Map.of("reset", ""));
            }
        }
        commands(List.of());
    }

    private void tick() {
        tick.run();
        if (++ticks % 4 != 0) {
            return;
        }
        vault.check();
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            Location at = p.getLocation();
            Seen last = seen.get(p.getUniqueId());
            // being pushed by water or riding a cart is no activity, looking around or walking is
            boolean active = last == null || last.at().getYaw() != at.getYaw() || last.at().getPitch() != at.getPitch()
                    || !p.isInsideVehicle() && !at.getBlock().isLiquid() && (last.at().getWorld() != at.getWorld() || last.at().distanceSquared(at) > 0.01);
            seen.put(p.getUniqueId(), new Seen(at, active ? now : last.since()));
        }
        vanished.forEach((id, module) -> applyVanish(id, module));
    }

    // ------------------------------------------------------------------ commands

    private final class ModuleCommand extends org.bukkit.command.Command implements PluginIdentifiableCommand {
        private final String module;

        private ModuleCommand(ModulePlatform.Command c) {
            super(c.name(), c.about().isEmpty() ? "Dash module" : c.about(), "/" + c.name(), c.aliases());
            this.module = c.module();
        }

        @Override
        public boolean execute(CommandSender sender, String label, String[] args) {
            engine.run(module, getName(), sender instanceof Player p ? p.getUniqueId() : null, List.of(args));
            return true;
        }

        @Override
        public List<String> tabComplete(CommandSender sender, String alias, String[] args) {
            return sender instanceof Player p ? engine.complete(module, getName(), p.getUniqueId(), List.of(args)) : List.of();
        }

        @Override
        public boolean testPermissionSilent(CommandSender sender) {
            return engine.mayUse(module, getName(), sender instanceof Player p ? p.getUniqueId() : null);
        }

        @Override
        public Plugin getPlugin() {
            return plugin;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, org.bukkit.command.Command> known() {
        try {
            CommandMap map;
            if (Compat.PAPER) {
                map = Bukkit.getCommandMap();
                return map.getKnownCommands();
            }
            map = (CommandMap) Bukkit.getServer().getClass().getMethod("getCommandMap").invoke(Bukkit.getServer());
            for (Class<?> c = map.getClass(); c != null; c = c.getSuperclass()) {
                try {
                    Field field = c.getDeclaredField("knownCommands");
                    field.setAccessible(true);
                    return (Map<String, org.bukkit.command.Command>) field.get(map);
                } catch (NoSuchFieldException ignored) {
                    // in a class above
                }
            }
        } catch (ReflectiveOperationException | RuntimeException ex) {
            throw new IllegalStateException("The commands of this server cannot be changed", ex);
        }
        throw new IllegalStateException("The commands of this server cannot be changed");
    }

    @Override
    public List<String> commands(List<ModulePlatform.Command> commands) {
        if (ours.isEmpty() && commands.isEmpty()) {
            return List.of();
        }
        Map<String, org.bukkit.command.Command> known = known();
        ours.forEach((name, command) -> {
            if (known.get(name) == command) {
                known.remove(name);
                org.bukkit.command.Command before = replaced.get(name);
                if (before != null) {
                    known.put(name, before);
                }
            }
        });
        ours.clear();
        replaced.clear();
        List<String> taken = new ArrayList<>();
        for (ModulePlatform.Command c : commands) {
            ModuleCommand command = new ModuleCommand(c);
            List<String> names = new ArrayList<>(List.of(c.name()));
            names.addAll(c.aliases());
            for (String name : names) {
                org.bukkit.command.Command before = known.get(name);
                boolean plugins = before != null && !(before instanceof ModuleCommand)
                        && (before instanceof PluginIdentifiableCommand || ModulePlatform.GUARDED.contains(name) || c.test());
                if (plugins) {
                    if (name.equals(c.name())) {
                        taken.add(name);
                    }
                }
                if (!plugins || c.first()) {
                    if (before != null) {
                        replaced.put(name, before);
                        known.remove(name);
                    }
                    known.put(name, command);
                    ours.put(name, command);
                }
            }
            known.put("dash:" + c.name(), command); // always there, also when another plugin has the short name
            ours.put("dash:" + c.name(), command);
        }
        try {
            Bukkit.getServer().getClass().getMethod("syncCommands").invoke(Bukkit.getServer());
        } catch (ReflectiveOperationException | RuntimeException ex) {
            // older server: players see the new commands after they join again
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.updateCommands();
        }
        return taken;
    }

    // ------------------------------------------------------------------ looking things up

    @Override
    public boolean supports(String effect) {
        return EFFECTS.contains(effect);
    }

    @Override
    public List<UUID> online() {
        List<UUID> out = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            out.add(p.getUniqueId());
        }
        return out;
    }

    @Override
    public UUID find(String name) {
        Player p = Bukkit.getPlayerExact(name);
        return p == null ? null : p.getUniqueId();
    }

    @Override
    public Boolean permission(UUID player, String node) {
        Player p = Bukkit.getPlayer(player);
        return p == null ? Boolean.FALSE : p.isPermissionSet(node) ? p.hasPermission(node) : null;
    }

    private static Attribute maxHealth() {
        return org.bukkit.Registry.ATTRIBUTE.get(NamespacedKey.minecraft("max_health")) != null ? org.bukkit.Registry.ATTRIBUTE.get(NamespacedKey.minecraft("max_health"))
                : org.bukkit.Registry.ATTRIBUTE.get(NamespacedKey.minecraft("generic.max_health"));
    }

    private static double maxHealth(Player p) {
        Attribute a = maxHealth();
        AttributeInstance i = a == null ? null : p.getAttribute(a);
        return i == null ? 20 : i.getValue();
    }

    private static Map<String, Object> place(Location l) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("world", l.getWorld().getName());
        out.put("x", Math.round(l.getX() * 100) / 100.0);
        out.put("y", Math.round(l.getY() * 100) / 100.0);
        out.put("z", Math.round(l.getZ() * 100) / 100.0);
        out.put("yaw", Math.round(l.getYaw() * 10) / 10.0);
        out.put("pitch", Math.round(l.getPitch() * 10) / 10.0);
        return out;
    }

    @Override
    public Object property(UUID player, String key) {
        Player p = Bukkit.getPlayer(player);
        if (p == null) {
            return null;
        }
        Location at = p.getLocation();
        return switch (key) {
            case "name" -> p.getName();
            case "world" -> at.getWorld().getName();
            case "x" -> (double) at.getBlockX();
            case "y" -> (double) at.getBlockY();
            case "z" -> (double) at.getBlockZ();
            case "place" -> place(at);
            case "health" -> Math.ceil(p.getHealth());
            case "maxhealth" -> maxHealth(p);
            case "food" -> (double) p.getFoodLevel();
            case "level" -> (double) p.getLevel();
            case "ping" -> (double) p.getPing();
            case "mode" -> p.getGameMode().name().toLowerCase(Locale.ROOT);
            case "op" -> p.isOp();
            case "flying" -> p.isFlying();
            case "canfly" -> p.getAllowFlight();
            case "sneaking" -> p.isSneaking();
            case "sleeping" -> p.isSleeping();
            case "vanished" -> vanished.containsKey(player);
            case "frozen" -> FreezeManager.isFrozen(player);
            case "god" -> has("god", player);
            case "idle" -> (double) (seen.containsKey(player) ? (System.currentTimeMillis() - seen.get(player).since()) / 1000 : 0);
            case "language" -> Compat.locale(p);
            case "playtime" -> p.getStatistic(org.bukkit.Statistic.PLAY_ONE_MINUTE) / 20.0;
            case "kills" -> (double) p.getStatistic(org.bukkit.Statistic.PLAYER_KILLS);
            case "deaths" -> (double) p.getStatistic(org.bukkit.Statistic.DEATHS);
            default -> null;
        };
    }

    @Override
    public Object server(String key) {
        return switch (key) {
            case "max" -> (double) Bukkit.getMaxPlayers();
            case "tps" -> Math.min(20, Math.round(Compat.tps()[0] * 10) / 10.0);
            case "world" -> Bukkit.getWorlds().get(0).getName();
            case "worlds" -> {
                List<Object> out = new ArrayList<>();
                Bukkit.getWorlds().forEach(w -> out.add(w.getName()));
                yield out;
            }
            case "time" -> {
                long t = Bukkit.getWorlds().get(0).getTime();
                yield String.format(Locale.ROOT, "%02d:%02d", (t / 1000 + 6) % 24, t % 1000 * 60 / 1000);
            }
            case "night" -> !day(Bukkit.getWorlds().get(0));
            default -> null;
        };
    }

    private static boolean day(World w) {
        long t = w.getTime();
        return t < 12542 || t > 23459;
    }

    // ------------------------------------------------------------------ text

    static Component component(String text) {
        Component out = Component.empty();
        for (ModuleText.Piece piece : ModuleText.pieces(text)) {
            Component part = Compat.fromLegacy(piece.text());
            if (piece.click() != null) {
                part = part.clickEvent(piece.click().startsWith("/") ? ClickEvent.runCommand(piece.click()) : ClickEvent.openUrl(piece.click()))
                        .hoverEvent(HoverEvent.showText(Component.text(piece.click())));
            }
            out = out.append(part);
        }
        return out;
    }

    @Override
    public void tell(UUID player, String text) {
        if (player == null) {
            Compat.send(Bukkit.getConsoleSender(), component(text));
            return;
        }
        Player p = Bukkit.getPlayer(player);
        if (p != null) {
            for (String line : text.split("\n")) {
                Compat.send(p, component(line));
            }
        }
    }

    @Override
    public void console(String command) {
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
    }

    // ------------------------------------------------------------------ effects

    private boolean has(String effect, UUID id) {
        return given.getOrDefault(effect, Set.of()).contains(id);
    }

    private void give(String effect, UUID id, boolean on) {
        Set<UUID> set = given.computeIfAbsent(effect, k -> new HashSet<>());
        if (on) {
            set.add(id);
        } else {
            set.remove(id);
        }
    }

    private static double number(Map<String, Object> v, String key, double standard, double min, double max) {
        return v.get(key) == null ? standard : Math.max(min, Math.min(max, ModuleExpr.number(v.get(key))));
    }

    @Override
    public void effect(UUID id, String effect, Map<String, Object> v) {
        if (effect.equals("skipnight")) {
            for (World w : Bukkit.getWorlds()) {
                if (w.getEnvironment() == World.Environment.NORMAL && w.getPlayers().stream().anyMatch(Player::isSleeping)) {
                    w.setTime(0);
                    w.setStorm(false);
                    w.setThundering(false);
                }
            }
            return;
        }
        Player p = Bukkit.getPlayer(id);
        if (p == null) {
            return;
        }
        boolean reset = v.containsKey("reset");
        boolean on = !reset && ModuleExpr.truthy(v.get("value"));
        switch (effect) {
            case "teleport" -> {
                Location to = location(v.get("place"));
                p.leaveVehicle();
                if (!p.teleport(to)) {
                    throw new Problem("another plugin stopped the teleport");
                }
                p.setFallDistance(0);
            }
            case "spread" -> spread(p, v);
            case "give" -> items(v.get("value")).forEach(item -> p.getInventory().addItem(item).values()
                    .forEach(rest -> p.getWorld().dropItemNaturally(p.getLocation(), rest)));
            case "heal" -> {
                if (on && !p.isDead()) {
                    p.setHealth(maxHealth(p));
                    p.setFireTicks(0);
                }
            }
            case "feed" -> {
                if (on) {
                    p.setFoodLevel(20);
                    p.setSaturation(10);
                }
            }
            case "fly" -> {
                if (reset && !has("fly", id)) {
                    return;
                }
                boolean mode = p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR;
                p.setAllowFlight(on || mode);
                if (!on && !mode) {
                    p.setFlying(false);
                    p.setFallDistance(0);
                }
                give("fly", id, on);
            }
            case "speed" -> {
                if (reset && !has("speed", id)) {
                    return;
                }
                double s = reset ? 1 : number(v, "value", 1, 1, 10);
                p.setWalkSpeed((float) Math.min(1, 0.2 + (s - 1) * 0.8 / 9));
                p.setFlySpeed((float) Math.min(1, 0.1 + (s - 1) * 0.9 / 9));
                give("speed", id, s != 1);
            }
            case "god" -> give("god", id, on);
            case "freeze" -> {
                if (reset && !has("freeze", id)) {
                    return;
                }
                if (on) {
                    FreezeManager.freeze(id);
                } else {
                    FreezeManager.unfreeze(id);
                }
                give("freeze", id, on);
            }
            case "vanish" -> {
                if (!reset || vanished.containsKey(id)) {
                    vanish(id, on ? (String) v.get("module") : null);
                }
            }
            case "mode" -> {
                try {
                    p.setGameMode(GameMode.valueOf(ModuleText.plain(v.get("mode")).toUpperCase(Locale.ROOT)));
                } catch (IllegalArgumentException ex) {
                    throw new Problem("'" + v.get("mode") + "' is not a game mode");
                }
            }
            case "effect" -> {
                String name = ModuleText.plain(v.get("effect")).toLowerCase(Locale.ROOT);
                NamespacedKey key = NamespacedKey.fromString(name);
                PotionEffectType type = key == null ? null : org.bukkit.Registry.EFFECT.get(key);
                if (type == null) {
                    throw new Problem("the potion effect '" + name + "' does not exist");
                }
                double seconds = number(v, "seconds", 30, 0, 86_400);
                if (seconds == 0) {
                    p.removePotionEffect(type);
                } else {
                    p.addPotionEffect(new PotionEffect(type, (int) (seconds * 20), (int) number(v, "level", 1, 1, 256) - 1));
                }
            }
            case "kick" -> Compat.kick(p, component(String.valueOf(v.get("reason"))));
            case "sound" -> {
                String name = ModuleText.plain(v.get("sound")).toLowerCase(Locale.ROOT);
                if (name.matches("([a-z0-9_.-]+:)?[a-z0-9_./-]+")) {
                    p.playSound(p.getLocation(), name, (float) number(v, "volume", 1, 0, 10), (float) number(v, "pitch", 1, 0.5, 2));
                } else if (!name.isEmpty()) {
                    throw new Problem("'" + name + "' is not a sound");
                }
            }
            case "title" -> Compat.title(p, Title.title(component(String.valueOf(v.get("title"))), component(String.valueOf(v.getOrDefault("subtitle", ""))),
                    Title.Times.times(Duration.ofMillis(300), Duration.ofMillis((long) (number(v, "seconds", 3, 0.5, 60) * 1000)), Duration.ofMillis(600))));
            case "actionbar" -> actionbar(p, component(String.valueOf(v.get("text"))));
            case "sidebar" -> sidebar(p, v);
            case "tablist" -> {
                if (reset && !has("tablist", id)) {
                    return;
                }
                String header = reset ? "" : String.valueOf(v.get("header"));
                String footer = reset ? "" : String.valueOf(v.get("footer"));
                if (Compat.PAPER) {
                    p.sendPlayerListHeaderAndFooter(component(header), component(footer));
                } else {
                    p.setPlayerListHeaderFooter(header, footer);
                }
                give("tablist", id, !reset);
            }
            case "tabname" -> {
                String text = reset ? "" : String.valueOf(v.get("text"));
                if (reset && !has("tabname", id)) {
                    return;
                }
                if (Compat.PAPER) {
                    p.playerListName(text.isEmpty() ? null : component(text));
                } else {
                    p.setPlayerListName(text.isEmpty() ? null : text);
                }
                give("tabname", id, !text.isEmpty());
            }
            case "open" -> open(p, ModuleText.plain(v.get("what")));
            default -> throw new Problem("'" + effect + "' does not work on this server");
        }
    }

    @SuppressWarnings("deprecation")
    private static void actionbar(Player p, Component text) {
        if (Compat.PAPER) {
            p.sendActionBar(text);
        } else {
            try {
                p.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR, net.md_5.bungee.api.chat.TextComponent.fromLegacyText(Compat.legacy(text)));
            } catch (LinkageError ex) {
                throw new Problem("the action bar does not work on this server");
            }
        }
    }

    private static void open(Player p, String what) {
        switch (what) {
            case "workbench" -> p.openWorkbench(null, true);
            case "enderchest" -> p.openInventory(p.getEnderChest());
            case "trash" -> p.openInventory(Compat.inventory(54, "Trash"));
            default -> throw new Problem("'" + what + "' cannot be opened (workbench, enderchest or trash)");
        }
    }

    private static Location location(Object value) {
        if (!(value instanceof Map<?, ?> m) || m.get("world") == null) {
            throw new Problem("this is not a place");
        }
        World world = Bukkit.getWorld(String.valueOf(m.get("world")));
        if (world == null) {
            throw new Problem("the world '" + m.get("world") + "' is not loaded");
        }
        double x = ModuleExpr.number(m.get("x"));
        double z = ModuleExpr.number(m.get("z"));
        if (Math.abs(x) > 29_999_984 || Math.abs(z) > 29_999_984) {
            throw new Problem("this place is outside the world");
        }
        return new Location(world, x, ModuleExpr.number(m.get("y")), z, (float) ModuleExpr.number(m.get("yaw")), (float) ModuleExpr.number(m.get("pitch")));
    }

    // ------------------------------------------------------------------ random teleport

    private void spread(Player p, Map<String, Object> v) {
        String name = v.get("world") == null ? "" : ModuleExpr.text(v.get("world"));
        World world = name.isEmpty() ? p.getWorld() : Bukkit.getWorld(name);
        if (world == null || world.getEnvironment() == World.Environment.NETHER) {
            throw new Problem(world == null ? "the world '" + name + "' is not loaded" : "a random teleport does not work in the Nether");
        }
        double border = world.getWorldBorder().getSize() / 2 - 16;
        double max = Math.max(1, Math.min(border, number(v, "value", 1000, 1, 1_000_000)));
        attempt(p.getUniqueId(), world, number(v, "min", 0, 0, max), max, SPREAD_TRIES);
    }

    private void attempt(UUID id, World world, double min, double max, int left) {
        Player p = Bukkit.getPlayer(id);
        if (p == null || !plugin.isEnabled()) {
            return;
        }
        if (left == 0) {
            tell(id, ModuleWords.get(Compat.locale(p), "nospot"));
            return;
        }
        ThreadLocalRandom random = ThreadLocalRandom.current();
        double angle = random.nextDouble(Math.PI * 2);
        double away = Math.sqrt(min * min + random.nextDouble() * (max * max - min * min));
        Location center = world.getWorldBorder().getCenter();
        int x = (int) Math.floor(center.getX() + Math.cos(angle) * away);
        int z = (int) Math.floor(center.getZ() + Math.sin(angle) * away);
        Runnable check = () -> {
            Block ground = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING);
            if (safe(ground)) {
                Player now = Bukkit.getPlayer(id);
                if (now != null) {
                    now.leaveVehicle();
                    now.teleport(new Location(world, x + 0.5, ground.getY() + 1.0, z + 0.5, now.getLocation().getYaw(), 0));
                    now.setFallDistance(0);
                }
            } else {
                attempt(id, world, min, max, left - 1);
            }
        };
        if (Compat.PAPER) {
            world.getChunkAtAsync(x >> 4, z >> 4).thenAccept(c -> check.run()); // loads without stopping the server
        } else {
            Bukkit.getScheduler().runTask(plugin, check);
        }
    }

    private static boolean safe(Block ground) {
        Material m = ground.getType();
        return m.isSolid() && ground.getY() > ground.getWorld().getMinHeight() && !m.name().endsWith("LEAVES")
                && !Set.of("MAGMA_BLOCK", "CACTUS", "CAMPFIRE", "SOUL_CAMPFIRE", "POWDER_SNOW", "POINTED_DRIPSTONE").contains(m.name())
                && ground.getRelative(0, 1, 0).isPassable() && !ground.getRelative(0, 1, 0).isLiquid() && !ground.getRelative(0, 1, 0).getType().name().contains("FIRE")
                && ground.getRelative(0, 2, 0).isPassable() && !ground.getRelative(0, 2, 0).isLiquid();
    }

    // ------------------------------------------------------------------ items

    /** "diamond_sword 1 sharpness:3 name:My_Sword", or an item saved by {@link #inventory}. */
    private static List<ItemStack> items(Object value) {
        List<ItemStack> out = new ArrayList<>();
        Collection<?> all = value instanceof Collection<?> c ? c : value == null ? List.of() : List.of(value);
        for (Object one : all) {
            String text = ModuleExpr.text(one).trim();
            if (text.isEmpty()) {
                continue;
            }
            if (out.size() >= 100) {
                throw new Problem("more than 100 items at once");
            }
            out.add(text.startsWith("saved:") ? saved(text) : written(text));
        }
        return out;
    }

    private static ItemStack written(String text) {
        String[] parts = text.split("\\s+");
        Material material = Material.matchMaterial(ModuleText.plain(parts[0]));
        if (material == null || !material.isItem() || material.isAir()) {
            throw new Problem("the item '" + ModuleText.plain(parts[0]) + "' does not exist");
        }
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        int amount = 1;
        for (int i = 1; i < parts.length; i++) {
            int colon = parts[i].indexOf(':');
            String key = colon < 0 ? parts[i] : parts[i].substring(0, colon);
            String rest = colon < 0 ? "" : parts[i].substring(colon + 1);
            if (colon < 0) {
                amount = (int) Math.max(1, Math.min(2304, ModuleExpr.number(key)));
            } else if (key.equals("name")) {
                Compat.displayName(meta, component("§r" + rest.replace('_', ' ')));
            } else {
                NamespacedKey enchantment = NamespacedKey.fromString(key.toLowerCase(Locale.ROOT));
                Enchantment e = enchantment == null ? null : org.bukkit.Registry.ENCHANTMENT.get(enchantment);
                if (e == null) {
                    throw new Problem("the enchantment '" + key + "' does not exist");
                }
                meta.addEnchant(e, (int) Math.max(1, Math.min(255, ModuleExpr.number(rest))), true);
            }
        }
        item.setItemMeta(meta);
        item.setAmount(amount);
        return item;
    }

    private static ItemStack saved(String text) {
        try {
            byte[] data = Base64.getDecoder().decode(text.substring(text.lastIndexOf(':') + 1));
            if (text.startsWith("saved:item:") && Compat.PAPER) {
                return ItemStack.deserializeBytes(data);
            }
            if (text.startsWith("saved:yaml:")) {
                YamlConfiguration yaml = new YamlConfiguration();
                yaml.loadFromString(new String(data, java.nio.charset.StandardCharsets.UTF_8));
                ItemStack item = yaml.getItemStack("i");
                if (item != null) {
                    return item;
                }
            }
        } catch (InvalidConfigurationException | RuntimeException ex) {
            // reported below
        }
        throw new Problem("a saved item cannot be read");
    }

    @Override
    public List<Object> inventory(UUID player) {
        List<Object> out = new ArrayList<>();
        Player p = Bukkit.getPlayer(player);
        if (p != null) {
            for (ItemStack item : p.getInventory().getContents()) {
                if (item == null || item.getType().isAir()) {
                    continue;
                }
                if (Compat.PAPER) {
                    out.add("saved:item:" + Base64.getEncoder().encodeToString(item.serializeAsBytes()));
                } else {
                    YamlConfiguration yaml = new YamlConfiguration();
                    yaml.set("i", item);
                    out.add("saved:yaml:" + Base64.getEncoder().encodeToString(yaml.saveToString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                }
            }
        }
        return out;
    }

    @Override
    public boolean take(UUID player, List<Object> wanted) {
        Player p = Bukkit.getPlayer(player);
        List<ItemStack> items = items(wanted);
        if (p == null || items.isEmpty()) {
            return false;
        }
        ItemStack[] all = p.getInventory().getStorageContents();
        for (int i = 0; i < all.length; i++) {
            all[i] = all[i] == null ? null : all[i].clone();
        }
        for (ItemStack item : items) {
            int left = item.getAmount();
            for (int i = 0; i < all.length && left > 0; i++) {
                if (all[i] != null && all[i].isSimilar(item)) {
                    int now = Math.min(left, all[i].getAmount());
                    left -= now;
                    all[i].setAmount(all[i].getAmount() - now);
                    all[i] = all[i].getAmount() <= 0 ? null : all[i];
                }
            }
            if (left > 0) {
                return false; // nothing was changed yet
            }
        }
        p.getInventory().setStorageContents(all);
        return true;
    }

    @Override
    public boolean known(String command) {
        return known().containsKey(command);
    }

    @Override
    public void perform(UUID player, String command) {
        Player p = Bukkit.getPlayer(player);
        if (p != null) {
            p.performCommand(command);
        }
    }

    @Override
    public dash.modules.ModuleBank.Outside money() {
        return vault == null ? null : vault.outside();
    }

    // ------------------------------------------------------------------ menus

    @Override
    public void menu(UUID player, String title, List<MenuItem> slots) {
        Player p = Bukkit.getPlayer(player);
        Menu open = menus.get(player);
        if (slots == null) {
            if (menus.remove(player) != null && p != null) {
                p.closeInventory();
            }
            return;
        }
        if (p == null) {
            return;
        }
        boolean fresh = open == null || !open.title.equals(title) || open.inventory.getSize() != slots.size();
        if (fresh) {
            open = new Menu();
            open.title = title;
            open.inventory = Compat.inventory(open, slots.size(), component(title));
        }
        for (int i = 0; i < slots.size(); i++) {
            open.inventory.setItem(i, slots.get(i) == null ? null : button(slots.get(i)));
        }
        if (fresh) {
            menus.put(player, open); // before opening: that closes the menu before, which is no longer the current one
            p.openInventory(open.inventory);
        }
    }

    private static ItemStack button(MenuItem b) {
        ItemStack item;
        try {
            item = items(b.item()).get(0);
        } catch (Problem | IndexOutOfBoundsException ex) {
            item = new ItemStack(Material.BARRIER); // an item of another version must not break the whole menu
        }
        item.setAmount(Math.max(1, Math.min(item.getAmount(), item.getMaxStackSize())));
        ItemMeta meta = item.getItemMeta();
        if (!b.name().isEmpty()) {
            Compat.displayName(meta, component("§r" + b.name()).decorationIfAbsent(net.kyori.adventure.text.format.TextDecoration.ITALIC, net.kyori.adventure.text.format.TextDecoration.State.FALSE));
        }
        if (!b.lore().isEmpty()) {
            List<Component> lines = new ArrayList<>();
            for (String line : b.lore().split("\n", -1)) {
                lines.add(component("§7" + line).decorationIfAbsent(net.kyori.adventure.text.format.TextDecoration.ITALIC, net.kyori.adventure.text.format.TextDecoration.State.FALSE));
            }
            Compat.lore(meta, lines);
        }
        item.setItemMeta(meta);
        return item;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onMenuClick(org.bukkit.event.inventory.InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Menu menu)) {
            return;
        }
        e.setCancelled(true);
        UUID id = e.getWhoClicked().getUniqueId();
        int slot = e.getRawSlot();
        if (menus.get(id) != menu || slot < 0 || slot >= menu.inventory.getSize()) {
            return;
        }
        String kind = e.isShiftClick() ? "shift" : e.isRightClick() ? "right" : e.isLeftClick() ? "left" : null;
        if (kind != null) {
            // the game must finish the click before another inventory may open
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (menus.get(id) == menu) {
                    engine.click(id, slot, kind);
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onMenuDrag(org.bukkit.event.inventory.InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Menu) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onMenuClose(org.bukkit.event.inventory.InventoryCloseEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        if (e.getInventory().getHolder() instanceof Menu menu && menus.get(id) == menu) {
            menus.remove(id);
            engine.closed(id);
        }
    }

    // ------------------------------------------------------------------ sidebar

    private void sidebar(Player p, Map<String, Object> v) {
        UUID id = p.getUniqueId();
        Board board = boards.get(id);
        if (v.containsKey("reset") || !v.containsKey("title")) {
            if (board != null) {
                boards.remove(id);
                if (p.getScoreboard() == board.board()) {
                    p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
                }
            }
            return;
        }
        if (board == null) {
            if (p.getScoreboard() != Bukkit.getScoreboardManager().getMainScoreboard()) {
                throw new Problem("another plugin already shows a scoreboard");
            }
            Scoreboard fresh = Bukkit.getScoreboardManager().getNewScoreboard();
            // keep the teams of the server (colours of names) visible
            for (Team t : Bukkit.getScoreboardManager().getMainScoreboard().getTeams()) {
                Team copy = fresh.registerNewTeam(t.getName());
                copy.setPrefix(t.getPrefix());
                copy.setSuffix(t.getSuffix());
                copy.setColor(t.getColor());
                t.getEntries().forEach(copy::addEntry);
            }
            Objective objective = fresh.registerNewObjective("dash", org.bukkit.scoreboard.Criteria.DUMMY, "");
            try {
                objective.numberFormat(io.papermc.paper.scoreboard.numbers.NumberFormat.blank());
            } catch (LinkageError ex) {
                // the numbers on the right stay visible on this server
            }
            objective.setDisplaySlot(DisplaySlot.SIDEBAR);
            board = new Board(fresh, objective, new ArrayList<>(), new String[]{""});
            boards.put(id, board);
            p.setScoreboard(fresh);
        }
        String title = String.valueOf(v.get("title"));
        if (!title.equals(board.title()[0])) {
            board.title()[0] = title;
            if (Compat.PAPER) {
                board.objective().displayName(component(title));
            } else {
                board.objective().setDisplayName(title);
            }
        }
        List<String> lines = new ArrayList<>();
        if (v.get("lines") instanceof Collection<?> c) {
            c.stream().limit(15).forEach(l -> lines.add(ModuleExpr.text(l)));
        }
        if (lines.size() != board.lines().size()) {
            for (int i = 0; i < board.lines().size(); i++) {
                board.board().resetScores(entry(i));
            }
            board.lines().clear();
        }
        for (int i = 0; i < lines.size(); i++) {
            if (i < board.lines().size() && board.lines().get(i).equals(lines.get(i))) {
                continue; // only changes are sent, so nothing flickers
            }
            Team team = board.board().getTeam("dash_line_" + i);
            if (team == null) {
                team = board.board().registerNewTeam("dash_line_" + i);
                team.addEntry(entry(i));
            }
            if (Compat.PAPER) {
                team.prefix(component(lines.get(i)));
            } else {
                team.setPrefix(lines.get(i));
            }
            if (i < board.lines().size()) {
                board.lines().set(i, lines.get(i));
            } else {
                board.objective().getScore(entry(i)).setScore(lines.size() - i);
                board.lines().add(lines.get(i));
            }
        }
    }

    private static String entry(int line) {
        return "§" + Integer.toHexString(line) + "§r";
    }

    // ------------------------------------------------------------------ vanish

    private void vanish(UUID id, String module) {
        Player p = Bukkit.getPlayer(id);
        if (module != null) {
            vanished.put(id, module);
            applyVanish(id, module);
        } else if (vanished.remove(id) != null && p != null) {
            for (Player other : Bukkit.getOnlinePlayers()) {
                other.showPlayer(plugin, p);
            }
        }
        if (p != null) {
            p.setSleepingIgnored(module != null);
        }
    }

    private void applyVanish(UUID id, String module) {
        Player p = Bukkit.getPlayer(id);
        if (p == null) {
            return;
        }
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other == p) {
                continue;
            }
            boolean may = engine.can(module, other.getUniqueId(), "see");
            if (may != other.canSee(p)) {
                if (may) {
                    other.showPlayer(plugin, p);
                } else {
                    other.hidePlayer(plugin, p);
                }
            }
        }
    }

    // ------------------------------------------------------------------ events

    private static Map<String, Object> values(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            out.put((String) pairs[i], pairs[i + 1]);
        }
        return out;
    }

    private void later(Runnable run) {
        if (plugin.isEnabled()) {
            Bukkit.getScheduler().runTask(plugin, run);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    @SuppressWarnings("deprecation")
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        vanished.forEach(this::applyVanish);
        Map<String, Object> v = values("first", !p.hasPlayedBefore());
        engine.event("join", p.getUniqueId(), v);
        if (v.get("message") instanceof String text) {
            if (text.isEmpty()) {
                e.setJoinMessage(null);
            } else if (Compat.PAPER) {
                e.joinMessage(component(text));
            } else {
                e.setJoinMessage(text);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    @SuppressWarnings("deprecation")
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        Map<String, Object> v = values();
        engine.event("quit", id, v);
        if (v.get("message") instanceof String text) {
            if (text.isEmpty()) {
                e.setQuitMessage(null);
            } else if (Compat.PAPER) {
                e.quitMessage(component(text));
            } else {
                e.setQuitMessage(text);
            }
        }
        if (has("speed", id)) {
            effect(id, "speed", Map.of("reset", ""));
        }
        given.values().forEach(s -> s.remove(id));
        vanished.remove(id);
        boards.remove(id);
        seen.remove(id);
    }

    @EventHandler(priority = EventPriority.HIGH)
    @SuppressWarnings("deprecation")
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        Player killer = p.getKiller();
        Map<String, Object> v = values("place", place(p.getLocation()), "text", ModuleText.plain(e.getDeathMessage()), "killer", killer == null ? null : killer.getName());
        engine.event("death", p.getUniqueId(), v);
        if (v.get("message") instanceof String text) {
            if (text.isEmpty()) {
                e.setDeathMessage(null);
            } else if (Compat.PAPER) {
                e.deathMessage(component(text));
            } else {
                e.setDeathMessage(text);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        boolean bed = e.isBedSpawn() || e.isAnchorSpawn();
        later(() -> {
            if (Bukkit.getPlayer(id) != null) {
                engine.event("respawn", id, values("bed", bed));
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        switch (e.getCause()) {
            case COMMAND, PLUGIN, UNKNOWN -> {
                Location from = e.getFrom();
                Location to = e.getTo();
                if (to != null && (from.getWorld() != to.getWorld() || from.distanceSquared(to) > 25)) {
                    engine.event("teleport", e.getPlayer().getUniqueId(), values("from", place(from), "to", place(to)));
                }
            }
            default -> {
                // pearls, portals and beds are part of the game
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBed(PlayerBedEnterEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        later(() -> {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isSleeping()) {
                engine.event("bed", id, values());
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSneak(PlayerToggleSneakEvent e) {
        engine.event("sneak", e.getPlayer().getUniqueId(), values("sneaking", e.isSneaking()));
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && has("god", p.getUniqueId()) && e.getCause() != EntityDamageEvent.DamageCause.KILL) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent e) {
        if (has("god", e.getEntity().getUniqueId()) && e.getFoodLevel() < ((Player) e.getEntity()).getFoodLevel()) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent e) {
        if (e.getTarget() instanceof Player p && vanished.containsKey(p.getUniqueId())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && vanished.containsKey(p.getUniqueId())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        active(e.getPlayer());
    }

    private void active(Player p) {
        Seen last = seen.get(p.getUniqueId());
        if (last != null) {
            seen.put(p.getUniqueId(), new Seen(last.at(), System.currentTimeMillis()));
        }
    }

    /** Chat arrives on its own thread; modules run on the server thread. */
    private Map<String, Object> chat(Player p, String message) {
        Map<String, Object> v = values("message", message);
        Runnable run = () -> {
            active(p);
            engine.event("chat", p.getUniqueId(), v);
        };
        if (Bukkit.isPrimaryThread()) {
            run.run();
            return v;
        }
        try {
            Bukkit.getScheduler().callSyncMethod(plugin, () -> {
                run.run();
                return null;
            }).get(3, TimeUnit.SECONDS);
            return v;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException | RuntimeException ex) {
            plugin.getLogger().warning("[Modules] A chat message was not passed to the modules: " + ex);
        }
        // it may have been meant for the team only: better lost than read by everybody
        return engine.listens("chat") ? values("cancelled", true) : Map.of();
    }

    private final class PaperChatListener implements org.bukkit.event.Listener {
        @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
        public void onChat(io.papermc.paper.event.player.AsyncChatEvent e) {
            String text = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(e.message());
            Map<String, Object> v = chat(e.getPlayer(), ModuleText.plain(text));
            if (Boolean.TRUE.equals(v.get("cancelled"))) {
                e.setCancelled(true);
            } else if (v.get("format") instanceof String format) {
                Component line = component(format);
                Collection<?> only = v.get("audience") instanceof Collection<?> c ? c : null;
                io.papermc.paper.chat.ChatRenderer before = e.renderer();
                e.renderer((source, name, message, viewer) -> only == null || viewer instanceof Player p && only.contains(p.getUniqueId())
                        ? line : before.render(source, name, message, viewer));
            }
        }

        @EventHandler
        public void onPing(com.destroystokyo.paper.event.server.PaperServerListPingEvent e) {
            if (!vanished.isEmpty()) {
                e.setNumPlayers(Math.max(0, e.getNumPlayers() - vanished.size()));
                e.getListedPlayers().removeIf(p -> vanished.containsKey(p.id()));
            }
        }
    }

    @SuppressWarnings("deprecation")
    private final class SpigotChatListener implements org.bukkit.event.Listener {
        @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
        public void onChat(org.bukkit.event.player.AsyncPlayerChatEvent e) {
            Map<String, Object> v = chat(e.getPlayer(), ModuleText.plain(e.getMessage()));
            if (Boolean.TRUE.equals(v.get("cancelled"))) {
                e.setCancelled(true);
            } else if (v.get("format") instanceof String format && v.get("audience") == null) {
                e.setFormat(ModuleText.pieces(format).stream().map(ModuleText.Piece::text).reduce("", String::concat).replace("%", "%%"));
            }
        }
    }
}
