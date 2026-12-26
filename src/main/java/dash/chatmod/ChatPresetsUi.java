package dash.chatmod;

import dash.feature.FeatureRequest;
import dash.web.M3;
import dash.web.adp.AdpUi;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The "Presets" page of chat moderation: languages, audience age, strictness, categories, exceptions, preview, save. */
final class ChatPresetsUi {
    private ChatPresetsUi() {
    }

    private static final String P = ChatModerationModule.PAGE;

    static final List<String> TEXTS = new ArrayList<>(List.of(
            "Presets", "Ready-made rules", "Pick the languages and who is playing. Dash brings the word lists, decides what happens and keeps them up to date. Your own rules are never touched.",
            "Languages", "Words in {0}", "Several languages can be on at the same time.", "Who is playing", "Modelled on the age ratings of USK and PEGI. This is not an official rating.",
            "No presets", "Only your own rules apply.", "Ages 6 and up", "Ages 12 and up", "Ages 16 and up", "Adults only", "A server for children. Almost nothing gets through.",
            "Swearing is censored, sexual words are blocked.", "Strong insults are censored, mild swearing passes.", "Only hate, threats and scams are stopped.", "No ready-made rules.",
            "How strict", "Relaxed", "Balanced", "Strict", "Only whole words, also when written with digits, symbols, look-alike letters or spaced out. Fewest false alarms.",
            "Also word endings (stems), doubled or dropped letters. Recommended.", "Also one-letter typos, hidden inside longer words, written backwards and split over two messages. Can hit harmless words.",
            "What happens", "Severity 1", "Severity 2", "Severity 3", "Mild", "Medium", "Severe", "Allowed", "Only logged", "The message goes through unchanged. Only a line is written to the log (Live feed).", "Replaced with ***", "Blocked", "Blocked and muted {0} min",
            "Mild swearing", "Everyday swearing: damn, crap, hell.", "Strong insults", "Hard insults and vulgar words.", "Sexual content", "Sexual words and propositions.",
            "Hate and slurs", "Slurs and hate against groups of people.", "Threats and self-harm", "Threats, wishes of harm and calls to self-harm.", "Drugs", "Drug names and dealing.",
            "Scams and advertising", "Free-item scams, cheat and account sellers, server ads.", "Your exceptions", "Words the presets must never hit (one per line)",
            "Names of players are never a hit, and neither are the harmless words of the packs.", "Try it", "Check a message with these settings",
            "Preview changes", "Save presets", "Unsaved changes", "Discard", "What will change", "Nothing changes.", "Nothing is checked until you choose a language and an audience.",
            "Presets are off", "Presets are on", "Your own rules stay as they are ({0} rules).", "Word packs", "bundled", "from file", "version {0}", "{0} words",
            "Dash found no word of the chosen packs in this message.", "Would be handled like this:", "Active words", "You need the right to change chat moderation to use the presets.",
            "Presets saved.", "Languages: {0}", "Audience: {0}", "Strictness: {0}", "Switched off: {0}", "Exceptions changed.", "none", "Why it matched", "The settings are not saved yet.",
            "Pick at least one language and an audience.", "Words checked: {0}", "Why it matched:"));

    private static String cat(Presets.Category c) {
        return M3.esc(c.label());
    }

    private static String langName(String code) {
        return PackLibrary.LANGUAGES.getOrDefault(code, code);
    }

    private static String summary(Presets.Settings s) {
        if (!s.active()) {
            return "off";
        }
        List<String> names = new ArrayList<>();
        for (String l : s.languages()) {
            names.add(langName(l));
        }
        return String.join(" + ", names) + " · " + (s.age() == 18 ? "18+" : s.age() + "+") + " · " + s.strictness().label();
    }

    static String view(ChatModerationModule m, FeatureRequest r, Presets.Settings chosen, boolean preview) {
        boolean write = r.can(ChatModerationModule.WRITE);
        String dis = write ? "" : " disabled";
        Presets.Settings current = Presets.read(m.config());
        PackSet active = m.packSet();
        StringBuilder b = new StringBuilder("<div class=\"cm-presets\" data-age=\"").append(chosen.age()).append("\">");
        // where we stand
        b.append("<section class=\"adp-card\"><h3 class=\"adp-h\">").append(AdpUi.icon("auto_fix_high")).append("<span class=\"adp-grow\">Ready-made rules</span>")
                .append(current.active() ? AdpUi.chip("Presets are on", "ok", "check_circle") : AdpUi.chip("Presets are off", "neutral", "pause_circle")).append("</h3>")
                .append("<p class=\"adp-sub\">Pick the languages and who is playing. Dash brings the word lists, decides what happens and keeps them up to date. Your own rules are never touched.</p>")
                .append("<div class=\"cm-pnow\">").append(current.active() ? "<b>" + M3.esc(summary(current)) + "</b>" + AdpUi.chip(active.termCount() + " active words", "info", "spellcheck") : "")
                .append(AdpUi.chip(m.ruleSet().size() + " own rules", "neutral", "filter_alt")).append("</div>");
        if (!write) {
            b.append("<p class=\"adp-sub\">You need the right to change chat moderation to use the presets.</p>");
        }
        b.append("</section>");
        // the form
        b.append("<form action=\"").append(P).append("/presets\" method=\"post\" class=\"cm-pform\">");
        b.append("<section class=\"adp-card\"><h3 class=\"adp-h\">").append(AdpUi.icon("translate")).append("<span class=\"adp-grow\">Languages</span></h3><p class=\"adp-sub\">Several languages can be on at the same time.</p><div class=\"cm-pchips\">");
        for (Map.Entry<String, String> e : PackLibrary.LANGUAGES.entrySet()) {
            PackLibrary.Pack pack = m.library().get(e.getKey());
            b.append("<label class=\"cm-pchip\"><input type=\"checkbox\" name=\"lang_").append(e.getKey()).append("\" value=\"1\"").append(chosen.languages().contains(e.getKey()) ? " checked" : "").append(dis)
                    .append("><span class=\"cm-pbox\"><span class=\"material-symbols-rounded\">check</span></span><span class=\"cm-pname\"><b>").append(M3.esc(e.getValue())).append("</b><small>")
                    .append(pack == null ? "—" : pack.count() + " words").append("</small></span></label>");
        }
        b.append("</div></section>");
        b.append("<section class=\"adp-card\"><h3 class=\"adp-h\">").append(AdpUi.icon("family_restroom")).append("<span class=\"adp-grow\">Who is playing</span></h3>")
                .append("<p class=\"adp-sub\">Modelled on the age ratings of USK and PEGI. This is not an official rating.</p><div class=\"cm-pages\">");
        b.append(ageCard(0, chosen.age() == 0, dis));
        for (int age : Presets.AGES) {
            b.append(ageCard(age, chosen.age() == age, dis));
        }
        b.append("</div></section>");
        b.append("<section class=\"adp-card\"><h3 class=\"adp-h\">").append(AdpUi.icon("tune")).append("<span class=\"adp-grow\">How strict</span></h3><div class=\"cm-pstrict\">");
        for (Presets.Strictness s : Presets.Strictness.values()) {
            b.append("<label class=\"cm-pcard\"><input type=\"radio\" name=\"strictness\" value=\"").append(s.key()).append("\"").append(chosen.strictness() == s ? " checked" : "").append(dis)
                    .append("><span class=\"cm-pcardbody\"><b>").append(M3.esc(s.label())).append("</b><small>").append(M3.esc(s.help())).append("</small></span></label>");
        }
        b.append("</div></section>");
        b.append("<section class=\"adp-card\"><h3 class=\"adp-h\">").append(AdpUi.icon("rule")).append("<span class=\"adp-grow\">What happens</span></h3><div class=\"cm-pmatrix\">");
        b.append("<div class=\"cm-pmh\"><span></span><span>Mild</span><span>Medium</span><span>Severe</span></div>");
        for (Presets.Category c : Presets.Category.values()) {
            b.append("<div class=\"cm-pmrow\"><label class=\"cm-pcat\"><input type=\"checkbox\" name=\"cat_").append(c.key()).append("\" value=\"1\"").append(chosen.disabled().contains(c) ? "" : " checked").append(dis)
                    .append("><span class=\"cm-pbox\"><span class=\"material-symbols-rounded\">check</span></span><span class=\"cm-pcn\"><b>").append(cat(c)).append("</b><small>").append(M3.esc(c.help()))
                    .append("</small></span></label>");
            for (int age : Presets.AGES) {
                b.append("<div class=\"cm-pcells\" data-a=\"").append(age).append("\">");
                for (int sev = 1; sev <= 3; sev++) {
                    Presets.Reaction reaction = Presets.reaction(age, c, sev);
                    b.append("<span class=\"cm-pcell\" data-act=\"").append(reaction == null ? "none" : reaction.action().name().toLowerCase(Locale.ROOT)).append("\">")
                            .append(M3.esc(Presets.describe(reaction))).append("</span>");
                }
                b.append("</div>");
            }
            b.append("<div class=\"cm-pcells\" data-a=\"0\"><span class=\"cm-pcell\" data-act=\"none\">No presets</span><span class=\"cm-pcell\" data-act=\"none\"></span><span class=\"cm-pcell\" data-act=\"none\"></span></div></div>");
        }
        b.append("</div></section>");
        String allowText = preview ? (r.form("allow") == null ? "" : r.form("allow")) : m.config().get("preset.allow");
        if (allowText.length() > 1500) {
            allowText = allowText.substring(0, 1500);
        }
        b.append("<section class=\"adp-card\"><h3 class=\"adp-h\">").append(AdpUi.icon("verified_user")).append("<span class=\"adp-grow\">Your exceptions</span></h3>")
                .append("<p class=\"adp-sub\">Names of players are never a hit, and neither are the harmless words of the packs.</p>")
                .append(M3.field("Words the presets must never hit (one per line)", "<textarea name=\"allow\" rows=\"3\" maxlength=\"1500\"" + dis + ">" + M3.esc(allowText) + "</textarea>", "var(--scl)"))
                .append("</section>");
        String sample = r.form("sample") == null ? "" : r.form("sample");
        if (sample.length() > 300) {
            sample = sample.substring(0, 300);
        }
        b.append("<section class=\"adp-card\"><h3 class=\"adp-h\">").append(AdpUi.icon("science")).append("<span class=\"adp-grow\">Try it</span></h3>")
                .append(M3.field("Check a message with these settings", "<input name=\"sample\" maxlength=\"300\" autocomplete=\"off\" value=\"" + M3.esc(sample) + "\"" + dis + ">", "var(--scl)")).append("</section>");
        if (write) {
            b.append("<div class=\"cm-pbar\" id=\"cm-pbar\"").append(preview ? "" : " hidden").append("><span class=\"cm-pdirty\">").append(AdpUi.icon("edit_note")).append("<span>Unsaved changes</span></span><span class=\"adp-grow\"></span>")
                    .append(M3.button("text", "undo", "Discard", "type=\"button\" id=\"cm-pdiscard\""))
                    .append(M3.button("tonal", "visibility", "Preview changes", "name=\"step\" value=\"preview\""))
                    .append(M3.button("filled", "save", "Save presets", "name=\"step\" value=\"save\"")).append("</div>");
        }
        b.append("</form>");
        if (preview) {
            b.append(previewCard(m, r, current, chosen, allowText, sample));
        }
        b.append("<section class=\"adp-card\"><h3 class=\"adp-h\">").append(AdpUi.icon("library_books")).append("<span class=\"adp-grow\">Word packs</span></h3><div class=\"cm-ppacks\">");
        for (Map.Entry<String, String> e : PackLibrary.LANGUAGES.entrySet()) {
            PackLibrary.Pack pack = m.library().get(e.getKey());
            b.append("<div class=\"cm-ppack\"><b>").append(M3.esc(e.getValue())).append("</b>");
            if (pack == null) {
                b.append("<small>—</small>");
            } else {
                b.append(AdpUi.chip("version " + pack.version(), "neutral", null)).append(AdpUi.chip(pack.count() + " words", "neutral", null))
                        .append(AdpUi.chip(pack.source().equals("file") ? "from file" : "bundled", pack.source().equals("file") ? "info" : "neutral", null));
            }
            b.append("</div>");
        }
        b.append("</div></section>");
        b.append("<script>(function(){var f=document.querySelector('.cm-presets');if(!f)return;var bar=document.getElementById('cm-pbar');if(bar){var show=function(e){if(e&&e.target&&e.target.name==='sample')return;bar.hidden=false;};f.addEventListener('change',show);f.addEventListener('input',show);var d=document.getElementById('cm-pdiscard');if(d)d.addEventListener('click',function(){var u=location.pathname+'?v=presets';if(window.m3&&m3.go)m3.go(u);else location.href=u;});}document.querySelectorAll('.cm-presets input[name=age]').forEach(function(i){i.addEventListener('change',function(){f.setAttribute('data-age',i.value);});});})();</script>");
        return b.append("</div>").toString();
    }

    private static String ageCard(int age, boolean checked, String dis) {
        String value = age == 0 ? "off" : String.valueOf(age);
        String mark = age == 0 ? "—" : age == 18 ? "18" : String.valueOf(age);
        return "<label class=\"cm-pcard cm-page\"><input type=\"radio\" name=\"age\" value=\"" + value + "\"" + (checked ? " checked" : "") + dis + "><span class=\"cm-pcardbody\"><span class=\"cm-pnum\">" + mark
                + "</span><b>" + M3.esc(age == 0 ? "No presets" : Presets.ageLabel(age)) + "</b><small>" + M3.esc(age == 0 ? "Only your own rules apply." : Presets.ageHelp(age)) + "</small></span></label>";
    }

    private static String previewCard(ChatModerationModule m, FeatureRequest r, Presets.Settings current, Presets.Settings chosen, String allowText, String sample) {
        PackSet proposed = PackSet.build(m.library(), chosen);
        List<String> changes = new ArrayList<>();
        if (!current.languages().equals(chosen.languages())) {
            changes.add("Languages: " + (chosen.languages().isEmpty() ? "none" : names(chosen.languages())));
        }
        if (current.age() != chosen.age()) {
            changes.add("Audience: " + (chosen.age() == 0 ? "No presets" : Presets.ageLabel(chosen.age())));
        }
        if (current.strictness() != chosen.strictness()) {
            changes.add("Strictness: " + chosen.strictness().label());
        }
        if (!current.disabled().equals(chosen.disabled())) {
            List<String> off = new ArrayList<>();
            for (Presets.Category c : chosen.disabled()) {
                off.add(c.label());
            }
            changes.add("Switched off: " + (off.isEmpty() ? "none" : String.join(", ", off)));
        }
        if (!current.allow().equals(chosen.allow())) {
            changes.add("Exceptions changed.");
        }
        StringBuilder b = new StringBuilder("<section class=\"adp-card cm-pprev\"><h3 class=\"adp-h\">").append(AdpUi.icon("compare_arrows")).append("<span class=\"adp-grow\">What will change</span>")
                .append(AdpUi.chip("The settings are not saved yet.", "warn", "pending")).append("</h3>");
        if (!chosen.active()) {
            b.append("<p class=\"adp-sub\">").append(chosen.languages().isEmpty() && chosen.age() != 0 || chosen.age() == 0 && !chosen.languages().isEmpty()
                    ? "Pick at least one language and an audience." : "Nothing is checked until you choose a language and an audience.").append("</p>");
        }
        if (changes.isEmpty()) {
            b.append("<p class=\"adp-sub\">Nothing changes.</p>");
        } else {
            b.append("<ul class=\"cm-pchg\">");
            for (String c : changes) {
                b.append("<li>").append(M3.esc(c)).append("</li>");
            }
            b.append("</ul>");
        }
        if (chosen.active()) {
            b.append("<div class=\"cm-pnow\">").append(AdpUi.chip(proposed.termCount() + " active words", "info", "spellcheck"));
            for (String lang : chosen.languages()) {
                int words = 0;
                for (Map.Entry<String, int[]> e : proposed.counts().entrySet()) {
                    if (e.getKey().startsWith(lang + "/")) {
                        words += e.getValue()[1];
                    }
                }
                b.append(AdpUi.chip(langName(lang) + " " + words, "neutral", null));
            }
            b.append("</div>");
        }
        b.append("<p class=\"adp-sub\">Your own rules stay as they are (").append(m.ruleSet().size()).append(" rules).</p>");
        if (!sample.isBlank()) {
            List<PackSet.Found> found = proposed.match(Normalizer.normalize(sample));
            b.append("<h4 class=\"cm-ph\">Try it</h4>");
            if (found.isEmpty()) {
                b.append("<div class=\"cm-hitrow\"><span class=\"material-symbols-rounded\">check_circle</span><span><b>Dash found no word of the chosen packs in this message.</b></span></div>");
            }
            for (PackSet.Found f : found) {
                Presets.Reaction reaction = Presets.reaction(chosen.age(), f.category(), f.severity());
                b.append("<div class=\"cm-hitrow\"><span class=\"material-symbols-rounded\">").append(f.rule().action() == Rule.Action.MUTE ? "voice_over_off" : f.rule().action() == Rule.Action.BLOCK ? "block"
                        : f.rule().action() == Rule.Action.REPLACE ? "edit_off" : f.rule().action() == Rule.Action.LOG ? "history" : "visibility").append("</span><span><b>").append(M3.esc(Presets.describe(reaction))).append("</b> &middot; ")
                        .append(M3.esc(f.category().label())).append("<small>").append(M3.esc(f.explain())).append("</small>")
                        .append(reaction != null && reaction.action() == Rule.Action.LOG ? "<small>" + M3.esc(ChatUi.LOG_NOTE) + "</small>" : "").append("</span></div>");
            }
        }
        b.append("<form action=\"").append(P).append("/presets\" method=\"post\" class=\"cm-pbar\">");
        for (String lang : chosen.languages()) {
            b.append(M3.hidden("lang_" + lang, "1"));
        }
        b.append(M3.hidden("age", chosen.age() == 0 ? "off" : String.valueOf(chosen.age()))).append(M3.hidden("strictness", chosen.strictness().key()));
        for (Presets.Category c : Presets.Category.values()) {
            if (!chosen.disabled().contains(c)) {
                b.append(M3.hidden("cat_" + c.key(), "1"));
            }
        }
        b.append(M3.hidden("allow", allowText)).append(M3.hidden("step", "save")).append(M3.button("filled", "save", "Save presets", null)).append("</form></section>");
        return b.toString();
    }

    private static String names(java.util.Collection<String> codes) {
        List<String> out = new ArrayList<>();
        for (String c : codes) {
            out.add(langName(c));
        }
        return String.join(", ", out);
    }
}
