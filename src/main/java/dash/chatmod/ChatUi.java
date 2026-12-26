package dash.chatmod;

import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.web.M3;
import dash.web.adp.AdpUi;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** The pages of chat moderation. Everything that comes from a player or a form is escaped with {@link M3#esc}. Platform free. */
final class ChatUi {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter FULL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);
    private static final String P = ChatModerationModule.PAGE;

    private ChatUi() {
    }

    private static final Map<String, String> MESSAGES = Map.ofEntries(
            Map.entry("enabled", "Chat moderation is on."), Map.entry("disabled", "Chat moderation is off."),
            Map.entry("added", "The rule was added."), Map.entry("saved", "Saved."), Map.entry("presets", "Presets saved."), Map.entry("removed", "The rule was removed."),
            Map.entry("norule", "That rule does not exist."), Map.entry("badrule", "The rule is not valid."), Map.entry("badminutes", "Enter the mute length in minutes (1 to 10080)."),
            Map.entry("regexadmin", "Only the main admin can add, change or remove expression rules."), Map.entry("full", "The list of rules is full."),
            Map.entry("toofast", "Too many changes in a short time. Wait a moment."), Map.entry("badname", "That is not a valid player name."),
            Map.entry("unavailable", "Chat moderation is not available right now."), Map.entry("reasonneeded", "A reason is required for this."),
            Map.entry("warned", "The warning was sent."), Map.entry("muted", "The player is muted."), Map.entry("unmuted", "The player can chat again."),
            Map.entry("notmuted", "That player is not muted or not known."), Map.entry("unknownplayer", "The server does not know that player yet."),
            Map.entry("kicked", "The player was kicked."), Map.entry("banned", "The player was banned."), Map.entry("offline", "The player is not online."),
            Map.entry("nokick", "You may not kick players."), Map.entry("noban", "You may not ban players."), Map.entry("badaction", "Unknown action."));

    static final List<String> TEXTS = new ArrayList<>(List.of(
            "Chat moderation", "Overview", "Suspicious players", "Live feed", "Mutes", "Rules", "Settings", "Chat moderation is off", "Chat moderation is on",
            "Switch chat moderation on", "Switch chat moderation off", "Switch chat moderation on?", "Switch chat moderation off?",
            "Messages are checked against your rules once it is on. Nothing is sent to anybody outside this server.",
            "Add a rule", "Whole word", "Fragment inside words", "Expression (main admin only)", "Block the message", "Replace with ***", "Warn the player", "Mute the player",
            "Only tell staff", "Word, fragment or expression", "Mute length (minutes)", "Tell staff on every hit", "Add rule", "Remove", "Switch on", "Switch off",
            "The message goes through unchanged. Only a line is written to the log (Live feed).", "Test a message", "Test", "No rule or protection reacts to this text.", "Offending messages", "Time", "Player", "Rule", "Message", "Action", "Score",
            "Blocked", "Rapid joins", "Last hit", "Open", "Search players", "Search", "Nobody looks suspicious.", "Mute", "Unmute", "Warn", "Kick", "Ban",
            "Reason", "Minutes", "Send warning", "Mute for", "Staff actions", "Currently muted", "Nobody is muted.", "Mute a player", "Player name",
            "Pause", "Category", "All categories", "Filter text", "Save settings", "Your account may not switch chat moderation on or off.",
            "Messages blocked in 24 hours", "Players muted now", "Rules active", "Entries in the log", "Players tracked in memory", "Last offences",
            "Kicked players see the reason", "Timeline", "No entries.", "Back to the list", "This player has no entries in the log.",
            "Banned players cannot rejoin until the ban is lifted.", "Expression rules can freeze a chat when written badly. They are limited and tested, and only the main admin can add them.",
            "Enter the player and a reason, then choose the action."));

    static {
        TEXTS.addAll(MESSAGES.values());
        TEXTS.addAll(ChatPresetsUi.TEXTS);
        for (ChatConfig.Def def : ChatConfig.DEFS) {
            TEXTS.add(def.group());
            TEXTS.add(def.label());
            if (!def.help().isEmpty()) {
                TEXTS.add(def.help());
            }
        }
    }

    private static String time(long millis) {
        return millis <= 0 ? "-" : STAMP.format(Instant.ofEpochMilli(millis));
    }

    private static String ago(long millis, long now) {
        long s = Math.max(0, (now - millis) / 1000);
        if (s < 90) {
            return s + " s ago";
        }
        if (s < 5400) {
            return (s / 60) + " min ago";
        }
        if (s < 172_800) {
            return (s / 3600) + " h ago";
        }
        return (s / 86_400) + " days ago";
    }

    static String tone(String category) {
        return switch (category) {
            case "MUTE" -> "err";
            case "WORD", "INVITE", "LINK", "IP" -> "warn";
            case "MUTED", "JOIN" -> "neutral";
            default -> "info";
        };
    }

    static final String LOG_NOTE = "The message goes through unchanged. Only a line is written to the log (Live feed).";

    private static String tabs(String view) {
        String[][] items = {{P, "dashboard", "Overview"}, {P + "?v=players", "gpp_maybe", "Suspicious players"}, {P + "?v=feed", "dynamic_feed", "Live feed"},
                {P + "?v=mutes", "voice_over_off", "Mutes"}, {P + "?v=rules", "filter_alt", "Rules"}, {P + "?v=presets", "auto_fix_high", "Presets"}, {P + "?v=settings", "tune", "Settings"}};
        String active = switch (view) {
            case "players", "player" -> P + "?v=players";
            case "feed" -> P + "?v=feed";
            case "mutes" -> P + "?v=mutes";
            case "rules" -> P + "?v=rules";
            case "presets" -> P + "?v=presets";
            case "settings" -> P + "?v=settings";
            default -> P;
        };
        return M3.segLinks(items, active);
    }

    private static String notice(FeatureRequest r) {
        String text = r.query("t");
        String code = r.query("m");
        boolean err = r.query("e") != null;
        if (text != null && !text.isBlank()) {
            return M3.banner(err ? "error" : "check_circle", M3.esc(clip(text, 300)), err ? "err" : "ok");
        }
        if (code != null && MESSAGES.containsKey(code)) {
            return M3.banner(err ? "error" : "check_circle", M3.esc(MESSAGES.get(code)), err ? "err" : "ok");
        }
        return "";
    }

    private static String clip(String text, int max) {
        String t = text == null ? "" : text.replaceAll("\\p{Cntrl}", " ");
        return t.length() > max ? t.substring(0, max) : t;
    }

    // ------------------------------------------------------------------ pages

    static FeatureResponse page(ChatModerationModule m, FeatureRequest r) {
        if (m.store() == null || m.engine() == null) {
            return FeatureResponse.page("Chat moderation", M3.banner("info", "This page is not available right now.", "info"));
        }
        String view = r.query("v") == null ? "overview" : r.query("v");
        StringBuilder html = new StringBuilder(AdpUi.styles("adp-chat.css")).append("<div class=\"adp\">");
        html.append(hero(m, r, view.equals("overview"))).append(notice(r)).append(tabs(view));
        switch (view) {
            case "players" -> html.append(players(m, r));
            case "player" -> html.append(player(m, r));
            case "feed" -> html.append(feed(m));
            case "mutes" -> html.append(mutes(m, r));
            case "rules" -> html.append(rules(m, r, null));
            case "presets" -> html.append(ChatPresetsUi.view(m, r, Presets.read(m.config()), false));
            case "settings" -> html.append(settings(m, r));
            default -> html.append(overview(m, r));
        }
        return FeatureResponse.page("Chat moderation", html.append("</div>").toString());
    }

    /** The presets page showing a preview of the chosen (not yet saved) settings. */
    static FeatureResponse presetsPage(ChatModerationModule m, FeatureRequest r, Presets.Settings chosen) {
        StringBuilder html = new StringBuilder(AdpUi.styles("adp-chat.css")).append("<div class=\"adp\">");
        html.append(hero(m, r, false)).append(tabs("presets")).append(ChatPresetsUi.view(m, r, chosen, true)).append("</div>");
        return FeatureResponse.page("Chat moderation", html.toString());
    }

    static FeatureResponse testPage(ChatModerationModule m, FeatureRequest r) {
        String text = r.form("text") == null ? "" : r.form("text");
        if (text.length() > 300) {
            text = text.substring(0, 300);
        }
        List<ChatEngine.Hit> hits = m.engine() == null ? List.of() : m.engine().inspect(text);
        StringBuilder result = new StringBuilder("<div class=\"cm-bench\">");
        Map<String, String> pats = patterns(m);
        String marked = M3.esc(text);
        for (ChatEngine.Hit hit : hits) {
            String pat = pats.get(hit.rule());
            if (pat == null && hit.rule().startsWith("p-") && hit.detail() != null && hit.detail().contains("found as \"")) {
                String d = hit.detail().substring(hit.detail().indexOf("found as \"") + 10);
                pat = d.substring(0, Math.max(0, d.indexOf('"')));
            }
            if (pat != null && !pat.isBlank() && text.toLowerCase(Locale.ROOT).contains(pat.toLowerCase(Locale.ROOT))) {
                marked = highlight(text, pat);
                break;
            }
        }
        result.append("<article class=\"cm-hit\" data-tone=\"").append(hits.isEmpty() ? "ok" : tone(hits.get(0).category().name())).append("\"><span class=\"cm-av\" data-i=\"2\">").append(M3.esc("T")).append("</span><div class=\"cm-body\">")
                .append("<div class=\"cm-meta\"><b>Your test message</b></div><p class=\"cm-msg\">").append(text.isEmpty() ? "&nbsp;" : marked).append("</p>");
        if (hits.isEmpty()) {
            result.append("<div class=\"cm-act\"><span class=\"material-symbols-rounded\">check_circle</span><span>No rule or protection reacts to this text.</span></div>");
        }
        result.append("</div></article>");
        for (ChatEngine.Hit hit : hits) {
            String pat = pats.get(hit.rule());
            boolean preset = hit.rule().startsWith("p-");
            if (preset) {
                pat = null;
            }
            result.append("<div class=\"cm-hitrow\"><span class=\"material-symbols-rounded\">").append(actionIcon(hit.action().name())).append("</span><span><b>")
                    .append(M3.esc(actionText(hit.action().name()))).append("</b> &middot; ").append(M3.esc(hit.category().name().toLowerCase(Locale.ROOT)))
                    .append(pat == null ? "" : " <code>" + M3.esc(pat) + "</code>").append("<small>").append(preset ? "<b>Why it matched:</b> " : "").append(M3.esc(hit.detail() == null ? "" : hit.detail())).append("</small></span></div>");
        }
        if (!hits.isEmpty() && hits.stream().allMatch(h -> h.action() == Rule.Action.LOG)) {
            result.append("<div class=\"cm-hitrow\"><span class=\"material-symbols-rounded\">history</span><span><b>Only logged</b><small>").append(M3.esc(LOG_NOTE)).append("</small></span></div>");
        }
        result.append("</div>");
        StringBuilder html = new StringBuilder(AdpUi.styles("adp-chat.css")).append("<div class=\"adp\">");
        html.append(hero(m, r, false)).append(tabs("rules")).append(rules(m, r, result.toString())).append("</div>");
        return FeatureResponse.page("Chat moderation", html.toString());
    }

    private static String overview(ChatModerationModule m, FeatureRequest r) {
        long now = m.clock().getAsLong();
        Map<String, String> pats = patterns(m);
        List<ChatStore.HitRow> last = m.store().recent(8, null, null, 0);
        StringBuilder left = new StringBuilder("<section class=\"adp-card\"><h3 class=\"adp-h\">").append(AdpUi.icon("forum"))
                .append("<span class=\"adp-grow\">Latest offences</span><a class=\"adp-btn m3b\" data-kind=\"text\" href=\"").append(P).append("?v=feed\">Live feed</a></h3>");
        if (last.isEmpty()) {
            left.append(AdpUi.empty("mark_chat_read", "Quiet so far", "Blocked messages and mutes show up here as chat bubbles, with the matching words marked.", null));
        } else {
            left.append("<div class=\"cm-chat\">");
            for (ChatStore.HitRow row : last) {
                left.append(hitRow(row, now, pats));
            }
            left.append("</div>");
        }
        left.append("</section>");
        List<Object> sus = m.suspicious(1, 4, null);
        StringBuilder right = new StringBuilder("<section class=\"adp-card\"><h3 class=\"adp-h\">").append(AdpUi.icon("gpp_maybe"))
                .append("<span class=\"adp-grow\">Repeat offenders</span><a class=\"adp-btn m3b\" data-kind=\"text\" href=\"").append(P).append("?v=players\">All</a></h3>");
        if (sus.isEmpty()) {
            right.append(AdpUi.empty("verified_user", "Nobody looks suspicious.", "Players who keep breaking the rules collect a score and appear here.", null));
        } else {
            right.append("<div class=\"cm-offs\">");
            for (Object o : sus) {
                right.append(offender(o, now));
            }
            right.append("</div>");
        }
        right.append("</section>");
        return "<div class=\"cm-two\">" + left + "<div class=\"cm-col\">" + right + "</div></div>";
    }

    /** A player with a score as a card: face, counts, last hit. */
    @SuppressWarnings("unchecked")
    private static String offender(Object o, long now) {
        Map<String, Object> p = (Map<String, Object>) o;
        String level = String.valueOf(p.get("level"));
        String name = String.valueOf(p.get("name"));
        return "<a class=\"cm-off\" data-level=\"" + M3.esc(level) + "\" href=\"" + P + "?v=player&amp;p=" + M3.esc(String.valueOf(p.get("uuid"))) + "\">"
                + AdpUi.avatar(name, String.valueOf(p.get("uuid")), false, 56) + "<span class=\"cm-off-t\"><b>" + M3.esc(name) + "</b>"
                + "<small><i>" + p.get("blocked") + "</i> <span>blocked</span> &middot; <i>" + p.get("mutes") + "</i> <span>mutes</span> &middot; <i>" + p.get("rapidJoins") + "</i> <span>rapid joins</span></small>"
                + "<small>" + M3.esc(ago((Long) p.get("lastHit"), now)) + "</small></span>"
                + AdpUi.chip("Score " + p.get("score"), "high".equals(level) ? "err" : "medium".equals(level) ? "warn" : "neutral", null) + "</a>";
    }

    private static String hero(ChatModerationModule m, FeatureRequest r, boolean tiles) {
        boolean on = m.config().enabled();
        Map<String, Object> d = m.describe();
        String chip = AdpUi.chip(on ? "On" : "Off", on ? "ok" : "neutral", on ? "check_circle" : "do_not_disturb_on");
        String actions;
        if (dash.feature.Manage.may(r)) {
            actions = "<form action=\"" + P + "/enable\" method=\"post\" style=\"margin:0\">" + M3.hidden("on", on ? "0" : "1")
                    + M3.button(on ? "outline" : "filled", on ? "power_settings_new" : "play_arrow", on ? "Switch off" : "Switch on",
                    M3.confirm("forum", on ? "Switch chat moderation off?" : "Switch chat moderation on?",
                            on ? "Chat messages are no longer checked." : "Chat messages are checked and blocked, replaced, warned or muted by your rules.", on ? "Switch off" : "Switch on", false))
                    + "</form>";
        } else {
            actions = "<span class=\"adp-sub\">Your account may not switch chat moderation on or off.</span>";
        }
        String t = !tiles ? null : AdpUi.tile("block", String.valueOf(d.getOrDefault("hits24h", 0L)), "Messages blocked in 24 hours", null)
                + AdpUi.tile("voice_over_off", String.valueOf(d.get("activeMutes")), "Players muted now", null)
                + AdpUi.tile("filter_alt", String.valueOf(d.get("rules")), "Rules active", null)
                + AdpUi.tile("history", String.valueOf(d.getOrDefault("hitsStored", 0L)), "Entries in the log", null);
        return AdpUi.hero("tertiary", "forum", on ? "Chat is protected" : "Chat is open",
                M3.esc(on ? "Messages are checked against your rules before other players see them. Nothing is sent to anybody outside this server."
                        : "Nothing is checked right now. Switch it on to filter messages with your rules."), chip, actions, t);
    }

    private static String stat(String label, String value) {
        return "<div style=\"background:var(--bg);border-radius:20px;padding:14px 16px\"><div style=\"font-size:26px;font-weight:700\">" + M3.esc(value)
                + "</div><div style=\"font-size:13px;color:var(--onv)\">" + M3.esc(label) + "</div></div>";
    }

    /** Rule id to pattern, so that a hit can be shown with the matching words marked. */
    private static Map<String, String> patterns(ChatModerationModule m) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Rule rule : m.rules().list()) {
            out.put(rule.id(), rule.pattern());
        }
        return out;
    }

    /** The message with the part that matched a word rule marked. Everything is escaped. */
    static String highlight(String text, String pattern) {
        String t = text == null ? "" : text;
        if (pattern == null || pattern.isBlank()) {
            return M3.esc(t);
        }
        int at = t.toLowerCase(Locale.ROOT).indexOf(pattern.toLowerCase(Locale.ROOT));
        if (at < 0) {
            return M3.esc(t);
        }
        return M3.esc(t.substring(0, at)) + "<mark>" + M3.esc(t.substring(at, at + pattern.length())) + "</mark>" + M3.esc(t.substring(at + pattern.length()));
    }

    private static String actionText(String action) {
        String a = action == null ? "" : action.toLowerCase(Locale.ROOT);
        if (a.contains("block")) {
            return "Message blocked";
        }
        if (a.contains("replace")) {
            return "Replaced with ***";
        }
        if (a.contains("warn")) {
            return "Player warned";
        }
        if (a.contains("mute")) {
            return "Player muted";
        }
        if (a.contains("notify")) {
            return "Staff told";
        }
        if (a.equals("log")) {
            return "Only logged";
        }
        return a.isEmpty() ? "Logged" : a;
    }

    private static String actionIcon(String action) {
        String a = action == null ? "" : action.toLowerCase(Locale.ROOT);
        return a.contains("block") ? "block" : a.contains("replace") ? "edit_off" : a.contains("warn") ? "campaign" : a.contains("mute") ? "voice_over_off" : "visibility";
    }

    private static String letterAv(String name) {
        String n = name == null || name.isEmpty() ? "?" : name;
        return "<span class=\"cm-av\" data-i=\"" + Math.floorMod(M3.indexFor(n), 6) + "\">" + M3.esc(n.substring(0, 1).toUpperCase(Locale.ROOT)) + "</span>";
    }

    /** One hit as a chat bubble: who said it, the message with the match marked, and what was done about it. */
    static String hitRow(ChatStore.HitRow row, long now, Map<String, String> patterns) {
        String name = row.name() == null ? "?" : row.name();
        String who = row.uuid() == null ? M3.esc(name) : "<a href=\"" + P + "?v=player&amp;p=" + M3.esc(row.uuid()) + "\">" + M3.esc(name) + "</a>";
        String pattern = row.rule() == null ? null : patterns.get(row.rule());
        String text = row.text() == null || row.text().isEmpty() ? "" : "<p class=\"cm-msg\">" + highlight(row.text(), pattern) + "</p>";
        String cat = row.category() == null ? "" : row.category().toLowerCase(Locale.ROOT);
        return "<article class=\"cm-hit\" data-tone=\"" + tone(row.category() == null ? "" : row.category()) + "\">" + letterAv(name)
                + "<div class=\"cm-body\"><div class=\"cm-meta\"><b>" + who + "</b><time title=\"" + M3.esc(time(row.time())) + "\">" + M3.esc(ago(row.time(), now)) + "</time><span class=\"cm-cat\">" + M3.esc(cat) + "</span></div>"
                + text + "<div class=\"cm-act\"><span class=\"material-symbols-rounded\">" + actionIcon(row.action()) + "</span><span>" + M3.esc(actionText(row.action())) + "</span>"
                + (pattern == null || pattern.isEmpty() ? "" : "<code>" + M3.esc(pattern) + "</code>") + "</div></div></article>";
    }

    // ------------------------------------------------------------------ suspicious players

    private static String players(ChatModerationModule m, FeatureRequest r) {
        String q = r.query("q") == null ? "" : clip(r.query("q"), 40);
        long now = m.clock().getAsLong();
        List<Object> list = m.suspicious(1, 100, q.isBlank() ? null : q);
        StringBuilder b = new StringBuilder();
        b.append("<form method=\"get\" action=\"").append(P).append("\" class=\"cm-search\">").append(M3.hidden("v", "players"))
                .append("<label class=\"adp-search\">").append(AdpUi.icon("search")).append("<input name=\"q\" maxlength=\"40\" value=\"").append(M3.esc(q)).append("\" autocomplete=\"off\" placeholder=\"Search players\" aria-label=\"Search players\"></label>")
                .append(M3.button("tonal", "search", "Search", null)).append("</form>");
        if (list.isEmpty()) {
            b.append(AdpUi.empty("verified_user", "Nobody looks suspicious.", "Players who keep breaking the rules collect a score and appear here.", null));
        } else {
            b.append("<div class=\"cm-offs cm-offs-wide\">");
            for (Object o : list) {
                b.append(offender(o, now));
            }
            b.append("</div>");
        }
        return "<section class=\"adp-card\"><h3 class=\"adp-h\">" + AdpUi.icon("gpp_maybe") + "<span class=\"adp-grow\">Suspicious players</span>" + AdpUi.chip("last 7 days", "neutral", null) + "</h3>" + b + "</section>";
    }

    private static String player(ChatModerationModule m, FeatureRequest r) {
        String uuidText = r.query("p") == null ? "" : r.query("p");
        UUID uuid;
        try {
            uuid = UUID.fromString(uuidText);
        } catch (IllegalArgumentException ex) {
            return M3.banner("error", "That is not a valid player.", "err");
        }
        long now = m.clock().getAsLong();
        List<ChatStore.HitRow> rows = m.store().forPlayer(uuid.toString(), 200);
        String name = rows.isEmpty() ? "Unknown player" : rows.get(0).name();
        List<Scoring.Event> events = new ArrayList<>();
        for (ChatStore.HitRow row : rows) {
            try {
                if (now - row.time() <= 7L * 86_400_000L) {
                    events.add(new Scoring.Event(row.time(), ChatEngine.Category.valueOf(row.category())));
                }
            } catch (IllegalArgumentException ignored) {
                // an unknown category is not scored
            }
        }
        Scoring.Score score = Scoring.compute(events, now);
        ChatEngine.Mute mute = m.engine().activeMute(uuid);
        StringBuilder b = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px\">");
        b.append("<div><a class=\"adp-btn m3b\" data-kind=\"text\" href=\"").append(P).append("?v=players\">").append(AdpUi.icon("arrow_back")).append("<span>Back to the list</span></a></div>");
        StringBuilder head = new StringBuilder();
        head.append(M3.row("person", M3.esc(name), M3.esc(uuid.toString()) + " &middot; " + score.blocked() + " blocked, " + score.mutes() + " mutes, " + score.rapidJoins() + " rapid joins (7 days)",
                M3.chip("Score " + score.points(), score.level() == Scoring.Level.HIGH ? "err" : score.level() == Scoring.Level.MEDIUM ? "warn" : "neutral"), null));
        if (mute != null) {
            head.append(M3.row("voice_over_off", "Muted until " + M3.esc(FULL.format(Instant.ofEpochMilli(mute.until()))),
                    M3.esc((mute.automatic() ? "Automatic: " : "By " + mute.by() + ": ") + mute.reason()), M3.chip("Muted", "err"), null));
        }
        b.append(M3.section("person", "Player", null, "<div style=\"display:flex;flex-direction:column;gap:8px\">" + head + "</div>"));
        if (r.can(ChatModerationModule.WRITE)) {
            b.append(M3.section("admin_panel_settings", "Staff actions", null, actions(m, r, name, uuid.toString(), mute != null)));
        }
        StringBuilder timeline = new StringBuilder("<div class=\"cm-chat\">");
        if (rows.isEmpty()) {
            timeline.append(M3.empty("check_circle", "This player has no entries in the log.", null));
        }
        Map<String, String> pats = patterns(m);
        for (ChatStore.HitRow row : rows) {
            timeline.append(hitRow(row, now, pats));
        }
        b.append(M3.section("timeline", "Timeline", null, timeline.append("</div>").toString()));
        return b.append("</div>").toString();
    }

    private static String actions(ChatModerationModule m, FeatureRequest r, String name, String uuid, boolean muted) {
        String hidden = M3.hidden("name", name) + M3.hidden("uuid", uuid) + M3.hidden("from_player", "1");
        StringBuilder b = new StringBuilder("<div style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(260px,1fr));gap:12px\">");
        b.append(form("warn", hidden, M3.field("Reason", "<input name=\"reason\" maxlength=\"160\" autocomplete=\"off\">", "var(--scl)"), M3.button("tonal", "campaign", "Send warning", null)));
        b.append(form("mute", hidden, M3.field("Minutes", "<input name=\"minutes\" inputmode=\"numeric\" value=\"10\">", "var(--scl)")
                + M3.field("Reason", "<input name=\"reason\" maxlength=\"160\" autocomplete=\"off\">", "var(--scl)"), M3.button("tonal", "voice_over_off", "Mute", null)));
        if (muted) {
            b.append(form("unmute", hidden, "", M3.button("filled", "record_voice_over", "Unmute", null)));
        }
        if (r.can("dash.web.players.kick")) {
            b.append(form("kick", hidden, M3.field("Reason", "<input name=\"reason\" maxlength=\"160\" autocomplete=\"off\">", "var(--scl)"),
                    M3.button("warn", "logout", "Kick", M3.confirm("logout", "Kick " + name + "?", "The player is disconnected and sees the reason.", "Kick", false))));
        }
        if (r.can("dash.web.players.ban")) {
            b.append(form("ban", hidden, M3.field("Reason", "<input name=\"reason\" maxlength=\"160\" autocomplete=\"off\">", "var(--scl)"),
                    M3.button("danger", "block", "Ban", M3.confirm("block", "Ban " + name + "?", "Banned players cannot rejoin until the ban is lifted.", "Ban", true))));
        }
        return b.append("</div>").toString();
    }

    private static String form(String what, String hidden, String fields, String button) {
        return "<form action=\"" + P + "/act\" method=\"post\" style=\"display:flex;flex-direction:column;gap:10px;margin:0;padding:12px;background:var(--bg);border-radius:20px\">"
                + M3.hidden("do", what) + hidden + fields + "<div>" + button + "</div></form>";
    }

    // ------------------------------------------------------------------ feed

    private static String feed(ChatModerationModule m) {
        long now = m.clock().getAsLong();
        List<ChatStore.HitRow> rows = m.store().recent(100, null, null, 0);
        Map<String, String> pats = patterns(m);
        StringBuilder b = new StringBuilder();
        b.append("<div class=\"cm-bar\">")
                .append("<div class=\"adp-sel\">").append(AdpUi.icon("category")).append("<select id=\"cm-cat\" aria-label=\"Category\" data-m3-pill=\"44\" data-m3-pill-fill><option value=\"\">All categories</option>"
                        + "<option>WORD</option><option>LINK</option><option>INVITE</option><option>IP</option><option>REPEAT</option><option>FLOOD</option>"
                        + "<option>CAPS</option><option>SIMILAR</option><option>MUTE</option><option>MUTED</option><option>JOIN</option></select></div>")
                .append("<label class=\"adp-search\">").append(AdpUi.icon("search")).append("<input id=\"cm-q\" maxlength=\"40\" autocomplete=\"off\" placeholder=\"Filter text\" aria-label=\"Filter text\"></label>")
                .append("<label class=\"cm-chk\"><input type=\"checkbox\" id=\"cm-pause\"> <span>Pause</span></label></div>");
        b.append("<div id=\"cm-feed\" class=\"cm-chat\">");
        for (ChatStore.HitRow row : rows) {
            b.append(hitRow(row, now, pats));
        }
        if (rows.isEmpty()) {
            b.append(AdpUi.empty("mark_chat_read", "Quiet so far", "New hits appear here within a few seconds.", null));
        }
        b.append("</div>");
        StringBuilder pj = new StringBuilder("{");
        for (Map.Entry<String, String> e : pats.entrySet()) {
            if (pj.length() > 1) {
                pj.append(',');
            }
            pj.append('"').append(e.getKey().replace("\\", "\\\\").replace("\"", "\\\"")).append("\":\"")
                    .append(e.getValue().replace("\\", "\\\\").replace("\"", "\\\"").replace("<", "\\u003c").replace("\n", " ")).append('"');
        }
        pj.append('}');
        b.append("<script>(function(){var feed=document.getElementById('cm-feed'),cat=document.getElementById('cm-cat'),q=document.getElementById('cm-q'),pause=document.getElementById('cm-pause');var pats=").append(pj).append(";")
                .append("var last=").append(rows.isEmpty() ? 0 : rows.get(0).id()).append(",busy=false,key='';")
                .append("var T=window.__dashT||function(x){return x;};")
                .append("function el(t,c){var e=document.createElement(t);if(c)e.className=c;return e;}")
                .append("function act(a){a=String(a||'').toLowerCase();return a.indexOf('block')>=0?['block','Message blocked']:a.indexOf('replace')>=0?['edit_off','Replaced with ***']:a.indexOf('warn')>=0?['campaign','Player warned']:a.indexOf('mute')>=0?['voice_over_off','Player muted']:a.indexOf('notify')>=0?['visibility','Staff told']:['visibility',a||'Logged'];}")
                .append("function tone(c){c=String(c||'');return c==='MUTE'?'err':/^(WORD|INVITE|LINK|IP)$/.test(c)?'warn':/^(MUTED|JOIN)$/.test(c)?'neutral':'info';}")
                .append("function row(x){var d=el('article','cm-hit');d.setAttribute('data-tone',tone(x.category));var av=el('span','cm-av');var n=x.name||'?';var h=0;for(var i=0;i<n.length;i++)h=(h*31+n.charCodeAt(i))%6;av.setAttribute('data-i',h);av.textContent=n.charAt(0).toUpperCase();d.appendChild(av);")
                .append("var body=el('div','cm-body'),meta=el('div','cm-meta'),b=el('b');if(x.uuid){var a=el('a');a.href='").append(P).append("?v=player&p='+encodeURIComponent(x.uuid);a.textContent=n;b.appendChild(a);}else b.textContent=n;meta.appendChild(b);")
                .append("var tm=el('time');tm.textContent=new Date(x.time).toISOString().slice(11,19);meta.appendChild(tm);var cc=el('span','cm-cat');cc.textContent=String(x.category||'').toLowerCase();meta.appendChild(cc);body.appendChild(meta);")
                .append("var pat=pats[x.rule]||'';if(x.text){var p=el('p','cm-msg');var t=x.text,at=pat?t.toLowerCase().indexOf(pat.toLowerCase()):-1;if(at>=0){p.appendChild(document.createTextNode(t.slice(0,at)));var mk=el('mark');mk.textContent=t.slice(at,at+pat.length);p.appendChild(mk);p.appendChild(document.createTextNode(t.slice(at+pat.length)));}else p.textContent=t;body.appendChild(p);}")
                .append("var ac=el('div','cm-act');var ic=el('span','material-symbols-rounded');var A=act(x.action);ic.textContent=A[0];ac.appendChild(ic);var tx=el('span');tx.textContent=T(A[1]);ac.appendChild(tx);if(pat){var cd=el('code');cd.textContent=pat;ac.appendChild(cd);}body.appendChild(ac);d.appendChild(body);return d;}")
                .append("function reset(){while(feed.firstChild)feed.removeChild(feed.firstChild);last=0;}")
                .append("function tick(){if(busy||pause.checked||document.hidden)return;var k=cat.value+'|'+q.value;if(k!==key){key=k;reset();}busy=true;")
                .append("fetch((window.dashBasePath||'')+'/api/chat-moderation/feed?after='+last+'&category='+encodeURIComponent(cat.value)+'&q='+encodeURIComponent(q.value),{credentials:'same-origin'})")
                .append(".then(function(r){return r.ok?r.json():null;}).then(function(j){busy=false;if(!j||!j.rows)return;var e=feed.querySelector('.adp-empty');if(e&&j.rows.length)e.remove();j.rows.slice().reverse().forEach(function(x){feed.insertBefore(row(x),feed.firstChild);});")
                .append("if(j.last>last)last=j.last;while(feed.childNodes.length>200)feed.removeChild(feed.lastChild);}).catch(function(){busy=false;});}")
                .append("cat.addEventListener('change',tick);q.addEventListener('input',tick);setInterval(tick,3000);})();</script>");
        return "<section class=\"adp-card\"><h3 class=\"adp-h\">" + AdpUi.icon("dynamic_feed") + "<span class=\"adp-grow\">Live feed</span>" + AdpUi.chip("updates every 3 seconds", "neutral", "sync") + "</h3>" + b + "</section>";
    }

    // ------------------------------------------------------------------ mutes

    private static String mutes(ChatModerationModule m, FeatureRequest r) {
        long now = m.clock().getAsLong();
        StringBuilder b = new StringBuilder();
        List<ChatEngine.Mute> list = m.engine().activeMutes();
        boolean write = r.can(ChatModerationModule.WRITE);
        if (list.isEmpty()) {
            b.append(AdpUi.empty("record_voice_over", "Nobody is muted", "Everyone can talk. Mutes from rules and from staff appear here with the time left.", null));
        } else {
            b.append("<div class=\"cm-offs cm-offs-wide\">");
            for (ChatEngine.Mute mute : list) {
                String unmute = write ? "<form action=\"" + P + "/act\" method=\"post\" style=\"margin:0\">" + M3.hidden("do", "unmute") + M3.hidden("name", mute.name()) + M3.hidden("uuid", mute.uuid().toString())
                        + M3.button("tonal", "record_voice_over", "Unmute", null) + "</form>" : "";
                long left = Math.max(1, (mute.until() - now + 59_999) / 60_000);
                b.append("<div class=\"cm-off cm-mute\">").append(AdpUi.avatar(mute.name(), mute.uuid().toString(), false, 56)).append("<span class=\"cm-off-t\"><b><a href=\"").append(P).append("?v=player&amp;p=")
                        .append(M3.esc(mute.uuid().toString())).append("\">").append(M3.esc(mute.name())).append("</a></b><small>").append(M3.esc((mute.automatic() ? "Automatic: " : "By " + mute.by() + ": ") + mute.reason()))
                        .append("</small><small><i>").append(left).append("</i> <span>min left</span></small></span>").append(unmute).append("</div>");
            }
            b.append("</div>");
        }
        if (write) {
            b.append("<form action=\"").append(P).append("/act\" method=\"post\" class=\"cm-addrow\">").append(M3.hidden("do", "mute"))
                    .append("<div style=\"flex:1 1 160px\">").append(M3.field("Player name", "<input name=\"name\" maxlength=\"17\" autocomplete=\"off\">", "var(--scl)")).append("</div>")
                    .append("<div style=\"flex:0 1 110px\">").append(M3.field("Minutes", "<input name=\"minutes\" inputmode=\"numeric\" value=\"10\">", "var(--scl)")).append("</div>")
                    .append("<div style=\"flex:1 1 200px\">").append(M3.field("Reason", "<input name=\"reason\" maxlength=\"160\" autocomplete=\"off\">", "var(--scl)")).append("</div>")
                    .append(M3.button("filled", "voice_over_off", "Mute", null)).append("</form>");
        }
        return "<section class=\"adp-card\"><h3 class=\"adp-h\">" + AdpUi.icon("voice_over_off") + "<span class=\"adp-grow\">Currently muted</span>"
                + AdpUi.chip(String.valueOf(list.size()), list.isEmpty() ? "neutral" : "warn", null) + "</h3>" + b + "</section>";
    }

    // ------------------------------------------------------------------ rules

    private static String kindPhrase(Rule.Kind kind) {
        return switch (kind) {
            case WORD -> "contains the word";
            case CONTAINS -> "contains the fragment";
            case REGEX -> "matches the expression";
        };
    }

    private static String actionPhrase(Rule rule) {
        return switch (rule.action()) {
            case LOG -> "only write it to the log";
            case NOTIFY -> "only tell staff";
            case WARN -> "warn the player";
            case REPLACE -> "replace it with ***";
            case BLOCK -> "block it";
            case MUTE -> "mute the player";
        };
    }

    private static String rules(ChatModerationModule m, FeatureRequest r, String testResult) {
        boolean admin = r.isMainAdmin();
        StringBuilder b = new StringBuilder();
        if (r.can(ChatModerationModule.WRITE)) {
            b.append("<form action=\"").append(P).append("/rule-add\" method=\"post\" class=\"cm-addrule\">")
                    .append("<div class=\"cm-f cm-f-w\">").append(M3.field("Word, fragment or expression", "<input name=\"pattern\" maxlength=\"120\" autocomplete=\"off\">", "var(--scl)")).append("</div>")
                    .append("<div class=\"cm-f\">").append(M3.field("Kind", "<select name=\"kind\"><option value=\"word\">Whole word</option><option value=\"contains\">Fragment inside words</option>"
                            + (admin ? "<option value=\"regex\">Expression (main admin only)</option>" : "") + "</select>", "var(--scl)")).append("</div>")
                    .append("<div class=\"cm-f\">").append(M3.field("Action", "<select name=\"action\"><option value=\"block\">Block the message</option><option value=\"replace\">Replace with ***</option>"
                            + "<option value=\"warn\">Warn the player</option><option value=\"mute\">Mute the player</option><option value=\"notify\">Only tell staff</option></select>", "var(--scl)")).append("</div>")
                    .append("<div class=\"cm-f cm-f-s\">").append(M3.field("Mute minutes", "<input name=\"minutes\" inputmode=\"numeric\" value=\"10\">", "var(--scl)")).append("</div>")
                    .append("<label class=\"cm-chk\"><input type=\"checkbox\" name=\"notify\" value=\"1\"> <span>Tell staff on every hit</span></label>")
                    .append(M3.button("filled", "add", "Add rule", null)).append("</form>");
            if (!admin) {
                b.append("<p class=\"adp-sub\">Expression rules can freeze a chat when written badly. They are limited and tested, and only the main admin can add them.</p>");
            }
        }
        StringBuilder list = new StringBuilder("<div class=\"cm-rules\">");
        List<Rule> all = m.rules().list();
        if (all.isEmpty()) {
            list.append(AdpUi.empty("filter_alt", "No rules yet", "Add a word above. Spaced-out, stretched and leetspeak spellings are caught automatically.", null));
        }
        for (Rule rule : all) {
            boolean canEdit = r.can(ChatModerationModule.WRITE) && (rule.kind() != Rule.Kind.REGEX || admin);
            String controls = canEdit
                    ? "<form action=\"" + P + "/rule-toggle\" method=\"post\" style=\"margin:0\">" + M3.hidden("id", rule.id()) + M3.button("tonal", rule.enabled() ? "pause" : "play_arrow", rule.enabled() ? "Switch off" : "Switch on", null) + "</form>"
                    + "<form action=\"" + P + "/rule-delete\" method=\"post\" style=\"margin:0\">" + M3.hidden("id", rule.id())
                    + M3.button("danger", "delete", "Remove", M3.confirm("delete", "Remove this rule?", "It stops filtering at once.", "Remove", true)) + "</form>" : "";
            String stopped = m.ruleSet().disabledByBudget(rule.id()) ? AdpUi.chip("stopped: too slow", "err", "speed") : "";
            list.append("<article class=\"cm-rule\" data-on=\"").append(rule.enabled() ? "1" : "0").append("\" data-act=\"").append(rule.action().name().toLowerCase(Locale.ROOT)).append("\">")
                    .append("<span class=\"cm-ric\"><span class=\"material-symbols-rounded\">").append(actionIcon(rule.action().name())).append("</span></span><div class=\"cm-rs\"><p><span>When a message</span> <span>")
                    .append(kindPhrase(rule.kind())).append("</span> <code>").append(M3.esc(rule.pattern())).append("</code>, <b>").append(actionPhrase(rule)).append("</b>.</p><div class=\"cm-rmeta\">")
                    .append(rule.enabled() ? AdpUi.chip("On", "ok", null) : AdpUi.chip("Off", "neutral", null))
                    .append(rule.action() == Rule.Action.MUTE ? AdpUi.chip(rule.muteMinutes() + " min", "warn", "timer") : "")
                    .append(rule.tellStaff() ? AdpUi.chip("tells staff", "info", "notifications") : "").append(stopped).append("</div></div><div class=\"cm-rctl\">").append(controls).append("</div></article>");
        }
        for (String problem : m.ruleSet().problems()) {
            list.append(M3.banner("error", M3.esc(problem), "err"));
        }
        b.append(list.append("</div>"));
        String section = "<section class=\"adp-card\"><h3 class=\"adp-h\">" + AdpUi.icon("filter_alt") + "<span class=\"adp-grow\">Rules</span>" + AdpUi.chip(all.size() + " / " + RuleSet.MAX_RULES, "neutral", null) + "</h3>" + b + "</section>";
        StringBuilder test = new StringBuilder();
        if (r.can(ChatModerationModule.WRITE)) {
            test.append("<form action=\"").append(P).append("/test\" method=\"post\" class=\"cm-addrow\"><div style=\"flex:1 1 260px\">")
                    .append(M3.field("Test a message", "<input name=\"text\" maxlength=\"300\" autocomplete=\"off\">", "var(--scl)")).append("</div>").append(M3.button("tonal", "science", "Test", null)).append("</form>");
            if (testResult != null) {
                test.append(testResult);
            }
        }
        return section + (test.length() == 0 ? "" : "<section class=\"adp-card\"><h3 class=\"adp-h\">" + AdpUi.icon("science") + "<span class=\"adp-grow\">Test a message</span></h3>"
                + "<p class=\"adp-sub\">Type what a player might say. The part that matches a rule is marked, with the action it would trigger.</p>" + test + "</section>");
    }

    // ------------------------------------------------------------------ settings

    private static String settings(ChatModerationModule m, FeatureRequest r) {
        boolean write = r.can(ChatModerationModule.WRITE);
        String dis = write ? "" : " disabled";
        Map<String, StringBuilder> groups = new LinkedHashMap<>();
        for (ChatConfig.Def def : ChatConfig.DEFS) {
            if (def.group().equals("Presets")) {
                continue; // has its own page
            }
            StringBuilder g = groups.computeIfAbsent(def.group(), k -> new StringBuilder());
            String value = m.config().get(def.key());
            String help = def.help().isEmpty() ? "" : "<div style=\"font-size:12px;color:var(--onv);margin:2px 0 0 4px\">" + M3.esc(def.help()) + "</div>";
            switch (def.type()) {
                case BOOL -> g.append("<div><label style=\"display:flex;gap:8px;align-items:center\"><input type=\"checkbox\" name=\"").append(M3.esc(def.key())).append("\" value=\"1\"")
                        .append(m.config().bool(def.key()) ? " checked" : "").append(dis).append("> ").append(M3.esc(def.label())).append("</label>").append(help).append("</div>");
                case INT -> g.append("<div>").append(M3.field(def.label(), "<input name=\"" + M3.esc(def.key()) + "\" inputmode=\"numeric\" value=\"" + M3.esc(value) + "\"" + dis + ">", "var(--scl)")).append(help).append("</div>");
                case CHOICE -> {
                    StringBuilder options = new StringBuilder();
                    for (String choice : def.choices()) {
                        options.append("<option").append(choice.equals(value) ? " selected" : "").append(">").append(M3.esc(choice)).append("</option>");
                    }
                    g.append("<div>").append(M3.field(def.label(), "<select name=\"" + M3.esc(def.key()) + "\"" + dis + ">" + options + "</select>", "var(--scl)")).append(help).append("</div>");
                }
                default -> {
                    boolean multi = def.max() > 200;
                    g.append("<div>").append(M3.field(def.label(), multi
                            ? "<textarea name=\"" + M3.esc(def.key()) + "\" rows=\"4\" maxlength=\"" + def.max() + "\"" + dis + ">" + M3.esc(value) + "</textarea>"
                            : "<input name=\"" + M3.esc(def.key()) + "\" maxlength=\"" + def.max() + "\" value=\"" + M3.esc(value) + "\"" + dis + ">", "var(--scl)")).append(help).append("</div>");
                }
            }
        }
        StringBuilder b = new StringBuilder("<form action=\"" + P + "/settings\" method=\"post\" style=\"display:flex;flex-direction:column;gap:16px;margin:0\">");
        for (Map.Entry<String, StringBuilder> g : groups.entrySet()) {
            b.append(M3.section("tune", M3.esc(g.getKey()), null, "<div style=\"display:flex;flex-direction:column;gap:12px\">" + g.getValue() + "</div>"));
        }
        if (write) {
            b.append("<div>").append(M3.button("filled", "save", "Save settings", null)).append("</div>");
        } else {
            b.append("<div style=\"color:var(--onv)\">You need the right to change chat moderation to edit these settings.</div>");
        }
        return b.append("</form>").toString();
    }

    // ------------------------------------------------------------------ dashboard card

    static String card(ChatModerationModule m) {
        if (m.store() == null) {
            return "<div style=\"color:var(--onv);font-size:14px\">Not available.</div>";
        }
        Map<String, Object> d = m.describe();
        return "<div style=\"display:flex;flex-direction:column;gap:6px\"><div style=\"font-size:20px;font-weight:600\">" + (m.config().enabled() ? "On" : "Off") + "</div>"
                + "<div style=\"color:var(--onv);font-size:14px\">" + M3.esc(d.getOrDefault("hits24h", 0L) + " blocked in 24 hours, " + d.get("activeMutes") + " muted now") + "</div>"
                + "<div>" + M3.linkButton("text", "arrow_forward", "Open chat moderation", P, null) + "</div></div>";
    }
}
