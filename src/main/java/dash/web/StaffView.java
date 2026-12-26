package dash.web;

import dash.community.AdmKit;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The markup of the Tickets page ({@code /staff}): a header band with the numbers, the tabs (Inbox, My tickets, New report, Staff notes,
 * Report links), the work queue (list of tickets, the conversation with the staff replies as bubbles, one-click status, quick replies) and the
 * forms. Pure markup over the items {@link StaffPage} loads; the data, the files and the actions stay in StaffPage and the web server.
 * Identical in every Dash project (platform free).
 */
final class StaffView {
    private static final List<String> STATUSES = List.of("open", "reviewing", "waiting_player", "resolved", "dismissed");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT).withZone(ZoneId.systemDefault());
    static final int PAGE_SIZE = 15;
    /** Quick replies a staff member can put into the reply box with one click. */
    static final List<String> CANNED = List.of("Thank you for the report. We are looking into it.",
            "Could you send more details, for example the time, the place and a screenshot?",
            "We checked and took action. Thank you for helping.",
            "We could not confirm this. If it happens again, please send a new report.");

    private StaffView() {
    }

    /** One message of a conversation. */
    record Message(boolean staff, boolean player, String who, String when, String text) {
    }

    /** The ticket text split into the first message and the staff replies; {@code category} is the first line of a categorised ticket (or empty). */
    record Thread(String category, List<Message> messages) {
    }

    static Thread thread(StaffPage.Item item) {
        String body = item.body() == null ? "" : item.body();
        String category = TicketText.category(body);
        List<Message> out = new ArrayList<>();
        for (TicketText.Message m : TicketText.messages(item.author(), "", body)) {
            String when = m.kind() == TicketText.Kind.REPORT ? TIME.format(Instant.ofEpochMilli(item.createdAt())) : stamp(m.at());
            out.add(new Message(m.kind() == TicketText.Kind.STAFF, m.kind() == TicketText.Kind.PLAYER, m.who(), when, m.text()));
        }
        return new Thread(category, out);
    }

    private static String stamp(String instant) {
        try {
            return TIME.format(Instant.parse(instant));
        } catch (RuntimeException ex) {
            return instant;
        }
    }

    /** Waiting tickets first (urgent before normal, oldest first), then the ones waiting for the player, then the closed ones (newest first). */
    static Comparator<StaffPage.Item> queueOrder() {
        return Comparator.<StaffPage.Item>comparingInt(i -> rank(i.status())).thenComparingInt(i -> -urgency(i.priority()))
                .thenComparingLong(i -> rank(i.status()) >= 2 ? -i.createdAt() : i.createdAt());
    }

    private static int rank(String status) {
        return switch (status == null ? "" : status) {
            case "open", "reviewing" -> 0;
            case "waiting_player" -> 1;
            default -> 2;
        };
    }

    private static int urgency(String priority) {
        String p = priority == null ? "" : priority.toLowerCase(Locale.ROOT);
        return p.contains("urgent") ? 3 : p.contains("high") ? 2 : p.contains("low") ? 0 : 1;
    }

    // ------------------------------------------------------------------ page

    static String render(String message, String rawQuery, List<StaffPage.Item> all, String viewer, boolean canModerate) {
        return render(message, rawQuery, all, viewer, canModerate, id -> null);
    }

    /** {@code appeals} gives the facts of a ban appeal for its id, or null when the viewer may not decide appeals. */
    static String render(String message, String rawQuery, List<StaffPage.Item> all, String viewer, boolean canModerate,
            java.util.function.Function<String, AppealInfo> appeals) {
        List<StaffPage.Item> items = all;
        if (!canModerate) {
            items = all.stream().filter(item -> viewer != null && !viewer.isBlank() && viewer.equalsIgnoreCase(item.author())).toList();
        }
        String view = query(rawQuery, "view");
        if (view.isBlank()) {
            view = canModerate ? "inbox" : "mine";
        }
        if (!List.of("inbox", "mine", "new", "notes", "links").contains(view) || (!canModerate && ("inbox".equals(view) || "notes".equals(view) || "links".equals(view)))) {
            view = "mine";
        }
        final String selected = view;
        String statusFilter = query(rawQuery, "status");
        String catFilter = StaffPage.categories().contains(query(rawQuery, "cat")) ? query(rawQuery, "cat") : "";
        String rawSearch = query(rawQuery, "q");
        String search = rawSearch.toLowerCase(Locale.ROOT);
        List<StaffPage.Item> visible = items.stream().filter(item -> switch (selected) {
            case "mine" -> viewer != null && viewer.equalsIgnoreCase(item.author()) && "ticket".equals(item.type());
            case "notes" -> canModerate && "note".equals(item.type());
            default -> "ticket".equals(item.type());
        }).filter(item -> statusFilter.isBlank() || statusFilter.equalsIgnoreCase(item.status()))
                .filter(item -> catFilter.isBlank() || catFilter.equals(kind(thread(item))))
                .filter(item -> search.isBlank() || (item.title() + " " + item.target() + " " + item.author() + " #" + item.id() + " " + item.body()).toLowerCase(Locale.ROOT).contains(search))
                .sorted("notes".equals(selected) ? Comparator.<StaffPage.Item>comparingLong(i -> -i.createdAt()) : queueOrder()).toList();
        int pages = Math.max(1, (visible.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.min(Math.max(1, integer(query(rawQuery, "page"), 1)), pages);
        List<StaffPage.Item> pageItems = visible.subList(Math.min(visible.size(), (page - 1) * PAGE_SIZE), Math.min(visible.size(), page * PAGE_SIZE));

        long open = count(items, "open");
        long reviewing = count(items, "reviewing");
        long waiting = count(items, "waiting_player");
        long done = items.stream().filter(i -> "ticket".equals(i.type()) && ("resolved".equals(i.status()) || "dismissed".equals(i.status()))).count();

        StringBuilder b = new StringBuilder();
        if (message != null && !message.isBlank()) {
            b.append(M3.banner("info", M3.esc(message), "info"));
        }
        b.append(hero(open, reviewing, waiting, done, canModerate));
        b.append(tabs(view, canModerate, (int) open, items.stream().filter(i -> "note".equals(i.type())).count()));
        switch (view) {
            case "new" -> b.append(newForms(canModerate));
            case "links" -> b.append(StaffPage.reportLinksView(rawQuery));
            default -> b.append(toolbar(view, rawSearch, statusFilter, catFilter, visible.size(), items)).append(queue(pageItems, canModerate, view, rawSearch, statusFilter, catFilter, appeals)).append(pager(view, page, pages, rawSearch, statusFilter, catFilter));
        }
        return HtmlTemplate.page("Tickets", "/staff", AdmKit.root("tickets", AdmKit.Role.SECONDARY, null, b.toString(), "community-tickets"));
    }

    private static long count(List<StaffPage.Item> items, String status) {
        return items.stream().filter(i -> "ticket".equals(i.type()) && status.equals(i.status())).count();
    }

    private static String hero(long open, long reviewing, long waiting, long done, boolean canModerate) {
        String eyebrow = AdmKit.chip("manage_search", reviewing + " in review", "glass") + AdmKit.chip("hourglass_top", waiting + " waiting for the player", "glass");
        String big = open > 0 ? AdmKit.big(open, open == 1 ? "ticket waiting" : "tickets waiting", "count") : AdmKit.word(canModerate ? "Inbox is clear" : "Nothing open");
        String lead = canModerate ? "Reports from players and staff, and tickets from the public form. Pick one, read the conversation, answer or close it."
                : "Your own reports and how far staff are with them.";
        String actions = AdmKit.link("solid", "edit_square", "New report", "/staff?view=new", "data-m3-soft")
                + (canModerate ? AdmKit.link("glass", "link", "Report link", "/staff?view=links", "data-m3-soft") : "");
        eyebrow += AdmKit.chip("task_alt", done + " closed", "glass");
        return AdmKit.hero("slim", null, "inbox", 4, eyebrow, big, lead, actions, null);
    }

    private static String tabs(String view, boolean canModerate, int open, long notes) {
        List<String[]> tabs = new ArrayList<>();
        if (canModerate) {
            tabs.add(new String[] {"inbox", "inbox", "Inbox", open > 0 ? Integer.toString(open) : ""});
        }
        tabs.add(new String[] {"mine", "person", "My tickets", ""});
        tabs.add(new String[] {"new", "edit_square", "New report", ""});
        if (canModerate) {
            tabs.add(new String[] {"notes", "sticky_note_2", "Staff notes", notes > 0 ? Long.toString(notes) : ""});
            tabs.add(new String[] {"links", "link", "Report links", ""});
        }
        StringBuilder b = new StringBuilder("<nav class=\"cm-tabs cm-rise\" style=\"--i:1\" aria-label=\"Tickets\">");
        for (String[] t : tabs) {
            b.append("<a class=\"cm-tab\" href=\"/staff?view=").append(t[0]).append("\" data-m3-soft aria-selected=\"").append(t[0].equals(view)).append("\"><span class=\"mi\" aria-hidden=\"true\">")
                    .append(t[1]).append("</span>").append(t[2]);
            if (!t[3].isEmpty()) {
                b.append("<span class=\"n\"").append("inbox".equals(t[0]) ? " data-hot" : "").append(">").append(t[3]).append("</span>");
            }
            b.append("</a>");
        }
        return b.append("</nav>").toString();
    }

    private static String toolbar(String view, String rawSearch, String statusFilter, String catFilter, int results, List<StaffPage.Item> all) {
        StringBuilder b = new StringBuilder("<form class=\"cm-toolbar\" method=\"get\" action=\"/staff\">").append(M3.hidden("view", view));
        b.append("<label class=\"cm-search\"><span class=\"mi\" aria-hidden=\"true\">search</span><input name=\"q\" type=\"search\" aria-label=\"Search reports\" value=\"").append(M3.esc(rawSearch))
                .append("\" placeholder=\"Search title, player, author or text\" autocomplete=\"off\"></label><div class=\"cm-rchips\" role=\"group\" aria-label=\"Status\">");
        b.append(filterChip(view, rawSearch, "", catFilter, "All", statusFilter.isBlank()));
        if (!"notes".equals(view)) {
            for (String s : STATUSES) {
                b.append(filterChip(view, rawSearch, s, catFilter, statusLabel(s), s.equalsIgnoreCase(statusFilter)));
            }
        }
        b.append("</div>");
        if (!"notes".equals(view)) {
            // Only the kinds that exist, each with its number: nobody has to guess what a filter would show.
            java.util.Map<String, Integer> counts = new java.util.LinkedHashMap<>();
            for (StaffPage.Item item : all) {
                if ("ticket".equals(item.type()) && (statusFilter.isBlank() || statusFilter.equalsIgnoreCase(item.status()))) {
                    counts.merge(kind(thread(item)), 1, Integer::sum);
                }
            }
            if (counts.size() > 1 || !catFilter.isBlank()) {
                b.append("<div class=\"cm-rchips cm-catrow\" role=\"group\" aria-label=\"Category\">")
                        .append(catChip(view, rawSearch, statusFilter, "", "All categories", "", statusFilter.isBlank() ? catFilter.isBlank() : catFilter.isBlank(), 0));
                for (String key : StaffPage.categories()) {
                    if (counts.containsKey(key) || key.equals(catFilter)) {
                        b.append(catChip(view, rawSearch, statusFilter, key, StaffPage.categoryLabel(key), StaffPage.categoryIcon(key), key.equals(catFilter), counts.getOrDefault(key, 0)));
                    }
                }
                b.append("</div>");
            }
        }
        return b.append("<span class=\"cm-count-pill\">").append(results).append(results == 1 ? " result" : " results").append("</span></form>").toString();
    }

    private static String catChip(String view, String search, String status, String cat, String label, String icon, boolean on, int n) {
        return "<a class=\"cm-rchip\" data-m3-soft href=\"/staff?view=" + view + "&amp;q=" + url(search) + "&amp;status=" + url(status) + "&amp;cat=" + url(cat) + "\" aria-pressed=\"" + on + "\">"
                + (icon.isEmpty() ? "" : "<span class=\"mi\" aria-hidden=\"true\">" + icon + "</span>") + "<span><span>" + M3.esc(label) + "</span>" + (n > 0 ? " " + n : "") + "</span></a>";
    }

    private static String filterChip(String view, String search, String status, String cat, String label, boolean on) {
        return "<a class=\"cm-rchip\" data-m3-soft href=\"/staff?view=" + view + "&amp;q=" + url(search) + "&amp;status=" + url(status) + "&amp;cat=" + url(cat) + "\" aria-pressed=\"" + on + "\"><span>" + M3.esc(label) + "</span></a>";
    }

    // ------------------------------------------------------------------ queue

    private static String queue(List<StaffPage.Item> items, boolean canModerate, String view, String search, String status, String cat,
            java.util.function.Function<String, AppealInfo> appeals) {
        boolean notes = "notes".equals(view);
        StringBuilder list = new StringBuilder();
        StringBuilder stage = new StringBuilder();
        int n = 0;
        for (StaffPage.Item item : items) {
            boolean note = "note".equalsIgnoreCase(item.type());
            if (note && !canModerate) {
                continue;
            }
            n++;
            Thread t = thread(item);
            list.append(listItem(item, t, note));
            stage.append(detail(item, t, note, canModerate, appeals));
        }
        boolean filtered = !search.isBlank() || !status.isBlank() || !cat.isBlank();
        String emptyTitle = notes ? "No staff notes" : filtered ? "Nothing matches" : "No reports yet";
        String emptyText = notes ? "Private notes about players show up here." : filtered ? "Try another word or show all statuses."
                : "Reports from players and staff, and tickets from the public form, show up here.";
        String emptyActions = filtered ? AdmKit.link("tonal", "restart_alt", "Clear the filter", "/staff?view=" + view, "data-m3-soft")
                : AdmKit.link("tonal", "edit_square", "Write a report", "/staff?view=new", "data-m3-soft");
        return "<div class=\"cm-queue\" data-cm-queue data-kind=\"tickets-" + view + "\" data-poll=\"30\">"
                + "<aside class=\"cm-list\" aria-label=\"Tickets\"><div class=\"cm-list-head\"><h2><span class=\"mi\" aria-hidden=\"true\" style=\"color:var(--strong)\">" + (notes ? "sticky_note_2" : "inbox")
                + "</span>" + (notes ? "Notes" : "Tickets") + " <span class=\"n\" data-cm-live=\"count\">" + n + "</span></h2></div>"
                + "<div data-cm-items role=\"listbox\" style=\"display:flex;flex-direction:column;gap:6px\">" + list + "</div>"
                + "<div class=\"cm-keys\" aria-hidden=\"true\"><span><span class=\"cm-kbd\">j</span><span class=\"cm-kbd\">k</span>Move</span><span><span class=\"cm-kbd\">r</span>Reply</span>"
                + "<span><span class=\"cm-kbd\">x</span>Resolve</span></div></aside>"
                + "<div class=\"cm-stage" + (n == 0 ? " is-empty" : "") + "\" data-cm-stage>" + stage + "<div data-cm-nothing" + (n == 0 ? "" : " hidden") + ">"
                + AdmKit.empty(notes ? "sticky_note_2" : "inbox", emptyTitle, emptyText, emptyActions) + "</div></div></div>";
    }

    /** The name of the person behind an author string such as "Public: Alex", "Ingame: Alex" or "Alex"; empty when it is not a person ("Public: ban appeals"). */
    static String person(String author) {
        String a = author == null ? "" : author.trim();
        int colon = a.indexOf(':');
        String name = colon >= 0 ? a.substring(colon + 1).trim() : a;
        return name.matches("[A-Za-z0-9_.]{2,16}") ? name : "";
    }

    private static String kind(Thread t) {
        return t.category().isEmpty() ? "other" : t.category();
    }

    private static String listItem(StaffPage.Item item, Thread t, boolean note) {
        String who = person(item.author());
        String icon = note ? "sticky_note_2" : "support_agent";
        String face = who.isEmpty() ? "<span class=\"cm-face\" style=\"--s:44px\"><span class=\"mi fill\" aria-hidden=\"true\">" + icon + "</span></span>" : AdmKit.face(who, "", 44);
        String sub = !item.target().isBlank() ? "About " + item.target() : item.author();
        String sig = item.status() + "|" + t.messages().size() + "|" + item.body().length() + "|" + item.priority() + "|" + t.category();
        return "<button type=\"button\" class=\"cm-li\" role=\"option\" data-cm-item=\"" + M3.esc(item.id()) + "\" data-name=\"" + M3.esc(item.title()) + "\" data-sig=\"" + M3.esc(sig) + "\" data-q=\""
                + M3.esc(item.title() + " " + item.target() + " " + item.author() + " " + item.body()) + "\" aria-selected=\"false\">" + face
                + "<span class=\"main\"><b>" + M3.esc(item.title()) + "</b><small>" + M3.esc(sub) + "</small></span><span class=\"meta\">" + AdmKit.time(item.createdAt())
                + (note ? "" : AdmKit.chip(StaffPage.categoryIcon(kind(t)), StaffPage.categoryLabel(kind(t)), StaffPage.categoryTone(kind(t)))
                + AdmKit.chip(statusIcon(item.status()), statusLabel(item.status()), statusTone(item.status()))) + "</span></button>";
    }

    private static String detail(StaffPage.Item item, Thread t, boolean note, boolean canModerate, java.util.function.Function<String, AppealInfo> appeals) {
        String who = person(item.author());
        String shortId = item.id().substring(0, Math.min(8, item.id().length()));
        StringBuilder b = new StringBuilder("<article class=\"cm-detail\" data-cm-detail=\"" + M3.esc(item.id()) + "\" hidden>");
        b.append("<button type=\"button\" class=\"cm-btn sm cm-back\" data-k=\"tonal\" data-cm-back><span class=\"mi\">arrow_back</span>Back to the list</button>");
        StringBuilder chips = new StringBuilder();
        String kind = t.category().isEmpty() ? "other" : t.category();
        String kindChip = AdmKit.chip(StaffPage.categoryIcon(kind), StaffPage.categoryLabel(kind), StaffPage.categoryTone(kind));
        chips.append(note ? AdmKit.chip("sticky_note_2", "Staff note", "tertiary") : canModerate ? categoryPicker(item, kind, kindChip) : kindChip);
        if (!note) {
            chips.append(AdmKit.chip(statusIcon(item.status()), statusLabel(item.status()), statusTone(item.status())));
        }
        if (!"normal".equalsIgnoreCase(item.priority())) {
            chips.append(AdmKit.chip("priority_high", capitalize(item.priority()), priorityTone(item.priority())));
        }
        String face = who.isEmpty() ? "<span class=\"cm-face\" style=\"--s:76px\"><span class=\"mi fill\" aria-hidden=\"true\">" + (note ? "sticky_note_2" : "support_agent") + "</span></span>" : AdmKit.face(who, "", 76);
        b.append("<div class=\"cm-d-head\">").append(face).append("<div class=\"who\"><h2>").append(M3.esc(item.title())).append("</h2><div class=\"cm-d-chips\">").append(chips)
                .append("</div><div class=\"cm-d-meta\"><span><span class=\"mi\">person</span>").append(M3.esc(item.author())).append("</span><span><span class=\"mi\">schedule</span>")
                .append(AdmKit.time(item.createdAt())).append("</span><span><span class=\"mi\">tag</span>").append(M3.esc(shortId)).append("</span></div></div></div>");
        b.append("<div class=\"cm-d-body\">");
        if (!item.target().isBlank()) {
            b.append("<div class=\"cm-fact\"><span class=\"ico\">").append(AdmKit.face(item.target(), "", 40)).append("</span><div class=\"txt\"><b>").append(M3.esc(item.target()))
                    .append("</b><small>The player this is about</small></div></div>");
        }
        if (canModerate && !note && "appeal".equals(t.category())) {
            String appealId = dash.community.AppealsModule.appealIdOf(item.body());
            AppealInfo info = appealId.isEmpty() ? null : appeals.apply(appealId);
            if (info != null) {
                b.append(appealPanel(info));
            }
        }
        b.append("<div class=\"cm-thread\" data-cm-thread>");
        for (Message m : t.messages()) {
            b.append("<div class=\"cm-msg").append(m.staff() ? " staff" : "").append(m.player() ? " player" : "").append("\"><div class=\"who\">").append(M3.esc(m.who())).append(" <time>").append(M3.esc(m.when())).append("</time></div><div class=\"bub\">")
                    .append(AdmKit.linkify(m.text())).append("</div></div>");
        }
        b.append("</div>");
        if (canModerate && !note) {
            b.append(statusControl(item)).append(replyForm(item, who));
        } else if (canModerate) {
            b.append("<div class=\"cm-bar\"><span class=\"sp\"></span>").append(deleteForm(item, "Delete this note?")).append("</div>");
        }
        b.append("</div>");
        return b.append("</article>").toString();
    }

    private static String fact(String icon, String title, String text) {
        return "<div class=\"cm-fact\" data-tone=\"info\"><span class=\"ico\"><span class=\"mi\" aria-hidden=\"true\">" + icon + "</span></span><div class=\"txt\"><b>" + M3.esc(text.isBlank() ? "-" : text)
                + "</b><small>" + M3.esc(title) + "</small></div></div>";
    }

    /** The ban behind an appeal and the two decisions, on the ticket itself. Both pages change the same appeal, so they always agree. */
    private static String appealPanel(AppealInfo a) {
        StringBuilder b = new StringBuilder("<section class=\"cm-appeal\" aria-label=\"Ban appeal\">");
        String stateChip = switch (a.state()) {
            case "unbanned" -> AdmKit.chip("lock_open", "Unbanned", "ok");
            case "rejected" -> AdmKit.chip("block", "Rejected", "err");
            case "closed" -> AdmKit.chip("task_alt", "Closed", "glass");
            default -> a.stillBanned() ? AdmKit.chip("gavel", "Waiting for a decision", "warn") : AdmKit.chip("lock_open", "Not banned any more", "ok");
        };
        b.append("<div class=\"cm-label-s\">Ban appeal<span style=\"text-transform:none;letter-spacing:0;font-weight:600;color:var(--on)\">").append(M3.esc(a.name())).append("</span></div><div class=\"cm-d-chips\">").append(stateChip);
        if (a.byAddress() && a.stillBanned()) {
            b.append(AdmKit.chip("lan", "Banned by address", "warn"));
        }
        b.append("</div><div class=\"cm-facts\">");
        if (a.stillBanned() || a.open()) {
            b.append(fact("report", "Reason of the ban", a.banReason()));
            b.append(fact("person", "Banned by", a.banSource()));
            b.append(fact("event", "Banned on", a.bannedAt() > 0 ? TIME.format(Instant.ofEpochMilli(a.bannedAt())) : ""));
            b.append(fact("timer", "Ban ends", a.expiresAt() > 0 ? TIME.format(Instant.ofEpochMilli(a.expiresAt())) : "Never (permanent)"));
        }
        b.append("</div>");
        if (a.byAddress() && a.stillBanned()) {
            b.append("<p class=\"cm-hint\">The address of this player is banned, so everybody who uses it is blocked. Accepting the appeal lifts the address ban.</p>");
        }
        if (a.open() && !a.stillBanned()) {
            b.append("<p class=\"cm-hint\">This player is not banned any more (somebody lifted the ban elsewhere). Close the appeal to finish this ticket.</p>");
            b.append(decisionForm(a, "close", "Close the appeal", "task_alt", "tonal", false));
        } else if (a.open()) {
            b.append("<div class=\"cm-bar\" style=\"margin:0;position:static;padding:0;background:none;box-shadow:none;flex-wrap:wrap\">")
                    .append(decisionForm(a, "unban", "Accept and unban", "lock_open", "ok", true))
                    .append("</div>")
                    .append("<form class=\"cm-appeal-reject\" data-cm-act action=\"/ban-appeals/decision\" method=\"post\" data-done=\"Appeal rejected\">")
                    .append(M3.hidden("id", a.id())).append(M3.hidden("decision", "reject"))
                    .append("<div class=\"cm-label-s\">Reject with a reason</div><textarea class=\"cm-ta\" name=\"reason\" rows=\"2\" maxlength=\"300\" required aria-label=\"Reason for the rejection\" placeholder=\"The player reads this reason\"></textarea>")
                    .append("<div class=\"cm-bar\" style=\"margin:0;position:static;padding:0;background:none;box-shadow:none\">").append(AdmKit.button("danger", "block", "Reject", null)).append("</div></form>");
        } else if (!a.decisionNote().isBlank()) {
            b.append("<p class=\"cm-hint\">").append(M3.esc(a.decidedBy().isBlank() ? "" : a.decidedBy() + ": ")).append(M3.esc(a.decisionNote())).append("</p>");
        }
        return b.append("</section>").toString();
    }

    private static String decisionForm(AppealInfo a, String decision, String label, String icon, String kind, boolean confirm) {
        String attrs = confirm ? M3.confirm("lock_open", "Accept the appeal and unban?", a.byAddress()
                ? "The address ban is lifted for everybody who uses that address. The player can join again at once. The appeal and this ticket are closed."
                : "The player can join again at once. The appeal and this ticket are closed.", "Accept and unban", true) : null;
        return "<form data-cm-act action=\"/ban-appeals/decision\" method=\"post\" data-done=\"" + ("unban".equals(decision) ? "Unbanned" : "Appeal closed") + "\" style=\"margin:0\">"
                + M3.hidden("id", a.id()) + M3.hidden("decision", decision) + AdmKit.button(kind, icon, label, attrs) + "</form>";
    }

    private static String statusControl(StaffPage.Item item) {
        StringBuilder b = new StringBuilder("<form class=\"cm-status\" data-cm-act action=\"/action\" method=\"post\" data-done=\"Status updated\">").append(M3.hidden("action", "staff_ticket_status"))
                .append(M3.hidden("ticket_id", item.id())).append("<div class=\"cm-label-s\">Status</div><div class=\"cm-rchips\">");
        for (String s : STATUSES) {
            b.append("<button type=\"submit\" name=\"status\" value=\"").append(s).append("\" class=\"cm-rchip\" aria-pressed=\"").append(s.equalsIgnoreCase(item.status())).append("\"")
                    .append("resolved".equals(s) ? " data-cm-key=\"x\"" : "").append("><span class=\"mi\" aria-hidden=\"true\">").append(statusIcon(s)).append("</span><span>").append(M3.esc(statusLabel(s))).append("</span></button>");
        }
        return b.append("</div></form>").toString();
    }

    /** The category chip of the head: a click opens the list of categories, a choice is saved at once. */
    private static String categoryPicker(StaffPage.Item item, String kind, String chip) {
        StringBuilder b = new StringBuilder("<form class=\"cm-catform\" data-cm-act action=\"/action\" method=\"post\" data-done=\"Category changed\">")
                .append(M3.hidden("action", "staff_ticket_category")).append(M3.hidden("ticket_id", item.id()))
                .append("<button type=\"button\" class=\"cm-catbtn\" data-cm-catbtn aria-haspopup=\"menu\" aria-expanded=\"false\" title=\"Change category\">").append(chip)
                .append("<span class=\"mi\" aria-hidden=\"true\">arrow_drop_down</span></button><div class=\"cm-catmenu\" role=\"menu\" hidden>");
        for (String key : StaffPage.categories()) {
            b.append("<button type=\"submit\" role=\"menuitem\" name=\"category\" value=\"").append(key).append("\"").append(key.equals(kind) ? " aria-current=\"true\"" : "").append("><span class=\"mi\" aria-hidden=\"true\">")
                    .append(StaffPage.categoryIcon(key)).append("</span>").append(M3.esc(StaffPage.categoryLabel(key))).append("</button>");
        }
        return b.append("</div></form>").toString();
    }

    /** The status choices of the reply box; "Waiting for the player" is what an answer usually means. */
    private static String afterStatus(StaffPage.Item item) {
        StringBuilder o = new StringBuilder();
        for (String s : STATUSES) {
            o.append("<option value=\"").append(s).append("\"").append("waiting_player".equals(s) ? " selected" : "").append(">").append(M3.esc(statusLabel(s))).append("</option>");
        }
        return "<label class=\"cm-after\"><span class=\"cm-label-s\">Status after sending</span><select name=\"after_status\" class=\"cm-sel\" data-cm-after aria-label=\"Status after sending\">" + o + "</select></label>";
    }

    static String replyForm(StaffPage.Item item, String who) {
        StringBuilder canned = new StringBuilder();
        for (String c : CANNED) {
            canned.append("<button type=\"button\" class=\"cm-rchip\" data-cm-canned data-text=\"").append(M3.esc(c)).append("\"><span class=\"mi\">bolt</span><span>").append(M3.esc(c)).append("</span></button>");
        }
        return "<form class=\"cm-reply\" data-cm-act action=\"/action\" method=\"post\" data-done=\"Reply sent\">" + M3.hidden("action", "staff_ticket_reply") + M3.hidden("ticket_id", item.id())
                + "<div class=\"cm-label-s\">Reply" + (who.isEmpty() ? "" : " to " + M3.esc(who)) + "</div><div class=\"cm-rchips\">" + canned + "</div>"
                + "<textarea class=\"cm-ta\" data-cm-key=\"r\" name=\"reply\" maxlength=\"2000\" rows=\"3\" required placeholder=\"Write an answer or ask for more information\" aria-label=\"Reply\"></textarea>"
                + "<div class=\"cm-bar\">" + afterStatus(item) + AdmKit.button("filled", "send", "Send reply", "data-cm-send") + "<span class=\"cm-count\" data-cm-count style=\"margin:0\">0 / 2000</span><span class=\"sp\"></span>"
                + deleteButton("Delete this ticket?", "del-" + item.id()) + "</div></form>"
                // a form of its own next to this one: nested forms merge in the browser, and a reply would then delete the ticket
                + M3.actionForm("staff_ticket_delete", "id=\"del-" + M3.esc(item.id()) + "\" data-cm-act data-done=\"Deleted\" hidden", "", "ticket_id", item.id());
    }

    private static String deleteForm(StaffPage.Item item, String title) {
        return M3.actionForm("staff_ticket_delete", "data-cm-act data-done=\"Deleted\" style=\"margin:0\"", deleteButton(title, null), "ticket_id", item.id());
    }

    /** @param form id of the form it submits when the button stands inside another form, else null */
    private static String deleteButton(String title, String form) {
        return "<button type=\"submit\" class=\"cm-btn\" data-k=\"text\" aria-label=\"Delete\" title=\"Delete\" " + (form == null ? "" : "formnovalidate form=\"" + M3.esc(form) + "\" ")
                + M3.confirm("delete", title, "It is removed permanently, including all replies.", "Delete", true) + "><span class=\"mi\" aria-hidden=\"true\">delete</span></button>";
    }

    // ------------------------------------------------------------------ forms

    private static String newForms(boolean canModerate) {
        String report = AdmKit.card("flag", "Submit a report", "Staff see it in the inbox at once.",
                "<form action=\"/action\" method=\"post\" class=\"cm-form-stack\">" + M3.hidden("action", "staff_ticket_create")
                        + M3.field("Short title", "<input name=\"title\" required maxlength=\"160\" placeholder=\"What happened?\" autocomplete=\"off\">", "var(--scl)")
                        + M3.field("Player involved", "<input name=\"target_player\" maxlength=\"64\" placeholder=\"Optional\" autocomplete=\"off\">", "var(--scl)")
                        + "<div class=\"cm-fieldrow\">" + M3.field("Category", "<select name=\"category\">" + StaffPage.categoryOptions("player") + "</select>", "var(--scl)")
                        + M3.field("Urgency", "<select name=\"priority\"><option value=\"normal\">Normal</option><option value=\"high\">High</option><option value=\"urgent\">Urgent</option><option value=\"low\">Low</option></select>", "var(--scl)") + "</div>"
                        + M3.field("Report details", "<textarea name=\"body\" rows=\"6\" required maxlength=\"7900\" placeholder=\"Add names, time, location and what staff should check.\"></textarea>", "var(--scl)")
                        + "<div>" + AdmKit.button("filled", "send", "Submit report", null) + "</div></form>");
        String note = canModerate ? AdmKit.card("sticky_note_2", "Private staff note", "Only staff can read it. Good for context about a player.",
                "<form action=\"/action\" method=\"post\" class=\"cm-form-stack\">" + M3.hidden("action", "staff_note_create")
                        + M3.field("Player", "<input name=\"target_player\" maxlength=\"64\" placeholder=\"Optional\" autocomplete=\"off\">", "var(--scl)")
                        + M3.field("Note title", "<input name=\"title\" required maxlength=\"160\" placeholder=\"Context\" autocomplete=\"off\">", "var(--scl)")
                        + M3.field("Note", "<textarea name=\"body\" rows=\"6\" required maxlength=\"7900\" placeholder=\"What should staff remember?\"></textarea>", "var(--scl)")
                        + "<div>" + AdmKit.button("tonal", "add_task", "Save note", null) + "</div></form>") : "";
        return "<div class=\"cm-grid\"><div class=\"cm-col\">" + report + "</div><div class=\"cm-col\">" + note + "</div></div>";
    }

    private static String pager(String view, int page, int pages, String search, String status, String cat) {
        if (pages <= 1) {
            return "";
        }
        String base = "/staff?view=" + view + "&amp;q=" + url(search) + "&amp;status=" + url(status) + "&amp;cat=" + url(cat) + "&amp;page=";
        return "<nav class=\"cm-pager\" aria-label=\"Pages\">" + (page > 1 ? "<a class=\"cm-btn\" data-k=\"tonal\" data-m3-soft href=\"" + base + (page - 1) + "\"><span class=\"mi\">chevron_left</span>Previous</a>"
                : "<span class=\"cm-btn\" data-k=\"tonal\" aria-disabled=\"true\"><span class=\"mi\">chevron_left</span>Previous</span>")
                + "<span class=\"cm-count-pill\">" + page + " / " + pages + "</span>"
                + (page < pages ? "<a class=\"cm-btn\" data-k=\"tonal\" data-m3-soft href=\"" + base + (page + 1) + "\">Next<span class=\"mi\">chevron_right</span></a>"
                : "<span class=\"cm-btn\" data-k=\"tonal\" aria-disabled=\"true\">Next<span class=\"mi\">chevron_right</span></span>") + "</nav>";
    }

    // ------------------------------------------------------------------ small helpers

    static String statusLabel(String status) {
        String value = status == null ? "" : status.toLowerCase(Locale.ROOT);
        return "waiting_player".equals(value) ? "Waiting for player" : capitalize(value);
    }

    static String capitalize(String value) {
        return value == null || value.isEmpty() ? "" : Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }

    static String statusTone(String status) {
        return switch (status == null ? "" : status.toLowerCase(Locale.ROOT)) {
            case "reviewing" -> "warn";
            case "waiting_player" -> "tertiary";
            case "resolved" -> "ok";
            case "dismissed" -> "";
            default -> "primary";
        };
    }

    static String statusIcon(String status) {
        return switch (status == null ? "" : status.toLowerCase(Locale.ROOT)) {
            case "reviewing" -> "manage_search";
            case "waiting_player" -> "hourglass_top";
            case "resolved" -> "task_alt";
            case "dismissed" -> "block";
            default -> "flag";
        };
    }

    static String priorityTone(String priority) {
        String value = priority == null ? "" : priority.toLowerCase(Locale.ROOT);
        return value.contains("urgent") ? "err" : value.contains("high") ? "warn" : "";
    }

    static String query(String raw, String key) {
        if (raw == null) {
            return "";
        }
        for (String pair : raw.split("&")) {
            String[] parts = pair.split("=", 2);
            if (parts.length > 0 && key.equals(parts[0])) {
                try {
                    return parts.length == 2 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "";
                } catch (RuntimeException ex) {
                    return "";
                }
            }
        }
        return "";
    }

    static int integer(String raw, int fallback) {
        try {
            return Integer.parseInt(raw);
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    static String url(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    /** The fixed English texts of this page for the translation list. */
    static final List<String> TEXTS = List.of("Tickets", "Inbox", "My tickets", "New report", "Staff notes", "Report links", "Report link", "ticket waiting", "tickets waiting", "Inbox is clear",
            "Nothing open", "Reports from players and staff, and tickets from the public form. Pick one, read the conversation, answer or close it.", "Your own reports and how far staff are with them.",
            "Open", "In review", "Waiting for player", "Closed", "Search title, player, author or text", "All", "Notes", "Reply", "Status", "Status updated", "Reply sent", "Deleted",
            "Send reply", "Write an answer or ask for more information", "Delete this note?", "Delete this ticket?", "It is removed permanently, including all replies.", "Delete",
            "No staff notes", "Nothing matches", "No reports yet", "Private notes about players show up here.", "Try another word or show all statuses.",
            "Reports from players and staff, and tickets from the public form, show up here.", "Clear the filter", "Write a report", "The player this is about",
            "Staff note", "Report", "Submit a report", "Staff see it in the inbox at once.", "Short title", "What happened?", "Player involved", "Optional", "Category", "Urgency", "Normal", "High",
            "Urgent", "Low", "Report details", "Add names, time, location and what staff should check.", "Submit report", "Private staff note", "Only staff can read it. Good for context about a player.",
            "Player", "Note title", "Context", "Note", "What should staff remember?", "Save note", "Previous", "Next", "Back to the list", "Move", "Resolve", "Resolved", "Reviewing", "Dismissed",
            "Thank you for the report. We are looking into it.", "Could you send more details, for example the time, the place and a screenshot?", "We checked and took action. Thank you for helping.",
            "We could not confirm this. If it happens again, please send a new report.");
}
