package dash.pumpkin;

import dash.mcp.McpJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The Pumpkin server (written in Rust) behind this plugin. PatchBukkit runs Paper plugins on it next to a hidden Paper core, so
 * several Bukkit calls only change that core and not the real server: bans, the whitelist switch, gamerules, stopping. Those go
 * through Pumpkin's own management interface here. Nothing of this is used on any other server.
 */
public final class Pumpkin {
    /** Shown when an action needs the management interface and it is not set up. */
    public static final String NOT_CONNECTED = "Dash is not connected to Pumpkin yet, so nothing was changed. The main admin can connect it on the Pumpkin page.";
    private static final String MANAGEMENT = "networking.management";
    private static final String JAVA = "networking.java";
    private static final String BEDROCK = "networking.bedrock";
    private static final long FRESH_NANOS = 2_000_000_000L;
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

    public enum State {
        /** The management interface is off in pumpkin.toml. */
        OFF,
        /** It is on in pumpkin.toml, but does not answer: the server was not restarted yet, or something blocks it. */
        WAITING,
        CONNECTED
    }

    public record Named(UUID id, String name) {
    }

    public record Ban(UUID id, String name, String reason, String source, long expires) {
    }

    public record Rule(String key, boolean integer, String value) {
    }

    private record Lists(long at, List<Ban> bans, List<Named> allowed, boolean allowlistOn) {
    }

    private static final PumpkinRpc RPC = new PumpkinRpc();
    private static final boolean PRESENT = present();
    private static volatile Lists lists;

    private Pumpkin() {
    }

    /** Called while the plugins are loaded, before the first one starts: closes gaps that would stop other plugins. */
    public static void prepareCore(java.util.logging.Logger log) {
        if (!PRESENT) {
            return;
        }
        try {
            PumpkinCore.drivers();
            PumpkinCore.menus();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            log.warning("This Pumpkin version is different than expected, so menus of some plugins may not open: " + e);
        }
    }

    public static void watchConnections(org.bukkit.plugin.Plugin plugin) {
        PumpkinPipeline.start(plugin);
    }

    /** Registers a chat listener of Dash. Here and not in PumpkinChat, which needs classes that Spigot does not have. */
    public static void registerChat(org.bukkit.event.Listener listener, org.bukkit.plugin.Plugin plugin) {
        if (PRESENT) {
            PumpkinChat.register(listener, plugin); // its methods for other events are left out, Pumpkin never reports those
        } else {
            org.bukkit.Bukkit.getPluginManager().registerEvents(listener, plugin);
        }
    }

    public static void unregisterChat(org.bukkit.event.Listener listener) {
        if (PRESENT) {
            PumpkinChat.unregister(listener);
        } else {
            org.bukkit.event.HandlerList.unregisterAll(listener);
        }
    }

    private static boolean present() {
        for (ClassLoader loader : new ClassLoader[]{Pumpkin.class.getClassLoader(), ClassLoader.getSystemClassLoader()}) {
            try {
                Class.forName("patchbukkit.bridge.NativeBridgeFfi", false, loader);
                return true;
            } catch (ClassNotFoundException | LinkageError ignored) {
                // not this one
            }
        }
        return false;
    }

    /** True when the plugin runs on Pumpkin. */
    public static boolean active() {
        return PRESENT;
    }

    /** The folder Pumpkin was started in. */
    public static Path root() {
        return Path.of("").toAbsolutePath().normalize();
    }

    static Path configFile() {
        return Path.of("pumpkin.toml").toAbsolutePath();
    }

    // ------------------------------------------------------------------ connection

    static PumpkinRpc.Endpoint endpoint(PumpkinToml config) {
        String secret = config.get(MANAGEMENT, "secret", "");
        if (!config.getBoolean(MANAGEMENT, "enabled", false) || secret.isEmpty()) {
            return null;
        }
        String address = config.get(MANAGEMENT, "address", "127.0.0.1:25585");
        int colon = address.lastIndexOf(':');
        String host = colon < 0 ? address : address.substring(0, colon).replace("[", "").replace("]", "");
        int port;
        try {
            port = colon < 0 ? 25585 : Integer.parseInt(address.substring(colon + 1));
        } catch (NumberFormatException ex) {
            return null;
        }
        // "every address" is an address to listen on, not one to connect to
        return new PumpkinRpc.Endpoint(host.isEmpty() || host.equals("0.0.0.0") ? "127.0.0.1" : host.equals("::") ? "::1" : host, port, secret);
    }

    public static State state() {
        try {
            if (endpoint(PumpkinToml.read(configFile())) == null) {
                return State.OFF;
            }
        } catch (IOException ex) {
            return State.OFF;
        }
        try {
            call("minecraft:server/status", null);
            return State.CONNECTED;
        } catch (IOException ex) {
            return State.WAITING;
        }
    }

    /**
     * Switches the management interface on in pumpkin.toml: only reachable from this computer and with a new random secret when
     * there is none. A secret and an address the owner chose stay. Works after the next start of the server.
     */
    static void enableManagement(PumpkinToml config) {
        if (config.get(MANAGEMENT, "secret", "").isEmpty()) {
            SecureRandom random = new SecureRandom();
            StringBuilder secret = new StringBuilder();
            for (int i = 0; i < 40; i++) {
                secret.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
            }
            config.set(MANAGEMENT, "secret", secret.toString());
        }
        if (config.get(MANAGEMENT, "address", "").isEmpty()) {
            config.set(MANAGEMENT, "address", "127.0.0.1:25585");
        }
        config.set(MANAGEMENT, "enabled", true);
    }

    public static void connect() throws IOException {
        edit(Pumpkin::enableManagement);
        RPC.retryNow();
    }

    private interface Edit {
        void apply(PumpkinToml config) throws IOException;
    }

    private static synchronized void edit(Edit edit) throws IOException {
        PumpkinToml config = PumpkinToml.read(configFile());
        String before = config.toString();
        edit.apply(config);
        if (!before.equals(config.toString())) {
            config.write(configFile());
        }
    }

    private static Object call(String method, Map<String, Object> params) throws IOException {
        PumpkinRpc.Endpoint endpoint = endpoint(PumpkinToml.read(configFile()));
        if (endpoint == null) {
            throw new IOException("the management interface is off");
        }
        return RPC.call(endpoint, method, params);
    }

    /** Null when it worked, otherwise a sentence for the person who pressed the button. */
    private static String change(String method, Map<String, Object> params) {
        try {
            call(method, params);
            return null;
        } catch (PumpkinRpc.Refused ex) {
            return "Pumpkin refused the change: " + ex.getMessage();
        } catch (IOException ex) {
            return NOT_CONNECTED;
        } finally {
            lists = null;
        }
    }

    public static void close() {
        RPC.close();
    }

    // ------------------------------------------------------------------ bans and whitelist

    private static Lists lists() throws IOException {
        Lists known = lists;
        if (known != null && System.nanoTime() - known.at() < FRESH_NANOS) {
            return known;
        }
        Lists fresh = new Lists(System.nanoTime(), bans(call("minecraft:bans", null)), named(call("minecraft:allowlist", null)),
                Boolean.TRUE.equals(call("minecraft:serversettings/use_allowlist", null)));
        lists = fresh;
        return fresh;
    }

    static List<Ban> bans(Object json) {
        List<Ban> out = new ArrayList<>();
        List<Object> items = McpJson.asArray(json);
        for (Object item : items == null ? List.of() : items) {
            Map<String, Object> ban = McpJson.asObject(item);
            Named player = ban == null ? null : named(McpJson.asObject(ban.get("player")));
            if (player != null) {
                out.add(new Ban(player.id(), player.name(), text(ban.get("reason")), text(ban.get("source")), time(text(ban.get("expires")))));
            }
        }
        return out;
    }

    static List<Named> named(Object json) {
        List<Named> out = new ArrayList<>();
        List<Object> items = McpJson.asArray(json);
        for (Object item : items == null ? List.of() : items) {
            Named player = named(McpJson.asObject(item));
            if (player != null) {
                out.add(player);
            }
        }
        return out;
    }

    private static Named named(Map<String, Object> player) {
        if (player == null) {
            return null;
        }
        try {
            return new Named(UUID.fromString(text(player.get("id"))), text(player.get("name")));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static long time(String text) {
        try {
            return text.isEmpty() ? 0 : java.time.OffsetDateTime.parse(text).toInstant().toEpochMilli();
        } catch (java.time.DateTimeException ex) {
            return 0;
        }
    }

    /** Current bans; empty when Pumpkin cannot be asked. */
    public static List<Ban> bans() {
        try {
            return lists().bans();
        } catch (IOException ex) {
            return List.of();
        }
    }

    /** The players on the whitelist; empty when Pumpkin cannot be asked. */
    public static List<Named> allowed() {
        try {
            return lists().allowed();
        } catch (IOException ex) {
            return List.of();
        }
    }

    public static boolean allowlistOn() {
        try {
            return lists().allowlistOn();
        } catch (IOException ex) {
            return configBoolean("", "white_list", false);
        }
    }

    private static Map<String, Object> player(UUID id, String name) {
        return McpJson.obj("id", id.toString(), "name", name);
    }

    public static String ban(UUID id, String name, String reason, String source, Instant expires) {
        Map<String, Object> ban = McpJson.obj("player", player(id, name), "reason", reason == null ? "" : reason, "source", source == null ? "Dash" : source);
        if (expires != null) {
            ban.put("expires", expires.toString());
        }
        return change("minecraft:bans/add", McpJson.obj("add", List.of(ban)));
    }

    public static String pardon(Ban ban) {
        return change("minecraft:bans/remove", McpJson.obj("remove", List.of(player(ban.id(), ban.name()))));
    }

    public static String allow(UUID id, String name, boolean add) {
        return add ? change("minecraft:allowlist/add", McpJson.obj("add", List.of(player(id, name))))
                : change("minecraft:allowlist/remove", McpJson.obj("remove", List.of(player(id, name))));
    }

    /** Pumpkin forgets the switch when it stops, so it is written to its configuration too. */
    public static String allowlist(boolean on) {
        String problem = change("minecraft:serversettings/use_allowlist/set", McpJson.obj("use", on));
        if (problem != null) {
            return problem;
        }
        return configure(config -> config.set("", "white_list", on));
    }

    public static String operator(UUID id, String name, boolean add) {
        return add ? change("minecraft:operators/add", McpJson.obj("add", List.of(McpJson.obj("player", player(id, name), "permissionLevel", 4))))
                : change("minecraft:operators/remove", McpJson.obj("remove", List.of(player(id, name))));
    }

    // ------------------------------------------------------------------ gamerules, stop, configuration

    /** The gamerules of the server (one set for all worlds). */
    public static List<Rule> rules() throws IOException {
        return rules(call("minecraft:gamerules", null));
    }

    static List<Rule> rules(Object json) {
        List<Rule> out = new ArrayList<>();
        List<Object> items = McpJson.asArray(json);
        for (Object item : items == null ? List.of() : items) {
            Map<String, Object> rule = McpJson.asObject(item);
            if (rule != null && rule.get("key") != null) {
                out.add(new Rule(text(rule.get("key")).replaceFirst("^minecraft:", ""), "integer".equals(rule.get("type")), text(rule.get("value"))));
            }
        }
        return out;
    }

    public static String rule(String key, String value) {
        return change("minecraft:gamerules/update", McpJson.obj("gamerule", McpJson.obj("key", key, "value", value)));
    }

    public static String save() {
        return change("minecraft:server/save", McpJson.obj("flush", true));
    }

    /** The folder of the worlds. */
    static Path worlds() {
        try {
            return configFile().toAbsolutePath().resolveSibling(PumpkinToml.read(configFile()).get("", "default_level_name", "world"));
        } catch (IOException | java.nio.file.InvalidPathException ex) {
            return Path.of("world");
        }
    }

    private static String configure(Edit edit) {
        try {
            edit(edit);
            return null;
        } catch (IOException ex) {
            return "pumpkin.toml could not be written.";
        }
    }

    public static boolean configBoolean(String section, String key, boolean fallback) {
        try {
            return PumpkinToml.read(configFile()).getBoolean(section, key, fallback);
        } catch (IOException ex) {
            return fallback;
        }
    }

    private static int number(String key, int fallback) {
        try {
            return PumpkinToml.read(configFile()).getInt(JAVA, key, fallback);
        } catch (IOException ex) {
            return fallback;
        }
    }

    public static int maxPlayers() {
        return number("max_players", 0);
    }

    public static int viewDistance() {
        return number("view_distance", 10);
    }

    public static int simulationDistance() {
        return number("simulation_distance", 10);
    }

    public static String motd() {
        try {
            return PumpkinToml.read(configFile()).get(JAVA, "motd", "");
        } catch (IOException ex) {
            return "";
        }
    }

    /** Applies after a restart. */
    public static String motd(String text) {
        return configure(config -> both(config, "motd", section -> config.set(section, "motd", text)));
    }

    /** Pumpkin only shows an icon it is told about. */
    public static String icon(String file) {
        return configure(config -> config.set("", "use_favicon", true).set("", "favicon_path", file));
    }

    /** What a backup of Pumpkin needs besides the plugins. */
    public static java.util.List<String> backupRoots() {
        Path base = root();
        Path worlds = worlds().toAbsolutePath().normalize();
        return java.util.List.of("pumpkin.toml", "data", "server-icon.png", worlds.startsWith(base) && !worlds.equals(base) ? base.relativize(worlds).toString() : "world");
    }

    /** Applies after a restart; null leaves a value as it is. */
    public static String distances(Integer view, Integer simulation) {
        return configure(config -> {
            if (view != null) {
                both(config, "view_distance", section -> config.set(section, "view_distance", view));
            }
            if (simulation != null) {
                both(config, "simulation_distance", section -> config.set(section, "simulation_distance", simulation));
            }
        });
    }

    /** Java and Bedrock players have their own copy of these settings; Bedrock's is only changed where it exists. */
    private static void both(PumpkinToml config, String key, java.util.function.Consumer<String> change) {
        change.accept(JAVA);
        if (config.get(BEDROCK, key, null) != null) {
            change.accept(BEDROCK);
        }
    }

    // ------------------------------------------------------------------ names

    /** The id the server gives a player without a Mojang account. */
    public static UUID offlineId(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    /** True when names are not checked with Mojang and no proxy tells the real id either. */
    public static boolean offlineIds() {
        return !configBoolean(JAVA, "online_mode", true) && !configBoolean("networking.proxy", "enabled", false);
    }

    /** True when the file is where Pumpkin reads it. */
    public static boolean hasConfig() {
        return Files.isRegularFile(configFile());
    }
}
