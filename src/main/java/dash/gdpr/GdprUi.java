package dash.gdpr;

import dash.adm.SecUi;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.web.M3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The pages of the data-protection tool. Everything dynamic goes through {@link M3#esc}. Platform free. */
final class GdprUi {
    private static final String P = GdprModule.PAGE;

    private GdprUi() {
    }

    static final List<String> TEXTS = new ArrayList<>(List.of(
            "GDPR tool", "Data protection", "Look up a player", "Player name or UUID", "Look up", "What is held about this player", "Create export", "Export as ZIP",
            "Mask IP addresses in the export", "Reason (goes into the request log)", "Preview erasure", "Also remove ban list and whitelist entries",
            "Erase now", "Erase this player's data?", "Type the confirmation text", "Legal hold", "Set legal hold", "Clear legal hold", "Request log", "Receipts",
            "Retention", "How long each store keeps data", "Stores", "Download", "Download receipt", "Download export", "Rows", "Store", "Table",
            "delete", "anonymise", "keep", "Nothing was changed. This is only a preview.", "The export expires after a short time.", "Save",
            "Stores are registered by the modules that own the data. A new module adds its own store with one line.",
            "Not covered: Minecraft's own files (world/playerdata, stats, advancements, usercache.json), other " + dash.web.Words.pick("plugins", "mods") + "' data, and copies already sent to outside services such as Discord.",
            "The audit log is a tamper-evident chain. Erasure never changes it; the displayed log shows a pseudonym instead of the name.",
            "Only the main admin can use this page.", "Not signed", "Signed with the audit key", "No requests yet.", "No receipts yet.",
            "Counts only: no content is shown here.", "A legal hold is set for this player", "No data is held about this player.", "Erase", "Back"));

    private static String time(long millis) {
        return GdprModule.stamp(millis);
    }

    private static String card(String icon, String title, String chips, String body) {
        String tone = icon.equals("delete_forever") ? "err" : icon.equals("gavel") ? "warn" : icon.equals("download") || icon.equals("folder_zip") ? "ok" : "info";
        return SecUi.card(icon, title, tone, chips == null ? "" : chips, body);
    }

    private static String row(String icon, String title, String sub, String end, String unused) {
        return SecUi.li(icon, title, sub, end);
    }

    private static String banner(String icon, String text, String tone) {
        return SecUi.note(tone, icon, text);
    }

    private static String empty(String icon, String title, String body) {
        return SecUi.empty(icon, title, body, null);
    }

    private static String field(String label, String control, String unused) {
        return SecUi.field(label, control);
    }

    private static FeatureResponse wrap(String tone, String icon, String title, String lead, String body) {
        SecUi.heroArt("data");
        return FeatureResponse.page("GDPR tool", SecUi.open("gdpr") + SecUi.hero(tone, icon, 3, "Data protection", title, lead, null, null)
                + "<div class=\"sx-stack\">" + body + "</div>" + SecUi.close());
    }

    private static String hiddenPlayer(Subject subject) {
        return M3.hidden("player", subject.display());
    }

    private static String back() {
        return "<div class=\"sx-actions\">" + SecUi.link("text", "arrow_back", "Back", P, null) + "</div>";
    }

    // ------------------------------------------------------------------ overview

    static FeatureResponse overview(GdprModule m, FeatureRequest r, String banner) {
        GdprService s = m.service();
        StringBuilder b = new StringBuilder();
        if (banner != null) {
            b.append(banner);
        }
        b.append(card("person_search", "Look up a player", null,
                "<form action=\"" + P + "/lookup\" method=\"post\" style=\"display:flex;gap:8px;flex-wrap:wrap;align-items:flex-end;margin:0\"><div style=\"flex:1 1 260px\">"
                        + field("Player name or UUID", "<input name=\"player\" maxlength=\"40\" autocomplete=\"off\">", "var(--scl)") + "</div>"
                        + SecUi.button("filled", "search", "Look up", null) + "</form>"
                        + "<div style=\"font-size:13px;color:var(--onv)\">Counts only: no content is shown here.</div>"));
        StringBuilder stores = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
        for (GdprProvider p : s.registry().providers()) {
            stores.append(row("database", M3.esc(p.title()), M3.esc(p.description()), SecUi.chip(p.id(), "neutral"), null));
        }
        stores.append("<div style=\"font-size:13px;color:var(--onv)\">Stores are registered by the modules that own the data. A new module adds its own store with one line.</div>");
        stores.append("<div style=\"font-size:13px;color:var(--onv)\">Not covered: Minecraft's own files (world/playerdata, stats, advancements, usercache.json), other " + dash.web.Words.pick("plugins", "mods") + "' data, and copies already sent to outside services such as Discord.</div>");
        stores.append("<div style=\"font-size:13px;color:var(--onv)\">The audit log is a tamper-evident chain. Erasure never changes it; the displayed log shows a pseudonym instead of the name.</div></div>");
        b.append(card("database", "Stores", SecUi.chip(String.valueOf(s.registry().providers().size()), "neutral"), stores.toString()));
        b.append(card("schedule", "Retention", null, retention(m, s)));
        List<LegalHolds.Hold> holds = s.holds().all();
        if (!holds.isEmpty()) {
            StringBuilder h = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
            for (LegalHolds.Hold hold : holds) {
                h.append(row("gavel", "Legal hold since " + M3.esc(time(hold.since())), M3.esc(hold.reason() + " (set by " + hold.by() + ")"), SecUi.chip("hold", "warn"), null));
            }
            b.append(card("gavel", "Legal hold", SecUi.chip(String.valueOf(holds.size()), "warn"), h.append("</div>").toString()));
        }
        StringBuilder log = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
        List<RequestLog.Entry> entries = s.log().recent(30);
        if (entries.isEmpty()) {
            log.append(empty("history", "No requests yet.", null));
        }
        for (RequestLog.Entry e : entries) {
            log.append(row("history", M3.esc(e.kind()) + " &middot; " + M3.esc(e.subject()), M3.esc(time(e.time()) + " - " + e.actor() + (e.reason().isEmpty() ? "" : " - " + e.reason()) + (e.result().isEmpty() ? "" : " - " + e.result())), null, null));
        }
        b.append(card("history", "Request log", null, log.append("</div>").toString()));
        List<String> receipts = s.receiptIds();
        StringBuilder rc = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
        if (receipts.isEmpty()) {
            rc.append(empty("receipt_long", "No receipts yet.", null));
        }
        for (int i = receipts.size() - 1; i >= 0 && i >= receipts.size() - 20; i--) {
            rc.append(row("receipt_long", M3.esc(receipts.get(i)), null, SecUi.link("tonal", "download", "Download receipt", P + "/receipt?id=" + receipts.get(i), null), null));
        }
        b.append(card("receipt_long", "Receipts", null, rc.append("</div>").toString()));
        return wrap("info", "privacy_tip", "Look up, export and erase personal data", "What the panel stores about a person, in one place. Counts only: nothing is shown until you open a player.", b.toString());
    }

    private static String retention(GdprModule m, GdprService s) {
        StringBuilder b = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
        for (GdprProvider p : s.registry().providers()) {
            for (GdprProvider.RetentionInfo info : p.retention()) {
                String control = "";
                String text = info.text();
                if (!info.configKey().isEmpty()) {
                    long now = m.retentionValue(info);
                    control = "<form action=\"" + P + "/retention\" method=\"post\" style=\"display:flex;gap:6px;align-items:center;margin:0\">" + M3.hidden("key", info.configKey())
                            + "<input name=\"value\" inputmode=\"numeric\" value=\"" + (now < 0 ? "" : String.valueOf(now)) + "\" aria-label=\"" + M3.esc(info.what()) + "\" style=\"width:90px;height:40px;border-radius:12px;border:1px solid var(--ol);background:transparent;color:var(--on);padding:0 10px\"> "
                            + M3.esc(info.unit()) + SecUi.button("tonal", "save", "Save", null) + "</form>";
                }
                b.append(row("schedule", M3.esc(info.what()) + " &middot; " + M3.esc(p.title()), M3.esc(text), control, null));
            }
        }
        return b.append("</div>").toString();
    }

    // ------------------------------------------------------------------ one player

    static FeatureResponse subjectPage(GdprModule m, FeatureRequest r, Subject subject, GdprService.Summary summary, String banner) {
        StringBuilder b = new StringBuilder(back());
        if (banner != null) {
            b.append(banner);
        }
        StringBuilder head = new StringBuilder();
        head.append(row("person", M3.esc(subject.hasName() ? subject.name() : "Unknown name"), M3.esc(subject.hasUuid() ? subject.uuid() : "UUID not known") + " &middot; pseudonym " + M3.esc(summary.token()),
                SecUi.chip(summary.total() + " rows", summary.total() == 0 ? "neutral" : "info"), null));
        if (summary.hold() != null) {
            head.append(banner("gavel", "A legal hold is set for this player: " + M3.esc(summary.hold().reason()) + " (since " + M3.esc(time(summary.hold().since())) + "). It cannot be erased until the hold is cleared.", "warn"));
        }
        StringBuilder stores = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
        for (GdprService.StoreCount c : summary.stores()) {
            StringBuilder tables = new StringBuilder();
            for (Map.Entry<String, Long> e : c.tables().entrySet()) {
                tables.append(tables.length() == 0 ? "" : ", ").append(e.getKey()).append(' ').append(e.getValue());
            }
            stores.append(row("database", M3.esc(c.title()), M3.esc(tables.toString()) + (c.error().isEmpty() ? "" : " - " + M3.esc(c.error())), SecUi.chip(String.valueOf(c.rows()), c.rows() == 0 ? "neutral" : "info"), null));
        }
        if (summary.total() == 0) {
            stores.append(empty("inbox", "No data is held about this player.", null));
        }
        head.append(stores.append("</div>"));
        b.append(card("person", "What is held about this player", null, "<div style=\"display:flex;flex-direction:column;gap:8px\">" + head + "</div>"));
        b.append(card("download", "Export as ZIP", null, "<form action=\"" + P + "/export\" method=\"post\" style=\"display:flex;flex-direction:column;gap:10px;margin:0\">" + hiddenPlayer(subject)
                + "<label style=\"display:flex;gap:8px;align-items:center\"><input type=\"checkbox\" name=\"mask\" value=\"1\"> Mask IP addresses in the export</label>"
                + field("Reason (goes into the request log)", "<input name=\"reason\" maxlength=\"300\" autocomplete=\"off\">", "var(--scl)")
                + "<div>" + SecUi.button("filled", "folder_zip", "Create export", null) + "</div></form>"));
        b.append(card("delete_forever", "Erase", null, "<form action=\"" + P + "/erase-preview\" method=\"post\" style=\"display:flex;flex-direction:column;gap:10px;margin:0\">" + hiddenPlayer(subject)
                + "<label style=\"display:flex;gap:8px;align-items:center\"><input type=\"checkbox\" name=\"serverlists\" value=\"1\"> Also remove ban list and whitelist entries</label>"
                + field("Reason (goes into the request log)", "<input name=\"reason\" maxlength=\"300\" autocomplete=\"off\">", "var(--scl)")
                + "<div>" + SecUi.button("outline", "preview", "Preview erasure", null) + "</div></form>"));
        boolean held = summary.hold() != null;
        b.append(card("gavel", "Legal hold", null, "<form action=\"" + P + "/hold\" method=\"post\" style=\"display:flex;flex-direction:column;gap:10px;margin:0\">" + hiddenPlayer(subject)
                + M3.hidden("do", held ? "clear" : "set")
                + field("Reason (goes into the request log)", "<input name=\"reason\" maxlength=\"300\" autocomplete=\"off\">", "var(--scl)")
                + "<div>" + SecUi.button("tonal", "gavel", held ? "Clear legal hold" : "Set legal hold", null) + "</div></form>"));
        return wrap("info", "person_search", "What is held about a player", "Export the data or erase it. Erasure needs a preview first and the typed confirmation.", b.toString());
    }

    static FeatureResponse exportPage(GdprModule m, FeatureRequest r, Subject subject, GdprService.ExportResult result) {
        StringBuilder b = new StringBuilder(back());
        b.append(banner("check_circle", "The export has " + result.rows() + " entries in " + result.perStore().size() + " stores. It expires at " + M3.esc(time(result.expires())) + ".", "ok"));
        StringBuilder rows = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
        for (Map.Entry<String, Long> e : result.perStore().entrySet()) {
            rows.append(row("database", M3.esc(e.getKey()), null, SecUi.chip(String.valueOf(e.getValue()), e.getValue() == 0 ? "neutral" : "info"), null));
        }
        rows.append("<div>").append(SecUi.link("filled", "download", "Download export", P + "/download?id=" + result.id(), null)).append("</div></div>");
        b.append(card("folder_zip", "Export as ZIP", SecUi.chip(result.bytes() / 1024 + " KB", "neutral"), rows.toString()));
        return wrap("ok", "folder_zip", "The export is ready", "Download it before it expires.", b.toString());
    }

    // ------------------------------------------------------------------ erasure

    static FeatureResponse previewPage(GdprModule m, FeatureRequest r, Subject subject, ErasePlan plan, GdprService.Options options) {
        return previewPage(m, r, subject, plan, options, null);
    }

    static FeatureResponse previewPage(GdprModule m, FeatureRequest r, Subject subject, ErasePlan plan, GdprService.Options options, String refusal) {
        StringBuilder b = new StringBuilder(back());
        if (refusal != null) {
            b.append(banner("error", M3.esc(refusal), "err"));
        }
        b.append(banner("info", "Nothing was changed. This is only a preview.", "info"));
        b.append(card("preview", "Preview erasure", SecUi.chip("Rows to delete: " + plan.deleted(), "neutral"), "<div style=\"display:flex;flex-direction:column;gap:10px\"><div style=\"font-weight:600\">"
                + M3.esc(plan.counts(false)) + "</div>" + planRows(plan) + "</div>"));
        LegalHolds.Hold hold = m.service().holds().get(subject);
        if (hold != null) {
            b.append(banner("gavel", "A legal hold is set: " + M3.esc(hold.reason()) + ". Clear it before erasing.", "warn"));
        }
        String phrase = GdprService.confirmPhrase(subject);
        String reason = r.form("reason") == null ? "" : r.form("reason");
        b.append(card("delete_forever", "Erase", null, "<form action=\"" + P + "/erase\" method=\"post\" style=\"display:flex;flex-direction:column;gap:10px;margin:0\">" + hiddenPlayer(subject)
                + M3.hidden("digest", plan.digest()) + (options.removeServerLists() ? M3.hidden("serverlists", "1") : "")
                + "<div style=\"font-size:14px\">Type <strong style=\"font-family:monospace\">" + M3.esc(phrase) + "</strong> to confirm.</div>"
                + field("Type the confirmation text", "<input name=\"typed\" maxlength=\"80\" autocomplete=\"off\">", "var(--scl)")
                + field("Reason (goes into the request log)", "<input name=\"reason\" maxlength=\"300\" autocomplete=\"off\" value=\"" + M3.esc(reason) + "\">", "var(--scl)")
                + "<div>" + SecUi.button("danger", "delete_forever", "Erase now", M3.confirm("delete_forever", "Erase this player's data?", "This cannot be undone. A signed receipt is created.", "Erase", true)) + "</div></form>"));
        return wrap("warn", "preview", "Preview the erasure", "Nothing is changed until you confirm at the bottom of this page.", b.toString());
    }

    private static String planRows(ErasePlan plan) {
        StringBuilder rows = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:6px\">");
        for (ErasePlan.ProviderPlan p : plan.providers()) {
            for (GdprProvider.Step step : p.steps()) {
                if (step.rows() == 0 && step.mode() != GdprProvider.Mode.KEEP) {
                    continue;
                }
                if (step.rows() == 0) {
                    continue;
                }
                String tone = step.mode() == GdprProvider.Mode.DELETE ? "err" : step.mode() == GdprProvider.Mode.ANONYMISE ? "warn" : "ok";
                rows.append(row(step.mode() == GdprProvider.Mode.KEEP ? "lock" : step.mode() == GdprProvider.Mode.DELETE ? "delete" : "visibility_off",
                        M3.esc(p.title()) + " &middot; " + M3.esc(step.table()), step.note().isEmpty() ? null : M3.esc(step.note()),
                        SecUi.chip(step.mode().name().toLowerCase(Locale.ROOT) + " " + step.rows(), tone), null));
            }
            if (!p.error().isEmpty()) {
                rows.append(banner("error", M3.esc(p.title() + ": " + p.error()), "err"));
            }
        }
        if (plan.deleted() + plan.anonymised() + plan.kept() == 0) {
            rows.append(empty("inbox", "No data is held about this player.", null));
        }
        return rows.append("</div>").toString();
    }

    static FeatureResponse erasedPage(GdprModule m, FeatureRequest r, String token, GdprService.EraseResult result) {
        StringBuilder b = new StringBuilder(back());
        b.append(banner(result.plan().hasErrors() ? "warning" : "check_circle", M3.esc(result.message()), result.plan().hasErrors() ? "warn" : "ok"));
        boolean signed = result.receiptJson().contains("\"signed\":true");
        b.append(card("receipt_long", "Receipts", SecUi.chip(signed ? "Signed with the audit key" : "Not signed", signed ? "ok" : "warn"),
                "<div style=\"display:flex;flex-direction:column;gap:10px\"><div style=\"font-weight:600\">" + M3.esc(result.plan().counts(true)) + "</div>" + planRows(result.plan())
                        + "<div style=\"font-size:13px;color:var(--onv)\">The preview " + (result.matchedPreview() ? "matched" : "did not match") + " what was done. Pseudonym: " + M3.esc(token) + ".</div>"
                        + "<div>" + SecUi.link("filled", "download", "Download receipt", P + "/receipt?id=" + result.receiptId(), null) + "</div></div>"));
        return wrap("ok", "receipt_long", "Erasure finished", "The receipt proves what was removed. Keep it for your records.", b.toString());
    }
}
