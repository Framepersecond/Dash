package dash.cmd;

/**
 * Who runs a {@code /dash} command. The platform builds it from the sender; the engine never sees a Bukkit or
 * Minecraft type. {@code op} is only the game's operator flag (used for the commands that were operator-only before the
 * panel roles existed); what a player may do with the panel's features is decided by {@link Access}.
 */
public record Actor(String name, String uuid, boolean console, boolean op, String locale) {

    public Actor {
        name = name == null ? "" : name;
        uuid = uuid == null ? "" : uuid;
        locale = locale == null ? "" : locale;
    }

    public static Actor ofConsole() {
        return new Actor("console", "", true, true, "");
    }

    public static Actor player(String name, String uuid, boolean op, String locale) {
        return new Actor(name, uuid, false, op, locale);
    }

    public boolean isPlayer() {
        return !console;
    }
}
