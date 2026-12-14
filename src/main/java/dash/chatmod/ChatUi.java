package dash.chatmod;

import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.web.M3;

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
            Map.entry("added", "The rule was added."), Map.entry("saved", "Saved."), Map.entry("removed", "The rule was removed."),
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
            "Test a message", "Test", "No rule or protection reacts to this text.", "Offending messages", "Time", "Player", "Rule", "Message", "Action", "Score",
            "Blocked", "Rapid joins", "Last hit", "Open", "Search players", "Search", "Nobody looks suspicious.", "Mute", "Unmute", "Warn", "Kick", "Ban",
            "Reason", "Minutes", "Send warning", "Mute for", "Staff actions", "Currently muted", "Nobody is muted.", "Mute a player", "Player name",
            "Pause", "Category", "All categories", "Filter text", "Save settings", "Only the main admin can switch chat moderation on or off.",
            "Messages blocked in 24 hours", "Players muted now", "Rules active", "Entries in the log", "Players tracked in memory", "Last offences",
            "Kicked players see the reason", "Timeline", "No entries.", "Back to the list", "This player has no entries in the log.",
            "Banned players cannot rejoin until the ban is lifted.", "Expression rules can freeze a chat when written badly. They are limited and tested, and only the main admin can add them.",
            "Enter the player and a reason, then choose the action."));

    static {
        TEXTS.addAll(MESSAGES.values());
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

    private static String tabs(String view) {
        String[][] items = {{P, "dashboard", "Overview"}, {P + "?v=players", "gpp_maybe", "Suspicious players"}, {P + "?v=feed", "dynamic_feed", "Live feed"},
                {P + "?v=mutes", "voice_over_off", "Mutes"}, {P + "?v=rules", "filter_alt", "Rules"}, {P + "?v=settings", "tune", "Settings"}};
        String active = switch (view) {
            case "players", "player" -> P + "?v=players";
            case "feed" -> P + "?v=feed";
            case "mutes" -> P + "?v=mutes";
            case "rules" -> P + "?v=rules";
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
        StringBuilder html = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:1000px\">");
        html.append(notice(r)).append(tabs(view));
        switch (view) {
            case "players" -> html.append(players(m, r));
            case "player" -> html.append(player(m, r));
            case "feed" -> html.append(feed(m));
            case "mutes" -> html.append(mutes(m, r));
            case "rules" -> html.append(rules(m, r, null));
            case "settings" -> html.append(settings(m, r));
            default -> html.append(overview(m, r));
        }
        return FeatureResponse.page("Chat moderation", html.append("</div>").toString());
    }

    static FeatureResponse testPage(ChatModerationModule m, FeatureRequest r) {
        String text = r.form("text") == null ? "" : r.form("text");
        if (text.length() > 300) {
            text = text.substring(0, 300);
        }
        List<ChatEngine.Hit> hits = m.engine() == null ? List.of() : m.engine().inspect(text);
        StringBuilder result = new StringBuilder();
        if (hits.isEmpty()) {
            result.append(M3.banner("check_circle", "No rule or protection reacts to this text.", "ok"));
        } else {
            for (ChatEngine.Hit hit : hits) {
                result.append(M3.row("flag", M3.esc(hit.category().name().toLowerCase(Locale.ROOT) + (hit.category() == ChatEngine.Category.WORD ? " rule " + hit.rule() : "")),
                        M3.esc("Action: " + hit.action().name().toLowerCase(Locale.ROOT) + " - " + hit.detail()), M3.chip(hit.action().name().toLowerCase(Locale.ROOT), tone(hit.category().name())), null));
            }
        }
        StringBuilder html = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:1000px\">");
        html.append(tabs("rules")).append(rules(m, r, result.toString())).append("</div>");
        return FeatureResponse.page("Chat moderation", html.toString());
    }

    private static String overview(ChatModerationModule m, FeatureRequest r) {
        StringBuilder b = new StringBuilder();
        boolean on = m.config().enabled();
        long now = m.clock().getAsLong();
        StringBuilder sw = new StringBuilder();
        sw.append(M3.row(on ? "forum" : "do_not_disturb_on", on ? "Chat moderation is on" : "Chat moderation is off",
                "Messages are checked against your rules once it is on. Nothing is sent to anybody outside this server.", M3.chip(on ? "On" : "Off", on ? "ok" : "neutral"), null));
        if (r.isMainAdmin()) {
            sw.append("<form action=\"").append(P).append("/enable\" method=\"post\" style=\"margin:0\">").append(M3.hidden("on", on ? "0" : "1"))
                    .append(M3.button(on ? "outline" : "filled", on ? "power_settings_new" : "play_arrow", on ? "Switch off" : "Switch on",
                            M3.confirm("forum", on ? "Switch chat moderation off?" : "Switch chat moderation on?",
                                    on ? "Chat messages are no longer checked." : "Chat messages are checked and blocked, replaced, warned or muted by your rules.", on ? "Switch off" : "Switch on", false)))
                    .append("</form>");
        } else {
            sw.append("<div style=\"color:var(--onv);font-size:14px\">Only the main admin can switch chat moderation on or off.</div>");
        }
        b.append(M3.section("forum", "Chat moderation", on ? M3.chip("On", "ok") : M3.chip("Off", "neutral"), sw.toString()));
        Map<String, Object> d = m.describe();
        StringBuilder stats = new StringBuilder("<div style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(200px,1fr));gap:8px\">");
        stats.append(stat("Messages blocked in 24 hours", String.valueOf(d.getOrDefault("hits24h", 0L))))
                .append(stat("Players muted now", String.valueOf(d.get("activeMutes"))))
                .append(stat("Rules active", String.valueOf(d.get("rules"))))
                .append(stat("Entries in the log", String.valueOf(d.getOrDefault("hitsStored", 0L))))
                .append(stat("Players tracked in memory", String.valueOf(m.engine().trackedPlayers()))).append("</div>");
        b.append(M3.section("monitoring", "Overview", null, stats.toString()));
        List<ChatStore.HitRow> last = m.store().recent(8, null, null, 0);
        StringBuilder rows = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
        if (last.isEmpty()) {
            rows.append(M3.empty("check_circle", "No entries.", null));
        }
        for (ChatStore.HitRow row : last) {
            rows.append(hitRow(row, now));
        }
        b.append(M3.section("history", "Last offences", null, rows.append("</div>").toString()));
        return b.toString();
    }

    private static String stat(String label, String value) {
        return "<div style=\"background:var(--bg);border-radius:20px;padding:14px 16px\"><div style=\"font-size:26px;font-weight:700\">" + M3.esc(value)
                + "</div><div style=\"font-size:13px;color:var(--onv)\">" + M3.esc(label) + "</div></div>";
    }

    static String hitRow(ChatStore.HitRow row, long now) {
        String who = row.uuid() == null ? M3.esc(row.name()) : "<a href=\"" + P + "?v=player&amp;p=" + M3.esc(row.uuid()) + "\" style=\"color:var(--p)\">" + M3.esc(row.name()) + "</a>";
        String text = row.text() == null || row.text().isEmpty() ? "" : "<div style=\"font-family:monospace;font-size:13px;overflow-wrap:anywhere\">" + M3.esc(row.text()) + "</div>";
        return "<div style=\"display:flex;gap:12px;align-items:flex-start;padding:10px 14px;border-radius:16px;background:var(--bg);min-width:0;flex-wrap:wrap\">"
                + "<div style=\"flex:0 0 120px;font-size:12px;color:var(--onv)\">" + M3.esc(time(row.time())) + "<br>" + M3.esc(ago(row.time(), now)) + "</div>"
                + "<div style=\"flex:1 1 220px;min-width:0\"><div style=\"font-weight:600\">" + who + " " + M3.chip(row.category().toLowerCase(Locale.ROOT), tone(row.category()))
                + " <span style=\"font-size:12px;color:var(--onv)\">" + M3.esc(row.rule() == null ? "" : row.rule()) + " &middot; " + M3.esc(row.action() == null ? "" : row.action().toLowerCase(Locale.ROOT))
                + (row.ip() == null || row.ip().isEmpty() ? "" : " &middot; " + M3.esc(row.ip())) + "</span></div>" + text + "</div></div>";
    }

    // ------------------------------------------------------------------ suspicious players

    private static String players(ChatModerationModule m, FeatureRequest r) {
        String q = r.query("q") == null ? "" : clip(r.query("q"), 40);
        long now = m.clock().getAsLong();
        List<Object> list = m.suspicious(1, 100, q.isBlank() ? null : q);
        StringBuilder b = new StringBuilder();
        b.append("<form method=\"get\" action=\"").append(P).append("\" style=\"display:flex;gap:8px;flex-wrap:wrap;margin:0\">").append(M3.hidden("v", "players"))
                .append("<div style=\"flex:1 1 220px\">").append(M3.field("Search players", "<input name=\"q\" maxlength=\"40\" value=\"" + M3.esc(q) + "\" autocomplete=\"off\">", "var(--scl)")).append("</div>")
                .append(M3.button("tonal", "search", "Search", null)).append("</form>");
        if (list.isEmpty()) {
            b.append(M3.empty("verified_user", "Nobody looks suspicious.", null));
        }
        for (Object o : list) {
            @SuppressWarnings("unchecked")
            Map<String, Object> p = (Map<String, Object>) o;
            String level = String.valueOf(p.get("level"));
            b.append(M3.row("person", "<a href=\"" + P + "?v=player&amp;p=" + M3.esc(String.valueOf(p.get("uuid"))) + "\" style=\"color:var(--p)\">" + M3.esc(String.valueOf(p.get("name"))) + "</a>",
                    M3.esc(p.get("blocked") + " blocked, " + p.get("mutes") + " mutes, " + p.get("rapidJoins") + " rapid joins - last " + ago((Long) p.get("lastHit"), now)),
                    M3.chip("Score " + p.get("score"), "high".equals(level) ? "err" : "medium".equals(level) ? "warn" : "neutral"), null));
        }
        return M3.section("gpp_maybe", "Suspicious players", M3.chip("last 7 days", "neutral"), "<div style=\"display:flex;flex-direction:column;gap:8px\">" + b + "</div>");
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
        b.append("<div><a href=\"").append(P).append("?v=players\" style=\"color:var(--p)\">Back to the list</a></div>");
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
        StringBuilder timeline = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
        if (rows.isEmpty()) {
            timeline.append(M3.empty("check_circle", "This player has no entries in the log.", null));
        }
        for (ChatStore.HitRow row : rows) {
            timeline.append(hitRow(row, now));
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
        StringBuilder b = new StringBuilder();
        b.append("<div style=\"display:flex;gap:8px;flex-wrap:wrap;align-items:flex-end\">")
                .append("<div style=\"flex:0 1 200px\">").append(M3.field("Category", "<select id=\"cm-cat\"><option value=\"\">All categories</option>"
                        + "<option>WORD</option><option>LINK</option><option>INVITE</option><option>IP</option><option>REPEAT</option><option>FLOOD</option>"
                        + "<option>CAPS</option><option>SIMILAR</option><option>MUTE</option><option>MUTED</option><option>JOIN</option></select>", "var(--scl)")).append("</div>")
                .append("<div style=\"flex:1 1 200px\">").append(M3.field("Filter text", "<input id=\"cm-q\" maxlength=\"40\" autocomplete=\"off\">", "var(--scl)")).append("</div>")
                .append("<label style=\"display:flex;gap:8px;align-items:center;height:48px\"><input type=\"checkbox\" id=\"cm-pause\"> Pause</label></div>");
        b.append("<div id=\"cm-feed\" style=\"display:flex;flex-direction:column;gap:6px\">");
        for (ChatStore.HitRow row : rows) {
            b.append(hitRow(row, now));
        }
        if (rows.isEmpty()) {
            b.append(M3.empty("check_circle", "No entries.", null));
        }
        b.append("</div>");
        b.append("<script>(function(){var feed=document.getElementById('cm-feed'),cat=document.getElementById('cm-cat'),q=document.getElementById('cm-q'),pause=document.getElementById('cm-pause');")
                .append("var last=").append(rows.isEmpty() ? 0 : rows.get(0).id()).append(",busy=false,key='';")
                .append("function el(t,c,s){var e=document.createElement(t);if(c)e.className=c;if(s)e.setAttribute('style',s);return e;}")
                .append("function row(x){var d=el('div','','display:flex;gap:12px;align-items:flex-start;padding:10px 14px;border-radius:16px;background:var(--bg);min-width:0;flex-wrap:wrap');")
                .append("var t=el('div','','flex:0 0 120px;font-size:12px;color:var(--onv)');t.textContent=new Date(x.time).toISOString().slice(5,19).replace('T',' ');d.appendChild(t);")
                .append("var c=el('div','','flex:1 1 220px;min-width:0');var h=el('div','','font-weight:600');var a=el('a','','color:var(--p)');a.textContent=x.name;if(x.uuid)a.href='")
                .append(P).append("?v=player&p='+encodeURIComponent(x.uuid);h.appendChild(a);var s=el('span','','font-size:12px;color:var(--onv);margin-left:8px');")
                .append("s.textContent=x.category.toLowerCase()+' \\u00b7 '+(x.rule||'')+' \\u00b7 '+String(x.action||'').toLowerCase();h.appendChild(s);c.appendChild(h);")
                .append("if(x.text){var m=el('div','','font-family:monospace;font-size:13px;overflow-wrap:anywhere');m.textContent=x.text;c.appendChild(m);}d.appendChild(c);return d;}")
                .append("function reset(){while(feed.firstChild)feed.removeChild(feed.firstChild);last=0;}")
                .append("function tick(){if(busy||pause.checked||document.hidden)return;var k=cat.value+'|'+q.value;if(k!==key){key=k;reset();}busy=true;")
                .append("fetch((window.dashBasePath||'')+'/api/chat-moderation/feed?after='+last+'&category='+encodeURIComponent(cat.value)+'&q='+encodeURIComponent(q.value),{credentials:'same-origin'})")
                .append(".then(function(r){return r.ok?r.json():null;}).then(function(j){busy=false;if(!j||!j.rows)return;j.rows.slice().reverse().forEach(function(x){feed.insertBefore(row(x),feed.firstChild);});")
                .append("if(j.last>last)last=j.last;while(feed.childNodes.length>200)feed.removeChild(feed.lastChild);}).catch(function(){busy=false;});}")
                .append("cat.addEventListener('change',tick);q.addEventListener('input',tick);setInterval(tick,3000);})();</script>");
        return M3.section("dynamic_feed", "Live feed", M3.chip("updates every 3 seconds", "neutral"), b.toString());
    }

    // ------------------------------------------------------------------ mutes

    private static String mutes(ChatModerationModule m, FeatureRequest r) {
        long now = m.clock().getAsLong();
        StringBuilder b = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:8px\">");
        List<ChatEngine.Mute> list = m.engine().activeMutes();
        if (list.isEmpty()) {
            b.append(M3.empty("record_voice_over", "Nobody is muted.", null));
        }
        boolean write = r.can(ChatModerationModule.WRITE);
        for (ChatEngine.Mute mute : list) {
            String unmute = write ? "<form action=\"" + P + "/act\" method=\"post\" style=\"margin:0\">" + M3.hidden("do", "unmute") + M3.hidden("name", mute.name()) + M3.hidden("uuid", mute.uuid().toString())
                    + M3.button("tonal", "record_voice_over", "Unmute", null) + "</form>" : "";
            long left = Math.max(1, (mute.until() - now + 59_999) / 60_000);
            b.append(M3.row("voice_over_off", "<a href=\"" + P + "?v=player&amp;p=" + M3.esc(mute.uuid().toString()) + "\" style=\"color:var(--p)\">" + M3.esc(mute.name()) + "</a>",
                    M3.esc((mute.automatic() ? "Automatic: " : "By " + mute.by() + ": ") + mute.reason() + " - " + left + " min left"), unmute, null));
        }
        b.append("</div>");
        if (write) {
            b.append("<form action=\"").append(P).append("/act\" method=\"post\" style=\"display:flex;gap:8px;flex-wrap:wrap;align-items:flex-end;margin:12px 0 0\">").append(M3.hidden("do", "mute"))
                    .append("<div style=\"flex:1 1 160px\">").append(M3.field("Player name", "<input name=\"name\" maxlength=\"17\" autocomplete=\"off\">", "var(--scl)")).append("</div>")
                    .append("<div style=\"flex:0 1 110px\">").append(M3.field("Minutes", "<input name=\"minutes\" inputmode=\"numeric\" value=\"10\">", "var(--scl)")).append("</div>")
                    .append("<div style=\"flex:1 1 200px\">").append(M3.field("Reason", "<input name=\"reason\" maxlength=\"160\" autocomplete=\"off\">", "var(--scl)")).append("</div>")
                    .append(M3.button("filled", "voice_over_off", "Mute", null)).append("</form>");
        }
        return M3.section("voice_over_off", "Currently muted", M3.chip(String.valueOf(list.size()), list.isEmpty() ? "neutral" : "warn"), b.toString());
    }

    // ------------------------------------------------------------------ rules

    private static String rules(ChatModerationModule m, FeatureRequest r, String testResult) {
        boolean admin = r.isMainAdmin();
        StringBuilder b = new StringBuilder();
        if (r.can(ChatModerationModule.WRITE)) {
            b.append("<form action=\"").append(P).append("/rule-add\" method=\"post\" style=\"display:flex;gap:8px;flex-wrap:wrap;align-items:flex-end;margin:0\">")
                    .append("<div style=\"flex:2 1 220px\">").append(M3.field("Word, fragment or expression", "<input name=\"pattern\" maxlength=\"120\" autocomplete=\"off\">", "var(--scl)")).append("</div>")
                    .append("<div style=\"flex:1 1 170px\">").append(M3.field("Kind", "<select name=\"kind\"><option value=\"word\">Whole word</option><option value=\"contains\">Fragment inside words</option>"
                            + (admin ? "<option value=\"regex\">Expression (main admin only)</option>" : "") + "</select>", "var(--scl)")).append("</div>")
                    .append("<div style=\"flex:1 1 170px\">").append(M3.field("Action", "<select name=\"action\"><option value=\"block\">Block the message</option><option value=\"replace\">Replace with ***</option>"
                            + "<option value=\"warn\">Warn the player</option><option value=\"mute\">Mute the player</option><option value=\"notify\">Only tell staff</option></select>", "var(--scl)")).append("</div>")
                    .append("<div style=\"flex:0 1 130px\">").append(M3.field("Mute length (minutes)", "<input name=\"minutes\" inputmode=\"numeric\" value=\"10\">", "var(--scl)")).append("</div>")
                    .append("<label style=\"display:flex;gap:8px;align-items:center;height:48px\"><input type=\"checkbox\" name=\"notify\" value=\"1\"> Tell staff on every hit</label>")
                    .append(M3.button("filled", "add", "Add rule", null)).append("</form>");
            if (!admin) {
                b.append("<div style=\"color:var(--onv);font-size:13px\">Expression rules can freeze a chat when written badly. They are limited and tested, and only the main admin can add them.</div>");
            }
        }
        StringBuilder list = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
        List<Rule> all = m.rules().list();
        if (all.isEmpty()) {
            list.append(M3.empty("filter_alt", "No rules yet.", "Add a word above. Spaced-out, stretched and leetspeak spellings are caught automatically."));
        }
        for (Rule rule : all) {
            boolean canEdit = r.can(ChatModerationModule.WRITE) && (rule.kind() != Rule.Kind.REGEX || admin);
            String controls = canEdit
                    ? "<form action=\"" + P + "/rule-toggle\" method=\"post\" style=\"margin:0\">" + M3.hidden("id", rule.id()) + M3.button("tonal", rule.enabled() ? "pause" : "play_arrow", rule.enabled() ? "Switch off" : "Switch on", null) + "</form>"
                    + "<form action=\"" + P + "/rule-delete\" method=\"post\" style=\"margin:0\">" + M3.hidden("id", rule.id())
                    + M3.button("danger", "delete", "Remove", M3.confirm("delete", "Remove this rule?", "It stops filtering at once.", "Remove", true)) + "</form>" : "";
            String disabled = m.ruleSet().disabledByBudget(rule.id()) ? " " + M3.chip("stopped: too slow", "err") : "";
            list.append(M3.row(rule.kind() == Rule.Kind.REGEX ? "regular_expression" : "filter_alt", "<span style=\"font-family:monospace\">" + M3.esc(rule.pattern()) + "</span>" + disabled,
                    M3.esc(rule.kind().name().toLowerCase(Locale.ROOT) + " - " + rule.action().name().toLowerCase(Locale.ROOT) + (rule.action() == Rule.Action.MUTE ? " " + rule.muteMinutes() + " min" : "")
                            + (rule.tellStaff() ? " - tells staff" : "")),
                    "<div style=\"display:flex;gap:6px;flex-wrap:wrap\">" + (rule.enabled() ? M3.chip("On", "ok") : M3.chip("Off", "neutral")) + controls + "</div>", null));
        }
        for (String problem : m.ruleSet().problems()) {
            list.append(M3.banner("error", M3.esc(problem), "err"));
        }
        b.append(list.append("</div>"));
        String section = M3.section("filter_alt", "Rules", M3.chip(all.size() + " / " + RuleSet.MAX_RULES, "neutral"), "<div style=\"display:flex;flex-direction:column;gap:12px\">" + b + "</div>");
        StringBuilder test = new StringBuilder();
        if (r.can(ChatModerationModule.WRITE)) {
            test.append("<form action=\"").append(P).append("/test\" method=\"post\" style=\"display:flex;gap:8px;flex-wrap:wrap;align-items:flex-end;margin:0\"><div style=\"flex:1 1 260px\">")
                    .append(M3.field("Test a message", "<input name=\"text\" maxlength=\"300\" autocomplete=\"off\">", "var(--scl)")).append("</div>").append(M3.button("tonal", "science", "Test", null)).append("</form>");
            if (testResult != null) {
                test.append(testResult);
            }
        }
        return section + (test.length() == 0 ? "" : M3.section("science", "Test a message", null, "<div style=\"display:flex;flex-direction:column;gap:10px\">" + test + "</div>"));
    }

    // ------------------------------------------------------------------ settings

    private static String settings(ChatModerationModule m, FeatureRequest r) {
        boolean write = r.can(ChatModerationModule.WRITE);
        String dis = write ? "" : " disabled";
        Map<String, StringBuilder> groups = new LinkedHashMap<>();
        for (ChatConfig.Def def : ChatConfig.DEFS) {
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
