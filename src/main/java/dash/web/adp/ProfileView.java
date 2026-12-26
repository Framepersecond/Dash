package dash.web.adp;

import dash.web.M3;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The player profile as a dossier: a hero with the 3D skin and the facts, quick actions, and tabs for the overview,
 * inventory links, punishments and notes, sessions and the Guardian history. The platform page collects the values;
 * all markup is here (identical in Dash, ForgeDash and FabricDash). Every value goes through {@link AdpUi#esc}.
 */
public final class ProfileView {
    private ProfileView() {
    }

    public record Session(long joinTime, long leaveTime, String ip) {
        /** The length of a session that is running right now ({@code live}) counts up to {@code now}; one that has no end and is not live ended unexpectedly (a crash) and has no known length. */
        public long length(long now, boolean live) {
            if (leaveTime == 0) {
                return live ? Math.max(0, now - joinTime) : 0;
            }
            return Math.max(0, leaveTime - joinTime);
        }

        public long length(long now) {
            return length(now, true);
        }

        /** True when the session has no end although it is not the live one: the server stopped without closing it. */
        public boolean endedUnexpectedly(boolean live) {
            return leaveTime == 0 && !live;
        }
    }

    public record Note(int id, String admin, String text, long createdAt) {
    }

    /** An active ban. {@code expires} is 0 for a ban without end. */
    public record Ban(String reason, String source, long created, long expires) {
    }

    public record Data(String name, String uuid, boolean online, long firstJoin, long lastJoin, long playtimeMs, int sessionCount, List<Session> sessions,
                       List<Note> notes, String linkedUser, boolean whitelisted, Ban ban, String ip, String world, int x, int y, int z, int ping,
                       boolean op, boolean frozen) {
    }

    public record Perms(boolean kick, boolean ban, boolean notes, boolean moderate, boolean whitelist, boolean guardian, boolean chat, boolean inventory) {
    }

    static final int DAYS = 14;

    /** Minutes played per day for the last {@code DAYS} days, oldest first; a session that crosses midnight is split. */
    public static long[] dailyMinutes(List<Session> sessions, long now, TimeZone zone) {
        return dailyMinutes(sessions, now, zone, true);
    }

    /** {@code liveFirst}: the newest session may still be running; any other session without an end counts as zero. */
    public static long[] dailyMinutes(List<Session> sessions, long now, TimeZone zone, boolean liveFirst) {
        long[] out = new long[DAYS];
        long dayMs = 86_400_000L;
        long offset = zone.getOffset(now);
        long today = Math.floorDiv(now + offset, dayMs);
        for (long[] iv : merged(sessions, now, liveFirst)) {
            long start = iv[0];
            long end = iv[1];
            for (long day = Math.floorDiv(start + offset, dayMs); day <= Math.floorDiv(end + offset, dayMs); day++) {
                long idx = DAYS - 1 - (today - day);
                if (idx < 0 || idx >= DAYS) {
                    continue;
                }
                long from = Math.max(start, day * dayMs - offset);
                long to = Math.min(end, (day + 1) * dayMs - offset);
                if (to > from) {
                    out[(int) idx] += (to - from) / 60_000L;
                }
            }
        }
        return out;
    }

    /** The sessions as merged, non-overlapping {@code {start, end}} intervals: overlapping or duplicated sessions count once. */
    static List<long[]> merged(List<Session> sessions, long now, boolean liveFirst) {
        List<long[]> raw = new java.util.ArrayList<>();
        for (int si = 0; si < sessions.size(); si++) {
            Session s = sessions.get(si);
            long start = s.joinTime();
            long end = s.leaveTime() == 0 ? (liveFirst && si == 0 ? now : start) : s.leaveTime();
            if (end > start) {
                raw.add(new long[] {start, Math.min(end, start + dash.data.SessionRepair.MAX_PLAUSIBLE)});
            }
        }
        raw.sort((x, y) -> Long.compare(x[0], y[0]));
        List<long[]> out = new java.util.ArrayList<>();
        for (long[] iv : raw) {
            if (!out.isEmpty() && iv[0] <= out.get(out.size() - 1)[1]) {
                long[] last = out.get(out.size() - 1);
                last[1] = Math.max(last[1], iv[1]);
            } else {
                out.add(iv);
            }
        }
        return out;
    }

    /** The play time the listed sessions prove (merged, so no second is counted twice). */
    public static long provenMillis(List<Session> sessions, long now, boolean liveFirst) {
        long sum = 0;
        for (long[] iv : merged(sessions, now, liveFirst)) {
            sum += iv[1] - iv[0];
        }
        return sum;
    }

    public static String render(Data d, Perms p, long now) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        String enc = AdpUi.enc(d.name());
        StringBuilder html = new StringBuilder(40_000);
        html.append(AdpUi.styles("adp-profile.css")).append("<div id=\"adp-root\" class=\"adp adp-pf\" data-screen-label=\"Player profile\" data-name=\"").append(AdpUi.esc(d.name()))
                .append("\" data-uuid=\"").append(AdpUi.esc(d.uuid())).append("\" data-guardian=\"").append(p.guardian() ? "1" : "0").append("\" data-chat=\"").append(p.chat() ? "1" : "0").append("\">");
        html.append(hero(d, p, fmt, enc, now));
        html.append("<div class=\"adp-tabs\"><div class=\"adp-seg\" role=\"tablist\" aria-label=\"Profile sections\">")
                .append(tab("overview", "dashboard", "Overview", -1)).append(p.inventory() ? tab("inventory", "backpack", "Inventory", -1) : "")
                .append(tab("moderation", "gavel", "Punishments & notes", d.notes().size())).append(tab("sessions", "history", "Sessions", d.sessionCount()))
                .append(p.guardian() ? tab("guardian", "shield", "Guardian history", -1) : "").append("</div></div>");
        html.append("<section class=\"adp-tabpanel\" data-adp-panel=\"overview\">").append(overview(d, p, fmt, now)).append("</section>");
        if (p.inventory()) {
            html.append("<section class=\"adp-tabpanel\" data-adp-panel=\"inventory\" hidden>").append(inventory(d, enc)).append("</section>");
        }
        html.append("<section class=\"adp-tabpanel\" data-adp-panel=\"moderation\" hidden>").append(moderation(d, p, fmt)).append("</section>");
        html.append("<section class=\"adp-tabpanel\" data-adp-panel=\"sessions\" hidden>").append(sessions(d, now, fmt)).append("</section>");
        if (p.guardian()) {
            html.append("<section class=\"adp-tabpanel\" data-adp-panel=\"guardian\" hidden>").append(guardianShell(d)).append("</section>");
        }
        html.append("</div>").append(AdpUi.script("adp-profile.js"));
        return html.toString();
    }

    private static String tab(String id, String icon, String label, int count) {
        return "<button type=\"button\" role=\"tab\" data-adp-tab=\"" + id + "\" aria-selected=\"false\">" + AdpUi.icon(icon) + "<span>" + label + "</span>"
                + (count >= 0 ? "<i>" + count + "</i>" : "") + "</button>";
    }

    // ------------------------------------------------------------------ hero

    private static String hero(Data d, Perms p, SimpleDateFormat fmt, String enc, long now) {
        String[] pal = M3.AV[Math.floorMod(M3.indexFor(d.name()), M3.AV.length)];
        StringBuilder b = new StringBuilder(8_000);
        b.append("<section class=\"adp-hero adp-ph\" data-role=\"primary\"><div class=\"adp-hero-art\" aria-hidden=\"true\">")
                .append(M3.shapeSvg(1, 260, "var(--hb)", "position:absolute;right:-70px;top:-90px;width:260px;height:260px;animation:adp-spin 70s linear infinite"))
                .append(M3.shapeSvg(3, 160, "var(--hb)", "position:absolute;right:300px;bottom:-80px;width:160px;height:160px;opacity:.6;animation:adp-spin 90s linear infinite reverse"))
                .append("</div>");
        b.append("<div class=\"adp-stage\"><div class=\"adp-stage-shape\">")
                .append(M3.shapeSvg(M3.SHAPE_PROFILE, 250, pal[0], "position:absolute;left:0;top:34px;opacity:.5;animation:adp-spin 50s linear infinite"))
                .append("</div><span class=\"adp-stage-l\" id=\"pp-letter\" style=\"color:").append(pal[1]).append("\">").append(AdpUi.esc(d.name().substring(0, 1).toUpperCase(Locale.ROOT))).append("</span>")
                .append("<canvas id=\"pp-skin\" width=\"240\" height=\"300\" aria-label=\"3D skin of ").append(AdpUi.esc(d.name())).append("\"></canvas><img id=\"pp-skin-flat\" hidden alt=\"\">")
                .append("<div class=\"adp-stage-tools\"><button type=\"button\" id=\"pp-rotate\" class=\"adp-ico\" data-tone=\"on\" aria-label=\"Rotate\" title=\"Rotate\">").append(AdpUi.icon("360"))
                .append("</button><button type=\"button\" id=\"pp-walk\" class=\"adp-ico\" aria-label=\"Walk\" title=\"Walk\">").append(AdpUi.icon("directions_walk")).append("</button></div></div>");
        b.append("<div class=\"adp-ph-body\"><div class=\"adp-ph-id\"><h2>").append(AdpUi.esc(d.name())).append("</h2><div class=\"adp-ph-chips\">")
                .append(d.online() ? AdpUi.chip("Online", "ok", "sensors") : AdpUi.chip("Offline", "neutral", "history"));
        if (d.ban() != null) {
            b.append(AdpUi.chip("Banned", "err", "gavel"));
        }
        if (d.op()) {
            b.append(AdpUi.chip("Operator", "primary", "shield_person"));
        }
        if (d.frozen()) {
            b.append(AdpUi.chip("Frozen", "info", "ac_unit"));
        }
        if (d.whitelisted()) {
            b.append(AdpUi.chip("Whitelisted", "ok", "verified_user"));
        }
        if (d.linkedUser() != null && !d.linkedUser().isEmpty()) {
            b.append("<a class=\"adp-chip m3b\" data-tone=\"tertiary\" href=\"/users\" title=\"Linked Dash user\">").append(AdpUi.icon("link")).append("<span>").append(AdpUi.esc(d.linkedUser())).append("</span></a>");
        }
        b.append("</div><button type=\"button\" class=\"adp-uuid\" data-copy=\"").append(AdpUi.esc(d.uuid())).append("\" title=\"Copy UUID\"><code>").append(AdpUi.esc(d.uuid())).append("</code>")
                .append(AdpUi.icon("content_copy")).append("</button></div>");
        b.append("<div class=\"adp-tiles adp-ph-tiles\">").append(AdpUi.tileDur("schedule", d.playtimeMs(), "Total playtime", "primary"))
                .append(AdpUi.tile("login", String.valueOf(d.sessionCount()), "Sessions", ""))
                .append(AdpUi.tile("event", AdpUi.ago(d.firstJoin(), now), "First seen", ""))
                .append(AdpUi.tile(d.online() ? "sensors" : "visibility", d.online() ? "Online now" : AdpUi.ago(d.lastJoin(), now), "Last seen", d.online() ? "ok" : "")).append("</div>");
        b.append("<div class=\"adp-ph-actions\">");
        if (d.online() && p.inventory()) {
            b.append(act("/players/" + enc + "/inventory", "backpack", "Inventory")).append(act("/players/" + enc + "/enderchest", "inventory_2", "Ender chest"));
        }
        if (d.online() && p.moderate()) {
            b.append(act("/players/" + enc + "/teleport", "my_location", "Teleport"))
                    .append(M3.actionForm("freeze", "data-toast=\"Toggled freeze for " + AdpUi.esc(d.name()) + "\"", "<button type=\"submit\" class=\"adp-btn\" data-kind=\"tonal\" data-m3-nobusy>"
                            + AdpUi.icon("ac_unit") + "<span>" + (d.frozen() ? "Unfreeze" : "Freeze") + "</span></button>", "player", d.name()));
        }
        if (p.whitelist()) {
            b.append(M3.actionForm(d.whitelisted() ? "whitelist_remove" : "whitelist_add", "data-toast=\"" + AdpUi.esc(d.name()) + (d.whitelisted() ? " removed from the whitelist" : " added to the whitelist") + "\"",
                    "<button type=\"submit\" class=\"adp-btn\" data-kind=\"tonal\" data-m3-nobusy>" + AdpUi.icon(d.whitelisted() ? "person_remove" : "verified_user") + "<span>"
                            + (d.whitelisted() ? "Remove from whitelist" : "Add to whitelist") + "</span></button>", "player", d.name()));
        }
        b.append("<span class=\"adp-grow\"></span>");
        if (d.online() && p.kick()) {
            b.append(M3.actionForm("kick", "data-toast=\"Kicked " + AdpUi.esc(d.name()) + "\"", "<button type=\"submit\" class=\"adp-btn\" data-kind=\"warn\" data-m3-nobusy>" + AdpUi.icon("logout") + "<span>Kick</span></button>", "player", d.name()));
        }
        if (p.ban()) {
            b.append(banButton(d));
        }
        return b.append("</div></div></section>").toString();
    }

    private static String banButton(Data d) {
        if (d.ban() != null) {
            return M3.actionForm("unban", M3.confirm("lock_open", "Unban " + d.name() + "?", d.name() + " can join the server again. The change is recorded in the audit log.", "Unban player", false)
                    + " data-toast=\"" + AdpUi.esc(d.name()) + " was unbanned\"", "<button type=\"submit\" class=\"adp-btn\" data-kind=\"ok\" data-m3-nobusy>" + AdpUi.icon("lock_open") + "<span>Unban</span></button>", "player", d.name());
        }
        return M3.actionForm("ban", M3.confirm("block", "Ban " + d.name() + "?", d.name() + " is disconnected and can’t rejoin until unbanned. The ban is recorded in the audit log.", "Ban player", true)
                + " data-toast=\"" + AdpUi.esc(d.name()) + " was banned\"", "<button type=\"submit\" class=\"adp-btn\" data-kind=\"danger\" data-m3-nobusy>" + AdpUi.icon("block") + "<span>Ban</span></button>", "player", d.name());
    }

    private static String act(String href, String icon, String label) {
        return "<a class=\"adp-btn m3b\" data-kind=\"tonal\" data-m3-soft href=\"" + AdpUi.esc(href) + "\">" + AdpUi.icon(icon) + "<span>" + label + "</span></a>";
    }

    // ------------------------------------------------------------------ overview

    private static String overview(Data d, Perms p, SimpleDateFormat fmt, long now) {
        StringBuilder b = new StringBuilder(8_000);
        b.append("<div class=\"adp-two\"><div class=\"adp-col\">");
        // status cards
        b.append("<div class=\"adp-status\">");
        if (d.ban() != null) {
            b.append("<div class=\"adp-scard\" data-tone=\"err\">").append(AdpUi.icon("gavel")).append("<div><b>Banned</b><small>").append(AdpUi.esc(banLine(d.ban(), fmt))).append("</small></div></div>");
        } else {
            b.append("<div class=\"adp-scard\" data-tone=\"ok\">").append(AdpUi.icon("verified")).append("<div><b>No active ban</b><small>This player can join.</small></div></div>");
        }
        b.append("<div class=\"adp-scard\" data-tone=\"").append(d.whitelisted() ? "ok" : "").append("\">").append(AdpUi.icon(d.whitelisted() ? "verified_user" : "shield")).append("<div><b>")
                .append(d.whitelisted() ? "On the whitelist" : "Not whitelisted").append("</b><small>").append(d.whitelisted() ? "Allowed even when the whitelist is on." : "Needs an entry when the whitelist is on.").append("</small></div></div>");
        if (p.chat()) {
            b.append("<div class=\"adp-scard\" id=\"pf-chat\" data-tone=\"\">").append(AdpUi.icon("forum")).append("<div><b data-t>Chat moderation</b><small data-s>Looking up…</small></div></div>");
        }
        if (p.guardian()) {
            b.append("<div class=\"adp-scard\" id=\"pf-risk\" data-tone=\"\">").append(AdpUi.icon("shield")).append("<div><b data-t>Guardian</b><small data-s>Looking up…</small></div></div>");
        }
        b.append("</div>");
        // last 14 days
        long[] days = dailyMinutes(d.sessions(), now, TimeZone.getDefault(), d.online());
        long max = 1;
        long sum = 0;
        for (long m : days) {
            max = Math.max(max, m);
            sum += m;
        }
        b.append("<div class=\"adp-card\"><h3 class=\"adp-h\">").append(AdpUi.icon("bar_chart")).append("<span class=\"adp-grow\">Time played, last 14 days</span>")
                .append("<span class=\"adp-sub\">").append(AdpUi.dur(sum * 60_000L)).append(" <span>in total</span></span></h3>");
        if (sum == 0) {
            b.append("<p class=\"adp-sub\" style=\"margin:0\">No play time in the last two weeks.</p>");
        } else {
            b.append("<div class=\"adp-days\" role=\"img\" aria-label=\"Time played per day\">");
            long todayDay = Math.floorDiv(now + TimeZone.getDefault().getOffset(now), 86_400_000L);
            for (int i = 0; i < days.length; i++) {
                long dayMs = (todayDay - (DAYS - 1 - i)) * 86_400_000L - TimeZone.getDefault().getOffset(now);
                String label = new SimpleDateFormat("EEE d", Locale.ENGLISH).format(new Date(dayMs + 3_600_000L));
                b.append("<div title=\"").append(AdpUi.esc(label + ": " + AdpUi.span(days[i] * 60_000L))).append("\"><i style=\"--h:").append(Math.round(days[i] * 100.0 / max))
                        .append("%\"").append(i == days.length - 1 ? " data-today" : "").append("></i><small>").append(label.substring(0, 1)).append("</small></div>");
            }
            b.append("</div>");
        }
        b.append("</div>");
        // recent sessions
        b.append("<div class=\"adp-card\"><h3 class=\"adp-h\">").append(AdpUi.icon("history")).append("<span class=\"adp-grow\">Recent sessions</span><button type=\"button\" class=\"adp-btn\" data-kind=\"text\" data-adp-go=\"sessions\">All sessions</button></h3>");
        b.append(sessionRows(d, Math.min(5, d.sessions().size()), now, fmt));
        b.append("</div></div><div class=\"adp-col\">");
        // where / latest note
        if (d.online()) {
            b.append("<div class=\"adp-card adp-here\"><h3 class=\"adp-h\">").append(AdpUi.icon("explore")).append("<span class=\"adp-grow\">Right now</span>")
                    .append("<span class=\"adp-ping\" data-q=\"").append(PlayersView.pingClass(d.ping())).append("\"><span class=\"adp-bars\" aria-hidden=\"true\"><i></i><i></i><i></i><i></i></span><b>").append(d.ping()).append(" ms</b></span></h3>")
                    .append("<div class=\"adp-pc-facts\"><span class=\"adp-world\" data-dim=\"").append(PlayersView.dimension(d.world())).append("\">").append(AdpUi.icon("public")).append("<span>").append(AdpUi.esc(d.world())).append("</span></span>")
                    .append("<button type=\"button\" class=\"adp-coord\" data-copy=\"").append(d.x()).append(' ').append(d.y()).append(' ').append(d.z()).append("\" title=\"Copy coordinates\"><span>")
                    .append(d.x()).append(", ").append(d.y()).append(", ").append(d.z()).append("</span>").append(AdpUi.icon("content_copy")).append("</button></div>");
            if (d.ip() != null && !d.ip().isEmpty()) {
                b.append("<div class=\"adp-pc-meta\"><span>").append(AdpUi.icon("lan")).append(AdpUi.ipSpan(d.ip())).append("</span></div>");
            }
            b.append("</div>");
        }
        b.append("<div class=\"adp-card\"><h3 class=\"adp-h\">").append(AdpUi.icon("sticky_note_2")).append("<span class=\"adp-grow\">Latest note</span><button type=\"button\" class=\"adp-btn\" data-kind=\"text\" data-adp-go=\"moderation\">All notes</button></h3>");
        if (d.notes().isEmpty()) {
            b.append("<p class=\"adp-sub\" style=\"margin:0\">No notes about this player yet.</p>");
        } else {
            b.append(noteBubble(d.notes().get(0), p.notes(), fmt, d.name()));
        }
        b.append("</div></div></div>");
        return b.toString();
    }

    private static String banLine(Ban ban, SimpleDateFormat fmt) {
        String reason = ban.reason() == null || ban.reason().isBlank() ? "No reason given" : ban.reason();
        return reason + " · " + (ban.source() == null || ban.source().isBlank() ? "" : "by " + ban.source() + " · ") + (ban.created() > 0 ? "since " + fmt.format(new Date(ban.created())) : "")
                + (ban.expires() > 0 ? " · until " + fmt.format(new Date(ban.expires())) : " · no end");
    }

    // ------------------------------------------------------------------ inventory

    private static String inventory(Data d, String enc) {
        StringBuilder b = new StringBuilder("<div class=\"adp-links\">");
        String[][] items = {{"/players/" + enc + "/inventory", "backpack", "Inventory", "Main inventory, hotbar, armor and offhand. Give items and see enchantments."},
                {"/players/" + enc + "/enderchest", "inventory_2", "Ender chest", "The 27 slots that follow the player between worlds."},
                {"/players/" + enc + "/inventory", "tune", "Attributes and vitals", "Health, hunger and the attributes of the player."}};
        for (String[] it : items) {
            if (d.online()) {
                b.append("<a class=\"adp-link m3b\" data-m3-soft href=\"").append(AdpUi.esc(it[0])).append("\">").append(AdpUi.icon(it[1])).append("<div><b>").append(it[2]).append("</b><small>").append(it[3])
                        .append("</small></div>").append(AdpUi.icon("arrow_forward")).append("</a>");
            } else {
                b.append("<div class=\"adp-link\" aria-disabled=\"true\">").append(AdpUi.icon(it[1])).append("<div><b>").append(it[2]).append("</b><small>").append(it[3]).append("</small></div></div>");
            }
        }
        b.append("</div>");
        if (!d.online()) {
            b.append("<p class=\"adp-note-off\">").append(AdpUi.icon("info")).append("<span>Inventory pages open while the player is online. ").append(AdpUi.esc(d.name())).append(" is offline right now.</span></p>");
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ punishments and notes

    private static String moderation(Data d, Perms p, SimpleDateFormat fmt) {
        StringBuilder b = new StringBuilder(8_000);
        b.append("<div class=\"adp-two\"><div class=\"adp-col\"><div class=\"adp-card\"><h3 class=\"adp-h\">").append(AdpUi.icon("gavel")).append("<span class=\"adp-grow\">Punishments</span></h3>");
        if (d.ban() != null) {
            b.append("<div class=\"adp-ban\">").append(AdpUi.icon("block")).append("<div><b>Banned</b><p>").append(AdpUi.esc(d.ban().reason() == null || d.ban().reason().isBlank() ? "No reason given" : d.ban().reason())).append("</p><small>")
                    .append(d.ban().source() == null || d.ban().source().isBlank() ? "" : "By " + AdpUi.esc(d.ban().source()) + " · ").append(d.ban().created() > 0 ? "Since " + fmt.format(new Date(d.ban().created())) : "")
                    .append(d.ban().expires() > 0 ? " · Until " + fmt.format(new Date(d.ban().expires())) : " · No end date").append("</small></div></div>");
        } else {
            b.append(AdpUi.empty("verified_user", "A clean record", d.name() + " has no active ban.", null));
        }
        b.append("<div class=\"adp-mod-actions\">");
        if (p.ban()) {
            b.append(banButton(d));
        }
        if (d.online() && p.kick()) {
            b.append(M3.actionForm("kick", "data-toast=\"Kicked " + AdpUi.esc(d.name()) + "\"", "<button type=\"submit\" class=\"adp-btn\" data-kind=\"warn\" data-m3-nobusy>" + AdpUi.icon("logout") + "<span>Kick</span></button>", "player", d.name()));
        }
        b.append("</div></div>");
        if (p.chat()) {
            b.append("<div class=\"adp-card\" id=\"pf-chatcard\" hidden><h3 class=\"adp-h\">").append(AdpUi.icon("forum")).append("<span class=\"adp-grow\">Chat moderation</span>")
                    .append("<a class=\"adp-btn m3b\" data-kind=\"text\" data-m3-soft id=\"pf-chatlink\" href=\"/chat-moderation\">Open history</a></h3><div id=\"pf-chatbody\" class=\"adp-sub\"></div></div>");
        }
        b.append("</div><div class=\"adp-col\"><div class=\"adp-card\"><h3 class=\"adp-h\">").append(AdpUi.icon("note_alt")).append("<span class=\"adp-grow\">Admin notes</span><span class=\"adp-sub\">")
                .append(d.notes().size()).append(d.notes().size() == 1 ? " note" : " notes").append("</span></h3>");
        if (p.notes()) {
            b.append("<form action=\"/action\" method=\"post\" class=\"adp-compose\" data-toast=\"Note added\">").append(M3.hidden("action", "add_note")).append(M3.hidden("uuid", d.uuid())).append(M3.hidden("player", d.name()))
                    .append("<input name=\"note\" required maxlength=\"1000\" autocomplete=\"off\" placeholder=\"Write a note for the team…\" aria-label=\"Add a note\"><button type=\"submit\" class=\"adp-btn\">")
                    .append(AdpUi.icon("send")).append("<span>Add</span></button></form>");
        } else {
            b.append("<p class=\"adp-sub\">Read-only access: note editing is disabled for your role.</p>");
        }
        b.append("<div class=\"adp-notes\">");
        for (Note n : d.notes()) {
            b.append(noteBubble(n, p.notes(), fmt, d.name()));
        }
        if (d.notes().isEmpty()) {
            b.append(AdpUi.empty("sticky_note_2", "No notes yet", "Notes are only visible to staff. Use them for warnings, context and hand-overs.", null));
        }
        return b.append("</div></div></div></div>").toString();
    }

    private static String noteBubble(Note n, boolean canDelete, SimpleDateFormat fmt, String player) {
        String del = canDelete ? M3.actionForm("delete_note", "data-toast=\"Note deleted\"", "<button type=\"submit\" class=\"adp-ico\" aria-label=\"Delete note\" title=\"Delete note\" data-tone=\"err\" data-m3-nobusy>"
                + AdpUi.icon("delete") + "</button>", "id", String.valueOf(n.id()), "player", player) : "";
        return "<div class=\"adp-note\"><div class=\"adp-note-head\"><span class=\"adp-note-av\">" + AdpUi.esc(n.admin() == null || n.admin().isEmpty() ? "?" : n.admin().substring(0, 1).toUpperCase(Locale.ROOT))
                + "</span><b>" + AdpUi.esc(n.admin()) + "</b><small>" + AdpUi.esc(fmt.format(new Date(n.createdAt()))) + "</small><span class=\"adp-grow\"></span>" + del + "</div><p>" + AdpUi.esc(n.text()) + "</p></div>";
    }

    // ------------------------------------------------------------------ sessions

    private static String sessionRows(Data d, int count, long now, SimpleDateFormat fmt) {
        if (d.sessions().isEmpty()) {
            return AdpUi.empty("history_toggle_off", "No sessions recorded", "Joins and leaves of this player appear here.", null);
        }
        long longest = 1;
        for (int i = 0; i < d.sessions().size(); i++) {
            longest = Math.max(longest, d.sessions().get(i).length(now, d.online() && i == 0));
        }
        StringBuilder b = new StringBuilder("<div class=\"adp-srows\">");
        for (int i = 0; i < count; i++) {
            Session s = d.sessions().get(i);
            boolean live = s.leaveTime() == 0 && d.online() && i == 0;
            long len = s.length(now, live);
            boolean lost = s.endedUnexpectedly(live);
            b.append("<div class=\"adp-srow\"><span class=\"adp-sico\" data-live=\"").append(live).append("\">").append(AdpUi.icon(live ? "sensors" : "login")).append("</span><div class=\"adp-sinfo\"><b>")
                    .append(AdpUi.esc(fmt.format(new Date(s.joinTime())))).append("</b><small>").append(AdpUi.ago(s.joinTime(), now)).append(s.ip() == null || s.ip().isEmpty() ? "" : " · " + AdpUi.ipSpan(s.ip())).append(lost ? " · <span title=\"The server stopped before this session was closed, so its length is unknown.\">ended unexpectedly</span>" : "").append("</small></div>")
                    .append("<div class=\"adp-sbar\"><i style=\"--w:").append(Math.max(3, Math.round(len * 100.0 / longest))).append("%\"").append(live ? " data-live" : "").append("></i></div><span class=\"adp-slen\">")
                    .append(live ? "live" : lost ? "—" : AdpUi.dur(len)).append("</span></div>");
        }
        return b.append("</div>").toString();
    }

    private static String sessions(Data d, long now, SimpleDateFormat fmt) {
        long total = 0;
        long longest = 0;
        int finished = 0;
        for (Session s : d.sessions()) {
            if (s.leaveTime() != 0) {
                total += s.length(now, false);
                longest = Math.max(longest, s.length(now, false));
                finished++;
            }
        }
        StringBuilder b = new StringBuilder("<div class=\"adp-card\"><div class=\"adp-sstats\">");
        b.append(stat("login", AdpUi.esc(String.valueOf(d.sessionCount())), "Sessions recorded")).append(stat("timer", finished == 0 ? "-" : AdpUi.dur(total / finished), "Average length"))
                .append(stat("hourglass_top", longest == 0 ? "-" : AdpUi.dur(longest), "Longest session")).append(stat("schedule", AdpUi.dur(d.playtimeMs()), "Total playtime")).append("</div>");
        b.append(sessionRows(d, d.sessions().size(), now, fmt));
        if (d.sessionCount() > d.sessions().size()) {
            b.append("<p class=\"adp-sub\" style=\"margin:12px 0 0\">Showing the latest ").append(d.sessions().size()).append(" of ").append(d.sessionCount()).append(" sessions.</p>");
        }
        return b.append("</div>").toString();
    }

    private static String stat(String icon, String value, String label) {
        return "<div class=\"adp-stat\">" + AdpUi.icon(icon) + "<b>" + value + "</b><small>" + label + "</small></div>";
    }

    // ------------------------------------------------------------------ guardian (filled by the page script from the Guardian API)

    private static String guardianShell(Data d) {
        return "<div class=\"adp-card\"><h3 class=\"adp-h\">" + AdpUi.icon("shield") + "<span class=\"adp-grow\">Block and container activity, last 7 days</span>"
                + "<a class=\"adp-btn m3b\" data-kind=\"text\" data-m3-soft href=\"/guardian?player=" + AdpUi.enc(d.name()) + "\">Open in Guardian</a></h3>"
                + "<div id=\"pf-gsum\" class=\"adp-sstats\"></div><div id=\"pf-glist\"><div class=\"adp-sk\" style=\"height:56px;margin-top:8px\"></div><div class=\"adp-sk\" style=\"height:56px;margin-top:8px\"></div><div class=\"adp-sk\" style=\"height:56px;margin-top:8px\"></div></div></div>";
    }
}
