package dash;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.ServerListPingEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The calls that only Paper and its forks have, with a replacement for plain Spigot and CraftBukkit. On Paper every method is
 * the direct Paper call. Everywhere else texts go out through Spigot's own chat components (CraftBukkit has none: plain
 * coloured text), the TPS come from a small tick counter and the tick time from the server's own measurement.
 *
 * <p>Rule for the whole plugin: a method that exists only in the Paper API is called here and nowhere else.
 */
@SuppressWarnings("deprecation")
public final class Compat {
    /** True on Paper and its forks: the server itself understands Adventure texts. */
    public static final boolean PAPER = Audience.class.isAssignableFrom(CommandSender.class);

    /** One sample per second for the longest window (15 minutes). */
    private static final int SAMPLES = 901;
    private static final long[] TICKS_AT = new long[SAMPLES];
    private static int samples;

    private static final Map<UUID, InetSocketAddress> HOSTS = new ConcurrentHashMap<>();
    private static volatile long[] tickTimes;
    private static volatile boolean tickTimesSearched;

    private Compat() {
    }

    /** Called once when the plugin starts; does nothing on Paper. */
    static void start(JavaPlugin plugin) {
        if (PAPER) {
            return;
        }
        synchronized (TICKS_AT) {
            samples = 0;
        }
        Bukkit.getScheduler().runTaskTimer(plugin, Compat::sample, 20L, 20L);
        Bukkit.getPluginManager().registerEvents(new Hosts(), plugin);
    }

    // ------------------------------------------------------------------ texts

    private static final class Legacy {
        static final LegacyComponentSerializer SERIALIZER = LegacyComponentSerializer.builder()
                .character(LegacyComponentSerializer.SECTION_CHAR).hexColors().useUnusualXRepeatedCharacterHexFormat().build();
    }

    static String legacy(Component text) {
        return text == null ? "" : Legacy.SERIALIZER.serialize(text);
    }

    static Component fromLegacy(String text) {
        return text == null ? Component.empty() : Legacy.SERIALIZER.deserialize(text);
    }

    public static void send(CommandSender to, Component text) {
        if (PAPER) {
            to.sendMessage(text);
        } else if (to instanceof Player player) {
            try {
                Md5.send(player, text);
            } catch (LinkageError | IllegalArgumentException ex) {
                tellraw(player, text); // CraftBukkit has no chat components
            }
        } else {
            to.sendMessage(legacy(text));
        }
    }

    /** The game's own command carries colours, hover texts and clicks to a player where the plugin API cannot. */
    private static void tellraw(Player player, Component text) {
        if (text.clickEvent() == null && text.children().isEmpty()) {
            player.sendMessage(legacy(text));
            return;
        }
        Runnable send = () -> {
            if (player.isOnline() && !Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "minecraft:tellraw " + player.getName() + " " + json(text))) {
                player.sendMessage(legacy(text));
            }
        };
        if (Bukkit.isPrimaryThread()) {
            send.run();
        } else {
            Bukkit.getScheduler().runTask(JavaPlugin.getPlugin(Dash.class), send);
        }
    }

    /** The text as the game reads it. Events are written under their old and their new (1.21.5) names; a server ignores the other one. */
    static String json(Component c) {
        StringBuilder out = new StringBuilder("{\"text\":").append(quote(c instanceof TextComponent t ? t.content() : ""));
        if (c.color() != null) {
            out.append(",\"color\":").append(quote(c.color().asHexString()));
        }
        for (TextDecoration d : TextDecoration.values()) {
            if (c.decoration(d) != TextDecoration.State.NOT_SET) {
                out.append(",\"").append(d).append("\":").append(c.decoration(d) == TextDecoration.State.TRUE);
            }
        }
        ClickEvent click = c.clickEvent();
        if (click != null) {
            String action = click.action().toString();
            String field = action.equals("open_url") ? "url" : action.endsWith("_command") ? "command" : "value";
            String value = quote(click.value());
            out.append(",\"click_event\":{\"action\":\"").append(action).append("\",\"").append(field).append("\":").append(value).append('}');
            out.append(",\"clickEvent\":{\"action\":\"").append(action).append("\",\"value\":").append(value).append('}');
        }
        HoverEvent<?> hover = c.hoverEvent();
        if (hover != null && hover.value() instanceof Component shown) {
            String text = json(shown);
            out.append(",\"hover_event\":{\"action\":\"show_text\",\"value\":").append(text).append('}');
            out.append(",\"hoverEvent\":{\"action\":\"show_text\",\"contents\":").append(text).append('}');
        }
        if (!c.children().isEmpty()) {
            out.append(",\"extra\":[");
            for (int i = 0; i < c.children().size(); i++) {
                out.append(i == 0 ? "" : ",").append(json(c.children().get(i)));
            }
            out.append(']');
        }
        return out.append('}').toString();
    }

    private static String quote(String text) {
        StringBuilder out = new StringBuilder("\"");
        for (char ch : text.toCharArray()) {
            if (ch == '"' || ch == '\\') {
                out.append('\\').append(ch);
            } else if (ch == '\n') {
                out.append("\\n");
            } else if (ch >= ' ') {
                out.append(ch);
            }
        }
        return out.append('"').toString();
    }

    public static void broadcast(Component text) {
        if (PAPER) {
            Bukkit.getServer().broadcast(text);
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            send(player, text);
        }
        Bukkit.getConsoleSender().sendMessage(legacy(text));
    }

    static void kick(Player player, Component reason) {
        if (PAPER) {
            player.kick(reason);
        } else {
            player.kickPlayer(legacy(reason));
        }
    }

    static void title(Player player, Title title) {
        if (PAPER) {
            player.showTitle(title);
            return;
        }
        Title.Times times = title.times() == null ? Title.DEFAULT_TIMES : title.times();
        player.sendTitle(legacy(title.title()), legacy(title.subtitle()), (int) (times.fadeIn().toMillis() / 50),
                (int) (times.stay().toMillis() / 50), (int) (times.fadeOut().toMillis() / 50));
    }

    /** Spigot's chat components. A class of its own, so CraftBukkit (which has none) never has to load it. */
    private static final class Md5 {
        static void send(Player player, Component text) {
            player.spigot().sendMessage(convert(text));
        }

        static net.md_5.bungee.api.chat.BaseComponent convert(Component c) {
            net.md_5.bungee.api.chat.TextComponent out = new net.md_5.bungee.api.chat.TextComponent(
                    c instanceof TextComponent t ? t.content() : "");
            if (c.color() != null) {
                out.setColor(net.md_5.bungee.api.ChatColor.of(c.color().asHexString()));
            }
            out.setBold(state(c, TextDecoration.BOLD));
            out.setItalic(state(c, TextDecoration.ITALIC));
            out.setUnderlined(state(c, TextDecoration.UNDERLINED));
            out.setStrikethrough(state(c, TextDecoration.STRIKETHROUGH));
            out.setObfuscated(state(c, TextDecoration.OBFUSCATED));
            ClickEvent click = c.clickEvent();
            if (click != null) {
                out.setClickEvent(new net.md_5.bungee.api.chat.ClickEvent(net.md_5.bungee.api.chat.ClickEvent.Action.valueOf(
                        click.action().toString().toUpperCase(Locale.ROOT)), click.value()));
            }
            HoverEvent<?> hover = c.hoverEvent();
            if (hover != null && hover.value() instanceof Component shown) {
                out.setHoverEvent(new net.md_5.bungee.api.chat.HoverEvent(net.md_5.bungee.api.chat.HoverEvent.Action.SHOW_TEXT,
                        new net.md_5.bungee.api.chat.hover.content.Text(new net.md_5.bungee.api.chat.BaseComponent[]{convert(shown)})));
            }
            for (Component child : c.children()) {
                out.addExtra(convert(child));
            }
            return out;
        }

        private static Boolean state(Component c, TextDecoration decoration) {
            return switch (c.decoration(decoration)) {
                case TRUE -> Boolean.TRUE;
                case FALSE -> Boolean.FALSE;
                case NOT_SET -> null;
            };
        }
    }

    // ------------------------------------------------------------------ server

    public static String minecraftVersion() {
        if (PAPER) {
            return Bukkit.getMinecraftVersion();
        }
        String full = Bukkit.getBukkitVersion(); // "26.4.1-R0.1-SNAPSHOT"
        int cut = full.indexOf('-');
        return cut < 0 ? full : full.substring(0, cut);
    }

    /** Ticks per second over the last 1, 5 and 15 minutes. */
    public static double[] tps() {
        dash.pumpkin.PumpkinTicks.Ticks real = dash.pumpkin.Pumpkin.active() ? dash.pumpkin.PumpkinTicks.now() : null;
        if (real != null) {
            return new double[]{real.tps(), real.tps(), real.tps()};
        }
        if (PAPER) {
            return Bukkit.getTPS();
        }
        long now = System.nanoTime();
        return new double[]{measured(now, 60), measured(now, 300), measured(now, 900)};
    }

    private static void sample() {
        synchronized (TICKS_AT) {
            TICKS_AT[samples++ % SAMPLES] = System.nanoTime();
            if (samples == Integer.MAX_VALUE) {
                samples = 0;
            }
        }
    }

    private static double measured(long now, int seconds) {
        synchronized (TICKS_AT) {
            return measured(TICKS_AT, samples, now, seconds);
        }
    }

    /** {@code at} is a ring with one time stamp per 20 ticks, {@code count} the number of stamps written so far. */
    static double measured(long[] at, int count, long now, int seconds) {
        if (count < 2) {
            return 20.0;
        }
        int newest = count - 1;
        int oldest = Math.max(Math.max(0, count - at.length), newest - seconds);
        long last = at[newest % at.length];
        // a server that hangs right now writes no stamps: count the silence beyond one normal second as well
        long end = Math.max(last, now - 1_000_000_000L);
        int from = oldest;
        while (from < newest - 1 && now - at[from % at.length] > (seconds + 1) * 1_000_000_000L) {
            from++;
        }
        long elapsed = end - at[from % at.length];
        return elapsed <= 0 ? 20.0 : Math.min(20.0, (newest - from) * 20 * 1_000_000_000.0 / elapsed);
    }

    /** Average duration of a tick in milliseconds; throws {@link UnsupportedOperationException} when the server hides it. */
    public static double mspt() {
        dash.pumpkin.PumpkinTicks.Ticks real = dash.pumpkin.Pumpkin.active() ? dash.pumpkin.PumpkinTicks.now() : null;
        if (real != null) {
            return real.mspt();
        }
        if (PAPER) {
            return Bukkit.getAverageTickTime();
        }
        long[] times = tickTimes();
        if (times == null) {
            throw new UnsupportedOperationException("no tick times");
        }
        long sum = 0;
        int n = 0;
        for (long t : times) {
            if (t > 0) {
                sum += t;
                n++;
            }
        }
        return n == 0 ? 0 : sum / 1_000_000.0 / n;
    }

    /** 95 % of the last 100 ticks were faster than this many milliseconds; -1 when the server hides its tick times. */
    public static double msptP95() {
        long[] times;
        dash.pumpkin.PumpkinTicks.Ticks real = dash.pumpkin.Pumpkin.active() ? dash.pumpkin.PumpkinTicks.now() : null;
        try {
            times = real != null ? real.nanos() : PAPER ? Bukkit.getServer().getTickTimes() : tickTimes();
        } catch (RuntimeException | LinkageError ex) {
            return -1;
        }
        if (times == null) {
            return -1;
        }
        long[] known = java.util.Arrays.stream(times).filter(t -> t > 0).sorted().toArray();
        return known.length < 20 ? -1 : known[(int) Math.min(known.length - 1, Math.floor(known.length * 0.95))] / 1_000_000.0;
    }

    /** The game keeps the duration of its last 100 ticks in one long[100]; its name differs between versions, its shape does not. */
    private static long[] tickTimes() {
        if (tickTimesSearched) {
            return tickTimes;
        }
        try {
            Object server = Bukkit.getServer().getClass().getMethod("getServer").invoke(Bukkit.getServer());
            for (Class<?> c = server.getClass(); c != null && tickTimes == null; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    if (f.getType() == long[].class && !Modifier.isStatic(f.getModifiers())) {
                        f.setAccessible(true);
                        if (f.get(server) instanceof long[] found && found.length == 100) {
                            tickTimes = found;
                            break;
                        }
                    }
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            // stays unknown
        }
        tickTimesSearched = true;
        return tickTimes;
    }

    /**
     * Started by NeoDash: stop and let NeoDash start the server again. Otherwise run the restart script; CraftBukkit has none,
     * there the server stops and its start script or host brings it back.
     */
    static void restart() {
        if (dash.restart.NeoDashRestart.request()) {
            ServerActions.stop();
            return;
        }
        if (dash.pumpkin.Pumpkin.active()) {
            ServerActions.stop(); // saves the real worlds; the start script or the host brings the server back
            return;
        }
        try {
            Bukkit.spigot().restart();
        } catch (NoSuchMethodError | NoClassDefFoundError ex) {
            Bukkit.shutdown();
        }
    }

    /** The folder the server was started in. The Paper core inside Pumpkin has a folder of its own, where nothing of the server lies. */
    public static java.io.File serverRoot() {
        return dash.pumpkin.Pumpkin.active() ? dash.pumpkin.Pumpkin.root().toFile() : Bukkit.getWorldContainer();
    }

    /** The configured restart script: newer Paper keeps it in config/paper-global.yml, Spigot and older Paper in spigot.yml. */
    static String restartScript() {
        try {
            java.io.File root = dash.Compat.serverRoot();
            java.io.File paper = new java.io.File(root, "config/paper-global.yml");
            if (paper.isFile()) {
                String script = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(paper).getString("watchdog.restart-script", "");
                if (script != null && !script.isBlank()) {
                    return script;
                }
            }
            java.io.File spigot = new java.io.File(root, "spigot.yml");
            if (spigot.isFile()) {
                return org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(spigot).getString("settings.restart-script", "");
            }
        } catch (RuntimeException ignored) {
            // unknown: treated as no script
        }
        return "";
    }

    static Component motd() {
        return PAPER ? Bukkit.motd() : fromLegacy(Bukkit.getMotd());
    }

    static void motd(ServerListPingEvent event, Component text) {
        if (PAPER) {
            event.motd(text);
        } else {
            event.setMotd(legacy(text));
        }
    }

    static boolean serverCommandExists(String name) {
        return PAPER && Bukkit.getCommandMap().getKnownCommands().containsKey(name);
    }

    static String pluginVersion(Plugin plugin) {
        return PAPER ? plugin.getPluginMeta().getVersion() : plugin.getDescription().getVersion();
    }

    // ------------------------------------------------------------------ players

    static Component kickMessage(PlayerLoginEvent event) {
        return PAPER ? event.kickMessage() : fromLegacy(event.getKickMessage());
    }

    static void kickMessage(PlayerLoginEvent event, Component text) {
        if (PAPER) {
            event.kickMessage(text);
        } else {
            event.setKickMessage(legacy(text));
        }
    }

    static void disallow(PlayerLoginEvent event, PlayerLoginEvent.Result result, Component text) {
        if (PAPER) {
            event.disallow(result, text);
        } else {
            event.disallow(result, legacy(text));
        }
    }

    /** The language tag of the player's game, such as "de-DE". */
    /** The shown name of an advancement, or null when players never see it. */
    static String advancementTitle(org.bukkit.advancement.Advancement advancement) {
        try {
            Object display = advancement.getClass().getMethod("getDisplay").invoke(advancement);
            if (display == null) {
                return null;
            }
            if (PAPER && display instanceof io.papermc.paper.advancement.AdvancementDisplay shown) {
                return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(shown.title());
            }
            java.lang.reflect.Method title = display.getClass().getMethod("getTitle");
            title.setAccessible(true);
            return String.valueOf(title.invoke(display));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            return advancement.getKey().getKey();
        }
    }

    @SuppressWarnings("deprecation")
    static void respawnPoint(Player player, org.bukkit.Location at) {
        try {
            player.setRespawnLocation(at, true);
        } catch (LinkageError ex) {
            player.setBedSpawnLocation(at, true);
        }
    }

    static String locale(Player player) {
        return PAPER ? player.locale().toLanguageTag() : Locale.forLanguageTag(player.getLocale().replace('_', '-')).toLanguageTag();
    }

    /** The address the player typed to join, or null. */
    static InetSocketAddress virtualHost(Player player) {
        return PAPER ? player.getVirtualHost() : HOSTS.get(player.getUniqueId());
    }

    /** Paper and Spigot declare this method with different result types, so a compiled call only ever fits one of them. */
    public static org.bukkit.profile.PlayerProfile profile(Player player) {
        try {
            return (org.bukkit.profile.PlayerProfile) Player.class.getMethod("getPlayerProfile").invoke(player);
        } catch (ReflectiveOperationException ex) {
            return null;
        }
    }

    /** A player this server has seen before, or null; never asks Mojang. */
    static OfflinePlayer knownPlayer(String name) {
        if (PAPER) {
            return Bukkit.getOfflinePlayerIfCached(name);
        }
        for (OfflinePlayer player : Bukkit.getOfflinePlayers()) {
            if (name != null && name.equalsIgnoreCase(player.getName())) {
                return player;
            }
        }
        return null;
    }

    /** Spigot tells the address only at login, so it is kept until the player leaves. */
    private static final class Hosts implements Listener {
        @EventHandler(priority = EventPriority.MONITOR)
        public void onLogin(PlayerLoginEvent event) {
            InetSocketAddress host = event.getResult() == PlayerLoginEvent.Result.ALLOWED ? parseHost(event.getHostname()) : null;
            if (host != null) {
                HOSTS.put(event.getPlayer().getUniqueId(), host);
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onQuit(PlayerQuitEvent event) {
            HOSTS.remove(event.getPlayer().getUniqueId());
        }
    }

    /** "play.example.org:25565" as an address that is not looked up; null when it is empty or malformed. */
    static InetSocketAddress parseHost(String raw) {
        String text = raw == null ? "" : raw.trim();
        int colon = text.lastIndexOf(':');
        String host = colon < 0 ? text : text.substring(0, colon);
        try {
            return host.isEmpty() ? null : InetSocketAddress.createUnresolved(host, colon < 0 ? 25565 : Integer.parseInt(text.substring(colon + 1)));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    // ------------------------------------------------------------------ items, entities, inventories

    static Component displayName(ItemMeta meta) {
        return PAPER ? meta.displayName() : fromLegacy(meta.getDisplayName());
    }

    static void displayName(ItemMeta meta, Component name) {
        if (PAPER) {
            meta.displayName(name);
        } else {
            meta.setDisplayName(legacy(name));
        }
    }

    static List<Component> lore(ItemMeta meta) {
        if (PAPER) {
            return meta.lore();
        }
        List<String> lines = meta.getLore();
        if (lines == null) {
            return null;
        }
        List<Component> out = new ArrayList<>();
        for (String line : lines) {
            out.add(fromLegacy(line));
        }
        return out;
    }

    static void lore(ItemMeta meta, List<? extends Component> lines) {
        if (PAPER) {
            meta.lore(lines);
            return;
        }
        List<String> out = new ArrayList<>();
        for (Component line : lines) {
            out.add(legacy(line));
        }
        meta.setLore(out);
    }

    static Component customName(Entity entity) {
        if (PAPER) {
            return entity.customName();
        }
        String name = entity.getCustomName();
        return name == null ? null : fromLegacy(name);
    }

    static String translationKey(Material material) {
        return PAPER ? material.translationKey() : material.getTranslationKey();
    }

    static String translationKey(EntityType type) {
        return PAPER ? type.translationKey() : type.getTranslationKey();
    }

    /** False for a dropped item that is set to stay forever. */
    static boolean willAge(Item item) {
        return PAPER ? item.willAge() : !item.isUnlimitedLifetime();
    }

    static Inventory inventory(int size, String title) {
        return PAPER ? Bukkit.createInventory(null, size, Component.text(title)) : Bukkit.createInventory(null, size, title);
    }

    static Inventory inventory(org.bukkit.inventory.InventoryHolder holder, int size, Component title) {
        return PAPER ? Bukkit.createInventory(holder, size, title) : Bukkit.createInventory(holder, size, legacy(title));
    }

    static String title(InventoryView view) {
        return PAPER ? view.title().toString() : view.getTitle();
    }
}
