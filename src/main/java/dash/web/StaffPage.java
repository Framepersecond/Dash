package dash.web;

import dash.Dash;
import dash.security.FilePermissions;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Tickets (player reports, staff notes, report links) in the "Dash M3 Expressive v2" design language. */
public final class StaffPage {

    private static final List<String> STATUSES = List.of("open", "reviewing", "waiting_player", "resolved", "dismissed");
    /** Every ticket category. The first six are the original ones; the rest belong to the redesigned report and support pages. */
    private static final List<String> CATEGORIES = List.of("player", "griefing", "technical", "appeal", "bug", "other",
            "cheating", "chat", "question", "store");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT).withZone(ZoneId.systemDefault());

    private StaffPage() {
    }

    public static String render(String message) {
        return render(message, "");
    }

    public static String render(String message, String rawQuery) {
        Path dataDir = Dash.getInstance().getDataFolder().toPath();
        boolean canDecide = HtmlTemplate.can(dash.community.AppealsModule.WRITE);
        return StaffView.render(message, rawQuery, load(dataDir), HtmlTemplate.currentUiUser(), HtmlTemplate.can("dash.web.players.moderate"),
                canDecide ? dash.community.AppealsModule::facts : id -> null);
    }

    private static String query(String raw, String key) { if (raw == null) return ""; for (String pair : raw.split("&")) { String[] parts = pair.split("=", 2); if (parts.length > 0 && key.equals(parts[0])) try { return parts.length == 2 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : ""; } catch (Exception ignored) { return ""; } } return ""; }
    private static int integer(String raw, int fallback) { try { return Integer.parseInt(raw); } catch (Exception ignored) { return fallback; } }
    private static String url(String value) { return java.net.URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8); }

    private static volatile long badgeAt;
    private static volatile int badgeCount;

    /** The number of tickets nobody has looked at yet (status open), counted at most every few seconds. */
    public static int attentionCount(Path dataDir) {
        long now = System.currentTimeMillis();
        if (now - badgeAt > 4_000L) {
            int n = 0;
            for (Item item : load(dataDir)) {
                if ("ticket".equals(item.type()) && "open".equalsIgnoreCase(item.status())) {
                    n++;
                }
            }
            badgeCount = n;
            badgeAt = now;
        }
        return badgeCount;
    }

    /** The count for the navigation entry "Tickets" (empty for people who cannot work the inbox, or when nothing waits). */
    public static String attentionBadge() {
        try {
            if (!HtmlTemplate.can("dash.web.players.moderate")) {
                return "";
            }
            int count = attentionCount(Dash.getInstance().getDataFolder().toPath());
            if (count <= 0) {
                return "";
            }
            return "<span class=\"m3-ap-badge\" role=\"img\" aria-label=\"" + (count == 1 ? "1 ticket is waiting" : count + " tickets are waiting") + "\">" + (count > 9 ? "9+" : Integer.toString(count)) + "</span>";
        } catch (RuntimeException ex) {
            return "";
        }
    }

    /** A ticket with its full text, for the in-game commands (the panel shows the same fields). */
    public record TicketDetail(String id, String status, String priority, String author, String title, String body, String target,
            long createdAt) {
    }

    /** Every ticket (not the staff notes), newest first. */
    public static synchronized List<TicketDetail> tickets(Path dataDir) {
        List<TicketDetail> out = new ArrayList<>();
        if (dataDir == null) {
            return out;
        }
        for (Item item : load(dataDir)) {
            if ("ticket".equals(item.type())) {
                out.add(new TicketDetail(item.id(), item.status(), item.priority(), item.author(), item.title(), item.body(),
                        item.target(), item.createdAt()));
            }
        }
        return out;
    }

    /** A ticket or note as the API and MCP tools show it: no full body, only a short excerpt. */
    public record TicketSummary(String id, String type, String status, String priority, String author, String title,
            String target, long createdAt, String excerpt) {
    }

    /** Newest first; {@code status} empty = all statuses. */
    public static synchronized List<TicketSummary> summaries(Path dataDir, String status, int limit) {
        List<TicketSummary> out = new ArrayList<>();
        if (dataDir == null) {
            return out;
        }
        for (Item item : load(dataDir)) {
            if (out.size() >= Math.max(1, limit)) {
                break;
            }
            if (status != null && !status.isBlank() && !status.equalsIgnoreCase(item.status())) {
                continue;
            }
            String flat = item.body().replaceAll("\\s+", " ").trim();
            out.add(new TicketSummary(item.id(), item.type(), item.status(), item.priority(), item.author(), item.title(),
                    item.target(), item.createdAt(), flat.length() > 200 ? flat.substring(0, 200) + "..." : flat));
        }
        return out;
    }

    public static synchronized String create(Path dataDir, String type, String title, String body, String priority, String target, String author) {
        if (title == null || title.isBlank() || body == null || body.isBlank()) {
            return "Title and details are required.";
        }
        if (dataDir == null) {
            return "The storage path is unavailable.";
        }
        if (title.length() > 160) {
            return "The title is too long (limit 160 characters).";
        }
        if (body.length() > 8000) {
            return "The details are too long (limit 8000 characters).";
        }
        if (target != null && target.length() > 64) {
            return "The player name is too long (limit 64 characters).";
        }
        String safeType = "note".equalsIgnoreCase(type) ? "note" : "ticket";
        String safePriority = switch (priority == null ? "" : priority.toLowerCase()) {
            case "low", "high", "urgent" -> priority.toLowerCase();
            default -> "normal";
        };
        Item item = new Item(UUID.randomUUID().toString(), safeType, "open", safePriority,
                author == null || author.isBlank() ? "web" : author.trim(), title.trim().replaceAll("[\\r\\n]+", " "), TicketText.neutral(body.trim()), target == null ? "" : target.trim(), Instant.now().toEpochMilli());
        List<Item> items = load(dataDir);
        items.add(0, item);
        return save(dataDir, items) ? "Staff item created." : "Staff item could not be saved.";
    }

    public static synchronized String createDetailed(Path dataDir, String title, String body, String priority,
            String target, String author, String category) {
        // The category line is added in front of the text, so check the text itself first: it must not be blank, and it
        // has to leave room for that line within the stored limit.
        if (body == null || body.isBlank()) {
            return "Title and details are required.";
        }
        if (body.length() > 7_900) {
            return "The details are too long (limit 7900 characters).";
        }
        String categorizedBody = "Category: " + safeCategory(category) + "\n\n" + body;
        return create(dataDir, "ticket", title, categorizedBody, priority, target, author);
    }

    /**
     * Like {@link #createDetailed} for the public report page: returns the id of the new ticket (the first 8 characters are the
     * number staff and the reporter see) or a text starting with "ERR:" that says what is wrong.
     */
    public static synchronized String createDetailedId(Path dataDir, String title, String body, String priority,
            String target, String author, String category) {
        String result = createDetailed(dataDir, title, body, priority, target, author, category);
        if (!result.toLowerCase().contains("created")) {
            return "ERR:" + result;
        }
        List<Item> items = load(dataDir);
        return items.isEmpty() ? "ERR:The report could not be read back." : items.get(0).id();
    }

    /** Creates a ticket for the public support form and returns its id; on a problem the text starts with "ERR:". */
    public static synchronized String createForPublic(Path dataDir, String title, String body, String author, String category) {
        if (dataDir == null) return "ERR:The storage path is unavailable.";
        if (title == null || title.isBlank() || title.length() > 160) return "ERR:The title must be 1-160 characters.";
        if (body == null || body.isBlank() || body.length() > 7_900) return "ERR:The message is too long.";
        List<Item> items = load(dataDir);
        if (items.size() >= 1_990) return "ERR:The inbox is full. Please try again later.";
        Item item = new Item(UUID.randomUUID().toString(), "ticket", "open", "normal",
                author == null || author.isBlank() ? "Public" : author.trim(), title.trim(),
                "Category: " + safeCategory(category) + "\n\n" + TicketText.neutral(body.trim()), "", Instant.now().toEpochMilli());
        items.add(0, item);
        return save(dataDir, items) ? item.id() : "ERR:The ticket could not be saved.";
    }

    /**
     * What the owner of a public ticket may see: the status, the conversation and the staff replies (never staff names or notes).
     * {@code lastAt} is the time of the newest message, {@code canAnswer} says whether the owner may still write.
     */
    public record PublicView(String status, String title, long createdAt, List<String> replies, List<PublicMessage> messages, long lastAt, String category, String report) {
        public PublicView(String status, String title, long createdAt, List<String> replies) {
            this(status, title, createdAt, replies, List.of(), createdAt, "other", "");
        }
    }

    /** One line of the conversation as the owner sees it. */
    public record PublicMessage(boolean staff, String text, long at) {
    }

    /** How long after the last message a resolved ticket still takes an answer of the player. */
    public static final long REOPEN_WINDOW_MS = 14L * 24 * 60 * 60 * 1000;
    /** Longest answer of a player. */
    public static final int MAX_PLAYER_REPLY = 1500;

    public static boolean playerMayAnswer(String status, long lastAt, long now) {
        String s = status == null ? "" : status.toLowerCase(java.util.Locale.ROOT);
        if (s.equals("dismissed")) {
            return false;
        }
        return !s.equals("resolved") || now - lastAt <= REOPEN_WINDOW_MS;
    }

    private static long stamp(String instant, long fallback) {
        try {
            return Instant.parse(instant).toEpochMilli();
        } catch (Exception ex) {
            return fallback;
        }
    }

    public static synchronized PublicView publicView(Path dataDir, String id) {
        if (dataDir == null || id == null) return null;
        for (Item item : load(dataDir)) {
            if (item.id().equals(id) && "ticket".equals(item.type())) {
                List<String> replies = new ArrayList<>();
                List<PublicMessage> messages = new ArrayList<>();
                long last = item.createdAt();
                for (TicketText.Message m : TicketText.messages(item.author(), "", item.body())) {
                    if (m.kind() == TicketText.Kind.REPORT) {
                        continue;
                    }
                    long at = stamp(m.at(), item.createdAt());
                    last = Math.max(last, at);
                    messages.add(new PublicMessage(m.staff(), m.text(), at));
                    if (m.staff()) {
                        replies.add(m.text());
                    }
                }
                String report = TicketText.messages(item.author(), "", item.body()).get(0).text()
                        .replaceAll("\\n\\nFiled in game by [^\\n]*", "").trim();
                return new PublicView(item.status(), item.title(), item.createdAt(), replies, messages, last,
                        TicketText.category(item.body()).isEmpty() ? "other" : TicketText.category(item.body()), report);
            }
        }
        return null;
    }

    /**
     * An answer of the player to their own ticket (public status page, report link, in game). The text is made harmless first.
     * The ticket goes back to "open" so staff see it again. Returns "" on success, otherwise a text that says why not.
     */
    public static synchronized String appendPlayerReply(Path dataDir, String id, String name, String text, long now) {
        String clean = TicketText.neutral(text == null ? "" : text.replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "").trim());
        if (dataDir == null || id == null || id.isBlank()) return "Ticket not found.";
        if (clean.length() < 2) return "Please write a message.";
        if (clean.length() > MAX_PLAYER_REPLY) return "The message is too long (limit " + MAX_PLAYER_REPLY + " characters).";
        List<Item> items = load(dataDir);
        boolean changed = false;
        String refused = "Ticket not found.";
        List<Item> updated = new ArrayList<>(items.size());
        for (Item item : items) {
            if (item.id().equals(id) && "ticket".equals(item.type())) {
                PublicView view = publicView(dataDir, id);
                if (view != null && !playerMayAnswer(item.status(), view.lastAt(), now)) {
                    refused = "dismissed".equalsIgnoreCase(item.status()) ? "This ticket was closed. Please open a new ticket." : "This ticket was resolved a while ago. Please open a new ticket.";
                    updated.add(item);
                    continue;
                }
                if (item.body().length() + clean.length() > 20_000) {
                    refused = "This conversation is full. Please open a new ticket.";
                    updated.add(item);
                    continue;
                }
                updated.add(new Item(item.id(), item.type(), "open", item.priority(), item.author(), item.title(),
                        item.body() + TicketText.playerMark(name == null || name.isBlank() ? item.author().replaceFirst("^[^:]*: ?", "") : name, Instant.ofEpochMilli(now)) + clean, item.target(), item.createdAt()));
                changed = true;
            } else updated.add(item);
        }
        if (!changed) return refused;
        return save(dataDir, updated) ? "" : "The message could not be saved.";
    }

    /** Staff change the category of a ticket; the stored text keeps everything else. */
    public static synchronized String setCategory(Path dataDir, String id, String category) {
        String key = safeCategory(category);
        List<Item> items = load(dataDir);
        boolean changed = false;
        List<Item> updated = new ArrayList<>(items.size());
        for (Item item : items) {
            if (item.id().equals(id) && "ticket".equals(item.type())) {
                updated.add(new Item(item.id(), item.type(), item.status(), item.priority(), item.author(), item.title(),
                        TicketText.withCategory(item.body(), key), item.target(), item.createdAt()));
                changed = true;
            } else updated.add(item);
        }
        return !changed ? "Ticket not found." : save(dataDir, updated) ? "Category changed." : "The category could not be saved.";
    }

    /** Tickets of the public form that are not resolved or dismissed yet. */
    public static synchronized int openPublicCount(Path dataDir) {
        int n = 0;
        for (Item item : load(dataDir)) {
            if ("ticket".equals(item.type()) && item.author().startsWith("Public:")
                    && !"resolved".equalsIgnoreCase(item.status()) && !"dismissed".equalsIgnoreCase(item.status())) n++;
        }
        return n;
    }

    public static String safeCategory(String category) {
        String value = category == null ? "" : category.trim().toLowerCase();
        return CATEGORIES.contains(value) ? value : "other";
    }

    /** The category as a person reads it ("Chat abuse"); the stored value stays the short key. */
    public static String categoryLabel(String category) {
        return switch (safeCategory(category)) {
            case "player" -> "Player";
            case "griefing" -> "Griefing";
            case "technical" -> "Technical";
            case "appeal" -> "Appeal";
            case "bug" -> "Bug";
            case "cheating" -> "Cheating";
            case "chat" -> "Chat abuse";
            case "question" -> "Question";
            case "store" -> "Store";
            default -> "Other";
        };
    }

    /** Every category key in the order the forms offer them. */
    public static List<String> categories() {
        return CATEGORIES;
    }

    /** The Material Symbols icon of a category chip. */
    public static String categoryIcon(String category) {
        return switch (safeCategory(category)) {
            case "player" -> "person_alert";
            case "griefing" -> "local_fire_department";
            case "technical" -> "build";
            case "appeal" -> "gavel";
            case "bug" -> "bug_report";
            case "cheating" -> "security";
            case "chat" -> "comments_disabled";
            case "question" -> "help";
            case "store" -> "shopping_bag";
            default -> "label";
        };
    }

    /** The colour role of a category chip (a tone name of the community kit). */
    public static String categoryTone(String category) {
        return switch (safeCategory(category)) {
            case "player", "bug" -> "warn";
            case "griefing", "cheating" -> "err";
            case "technical", "store" -> "secondary";
            case "appeal" -> "tertiary";
            case "chat", "question" -> "primary";
            default -> "glass";
        };
    }

    static String categoryOptions(String selected) {
        StringBuilder out = new StringBuilder();
        for (String category : CATEGORIES) {
            out.append("<option value='").append(category).append("'")
                    .append(category.equalsIgnoreCase(selected == null ? "" : selected) ? " selected" : "")
                    .append(">").append(categoryLabel(category)).append("</option>");
        }
        return out.toString();
    }

    static String reportLinksView(String rawQuery) {
        String token = query(rawQuery, "report_token");
        String generated = token.isBlank() ? ""
                : "<div style=\"background:var(--okc);color:var(--onokc);border-radius:24px;padding:16px;display:flex;flex-direction:column;gap:10px\"><div style=\"display:flex;align-items:center;gap:8px;font-weight:700\"><span class=\"material-symbols-rounded\">task_alt</span>One-time link created</div>"
                + "<div style=\"display:flex;gap:8px;align-items:center\"><input id=\"report-link-output\" readonly value=\"" + M3.esc(dash.community.SupportModule.reportUrlBase()) + "?token=" + M3.esc(token) + "\" style=\"flex:1;min-width:0;height:44px;border-radius:22px;border:0;background:var(--bg);color:var(--on);padding:0 16px;font:13px 'JetBrains Mono',monospace;outline:none;box-shadow:none\">"
                + M3.button("filled", "content_copy", "Copy", "type=\"button\" id=\"report-link-copy\"") + "</div>"
                + "<script>(function(){var o=document.getElementById('report-link-output');if(o.value.charAt(0)==='/')o.value=location.origin+(window.dashBasePath||'')+o.value;history.replaceState(null,'',(window.dashBasePath||'')+'/staff?view=links');document.getElementById('report-link-copy').addEventListener('click',function(){navigator.clipboard.writeText(o.value).then(function(){m3.toast('Link copied');});});})();</script></div>";
        String safeguards = "<div style=\"display:flex;flex-direction:column;gap:4px\">"
                + M3.row("looks_one", "Single successful submission", "The page closes after the first report.", null, M3.stackRadius(0, 5))
                + M3.row("key", "Hashed token storage", "Only a hash of the secret is kept on disk.", null, M3.stackRadius(1, 5))
                + M3.row("timer", "Automatic expiry", "Links stop working after the chosen lifetime.", null, M3.stackRadius(2, 5))
                + M3.row("data_usage", "8 KB report limit", "Oversized submissions are rejected.", null, M3.stackRadius(3, 5))
                + M3.row("smart_toy", "Bot trap, no dashboard access", "Reporters never see the panel.", null, M3.stackRadius(4, 5))
                + "</div>";
        return "<div class=\"cm-grid\"><div class=\"cm-col\">"
                + dash.community.AdmKit.card("add_link", "Create a one-time report page", "The secret link expires automatically and closes after its first successful submission.",
                generated
                        + "<form action=\"/action\" method=\"post\" style=\"display:flex;flex-direction:column;gap:16px;margin:4px 0 0\">" + M3.hidden("action", "staff_report_link_create")
                        + M3.field("Pre-linked player", "<input name=\"target_player\" maxlength=\"64\" placeholder=\"Optional\" autocomplete=\"off\">", "var(--scl)")
                        + "<div style=\"display:grid;grid-template-columns:1fr 1fr;gap:8px\">"
                        + M3.field("Default category", "<select name=\"category\">" + categoryOptions("player") + "</select>", "var(--scl)")
                        + M3.field("Expires after", "<select name=\"lifetime_minutes\"><option value=\"30\">30 minutes</option><option value=\"120\">2 hours</option><option value=\"1440\" selected>24 hours</option><option value=\"10080\">7 days</option></select>", "var(--scl)")
                        + "</div><div style=\"display:flex;justify-content:flex-end\">" + M3.button("filled", "link", "Create private link", null) + "</div></form>")
                + "</div><div class=\"cm-col\">"
                + dash.community.AdmKit.card("verified_user", "Built-in safeguards", "What protects a report link.", safeguards)
                + dash.community.AdmKit.card("link_off", "Open links", "Links that did not receive a report yet.", openLinksList())
                + "</div></div>";
    }

    /** Open report links with a revoke button; the secret itself is never shown, only the link id. */
    private static String openLinksList() {
        List<PublicReportLinks.ActiveLink> links = PublicReportLinks.listActive(Dash.getInstance().getDataFolder().toPath());
        if (links.isEmpty()) {
            return "<div style=\"font-size:13px;color:var(--onv)\">No open report links.</div>";
        }
        StringBuilder out = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
        for (PublicReportLinks.ActiveLink link : links) {
            out.append("<form action=\"/action\" method=\"post\" style=\"display:flex;align-items:center;gap:10px;margin:0;flex-wrap:wrap\">")
                    .append(M3.hidden("action", "staff_report_link_revoke")).append(M3.hidden("link_id", link.id()))
                    .append("<span style=\"flex:1;min-width:0;font-size:13px\">").append(M3.esc(link.createdBy())).append(" · ")
                    .append(M3.esc(link.category())).append(link.target().isBlank() ? "" : " · " + M3.esc(link.target()))
                    .append(" · expires ").append(TIME.format(Instant.ofEpochMilli(link.expiresAt()))).append("</span>")
                    .append(M3.button("tonal", "link_off", "Revoke", null)).append("</form>");
        }
        return out.append("</div>").toString();
    }
    public static synchronized String updateStatus(Path dataDir, String id, String status) {
        String safeStatus = status == null ? "" : status.toLowerCase();
        if (!List.of("open", "reviewing", "waiting_player", "resolved", "dismissed").contains(safeStatus)) {
            return "Invalid staff status.";
        }
        List<Item> items = load(dataDir);
        boolean changed = false;
        List<Item> updated = new ArrayList<>();
        for (Item item : items) {
            if (item.id().equals(id)) {
                updated.add(new Item(item.id(), item.type(), safeStatus, item.priority(), item.author(), item.title(), item.body(), item.target(), item.createdAt()));
                changed = true;
            } else {
                updated.add(item);
            }
        }
        return !changed ? "Staff item not found."
                : save(dataDir, updated) ? "Staff status updated." : "Staff status could not be saved.";
    }

    public static synchronized String delete(Path dataDir, String id) {
        if (id == null || id.isBlank()) return "Staff item not found.";
        List<Item> items = load(dataDir);
        boolean removed = items.removeIf(item -> item.id().equals(id));
        return !removed ? "Staff item not found."
                : save(dataDir, items) ? "Staff item deleted." : "Staff item could not be deleted.";
    }

    public static synchronized String appendReply(Path dataDir, String id, String actor, String reply) {
        return appendReply(dataDir, id, actor, reply, null);
    }

    /**
     * Adds a staff answer. {@code status} is what the staff member chose for the time after sending; without one (or with an unknown one)
     * the ticket goes to "waiting_player", which is what the answer usually means.
     */
    public static synchronized String appendReply(Path dataDir, String id, String actor, String reply, String status) {
        String safeReply = reply == null ? "" : reply.trim();
        if (id == null || id.isBlank() || safeReply.isBlank() || safeReply.length() > 2000) return "A reply is required.";
        String after = status == null ? "" : status.trim().toLowerCase(java.util.Locale.ROOT);
        if (!STATUSES.contains(after)) {
            after = "waiting_player";
        }
        List<Item> items = load(dataDir);
        boolean changed = false;
        List<Item> updated = new ArrayList<>(items.size());
        for (Item item : items) {
            if (item.id().equals(id) && "ticket".equals(item.type())) {
                String addition = TicketText.staffMark(actor, Instant.now()) + TicketText.neutral(safeReply);
                updated.add(new Item(item.id(), item.type(), after, item.priority(), item.author(),
                        item.title(), item.body() + addition, item.target(), item.createdAt()));
                changed = true;
            } else updated.add(item);
        }
        return !changed ? "Ticket not found." : save(dataDir, updated) ? "Reply added." : "Reply could not be saved.";
    }

    static List<Item> load(Path dataDir) {
        List<Item> items = new ArrayList<>();
        try {
            Path file = dataDir.resolve("staff-workflow.txt");
            if (!Files.exists(file)) {
                return items;
            }
            if (!Files.isRegularFile(file) || Files.isSymbolicLink(file) || Files.size(file) > 8L * 1024L * 1024L) {
                return items;
            }
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (items.size() >= 2000) break;
                try {
                    String[] p = line.split("\\|", -1);
                    if (p.length >= 9) {
                        // Authors are stored encoded ("~" prefix): a "|" in a name must not split the record. Older
                        // files hold the plain name.
                        String author = p[4].startsWith("~") ? dec(p[4].substring(1)) : p[4];
                        items.add(new Item(p[0], p[1], p[2], p[3], author, dec(p[5]), dec(p[6]), dec(p[7]), Long.parseLong(p[8])));
                    }
                } catch (Exception ignoredLine) {
                }
            }
        } catch (Exception ignored) {
        }
        return items;
    }

    private static boolean save(Path dataDir, List<Item> items) {
        Path temp = null;
        try {
            Files.createDirectories(dataDir);
            Path file = dataDir.resolve("staff-workflow.txt");
            temp = dataDir.resolve("staff-workflow.txt.tmp");
            List<String> lines = new ArrayList<>();
            for (Item item : items) {
                if (lines.size() >= 2000) break;
                lines.add(String.join("|", item.id(), item.type(), item.status(), item.priority(), "~" + enc(item.author()),
                        enc(item.title()), enc(item.body()), enc(item.target()), String.valueOf(item.createdAt())));
            }
            Files.write(temp, lines, StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            FilePermissions.ownerReadWrite(file);
            return true;
        } catch (Exception ignored) {
            if (temp != null) {
                try { Files.deleteIfExists(temp); } catch (Exception ignoredDelete) { }
            }
            return false;
        }
    }

    private static String enc(String value) {
        return Base64.getUrlEncoder().encodeToString((value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
    }

    private static String dec(String value) {
        return new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
    }

    private static String escape(String text) {
        return text == null ? "" : text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    record Item(String id, String type, String status, String priority, String author, String title, String body, String target, long createdAt) {
    }
}
