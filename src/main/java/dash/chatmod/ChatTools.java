package dash.chatmod;

import dash.mcp.McpJson;
import dash.mcp.McpResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The two read-only MCP tools of chat moderation. They show moderation data (player names, offending messages): treat it as personal data. */
public final class ChatTools {
    private ChatTools() {
    }

    private static long number(Object value, long fallback, long min, long max) {
        if (value instanceof Number n) {
            return Math.max(min, Math.min(max, n.longValue()));
        }
        return fallback;
    }

    private static String text(Object value, int max) {
        if (!(value instanceof String s) || s.isBlank()) {
            return null;
        }
        String t = s.strip().replaceAll("\\p{Cntrl}", " ");
        return t.length() > max ? t.substring(0, max) : t;
    }

    /** {@code chat_suspicious_players}: players with a score of at least {@code min_score}, highest first. */
    public static McpResult suspiciousPlayers(Map<String, Object> args) {
        ChatModerationModule m = ChatModerationModule.current();
        if (m == null || m.store() == null) {
            return McpResult.error("Chat moderation is not running on this server.");
        }
        int min = (int) number(args.get("min_score"), 1, 0, 100);
        int limit = (int) number(args.get("limit"), 25, 1, 100);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", m.config().enabled());
        out.put("windowDays", 7L);
        out.put("players", m.suspicious(min, limit, text(args.get("search"), 40)));
        return McpResult.okJson(out);
    }

    /** {@code chat_recent_hits}: the newest entries of the log, optionally of one category or one player. */
    public static McpResult recentHits(Map<String, Object> args) {
        ChatModerationModule m = ChatModerationModule.current();
        if (m == null || m.store() == null) {
            return McpResult.error("Chat moderation is not running on this server.");
        }
        int limit = (int) number(args.get("limit"), 25, 1, 100);
        String category = text(args.get("category"), 12);
        if (category != null) {
            category = category.toUpperCase(Locale.ROOT);
            try {
                ChatEngine.Category.valueOf(category);
            } catch (IllegalArgumentException ex) {
                return McpResult.error("Unknown category. Use one of " + java.util.Arrays.toString(ChatEngine.Category.values()) + ".");
            }
        }
        String player = text(args.get("player"), 40);
        List<ChatStore.HitRow> rows = m.store().recent(limit, category, player, 0);
        List<Object> list = new ArrayList<>();
        for (ChatStore.HitRow row : rows) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("time", row.time());
            e.put("player", row.name());
            e.put("category", row.category());
            e.put("rule", row.rule());
            e.put("action", row.action());
            e.put("message", row.text());
            list.add(e);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", m.config().enabled());
        out.put("hits", list);
        return McpResult.okJson(McpJson.obj("enabled", m.config().enabled(), "hits", list));
    }
}
