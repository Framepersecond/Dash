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
    /** "module/player" → bar at the top */
    private final Map<String, org.bukkit.boss.BossBar> bars = new HashMap<>();
    private final Map<UUID, Seen> seen = new HashMap<>();

    /** player → the menu of a module they look at */
    private final Map<UUID, Menu> menus = new HashMap<>();
    private VaultMoney vault;
    private PaperRanks ranks;
    private PaperFaces faces;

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
        ranks = new PaperRanks(plugin, listener, () -> boards.values().stream().map(Board::board).toList());
        Bukkit.getPluginManager().registerEvents(ranks, plugin);
        faces = new PaperFaces(plugin, listener, ranks);
        ranks.names = faces::name;
        chat = Compat.PAPER ? new PaperChatListener() : new SpigotChatListener();
        dash.pumpkin.Pumpkin.registerChat(chat, plugin);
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
        if (ranks != null) {
            HandlerList.unregisterAll(ranks);
            ranks.stop();
        }
        HandlerList.unregisterAll(this);
        if (chat != null) {
            dash.pumpkin.Pumpkin.unregisterChat(chat);
        }
        for (UUID id : new ArrayList<>(vanished.keySet())) {
            vanish(id, null);
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            for (String effect : List.of("god", "freeze", "fly", "speed", "sidebar", "tablist", "tabname", "bossbar", "nick", "skin")) {
                effect(p.getUniqueId(), effect, Map.of("reset", ""));
            }
        }
        if (faces != null) {
            faces.stop();
        }
        commands(List.of());
    }

    private void tick() {
        tick.run();
        if (stale) {
            stale = false;
            Bukkit.getOnlinePlayers().forEach(Player::updateCommands);
        }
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
        faces.check();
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

    private List<ModulePlatform.Command> offered = List.of();
    private List<String> refused = List.of();
    /** Players need the list of commands again; sent once per pass, however much changed. */
    private boolean stale;

    private List<String> remember(List<ModulePlatform.Command> commands, List<String> taken) {
        offered = List.copyOf(commands);
        refused = List.copyOf(taken);
        return refused;
    }

    void renew() {
        stale = true;
    }

    @Override
    public List<String> commands(List<ModulePlatform.Command> commands) {
        if (ours.isEmpty() && commands.isEmpty()) {
            return List.of();
        }
        Map<String, org.bukkit.command.Command> known = known();
        if (commands.equals(offered) && ours.entrySet().stream().allMatch(e -> known.get(e.getKey()) == e.getValue())) {
            return refused; // building the list again while the server still sends the last one ends in an error in the console
        }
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
        stale = false;
        try {
            Bukkit.getServer().getClass().getMethod("syncCommands").invoke(Bukkit.getServer()); // players get the new list with it
            return remember(commands, taken);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            // older server: players see the new commands after they join again
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.updateCommands();
        }
        return remember(commands, taken);
    }

    // ------------------------------------------------------------------ looking things up

    @Override
    public boolean supports(String effect) {
        if (dash.pumpkin.Pumpkin.active() && dash.pumpkin.PumpkinItems.UNSAFE.contains(effect)) {
            return false;
        }
        return EFFECTS.contains(effect) && (Compat.PAPER || !effect.equals("nick") && !effect.equals("skin"));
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

    @Override
    public void rights() {
        ranks.refresh();
        renew();
    }

    @Override
    public String otherRights() {
        return PaperRanks.other();
    }

    @Override
    public List<Known> knownRights() {
        return PaperRanks.known();
    }

    @Override
    public Map<String, Map<String, Boolean>> insideRights() {
        return PaperRanks.inside();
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
        out.put("world", Worlds.name(l.getWorld()));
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
            case "world" -> Worlds.name(at.getWorld());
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
            case "biome" -> bare(at.getBlock().getBiome().getKey());
            case "item" -> item(p.getInventory().getItemInMainHand());
            case "itemname" -> itemName(p.getInventory().getItemInMainHand());
            case "itemamount" -> (double) p.getInventory().getItemInMainHand().getAmount();
            case "offhand" -> item(p.getInventory().getItemInOffHand());
            case "below" -> bare(at.getBlock().getRelative(0, at.getY() % 1 == 0 ? -1 : 0, 0).getType().getKey());
            case "target" -> {
                Block b = p.getTargetBlockExact(6);
                yield b == null ? "" : bare(b.getType().getKey());
            }
            case "targetplace" -> {
                Block b = p.getTargetBlockExact(64);
                yield b == null ? null : place(b.getLocation());
            }
            case "sprinting" -> p.isSprinting();
            case "swimming" -> p.isSwimming();
            case "gliding" -> p.isGliding();
            case "burning" -> p.getFireTicks() > 0;
            case "wet" -> p.isInWater();
            case "ground" -> ((org.bukkit.entity.Entity) p).isOnGround();
            case "riding" -> p.isInsideVehicle();
            case "exp" -> (double) Math.round(p.getExp() * 100);
            case "freeslots" -> {
                int free = 0;
                for (ItemStack i : p.getInventory().getStorageContents()) {
                    free += i == null || i.getType().isAir() ? 1 : 0;
                }
                yield (double) free;
            }
            case "mobkills" -> (double) p.getStatistic(org.bukkit.Statistic.MOB_KILLS);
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
            case "max" -> (double) ServerActions.maxPlayers();
            case "tps" -> Math.min(20, Math.round(Compat.tps()[0] * 10) / 10.0);
            case "world" -> Worlds.all().get(0).getName();
            case "worlds" -> {
                List<Object> out = new ArrayList<>();
                Worlds.all().forEach(w -> out.add(Worlds.name(w)));
                yield out;
            }
            case "time" -> {
                long t = Worlds.all().get(0).getTime();
                yield String.format(Locale.ROOT, "%02d:%02d", (t / 1000 + 6) % 24, t % 1000 * 60 / 1000);
            }
            case "night" -> !day(Worlds.all().get(0));
            case "weather" -> Worlds.all().get(0).isThundering() ? "thunder" : Worlds.all().get(0).hasStorm() ? "rain" : "clear";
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
        ServerActions.console(command);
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
            for (World w : Worlds.all()) {
                if (w.getEnvironment() == World.Environment.NORMAL && w.getPlayers().stream().anyMatch(Player::isSleeping)) {
                    w.setTime(0);
                    w.setStorm(false);
                    w.setThundering(false);
                }
            }
            return;
        }
        if (id == null) {
            world(effect, v);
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
                if (!Worlds.teleport(p, to)) {
                    throw new Problem(dash.pumpkin.Pumpkin.active() ? "Pumpkin cannot move players into another dimension yet" : "another plugin stopped the teleport");
                }
                p.setFallDistance(0);
            }
            case "spread" -> spread(p, v);
            case "give" -> items(v.get("value")).forEach(item -> p.getInventory().addItem(item).values()
                    .forEach(rest -> dash.pumpkin.PumpkinItems.rest(p, rest)));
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
            case "xp" -> p.giveExp((int) number(v, "value", 0, -1_000_000, 1_000_000));
            case "levels" -> p.setLevel((int) number(v, "value", 0, 0, 100_000));
            case "health" -> {
                if (!p.isDead()) {
                    p.setHealth(number(v, "value", 20, 0, maxHealth(p)));
                }
            }
            case "food" -> p.setFoodLevel((int) number(v, "value", 20, 0, 20));
            case "hurt" -> {
                if (!p.isDead()) {
                    p.damage(number(v, "value", 0, 0, 10_000));
                }
            }
            case "burn" -> p.setFireTicks((int) (number(v, "value", 0, 0, 3600) * 20));
            case "push" -> {
                double forward = number(v, "forward", 0, -10, 10);
                double yaw = Math.toRadians(p.getLocation().getYaw());
                p.setVelocity(new org.bukkit.util.Vector(-Math.sin(yaw) * forward, number(v, "value", 0, -10, 10), Math.cos(yaw) * forward));
                p.setFallDistance(0);
            }
            case "clearitems" -> {
                if (on) {
                    p.getInventory().clear();
                }
            }
            case "respawnpoint" -> Compat.respawnPoint(p, location(v.get("value")));
            case "equip" -> equip(p, v);
            case "particle" -> particle(p, v);
            case "bossbar" -> bar(p, v);
            case "sidebar" -> sidebar(p, v);
            case "nametag" -> ranks.tag(p, v);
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
            case "nick" -> faces.nick(p, reset ? null : v);
            case "skin" -> faces.skin(p, reset ? null : v);
            case "open" -> open(p, ModuleText.plain(v.get("what")));
            default -> throw new Problem("'" + effect + "' does not work on this server");
        }
    }

    // ------------------------------------------------------------------ the world

    private static String bare(NamespacedKey key) {
        return key.getNamespace().equals("minecraft") ? key.getKey() : key.toString();
    }

    private static String item(ItemStack item) {
        return item == null || item.getType().isAir() ? "" : bare(item.getType().getKey());
    }

    private static String itemName(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return "";
        }
        ItemMeta meta = item.getItemMeta();
        String own = meta != null && meta.hasDisplayName() ? ModuleText.plain(ModuleText.strip(Compat.legacy(Compat.displayName(meta)))) : "";
        return own.isEmpty() ? item(item).replace('_', ' ') : own;
    }

    @Override
    public Object look(String what, Map<String, Object> place, double radius, String type) {
        Location at = location(place);
        if (at.getY() < at.getWorld().getMinHeight() - 64 || !at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) {
            return null;
        }
        return switch (what) {
            case "block" -> bare(at.getBlock().getType().getKey());
            case "biome" -> bare(at.getBlock().getBiome().getKey());
            case "surface" -> {
                Map<String, Object> out = new LinkedHashMap<>(place);
                out.put("y", at.getWorld().getHighestBlockYAt(at, HeightMap.MOTION_BLOCKING) + 1.0);
                yield out;
            }
            case "mobs" -> (double) at.getWorld().getNearbyEntities(at, radius, radius, radius, e -> !(e instanceof Player)
                    && (type.isEmpty() ? e instanceof org.bukkit.entity.LivingEntity : bare(e.getType().getKey()).equals(type))).stream()
                    .filter(e -> e.getLocation().distanceSquared(at) <= radius * radius).count();
            default -> null;
        };
    }

    @Override
    public int count(UUID player, String item) {
        Player p = Bukkit.getPlayer(player);
        int sum = 0;
        if (p != null) {
            String wanted = item.trim().toLowerCase(Locale.ROOT).replaceFirst("^minecraft:", "");
            for (ItemStack i : p.getInventory().getContents()) {
                sum += item(i).equals(wanted) ? i.getAmount() : 0;
            }
        }
        return sum;
    }

    private static org.bukkit.block.data.BlockData blockData(Object value) {
        String name = ModuleText.plain(value).toLowerCase(Locale.ROOT).trim();
        try {
            org.bukkit.block.data.BlockData data = Bukkit.createBlockData(name);
            if (data.getMaterial().name().matches(".*COMMAND_BLOCK|STRUCTURE_BLOCK|JIGSAW|TEST_BLOCK|TEST_INSTANCE_BLOCK")) {
                throw new Problem("the block '" + name + "' is not allowed in modules");
            }
            return data;
        } catch (IllegalArgumentException ex) {
            throw new Problem("the block '" + name + "' does not exist");
        }
    }

    private static void inHeight(Location at) {
        if (at.getY() < at.getWorld().getMinHeight() || at.getY() >= at.getWorld().getMaxHeight()) {
            throw new Problem("this place is above or below the world");
        }
    }

    private void world(String effect, Map<String, Object> v) {
        String name = v.get("world") == null ? "" : ModuleExpr.text(v.get("world"));
        World world = name.isEmpty() ? Worlds.all().get(0) : Worlds.get(name);
        if (world == null) {
            throw new Problem("the world '" + name + "' is not loaded");
        }
        switch (effect) {
            case "block" -> {
                Location at = location(v.get("at"));
                inHeight(at);
                at.getBlock().setBlockData(blockData(v.get("value")));
            }
            case "fill" -> {
                org.bukkit.block.data.BlockData data = blockData(v.get("value"));
                Location a = location(v.get("from"));
                Location b = location(v.get("to"));
                inHeight(a);
                inHeight(b);
                for (int x = Math.min(a.getBlockX(), b.getBlockX()); x <= Math.max(a.getBlockX(), b.getBlockX()); x++) {
                    for (int z = Math.min(a.getBlockZ(), b.getBlockZ()); z <= Math.max(a.getBlockZ(), b.getBlockZ()); z++) {
                        for (int y = Math.min(a.getBlockY(), b.getBlockY()); y <= Math.max(a.getBlockY(), b.getBlockY()); y++) {
                            a.getWorld().getBlockAt(x, y, z).setBlockData(data, false);
                        }
                    }
                }
            }
            case "summon" -> {
                String type = ModuleText.plain(v.get("value")).toLowerCase(Locale.ROOT).trim();
                NamespacedKey key = NamespacedKey.fromString(type);
                org.bukkit.entity.EntityType kind = key == null ? null : org.bukkit.Registry.ENTITY_TYPE.get(key);
                if (kind == null || !kind.isSpawnable() || type.contains("command_block")) {
                    throw new Problem("'" + type + "' cannot be summoned");
                }
                Location at = location(v.get("at"));
                for (int i = (int) number(v, "count", 1, 1, 50); i > 0; i--) {
                    org.bukkit.entity.Entity made = at.getWorld().spawnEntity(at, kind);
                    if (v.get("name") != null && !String.valueOf(v.get("name")).isEmpty()) {
                        if (Compat.PAPER) {
                            made.customName(component(String.valueOf(v.get("name"))));
                        } else {
                            made.setCustomName(String.valueOf(v.get("name")));
                        }
                        made.setCustomNameVisible(true);
                    }
                }
            }
            case "drop" -> {
                Location at = location(v.get("at"));
                items(v.get("value")).forEach(item -> at.getWorld().dropItem(at, item));
            }
            case "explode" -> {
                Location at = location(v.get("at"));
                at.getWorld().createExplosion(at, (float) number(v, "value", 2, 0, 10), false, ModuleExpr.truthy(v.get("breaks")));
            }
            case "lightning" -> {
                Location at = location(v.get("value"));
                if (ModuleExpr.truthy(v.get("harm"))) {
                    at.getWorld().strikeLightning(at);
                } else {
                    at.getWorld().strikeLightningEffect(at);
                }
            }
            case "weather" -> {
                String to = String.valueOf(v.get("value"));
                if (!List.of("clear", "rain", "thunder").contains(to)) {
                    throw new Problem("the weather is clear, rain or thunder");
                }
                world.setStorm(!to.equals("clear"));
                world.setThundering(to.equals("thunder"));
                world.setWeatherDuration(12_000);
                world.setThunderDuration(12_000);
            }
            case "clock" -> world.setTime(dash.modules.ModuleWords.ticks(String.valueOf(v.get("value"))));
            default -> throw new Problem("'" + effect + "' does not work on this server");
        }
    }

    private static void equip(Player p, Map<String, Object> v) {
        List<ItemStack> items = items(v.get("value"));
        String slot = v.get("slot") == null ? "hand" : ModuleExpr.text(v.get("slot"));
        org.bukkit.inventory.EquipmentSlot where = switch (slot) {
            case "hand" -> org.bukkit.inventory.EquipmentSlot.HAND;
            case "offhand" -> org.bukkit.inventory.EquipmentSlot.OFF_HAND;
            case "head" -> org.bukkit.inventory.EquipmentSlot.HEAD;
            case "chest" -> org.bukkit.inventory.EquipmentSlot.CHEST;
            case "legs" -> org.bukkit.inventory.EquipmentSlot.LEGS;
            case "feet" -> org.bukkit.inventory.EquipmentSlot.FEET;
            default -> throw new Problem("the slot is hand, offhand, head, chest, legs or feet");
        };
        ItemStack before = p.getInventory().getItem(where);
        p.getInventory().setItem(where, items.isEmpty() ? null : items.get(0));
        if (before != null && !before.getType().isAir()) {
            p.getInventory().addItem(before).values().forEach(rest -> dash.pumpkin.PumpkinItems.rest(p, rest));
        }
    }

    private static void particle(Player p, Map<String, Object> v) {
        String name = ModuleText.plain(v.get("particle")).toLowerCase(Locale.ROOT).trim();
        NamespacedKey key = NamespacedKey.fromString(name);
        org.bukkit.Particle particle = key == null ? null : org.bukkit.Registry.PARTICLE_TYPE.get(key);
        if (particle == null) {
            throw new Problem("the particle '" + name + "' does not exist");
        }
        Location at = v.get("at") == null ? p.getLocation().add(0, 1, 0) : location(v.get("at"));
        if (at.getWorld() != p.getWorld()) {
            return;
        }
        double spread = number(v, "spread", 0.3, 0, 32);
        int count = (int) number(v, "count", 10, 1, 500);
        Class<?> needs = particle.getDataType();
        Object data = needs == Void.class ? null : needs == org.bukkit.Particle.DustOptions.class ? new org.bukkit.Particle.DustOptions(org.bukkit.Color.RED, 1) : needs == Float.class ? (Object) 1F : needs == Integer.class ? (Object) 0 : "";
        if ("".equals(data)) {
            throw new Problem("the particle '" + name + "' needs more details than a module can give");
        }
        p.spawnParticle(particle, at, count, spread, spread, spread, number(v, "motion", 0, 0, 10), data);
    }

    @SuppressWarnings("deprecation")
    private void bar(Player p, Map<String, Object> v) {
        String module = String.valueOf(v.containsKey("reset") ? v.get("reset") : v.get("module"));
        if (!v.containsKey("text")) {
            bars.entrySet().removeIf(e -> {
                boolean gone = e.getKey().endsWith("/" + p.getUniqueId()) && (module.isEmpty() || e.getKey().startsWith(module + "/"));
                if (gone) {
                    e.getValue().removeAll();
                }
                return gone;
            });
            return;
        }
        org.bukkit.boss.BarColor color;
        try {
            color = org.bukkit.boss.BarColor.valueOf(ModuleText.plain(v.get("color")).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new Problem("the colour of the bar is pink, blue, red, green, yellow, purple or white");
        }
        String title = String.valueOf(v.get("text"));
        org.bukkit.boss.BossBar bar = bars.computeIfAbsent(module + "/" + p.getUniqueId(), k -> Bukkit.createBossBar(title, color, org.bukkit.boss.BarStyle.SOLID));
        bar.setTitle(title);
        bar.setColor(color);
        bar.setProgress(number(v, "progress", 100, 0, 100) / 100);
        bar.addPlayer(p);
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
        if (dash.pumpkin.Pumpkin.active() && !what.equals("enderchest")) {
            throw new Problem("Pumpkin cannot open the " + what + " yet"); // its items would be lost
        }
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
        World world = Worlds.get(String.valueOf(m.get("world")));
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
        World world = name.isEmpty() ? p.getWorld() : Worlds.get(name);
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
                    Worlds.teleport(now, new Location(world, x + 0.5, ground.getY() + 1.0, z + 0.5, now.getLocation().getYaw(), 0));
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
            dash.pumpkin.PumpkinMenus.open(p, open.inventory, component(title));
        } else {
            dash.pumpkin.PumpkinMenus.refresh(p);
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
        if (e.getWhoClicked() instanceof Player p && menus.get(id) == menu) {
            dash.pumpkin.PumpkinMenus.refresh(p);
        }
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
            if (!menus.containsKey(id) && e.getPlayer() instanceof Player p) {
                dash.pumpkin.PumpkinMenus.closed(p);
            }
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
        faces.joined(p);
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
        faces.left(e.getPlayer());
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
        bars.keySet().removeIf(k -> k.endsWith("/" + id));
    }

    /** Tells the engine, but only when a module listens; true: a module stopped it. */
    private boolean tell(String type, Player p, Object... pairs) {
        if (p == null || engine == null || !engine.listens(type)) {
            return false;
        }
        Map<String, Object> v = values(pairs);
        engine.event(type, p.getUniqueId(), v);
        return Boolean.TRUE.equals(v.get("cancelled"));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(org.bukkit.event.block.BlockBreakEvent e) {
        if (tell("break", e.getPlayer(), "block", bare(e.getBlock().getType().getKey()), "place", place(e.getBlock().getLocation()), "item", item(e.getPlayer().getInventory().getItemInMainHand()))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(org.bukkit.event.block.BlockPlaceEvent e) {
        if (tell("place", e.getPlayer(), "block", bare(e.getBlock().getType().getKey()), "place", place(e.getBlock().getLocation()))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(org.bukkit.event.player.PlayerInteractEvent e) {
        boolean onBlock = e.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK;
        if (!onBlock && e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_AIR || e.getHand() != org.bukkit.inventory.EquipmentSlot.HAND
                || onBlock && e.useInteractedBlock() == org.bukkit.event.Event.Result.DENY) {
            return;
        }
        Block b = e.getClickedBlock();
        if (tell("click", e.getPlayer(), "block", b == null ? "" : bare(b.getType().getKey()), "place", place(b == null ? e.getPlayer().getLocation() : b.getLocation()), "item", item(e.getItem()))) {
            e.setCancelled(true);
        }
    }

    private static Object[] about(org.bukkit.entity.Entity e) {
        Component own = Compat.customName(e);
        String name = own == null ? "" : ModuleText.strip(Compat.legacy(own));
        return new Object[]{"type", bare(e.getType().getKey()), "name", e instanceof Player p ? p.getName() : ModuleText.plain(name), "player", e instanceof Player p ? p.getUniqueId() : null,
                "place", place(e.getLocation())};
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTalk(org.bukkit.event.player.PlayerInteractEntityEvent e) {
        if (e.getHand() == org.bukkit.inventory.EquipmentSlot.HAND && engine.listens("talk") && tell("talk", e.getPlayer(), about(e.getRightClicked()))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHurt(EntityDamageEvent e) {
        org.bukkit.entity.Entity by = e instanceof org.bukkit.event.entity.EntityDamageByEntityEvent x
                ? x.getDamager() instanceof org.bukkit.entity.Projectile shot && shot.getShooter() instanceof org.bukkit.entity.Entity shooter ? shooter : x.getDamager() : null;
        if (by instanceof Player attacker && by != e.getEntity() && e instanceof org.bukkit.event.entity.EntityDamageByEntityEvent x && x.getDamager() == by && engine.listens("attack")
                && tell("attack", attacker, about(e.getEntity()))) {
            e.setCancelled(true);
            return;
        }
        if (e.getEntity() instanceof Player p && !has("god", p.getUniqueId()) && engine.listens("hurt")
                && tell("hurt", p, "amount", Math.round(e.getFinalDamage() * 10) / 10.0, "cause", e.getCause().name().toLowerCase(Locale.ROOT),
                "type", by == null ? "" : bare(by.getType().getKey()), "player", by instanceof Player x ? x.getUniqueId() : null)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onKill(org.bukkit.event.entity.EntityDeathEvent e) {
        Player killer = e.getEntity().getKiller();
        if (killer != null && killer != e.getEntity() && engine.listens("kill")) {
            tell("kill", killer, about(e.getEntity()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEat(org.bukkit.event.player.PlayerItemConsumeEvent e) {
        tell("eat", e.getPlayer(), "item", item(e.getItem()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraft(org.bukkit.event.inventory.CraftItemEvent e) {
        ItemStack made = e.getCurrentItem();
        if (made == null || made.getType().isAir() || !(e.getWhoClicked() instanceof Player p)) {
            return;
        }
        int times = 1;
        if (e.isShiftClick()) {
            times = 64;
            for (ItemStack in : e.getInventory().getMatrix()) {
                times = in == null || in.getType().isAir() ? times : Math.min(times, in.getAmount());
            }
        }
        tell("craft", p, "item", item(made), "amount", (double) made.getAmount() * times);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTake(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p) {
            tell("pickup", p, "item", item(e.getItem().getItemStack()), "amount", (double) e.getItem().getItemStack().getAmount() - e.getRemaining());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDrop(org.bukkit.event.player.PlayerDropItemEvent e) {
        tell("drop", e.getPlayer(), "item", item(e.getItemDrop().getItemStack()), "amount", (double) e.getItemDrop().getItemStack().getAmount());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFish(org.bukkit.event.player.PlayerFishEvent e) {
        if (e.getState() == org.bukkit.event.player.PlayerFishEvent.State.CAUGHT_FISH && e.getCaught() instanceof org.bukkit.entity.Item caught) {
            tell("fish", e.getPlayer(), "item", item(caught.getItemStack()), "amount", (double) caught.getItemStack().getAmount());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onAdvancement(org.bukkit.event.player.PlayerAdvancementDoneEvent e) {
        if (e.getAdvancement() != null && !e.getAdvancement().getKey().getKey().startsWith("recipes/") && engine.listens("advancement")) {
            String title = Compat.advancementTitle(e.getAdvancement());
            if (title != null) {
                tell("advancement", e.getPlayer(), "id", bare(e.getAdvancement().getKey()), "title", ModuleText.plain(title));
            }
        }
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

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        active(e.getPlayer());
        if (engine.listens("typed") && tell("typed", e.getPlayer(), dash.modules.ModuleWords.typed(e.getMessage()))) {
            e.setCancelled(true);
        }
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
