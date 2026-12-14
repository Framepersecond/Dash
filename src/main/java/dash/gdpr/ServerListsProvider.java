package dash.gdpr;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The server's own lists that name a player: the ban list and the whitelist. They are not just data about a person, they are
 * what keeps a banned player out and a whitelisted player in, so an erasure keeps them (with the reason shown) unless the
 * administrator explicitly ticks "also remove ban list and whitelist entries". Platform free; the server access is injected.
 */
public final class ServerListsProvider implements GdprProvider {
    public record Entry(String list, String name, String uuid, String reason, String source, long created, long expires) {
    }

    public interface Access {
        List<Entry> entries(Subject subject);

        /** Removes the ban and whitelist entries of the person; returns how many were removed. */
        long remove(Subject subject);
    }

    private final Access access;

    public ServerListsProvider(Access access) {
        this.access = access;
    }

    @Override
    public String id() {
        return "server-lists";
    }

    @Override
    public String title() {
        return "Ban list and whitelist";
    }

    @Override
    public String description() {
        return "Entries of the server's ban list and whitelist for this player.";
    }

    @Override
    public int order() {
        return 70;
    }

    @Override
    public List<RetentionInfo> retention() {
        return List.of(RetentionInfo.fixed("Ban list and whitelist", "Kept until the ban expires or is lifted, or the player is removed from the whitelist."));
    }

    @Override
    public Map<String, Long> count(Subject subject) {
        Map<String, Long> out = new LinkedHashMap<>();
        long bans = 0;
        long white = 0;
        for (Entry e : access.entries(subject)) {
            if ("ban".equals(e.list())) {
                bans++;
            } else {
                white++;
            }
        }
        out.put("bans", bans);
        out.put("whitelist", white);
        return out;
    }

    @Override
    public List<Map<String, Object>> export(Subject subject, Context ctx) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Entry e : access.entries(subject)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("table", e.list());
            m.put("name", e.name());
            m.put("uuid", e.uuid());
            if ("ban".equals(e.list())) {
                m.put("reason", e.reason());
                m.put("source", e.source());
                m.put("created", e.created());
                m.put("expires", e.expires());
            }
            rows.add(m);
        }
        return rows;
    }

    private long number(Subject subject, String list) {
        long n = 0;
        for (Entry e : access.entries(subject)) {
            if (list.equals(e.list())) {
                n++;
            }
        }
        return n;
    }

    @Override
    public List<Step> plan(Subject subject, Context ctx) {
        long bans = number(subject, "ban");
        long white = number(subject, "whitelist");
        if (ctx.removeServerLists()) {
            return List.of(new Step("bans", Mode.DELETE, bans, bans > 0 ? "The ban is lifted." : ""), new Step("whitelist", Mode.DELETE, white, ""));
        }
        return List.of(new Step("bans", Mode.KEEP, bans, bans > 0 ? "Kept: an active ban protects the server (legitimate interest). Tick the option to remove it as well." : ""),
                new Step("whitelist", Mode.KEEP, white, white > 0 ? "Kept: removing it would lock the player out. Tick the option to remove it as well." : ""));
    }

    @Override
    public List<Step> erase(Subject subject, Context ctx) {
        if (!ctx.removeServerLists()) {
            return plan(subject, ctx);
        }
        long bans = number(subject, "ban");
        long white = number(subject, "whitelist");
        access.remove(subject);
        return List.of(new Step("bans", Mode.DELETE, bans, bans > 0 ? "The ban is lifted." : ""), new Step("whitelist", Mode.DELETE, white, ""));
    }
}
