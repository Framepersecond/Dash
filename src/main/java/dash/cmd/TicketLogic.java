package dash.cmd;

import dash.web.StaffPage.TicketDetail;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The rules of the ticket commands that need no server: who owns a ticket, how a ticket number is resolved, how the stored
 * text splits into the player's message and the staff answers. Pure functions over the records of the ticket store.
 */
public final class TicketLogic {
    private TicketLogic() {
    }

    /** What the report command stores as the author of a ticket filed by a player in game. */
    public static final String INGAME_PREFIX = "Ingame: ";

    private static final Pattern FILED = Pattern.compile("\n\nFiled in game by (.+?) \\(([0-9a-fA-F-]{32,36})\\)");

    /** One answer of the conversation: of staff, or of the player ({@code staff} false). */
    public record Reply(String by, String at, String text, boolean staff) {
        public Reply(String by, String at, String text) {
            this(by, at, text, true);
        }
    }

    /**
     * True when the ticket was filed in game by this player. The author line has to match the name; when the ticket also
     * records the UUID of the player who filed it (reports from the in-game link do), the UUID has to match too, so a player
     * who takes over a name that somebody else used before does not see that person's tickets.
     */
    public static boolean ownedBy(TicketDetail ticket, String playerName, String playerUuid) {
        if (ticket == null || playerName == null || playerName.isBlank()) {
            return false;
        }
        if (!ticket.author().equalsIgnoreCase(INGAME_PREFIX + playerName)) {
            return false;
        }
        Matcher filed = FILED.matcher(ticket.body());
        if (filed.find() && playerUuid != null && !playerUuid.isBlank()) {
            return sameUuid(filed.group(2), playerUuid);
        }
        return true;
    }

    static boolean sameUuid(String a, String b) {
        return a.replace("-", "").equalsIgnoreCase(b.replace("-", ""));
    }

    /** The answers (staff and player) in the order they were written. */
    public static List<Reply> replies(String body) {
        List<Reply> out = new ArrayList<>();
        for (dash.web.TicketText.Message m : dash.web.TicketText.messages("", "", body)) {
            if (m.kind() != dash.web.TicketText.Kind.REPORT) {
                out.add(new Reply(m.who(), m.at(), m.text(), m.staff()));
            }
        }
        return out;
    }

    /** The player's own text: no category line, no provenance line, no answers. */
    public static String message(String body) {
        if (body == null) {
            return "";
        }
        int cut = dash.web.TicketText.firstMarker(body);
        String text = cut < 0 ? body : body.substring(0, cut);
        text = FILED.matcher(text).replaceAll("");
        return dash.web.TicketText.withoutCategory(text).trim();
    }

    public static String category(String body) {
        return dash.web.TicketText.category(body);
    }

    /**
     * Finds a ticket by the number the panel shows ("1a2b3c4d", "#1a2b3c4d") or by a longer or shorter prefix of it. A prefix
     * must be at least three characters and name exactly one ticket.
     */
    public static Optional<TicketDetail> resolve(List<TicketDetail> all, String reference) {
        String ref = reference == null ? "" : reference.trim().toLowerCase(Locale.ROOT);
        while (ref.startsWith("#")) {
            ref = ref.substring(1);
        }
        if (ref.length() < 3) {
            return Optional.empty();
        }
        TicketDetail found = null;
        for (TicketDetail t : all) {
            String id = t.id().toLowerCase(Locale.ROOT);
            if (id.equals(ref)) {
                return Optional.of(t);
            }
            if (id.startsWith(ref)) {
                if (found != null) {
                    return Optional.empty();
                }
                found = t;
            }
        }
        return Optional.ofNullable(found);
    }

    /** Tickets that still need the staff: open or being looked at. */
    public static boolean needsStaff(String status) {
        String s = status == null ? "" : status.toLowerCase(Locale.ROOT);
        return s.equals("open") || s.equals("reviewing");
    }

    public static boolean closed(String status) {
        String s = status == null ? "" : status.toLowerCase(Locale.ROOT);
        return s.equals("resolved") || s.equals("dismissed");
    }

    /** The statuses the panel knows, in the order of its status menu. */
    public static final List<String> STATUSES = List.of("open", "reviewing", "waiting_player", "resolved", "dismissed");
}
