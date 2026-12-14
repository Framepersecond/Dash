package dash.chatmod;

import java.util.List;
import java.util.UUID;

/**
 * What chat moderation needs from the server and cannot do platform free: talking to players and the two staff actions that
 * change a player's standing on the server. The chat event itself is the platform's business: it builds a
 * {@link ChatEngine.Msg}, calls {@link Hooks#check} and acts on the verdict. Platform free.
 */
public interface ChatPlatform {

    /** Tells an online player a line (a warning, why a message was blocked). Must be safe to call from any thread. */
    void tell(String playerName, String line);

    /** Disconnects an online player with a message. Returns false when the player is not online. Runs on the server thread internally. */
    boolean kick(String playerName, String message);

    /** Adds a name ban (and disconnects the player). */
    boolean ban(String playerName, String reason, String by);

    /** Names of the online players (for the "online" chip on the pages); may be empty. */
    List<String> onlineNames();

    /** The uuid of an online player or of a player the server knows by name (profile cache), or null. */
    UUID uuidOf(String playerName);

    final class Holder {
        private static volatile ChatPlatform current;

        private Holder() {
        }

        public static void install(ChatPlatform platform) {
            current = platform;
        }

        public static void uninstall(ChatPlatform platform) {
            if (current == platform) {
                current = null;
            }
        }

        public static ChatPlatform current() {
            return current;
        }
    }

    /**
     * The entry points the platform's listeners call. Everything is a no-op until the module runs and has been switched on,
     * so the listener can stay registered all the time.
     */
    final class Hooks {
        private static volatile ChatModerationModule module;

        private Hooks() {
        }

        static void install(ChatModerationModule m) {
            module = m;
        }

        static void uninstall(ChatModerationModule m) {
            if (module == m) {
                module = null;
            }
        }

        public static boolean active() {
            ChatModerationModule m = module;
            return m != null && m.config().enabled();
        }

        /** Judges a chat message. The platform sets {@code exempt} from its permission check. */
        public static ChatEngine.Verdict check(ChatEngine.Msg msg) {
            ChatModerationModule m = module;
            if (m == null) {
                return new ChatEngine.Verdict(true, msg.text(), List.of(), "", null, false);
            }
            return m.check(msg);
        }

        /** A join, for the rapid-join count. */
        public static void joined(UUID uuid, String name, String ip) {
            ChatModerationModule m = module;
            if (m != null) {
                m.joined(uuid, name, ip);
            }
        }

        /**
         * The chat text of a command line ("/msg Steve hi" -> "hi") when command filtering is on and the command carries chat
         * text, else null.
         */
        public static String commandText(String commandLine) {
            ChatModerationModule m = module;
            return m == null ? null : m.commandText(commandLine);
        }

        /** Whether operators are exempt (setting). */
        public static boolean opsBypass() {
            ChatModerationModule m = module;
            return m == null || m.config().bool("ops-bypass");
        }

        public static boolean filterCommands() {
            ChatModerationModule m = module;
            return m != null && m.config().enabled() && m.config().bool("commands.filter");
        }
    }
}
