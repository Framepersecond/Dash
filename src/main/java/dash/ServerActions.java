package dash;

import dash.pumpkin.Pumpkin;
import dash.pumpkin.PumpkinCommands;
import net.kyori.adventure.text.Component;
import org.bukkit.BanEntry;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Bans, whitelist, console commands, stopping and the server's own settings. Everywhere the plain Bukkit calls, on Pumpkin its
 * management interface, because there Bukkit only reaches a hidden Paper core. Methods that change something return null when it
 * worked and otherwise a sentence for the user; they never claim a success that did not happen.
 */
public final class ServerActions {
    public record Ban(String reason, String source, long created, long expires) {
    }

    private static final String UNKNOWN_NAME = "Mojang does not know a player with this name.";

    private ServerActions() {
    }

    // ------------------------------------------------------------------ bans

    @SuppressWarnings("deprecation")
    public static String ban(String name, String reason, Date expires, String source) {
        if (Pumpkin.active()) {
            UUID id = idOf(name);
            return id == null ? UNKNOWN_NAME : Pumpkin.ban(id, name, reason, source, expires == null ? null : expires.toInstant());
        }
        Bukkit.getBanList(BanList.Type.NAME).addBan(name, reason, expires, source);
        return null;
    }

    @SuppressWarnings("deprecation")
    public static String pardon(String name) {
        if (Pumpkin.active()) {
            Pumpkin.Ban ban = pumpkinBan(name);
            return ban == null ? "That player is not banned." : Pumpkin.pardon(ban);
        }
        Bukkit.getBanList(BanList.Type.NAME).pardon(name);
        return null;
    }

    @SuppressWarnings("deprecation")
    public static boolean isBanned(String name) {
        return Pumpkin.active() ? pumpkinBan(name) != null : Bukkit.getBanList(BanList.Type.NAME).isBanned(name);
    }

    /** The ban of a name, or null. A time of 0 means unknown or never. */
    @SuppressWarnings("deprecation")
    public static Ban banOf(String name) {
        if (Pumpkin.active()) {
            Pumpkin.Ban ban = pumpkinBan(name);
            return ban == null ? null : new Ban(ban.reason(), ban.source(), 0, ban.expires());
        }
        BanEntry<?> e = Bukkit.getBanList(BanList.Type.NAME).getBanEntry(name);
        return e == null ? null : new Ban(e.getReason(), e.getSource(), e.getCreated() == null ? 0 : e.getCreated().getTime(),
                e.getExpiration() == null ? 0 : e.getExpiration().getTime());
    }

    private static Pumpkin.Ban pumpkinBan(String name) {
        for (Pumpkin.Ban ban : Pumpkin.bans()) {
            if (ban.name().equalsIgnoreCase(name) && (ban.expires() == 0 || ban.expires() > System.currentTimeMillis())) {
                return ban;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ whitelist

    public static boolean whitelistOn() {
        return Pumpkin.active() ? Pumpkin.allowlistOn() : Bukkit.hasWhitelist();
    }

    public static String whitelist(boolean on) {
        if (Pumpkin.active()) {
            return Pumpkin.allowlist(on);
        }
        Bukkit.setWhitelist(on);
        return null;
    }

    public static String whitelist(String name, boolean add) {
        if (Pumpkin.active()) {
            for (Pumpkin.Named known : Pumpkin.allowed()) {
                if (known.name().equalsIgnoreCase(name)) {
                    return add ? null : Pumpkin.allow(known.id(), known.name(), false);
                }
            }
            UUID id = idOf(name);
            return id == null ? UNKNOWN_NAME : Pumpkin.allow(id, name, add);
        }
        Bukkit.getOfflinePlayer(name).setWhitelisted(add);
        return null;
    }

    public static List<Pumpkin.Named> whitelisted() {
        if (Pumpkin.active()) {
            return Pumpkin.allowed();
        }
        List<Pumpkin.Named> out = new ArrayList<>();
        for (OfflinePlayer player : Bukkit.getWhitelistedPlayers()) {
            out.add(new Pumpkin.Named(player.getUniqueId(), player.getName()));
        }
        return out;
    }

    /**
     * The id Pumpkin knows a player by, or null when there is none: from the player who is online or was here before, else from
     * Mojang. An invented id would make a ban look right and never match.
     */
    private static UUID idOf(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return online.getUniqueId();
        }
        if (Pumpkin.offlineIds()) {
            return Pumpkin.offlineId(name);
        }
        UUID id = Bukkit.getOfflinePlayer(name).getUniqueId();
        return id.version() == 3 ? null : id;
    }

    // ------------------------------------------------------------------ console and stop

    /** Runs a console command (server thread). On Pumpkin the answer also appears in the console. */
    public static String console(String command) {
        String text = command == null ? "" : command.trim().replaceFirst("^/+", "");
        if (!Pumpkin.active() || PumpkinCommands.kind(text) == PumpkinCommands.Kind.PLUGIN || ofPlugin(text)) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), text);
            return null;
        }
        if (PumpkinCommands.kind(text) == PumpkinCommands.Kind.UNREACHABLE) {
            return tell("This command of the game cannot be sent to Pumpkin from Dash. Type it into the server's own console.");
        }
        String problem = translated(text);
        return problem == null ? null : tell(problem);
    }

    /** A plugin may bring its own command with the name of a game command. */
    private static boolean ofPlugin(String command) {
        String first = command.split("\\s", 2)[0].toLowerCase(Locale.ROOT);
        Command known = Compat.PAPER ? Bukkit.getCommandMap().getCommand(first) : null;
        return known instanceof PluginIdentifiableCommand;
    }

    private static String tell(String text) {
        Bukkit.getConsoleSender().sendMessage(text);
        return text;
    }

    private static String translated(String command) {
        List<String> a = PumpkinCommands.arguments(command);
        String first = a.isEmpty() ? "" : a.get(0).toLowerCase(Locale.ROOT);
        String rest = a.size() < 2 ? "" : String.join(" ", a.subList(1, a.size()));
        switch (dash.security.ConsoleCommandPolicy.rootOf(command)) {
            case "stop" -> {
                return stop();
            }
            case "save-all" -> {
                return done(Pumpkin.save(), "Saved the worlds.");
            }
            case "list" -> {
                List<String> names = Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
                tell(names.size() + "/" + Pumpkin.maxPlayers() + " online" + (names.isEmpty() ? "" : ": " + String.join(", ", names)));
                return null;
            }
            case "say" -> {
                if (a.isEmpty()) {
                    return "Usage: say <message>";
                }
                Compat.broadcast(Component.text("[Server] " + String.join(" ", a)));
                return null;
            }
            case "kick" -> {
                Player target = a.isEmpty() ? null : Bukkit.getPlayerExact(a.get(0));
                if (target == null) {
                    return a.isEmpty() ? "Usage: kick <player> [reason]" : "Player is not online.";
                }
                Compat.kick(target, Component.text(rest.isEmpty() ? "Kicked by an operator" : rest));
                return null;
            }
            case "ban" -> {
                return a.isEmpty() ? "Usage: ban <player> [reason]"
                        : done(ban(a.get(0), rest.isEmpty() ? "Banned by an operator." : rest, null, "Dash"), "Banned " + a.get(0) + ".");
            }
            case "pardon" -> {
                return a.isEmpty() ? "Usage: pardon <player>" : done(pardon(a.get(0)), "Unbanned " + a.get(0) + ".");
            }
            case "banlist" -> {
                List<String> names = Pumpkin.bans().stream().map(Pumpkin.Ban::name).toList();
                tell(Pumpkin.state() != Pumpkin.State.CONNECTED ? Pumpkin.NOT_CONNECTED : names.isEmpty() ? "There are no bans." : "Banned: " + String.join(", ", names));
                return null;
            }
            case "op", "deop" -> {
                boolean add = command.toLowerCase(Locale.ROOT).contains("deop") ? false : true;
                UUID id = a.isEmpty() ? null : idOf(a.get(0));
                return a.isEmpty() ? "Usage: op <player>" : id == null ? UNKNOWN_NAME
                        : done(Pumpkin.operator(id, a.get(0), add), add ? a.get(0) + " is now an operator." : a.get(0) + " is no longer an operator.");
            }
            case "whitelist" -> {
                return switch (first) {
                    case "on" -> done(whitelist(true), "The whitelist is on.");
                    case "off" -> done(whitelist(false), "The whitelist is off.");
                    case "add", "remove" -> a.size() < 2 ? "Usage: whitelist " + first + " <player>"
                            : done(whitelist(a.get(1), first.equals("add")), first.equals("add") ? a.get(1) + " is on the whitelist." : a.get(1) + " is no longer on the whitelist.");
                    case "list" -> done(null, "Whitelist: " + String.join(", ", whitelisted().stream().map(Pumpkin.Named::name).toList()));
                    default -> "Usage: whitelist <on|off|add|remove|list> [player]";
                };
            }
            case "gamerule" -> {
                if (a.isEmpty()) {
                    return "Usage: gamerule <rule> [value]";
                }
                String key = a.get(0).replaceFirst("^minecraft:", "");
                if (a.size() > 1) {
                    return done(Pumpkin.rule(key, a.get(1)), key + " = " + a.get(1));
                }
                try {
                    return Pumpkin.rules().stream().filter(r -> r.key().equals(key)).findFirst().map(r -> done(null, key + " = " + r.value())).orElse("Unknown gamerule.");
                } catch (java.io.IOException ex) {
                    return Pumpkin.NOT_CONNECTED;
                }
            }
            case "difficulty" -> {
                org.bukkit.Difficulty wanted;
                try {
                    wanted = org.bukkit.Difficulty.valueOf(first.toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException ex) {
                    return "Usage: difficulty <peaceful|easy|normal|hard>";
                }
                Worlds.all().forEach(w -> w.setDifficulty(wanted));
                return done(null, "The difficulty is " + first + ".");
            }
            case "time" -> {
                long ticks = a.size() < 2 ? -1 : PumpkinCommands.ticks(a.get(1).toLowerCase(Locale.ROOT));
                World world = Worlds.all().get(0);
                if (first.equals("query")) {
                    return done(null, "The time is " + world.getTime() + ".");
                }
                if (ticks < 0 || !first.equals("set") && !first.equals("add")) {
                    return "Usage: time <set|add> <value>";
                }
                world.setTime((first.equals("add") ? world.getTime() + ticks : ticks) % 24000);
                return done(null, "The time is " + world.getTime() + ".");
            }
            case "weather" -> {
                if (!List.of("clear", "rain", "thunder").contains(first)) {
                    return "Usage: weather <clear|rain|thunder>";
                }
                World world = Worlds.all().get(0);
                world.setStorm(!first.equals("clear"));
                world.setThundering(first.equals("thunder"));
                return done(null, "The weather is " + first + ".");
            }
            case "give", "clear", "gamemode", "tp", "teleport", "tell", "msg", "w", "xp", "experience" -> {
                return players(dash.security.ConsoleCommandPolicy.rootOf(command), a);
            }
            default -> {
                return "Unknown command.";
            }
        }
    }

    /** The game commands about players that modules, kits and staff use most, done through the calls PatchBukkit passes on. */
    private static String players(String name, List<String> a) {
        boolean mode = name.equals("gamemode");
        boolean xp = name.equals("xp") || name.equals("experience");
        if (a.size() < (name.equals("clear") ? 1 : xp ? 3 : 2)) {
            return "Usage: " + switch (name) {
                case "give" -> "give <player> <item> [amount]";
                case "clear" -> "clear <player>";
                case "gamemode" -> "gamemode <survival|creative|adventure|spectator> <player>";
                case "tp", "teleport" -> name + " <player> <player | x y z>";
                case "xp", "experience" -> name + " <add|set> <player> <amount> [points|levels]";
                default -> name + " <player> <message>";
            };
        }
        String who = a.get(mode || xp ? 1 : 0);
        Player single = Bukkit.getPlayerExact(who);
        List<Player> targets = who.equals("@a") ? List.copyOf(Bukkit.getOnlinePlayers()) : single == null ? List.of() : List.of(single);
        if (targets.isEmpty()) {
            return who.startsWith("@") && !who.equals("@a") ? "Dash only knows @a and player names here." : "Player is not online.";
        }
        String all = String.join(" ", a);
        switch (name) {
            case "give" -> {
                String rest = all.substring(who.length()).trim();
                java.util.regex.Matcher count = java.util.regex.Pattern.compile("^(.*\\S)\\s+(\\d{1,4})$").matcher(rest);
                boolean counted = count.matches();
                int amount = counted ? Integer.parseInt(count.group(2)) : 1;
                org.bukkit.inventory.ItemStack item;
                try {
                    item = Bukkit.getItemFactory().createItemStack(counted ? count.group(1) : rest);
                } catch (IllegalArgumentException ex) {
                    return "Unknown item.";
                }
                int most = item.getMaxStackSize() * 36;
                if (amount < 1 || amount > most || item.getType().isAir()) {
                    return "The amount must be between 1 and " + most + ".";
                }
                for (Player p : targets) {
                    for (int left = amount; left > 0; left -= item.getMaxStackSize()) {
                        org.bukkit.inventory.ItemStack part = item.clone();
                        part.setAmount(Math.min(left, item.getMaxStackSize()));
                        p.getInventory().addItem(part).values().forEach(over -> dash.pumpkin.PumpkinItems.rest(p, over));
                    }
                }
                return done(null, "Gave " + amount + " " + item.getType().getKey().getKey() + " to " + who + ".");
            }
            case "clear" -> {
                if (a.size() > 1) {
                    return "Dash can only clear the whole inventory: clear <player>";
                }
                targets.forEach(p -> p.getInventory().clear());
                return done(null, "Cleared the inventory of " + who + ".");
            }
            case "gamemode" -> {
                org.bukkit.GameMode wanted;
                try {
                    wanted = org.bukkit.GameMode.valueOf(a.get(0).toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException ex) {
                    return "Usage: gamemode <survival|creative|adventure|spectator> <player>";
                }
                targets.forEach(p -> p.setGameMode(wanted));
                return done(null, who + " is now in " + a.get(0).toLowerCase(Locale.ROOT) + " mode.");
            }
            case "tp", "teleport" -> {
                long moved;
                if (a.size() == 2) {
                    Player to = Bukkit.getPlayerExact(a.get(1));
                    if (to == null) {
                        return "Player is not online.";
                    }
                    moved = targets.stream().filter(p -> Worlds.teleport(p, to.getLocation())).count();
                } else {
                    double[] at = new double[3];
                    try {
                        for (int i = 0; i < 3; i++) {
                            at[i] = Double.parseDouble(a.get(i + 1));
                        }
                    } catch (RuntimeException ex) {
                        return "Usage: " + name + " <player> <player | x y z>";
                    }
                    if (a.size() != 4 || !(Math.abs(at[0]) < 3e7 && Math.abs(at[1]) < 2e4 && Math.abs(at[2]) < 3e7)) {
                        return "Usage: " + name + " <player> <player | x y z>";
                    }
                    moved = targets.stream().filter(p -> Worlds.teleport(p, new org.bukkit.Location(p.getWorld(), at[0], at[1], at[2], p.getLocation().getYaw(), p.getLocation().getPitch()))).count();
                }
                return moved == 0 ? "Pumpkin cannot move players into another dimension yet." : done(null, "Teleported " + who + ".");
            }
            case "xp", "experience" -> {
                boolean levels = a.size() > 3 && a.get(3).equalsIgnoreCase("levels");
                boolean add = a.get(0).equalsIgnoreCase("add");
                if (!a.get(2).matches("-?\\d{1,7}") || !add && !a.get(0).equalsIgnoreCase("set")) {
                    return "Usage: " + name + " <add|set> <player> <amount> [points|levels]";
                }
                int amount = Integer.parseInt(a.get(2));
                for (Player p : targets) {
                    if (levels) {
                        p.setLevel(Math.max(0, add ? p.getLevel() + amount : amount));
                    } else if (add) {
                        p.giveExp(amount);
                    } else {
                        return "Only levels can be set.";
                    }
                }
                return done(null, "Changed the experience of " + who + ".");
            }
            default -> {
                String text = all.substring(who.length()).trim();
                targets.forEach(p -> Compat.send(p, Component.text("[Server] " + text)));
                return done(null, "Sent to " + who + ".");
            }
        }
    }

    private static String done(String problem, String success) {
        if (problem == null) {
            tell(success);
        }
        return problem;
    }

    public static String stop() {
        if (Pumpkin.active()) {
            dash.pumpkin.PumpkinStop.run(Dash.getInstance());
            return null;
        }
        Bukkit.shutdown();
        return null;
    }

    // ------------------------------------------------------------------ settings

    public static int maxPlayers() {
        int real = Pumpkin.active() ? Pumpkin.maxPlayers() : 0;
        return real > 0 ? real : Bukkit.getMaxPlayers();
    }

    public static int viewDistance() {
        return Pumpkin.active() ? Pumpkin.viewDistance() : Bukkit.getViewDistance();
    }
}
