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
    private static final List<String> CATEGORIES = List.of("player", "griefing", "technical", "appeal", "bug", "other");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT).withZone(ZoneId.systemDefault());

    private StaffPage() {
    }

    public static String render(String message) {
        return render(message, "");
    }

    public static String render(String message, String rawQuery) {
        Path dataDir = Dash.getInstance().getDataFolder().toPath();
        List<Item> items = load(dataDir);
        boolean canModerate = HtmlTemplate.can("dash.web.players.moderate");
        if (!canModerate) {
            String viewer = HtmlTemplate.currentUiUser();
            items = items.stream()
                    .filter(item -> viewer != null && !viewer.isBlank() && viewer.equalsIgnoreCase(item.author()))
                    .toList();
        }
        String viewer = HtmlTemplate.currentUiUser();
        String view = query(rawQuery, "view");
        if (view.isBlank()) view = canModerate ? "inbox" : "mine";
        if (!List.of("inbox", "mine", "new", "notes", "links").contains(view)
                || (!canModerate && ("inbox".equals(view) || "notes".equals(view) || "links".equals(view)))) view = "mine";
        final String selectedView = view;
        String statusFilter = query(rawQuery, "status");
        String rawSearch = query(rawQuery, "q");
        String search = rawSearch.toLowerCase(Locale.ROOT);
        List<Item> visible = items.stream()
                .filter(item -> switch (selectedView) {
                    case "mine" -> viewer != null && viewer.equalsIgnoreCase(item.author()) && "ticket".equals(item.type());
                    case "notes" -> canModerate && "note".equals(item.type());
                    default -> "ticket".equals(item.type());
                })
                .filter(item -> statusFilter.isBlank() || statusFilter.equalsIgnoreCase(item.status()))
                .filter(item -> search.isBlank() || (item.title() + " " + item.target() + " " + item.author()).toLowerCase(Locale.ROOT).contains(search))
                .toList();
        int page = Math.max(1, integer(query(rawQuery, "page"), 1));
        int pageSize = 15;
        int pages = Math.max(1, (visible.size() + pageSize - 1) / pageSize);
        page = Math.min(page, pages);
        List<Item> pageItems = visible.subList(Math.min(visible.size(), (page - 1) * pageSize), Math.min(visible.size(), page * pageSize));
        long open = items.stream().filter(item -> "ticket".equals(item.type()) && "open".equals(item.status())).count();
        long reviewing = items.stream().filter(item -> "ticket".equals(item.type()) && "reviewing".equals(item.status())).count();
        long total = items.stream().filter(item -> "ticket".equals(item.type())).count();

        StringBuilder html = new StringBuilder(20_000);
        html.append("<div data-screen-label=\"Tickets\" style=\"display:flex;flex-direction:column;gap:16px\">");
        if (message != null && !message.isBlank()) {
            html.append(M3.banner("info", M3.esc(message), "info"));
        }
        html.append("<div style=\"display:flex;gap:2px;flex-wrap:wrap\">")
                .append(stat("OPEN", String.valueOf(open), "var(--pc)", "var(--opc)", "32px 8px 8px 32px"))
                .append(stat("REVIEWING", String.valueOf(reviewing), "var(--warnc)", "var(--onwarnc)", "8px"))
                .append(stat("TOTAL", String.valueOf(total), "var(--sc2)", "var(--osc2)", "8px 32px 32px 8px"))
                .append("</div>");

        List<String[]> tabs = new ArrayList<>();
        if (canModerate) tabs.add(new String[]{"inbox", "inbox", "Inbox"});
        tabs.add(new String[]{"mine", "person", "My tickets"});
        tabs.add(new String[]{"new", "edit_square", "New report"});
        if (canModerate) tabs.add(new String[]{"notes", "sticky_note_2", "Staff notes"});
        if (canModerate) tabs.add(new String[]{"links", "link", "Report links"});
        html.append("<div class=\"m3-tabrow\" style=\"display:flex;gap:2px;flex-wrap:wrap\">");
        for (int i = 0; i < tabs.size(); i++) {
            String[] tab = tabs.get(i);
            boolean on = tab[0].equals(view);
            String radius = on ? "24px" : i == 0 ? "24px 8px 8px 24px" : i == tabs.size() - 1 ? "8px 24px 24px 8px" : "8px";
            html.append("<a href=\"/staff?view=").append(tab[0]).append("\" data-m3-soft class=\"m3b\" style=\"height:48px;padding:0 18px;border-radius:").append(radius)
                    .append(";background:").append(on ? "var(--p)" : "var(--sch)").append(";color:").append(on ? "var(--op)" : "var(--onv)")
                    .append(";font-size:15px;font-weight:600;display:flex;align-items:center;gap:8px;transition:border-radius .3s var(--exp)\"")
                    .append(on ? "" : " style-hover=\"border-radius:16px\"").append("><span class=\"material-symbols-rounded\" style=\"font-size:20px;font-variation-settings:'FILL' ")
                    .append(on ? "1" : "0").append("\">").append(tab[1]).append("</span>").append(tab[2]).append("</a>");
        }
        html.append("</div>");

        if ("new".equals(view)) {
            html.append("<div style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(min(320px,100%),1fr));gap:16px;align-items:start\">")
                    .append(M3.section("flag", "Submit a report", null,
                            "<form action=\"/action\" method=\"post\" style=\"display:flex;flex-direction:column;gap:16px;margin:4px 0 0\">" + M3.hidden("action", "staff_ticket_create")
                                    + M3.field("Short title", "<input name=\"title\" required maxlength=\"160\" placeholder=\"What happened?\" autocomplete=\"off\">", null)
                                    + M3.field("Player involved", "<input name=\"target_player\" maxlength=\"64\" placeholder=\"Optional\" autocomplete=\"off\">", null)
                                    + "<div style=\"display:grid;grid-template-columns:1fr 1fr;gap:8px\">"
                                    + M3.field("Category", "<select name=\"category\">" + categoryOptions("player") + "</select>", null)
                                    + M3.field("Urgency", "<select name=\"priority\"><option value=\"normal\">Normal</option><option value=\"high\">High</option><option value=\"urgent\">Urgent</option><option value=\"low\">Low</option></select>", null)
                                    + "</div>"
                                    + M3.field("Report details", "<textarea name=\"body\" rows=\"6\" required maxlength=\"7900\" placeholder=\"Add names, time, location and what staff should check.\"></textarea>", null)
                                    + "<div style=\"display:flex;justify-content:flex-end\">" + M3.button("filled", "send", "Submit report", null) + "</div></form>"));
            if (canModerate) {
                html.append(M3.section("sticky_note_2", "Private staff note", M3.chip("Staff only", "tertiary"),
                        "<form action=\"/action\" method=\"post\" style=\"display:flex;flex-direction:column;gap:16px;margin:4px 0 0\">" + M3.hidden("action", "staff_note_create")
                                + M3.field("Player", "<input name=\"target_player\" maxlength=\"64\" placeholder=\"Optional\" autocomplete=\"off\">", null)
                                + M3.field("Note title", "<input name=\"title\" required maxlength=\"160\" placeholder=\"Context\" autocomplete=\"off\">", null)
                                + M3.field("Note", "<textarea name=\"body\" rows=\"6\" required maxlength=\"7900\" placeholder=\"What should staff remember?\"></textarea>", null)
                                + "<div style=\"display:flex;justify-content:flex-end\">" + M3.button("tonal", "add_task", "Save note", null) + "</div></form>"));
            }
            html.append("</div>");
        } else if ("links".equals(view)) {
            html.append(reportLinksCard(rawQuery));
        } else {
            html.append("<form method=\"get\" action=\"/staff\" style=\"display:flex;align-items:center;gap:8px;flex-wrap:wrap;margin:0\">").append(M3.hidden("view", view))
                    .append("<label style=\"display:flex;align-items:center;gap:8px;height:48px;padding:0 16px;border-radius:24px;border:1px solid var(--ol);flex:1 1 280px;min-width:0;color:var(--onv);box-sizing:border-box\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">search</span>")
                    .append("<input name=\"q\" type=\"search\" aria-label=\"Search reports\" value=\"").append(M3.esc(rawSearch)).append("\" placeholder=\"Search title, player or author\" autocomplete=\"off\" style=\"border:0;background:none;outline:none;color:var(--on);font-size:15px;flex:1;min-width:0;padding:0;box-shadow:none\"></label>")
                    .append("<select name=\"status\" data-m3-pill=\"48\" onchange=\"this.form.requestSubmit?this.form.requestSubmit():this.form.submit()\" style=\"height:48px;border-radius:24px;border:1px solid var(--ol);background:transparent;color:var(--on);padding:0 16px;font:inherit;font-size:14px;font-weight:600;color-scheme:inherit\"><option value=\"\">All statuses</option>");
            for (String status : STATUSES) {
                html.append("<option value=\"").append(status).append("\"").append(status.equalsIgnoreCase(statusFilter) ? " selected" : "").append(">").append(statusLabel(status)).append("</option>");
            }
            html.append("</select>").append(M3.button("tonal", "filter_list", "Filter", null))
                    .append("<span style=\"font:600 13px 'JetBrains Mono',monospace;color:var(--onv);padding:0 8px\">").append(visible.size()).append(visible.size() == 1 ? " result" : " results").append("</span></form>");
            html.append("<div style=\"display:flex;flex-direction:column;gap:12px\">").append(queue(pageItems, canModerate, view)).append("</div>");
            html.append(pager(view, page, pages, rawSearch, statusFilter));
        }
        html.append("</div>");
        return HtmlTemplate.page("Tickets", "/staff", html.toString());
    }

    private static String stat(String label, String value, String bg, String fg, String radius) {
        return "<div style=\"flex:1 1 140px;background:" + bg + ";color:" + fg + ";border-radius:" + radius + ";padding:18px 20px;display:flex;flex-direction:column;gap:2px\"><span style=\"font-size:12px;font-weight:700;letter-spacing:.6px\">"
                + label + "</span><span style=\"font-size:36px;line-height:44px;font-weight:800;font-variation-settings:'wdth' 125;font-variant-numeric:tabular-nums\">" + value + "</span></div>";
    }

    private static String pager(String view, int page, int pages, String search, String status) {
        if (pages <= 1) return "";
        String base = "/staff?view=" + view + "&q=" + url(search) + "&status=" + url(status) + "&page=";
        String style = "height:40px;padding:0 14px;border-radius:%s;background:var(--sch);color:var(--onv);display:flex;align-items:center;gap:4px;font-weight:600";
        String prev = "<span class=\"material-symbols-rounded\" style=\"font-size:20px\">chevron_left</span>Previous";
        String next = "Next<span class=\"material-symbols-rounded\" style=\"font-size:20px\">chevron_right</span>";
        return "<div style=\"display:flex;align-items:center;justify-content:center;gap:2px\">"
                + (page > 1 ? "<a href=\"" + base + (page - 1) + "\" data-m3-soft class=\"m3b\" style=\"" + String.format(style, "20px 6px 6px 20px") + "\">" + prev + "</a>"
                : "<span style=\"" + String.format(style, "20px 6px 6px 20px") + ";opacity:.38\">" + prev + "</span>")
                + "<span style=\"height:40px;padding:0 16px;background:var(--sch);color:var(--on);display:flex;align-items:center;font:600 13px 'JetBrains Mono',monospace;border-radius:6px\">" + page + " / " + pages + "</span>"
                + (page < pages ? "<a href=\"" + base + (page + 1) + "\" data-m3-soft class=\"m3b\" style=\"" + String.format(style, "6px 20px 20px 6px") + "\">" + next + "</a>"
                : "<span style=\"" + String.format(style, "6px 20px 20px 6px") + ";opacity:.38\">" + next + "</span>")
                + "</div>";
    }

    private static String query(String raw, String key) { if (raw == null) return ""; for (String pair : raw.split("&")) { String[] parts = pair.split("=", 2); if (parts.length > 0 && key.equals(parts[0])) try { return parts.length == 2 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : ""; } catch (Exception ignored) { return ""; } } return ""; }
    private static int integer(String raw, int fallback) { try { return Integer.parseInt(raw); } catch (Exception ignored) { return fallback; } }
    private static String url(String value) { return java.net.URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8); }

    private static String queue(List<Item> items, boolean canModerate, String view) {
        StringBuilder queue = new StringBuilder();
        int index = 0;
        for (Item item : items) {
            boolean note = "note".equalsIgnoreCase(item.type());
            if (note && !canModerate) {
                continue;
            }
            String shortId = item.id().substring(0, Math.min(8, item.id().length()));
            queue.append("<article style=\"background:var(--scl);border-radius:28px;padding:18px 20px;display:flex;flex-direction:column;gap:12px;animation:m3pop .4s var(--exp) both;animation-delay:")
                    .append(Math.min(index++, 8) * 30).append("ms\"><div style=\"display:flex;align-items:flex-start;gap:14px;flex-wrap:wrap\">")
                    .append(M3.shapeIcon(note ? 3 : statusShape(item.status()), 48, note ? "var(--tc)" : statusFill(item.status()), note ? "var(--otc)" : statusInk(item.status()),
                            note ? "sticky_note_2" : statusIcon(item.status()), 22, true))
                    .append("<div style=\"flex:1 1 260px;min-width:0\"><div style=\"display:flex;gap:6px;flex-wrap:wrap;margin-bottom:6px\">")
                    .append(M3.chip(note ? "Staff note" : "Report", note ? "tertiary" : "primary"))
                    .append(M3.chip(statusLabel(item.status()), statusTone(item.status())))
                    .append(M3.chip(capitalize(item.priority()), priorityTone(item.priority())))
                    .append("</div><div style=\"font-size:17px;line-height:24px;font-weight:650;overflow-wrap:anywhere\">").append(M3.esc(item.title())).append("</div>")
                    .append(item.target().isBlank() ? "" : "<div style=\"display:flex;align-items:center;gap:6px;font-size:13px;color:var(--onv);margin-top:2px\"><span class=\"material-symbols-rounded\" style=\"font-size:16px\">person</span>" + M3.esc(item.target()) + "</div>")
                    .append("<div style=\"font:12px 'JetBrains Mono',monospace;color:var(--onv);margin-top:4px;overflow-wrap:anywhere;min-width:0\">#").append(M3.esc(shortId)).append(" · ")
                    .append(M3.esc(TIME.format(Instant.ofEpochMilli(item.createdAt())))).append(" · by ").append(M3.esc(item.author())).append("</div></div>");
            if (canModerate) {
                queue.append("<div style=\"display:flex;align-items:center;gap:6px;flex-wrap:wrap\">")
                        .append("<form action=\"/action\" method=\"post\" data-toast=\"Status updated\" style=\"display:flex;align-items:center;gap:6px;margin:0\">").append(M3.hidden("action", "staff_ticket_status"))
                        .append(M3.hidden("ticket_id", item.id()))
                        .append("<select name=\"status\" aria-label=\"Status\" data-m3-pill=\"48\" style=\"height:48px;border-radius:24px;border:1px solid var(--ol);background:transparent;color:var(--on);padding:0 12px;font:inherit;font-size:13px;font-weight:600;color-scheme:inherit\">")
                        .append(statusOptions(item.status())).append("</select>").append(M3.button("tonal", "check", "Save", null)).append("</form>")
                        .append(M3.actionForm("staff_ticket_delete", M3.confirm("delete", "Delete this ticket?", "It is removed permanently, including all replies.", "Delete", true),
                                "<button type=\"submit\" aria-label=\"Delete ticket\" title=\"Delete ticket\" style=\"width:48px;height:48px;border-radius:24px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer;flex:none\" style-hover=\"background:var(--ec);color:var(--oec)\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">delete</span></button>",
                                "ticket_id", item.id()))
                        .append("</div>");
            }
            queue.append("</div>")
                    .append("<div style=\"background:var(--bg);border-radius:20px;padding:14px 16px;font-size:14px;line-height:21px;white-space:pre-wrap;overflow-wrap:anywhere\">").append(M3.esc(item.body())).append("</div>");
            if (canModerate && !note) {
                queue.append("<form action=\"/action\" method=\"post\" data-toast=\"Reply sent\" style=\"display:flex;gap:8px;align-items:center;margin:0\">").append(M3.hidden("action", "staff_ticket_reply"))
                        .append(M3.hidden("ticket_id", item.id()))
                        .append("<label style=\"display:flex;align-items:center;gap:8px;height:48px;padding:0 16px;border-radius:24px;background:var(--sch);flex:1;min-width:0;color:var(--onv);box-sizing:border-box\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">reply</span>")
                        .append("<input name=\"reply\" aria-label=\"Reply\" maxlength=\"2000\" required placeholder=\"Reply to the reporter or request more information\" autocomplete=\"off\" style=\"border:0;background:none;outline:none;color:var(--on);font-size:14px;flex:1;min-width:0;padding:0;box-shadow:none\"></label>")
                        .append(M3.button("filled", "send", "Send", null)).append("</form>");
            }
            queue.append("</article>");
        }
        if (queue.isEmpty()) {
            boolean notes = "notes".equals(view);
            queue.append("<div style=\"background:var(--scl);border-radius:32px\">")
                    .append(M3.empty(notes ? "sticky_note_2" : "inbox", notes ? "No staff notes" : "No reports yet", notes ? "Private notes about players show up here." : "Reports from players and staff show up here."))
                    .append("</div>");
        }
        return queue.toString();
    }

    private static String statusLabel(String status) {
        String value = status == null ? "" : status.toLowerCase(Locale.ROOT);
        return "waiting_player".equals(value) ? "Waiting for player" : capitalize(value);
    }

    private static String capitalize(String value) {
        return value == null || value.isEmpty() ? "" : Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }

    private static String statusTone(String status) {
        return switch (status == null ? "" : status.toLowerCase(Locale.ROOT)) {
            case "reviewing" -> "warn";
            case "waiting_player" -> "tertiary";
            case "resolved" -> "ok";
            case "dismissed" -> "neutral";
            default -> "info";
        };
    }

    private static String statusIcon(String status) {
        return switch (status == null ? "" : status.toLowerCase(Locale.ROOT)) {
            case "reviewing" -> "manage_search";
            case "waiting_player" -> "hourglass_top";
            case "resolved" -> "task_alt";
            case "dismissed" -> "block";
            default -> "flag";
        };
    }

    private static int statusShape(String status) {
        return switch (status == null ? "" : status.toLowerCase(Locale.ROOT)) {
            case "reviewing" -> 1;
            case "waiting_player" -> 2;
            case "resolved" -> 4;
            case "dismissed" -> 0;
            default -> 5;
        };
    }

    private static String statusFill(String status) {
        return switch (status == null ? "" : status.toLowerCase(Locale.ROOT)) {
            case "reviewing" -> "var(--warnc)";
            case "waiting_player" -> "var(--tc)";
            case "resolved" -> "var(--okc)";
            case "dismissed" -> "var(--schh)";
            default -> "var(--pc)";
        };
    }

    private static String statusInk(String status) {
        return switch (status == null ? "" : status.toLowerCase(Locale.ROOT)) {
            case "reviewing" -> "var(--onwarnc)";
            case "waiting_player" -> "var(--otc)";
            case "resolved" -> "var(--onokc)";
            case "dismissed" -> "var(--onv)";
            default -> "var(--opc)";
        };
    }

    private static String priorityTone(String priority) {
        String value = priority == null ? "" : priority.toLowerCase(Locale.ROOT);
        if (value.contains("urgent")) return "err";
        if (value.contains("high")) return "warn";
        return "neutral";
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
                author == null || author.isBlank() ? "web" : author.trim(), title.trim(), body.trim(), target == null ? "" : target.trim(), Instant.now().toEpochMilli());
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

    /** Creates a ticket for the public support form and returns its id; on a problem the text starts with "ERR:". */
    public static synchronized String createForPublic(Path dataDir, String title, String body, String author, String category) {
        if (dataDir == null) return "ERR:The storage path is unavailable.";
        if (title == null || title.isBlank() || title.length() > 160) return "ERR:The title must be 1-160 characters.";
        if (body == null || body.isBlank() || body.length() > 7_900) return "ERR:The message is too long.";
        List<Item> items = load(dataDir);
        if (items.size() >= 1_990) return "ERR:The inbox is full. Please try again later.";
        Item item = new Item(UUID.randomUUID().toString(), "ticket", "open", "normal",
                author == null || author.isBlank() ? "Public" : author.trim(), title.trim(),
                "Category: " + safeCategory(category) + "\n\n" + body.trim(), "", Instant.now().toEpochMilli());
        items.add(0, item);
        return save(dataDir, items) ? item.id() : "ERR:The ticket could not be saved.";
    }

    /** What the owner of a public ticket may see: the status and the staff replies (never staff names or notes). */
    public record PublicView(String status, String title, long createdAt, List<String> replies) {
    }

    public static synchronized PublicView publicView(Path dataDir, String id) {
        if (dataDir == null || id == null) return null;
        for (Item item : load(dataDir)) {
            if (item.id().equals(id) && "ticket".equals(item.type())) {
                List<String> replies = new ArrayList<>();
                String[] parts = item.body().split("\n\n--- Staff reply [^\n]*---\n", -1);
                for (int i = 1; i < parts.length; i++) {
                    replies.add(parts[i].trim());
                }
                return new PublicView(item.status(), item.title(), item.createdAt(), replies);
            }
        }
        return null;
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

    static String safeCategory(String category) {
        String value = category == null ? "" : category.trim().toLowerCase();
        return List.of("player", "griefing", "technical", "appeal", "bug", "other").contains(value)
                ? value : "other";
    }

    static String categoryOptions(String selected) {
        StringBuilder out = new StringBuilder();
        for (String category : List.of("player", "griefing", "technical", "appeal", "bug", "other")) {
            out.append("<option value='").append(category).append("'")
                    .append(category.equalsIgnoreCase(selected == null ? "" : selected) ? " selected" : "")
                    .append(">").append(Character.toUpperCase(category.charAt(0))).append(category.substring(1)).append("</option>");
        }
        return out.toString();
    }

    private static String reportLinksCard(String rawQuery) {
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
        return "<div style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(min(320px,100%),1fr));gap:16px;align-items:start\">"
                + M3.section("add_link", "Create a one-time report page", null,
                "<div style=\"font-size:13px;color:var(--onv)\">The secret link expires automatically and closes after its first successful submission.</div>" + generated
                        + "<form action=\"/action\" method=\"post\" style=\"display:flex;flex-direction:column;gap:16px;margin:4px 0 0\">" + M3.hidden("action", "staff_report_link_create")
                        + M3.field("Pre-linked player", "<input name=\"target_player\" maxlength=\"64\" placeholder=\"Optional\" autocomplete=\"off\">", null)
                        + "<div style=\"display:grid;grid-template-columns:1fr 1fr;gap:8px\">"
                        + M3.field("Default category", "<select name=\"category\">" + categoryOptions("player") + "</select>", null)
                        + M3.field("Expires after", "<select name=\"lifetime_minutes\"><option value=\"30\">30 minutes</option><option value=\"120\">2 hours</option><option value=\"1440\" selected>24 hours</option><option value=\"10080\">7 days</option></select>", null)
                        + "</div><div style=\"display:flex;justify-content:flex-end\">" + M3.button("filled", "link", "Create private link", null) + "</div></form>")
                + M3.section("verified_user", "Built-in safeguards", null, safeguards)
                + M3.section("link_off", "Open links", null, openLinksList())
                + "</div>";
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
        String safeReply = reply == null ? "" : reply.trim();
        if (id == null || id.isBlank() || safeReply.isBlank() || safeReply.length() > 2000) return "A reply is required.";
        List<Item> items = load(dataDir);
        boolean changed = false;
        List<Item> updated = new ArrayList<>(items.size());
        for (Item item : items) {
            if (item.id().equals(id) && "ticket".equals(item.type())) {
                String addition = "\n\n--- Staff reply · " + (actor == null ? "staff" : actor) + " · " + Instant.now() + " ---\n" + safeReply;
                updated.add(new Item(item.id(), item.type(), "waiting_player", item.priority(), item.author(),
                        item.title(), item.body() + addition, item.target(), item.createdAt()));
                changed = true;
            } else updated.add(item);
        }
        return !changed ? "Ticket not found." : save(dataDir, updated) ? "Reply added." : "Reply could not be saved.";
    }

    private static String statusOptions(String current) {
        StringBuilder out = new StringBuilder();
        for (String status : STATUSES) {
            out.append("<option value=\"").append(status).append("\"")
                    .append(status.equalsIgnoreCase(current == null ? "" : current) ? " selected" : "")
                    .append(">").append(statusLabel(status)).append("</option>");
        }
        return out.toString();
    }

    private static List<Item> load(Path dataDir) {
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

    private record Item(String id, String type, String status, String priority, String author, String title, String body, String target, long createdAt) {
    }
}
