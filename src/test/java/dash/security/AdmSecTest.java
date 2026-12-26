package dash.security;

import dash.adm.SecAssets;
import dash.adm.SecUi;
import dash.adm.SecTexts;
import dash.securitycheck.SecurityCheck;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** The shared pieces of the redesigned security pages: markup helpers, assets, the security check view and the translations. */
final class AdmSecTest {
    private AdmSecTest() {
    }

    static void run() throws Exception {
        helpers();
        assets();
        checkView();
        translations();
        System.out.println("AdmSecTest: all checks passed");
    }

    private static void helpers() {
        String evil = "<img src=x onerror=alert(1)>\"'";
        String chip = SecUi.chip(evil, "ok");
        check(!chip.contains("<img"), "chip text is escaped");
        String note = SecUi.note("err", "error", "plain <b>markup</b> allowed here");
        check(note.contains("role=\"alert\""), "an error note is announced as an alert");
        check(SecUi.note("ok", "check", "x").contains("role=\"status\""), "other notes are polite status messages");
        String danger = SecUi.danger("Remove it", "It cannot be undone.", "<form></form>", false);
        check(danger.contains("<details class=\"sx-danger\"") && !danger.contains(" open"), "a danger zone starts folded");
        check(SecUi.danger("t", "d", "b", true).contains(" open"), "a danger zone can start open");
        check(SecUi.plural(1, "session", "sessions").equals("1 session") && SecUi.plural(3, "session", "sessions").equals("3 sessions"), "plural");
        check(SecUi.attr(evil).indexOf('<') < 0 && SecUi.attr(evil).indexOf('"') < 0, "attribute values are escaped");
        String ring = SecUi.ring(150, "x", "y", 100);
        check(ring.contains("--v:100"), "a ring never exceeds 100 percent");
        check(SecUi.time(0).equals("unknown"), "no time is shown as unknown");
        check(SecUi.time(1_700_000_000_000L).contains("data-sx-ago"), "times carry the machine value for relative display");
        String field = SecUi.passwordField("Your password", "password", null);
        check(field.contains("type=\"password\"") && field.contains("autocomplete=\"current-password\""), "password field");
        String page = SecUi.page("demo", "<p>body</p>");
        check(page.contains("class=\"sx sxp-demo\"") && page.endsWith("</div>"), "page frame");
    }

    private static void assets() {
        String tags = SecAssets.tags();
        check(tags.contains("sec.css") && tags.contains("sec.js"), "both bundles are linked");
        check(tags.contains("&v="), "the bundles are content hashed");
        for (String f : new String[] {"sec.css", "sec.js"}) {
            String text = new String(SecAssets.get(f).bytes(), StandardCharsets.UTF_8);
            check(text.length() > 2000, f + " is not empty");
            check(!text.contains("${") && !text.contains("@@"), f + " has no build placeholders left");
        }
        check(SecAssets.text("sec-wait.css").contains(".sxw-steps"), "the waiting room styles are available as text");
        check(SecAssets.get("nope.css") == null || SecAssets.get("nope.css").bytes().length == 0, "an unknown file is empty");
    }

    private static void checkView() {
        List<SecurityCheck.Item> items = List.of(
                new SecurityCheck.Item("mfa", "shield", "Two-factor sign-in", SecurityCheck.Status.BAD, "Nobody uses a second factor.", "Open security", "/security"),
                new SecurityCheck.Item("java", "coffee", "Java runtime", SecurityCheck.Status.OK, "Up to date.", "", ""),
                new SecurityCheck.Item("<x>", "info", "<script>alert(1)</script>", SecurityCheck.Status.WARN, "<b>bad</b>", "Fix", "/settings"));
        String html = SecurityCheck.render(items, "intro <i>text</i>");
        check(!html.contains("<script>alert(1)</script>"), "check titles are escaped");
        check(html.contains("Open security") && html.contains("href=\"/security\""), "a failing check links to its fix");
        check(html.contains("data-sx-filter"), "the checks can be filtered");
        String clean = SecurityCheck.render(List.of(new SecurityCheck.Item("java", "coffee", "Java runtime", SecurityCheck.Status.OK, "Up to date.", "", "")), "");
        check(clean.contains("100"), "all good scores 100");
    }

    private static void translations() throws Exception {
        List<String> texts = SecTexts.all();
        check(texts.size() > 50, "the security pages list their texts");
        String de;
        try (InputStream in = AdmSecTest.class.getClassLoader().getResourceAsStream("web/i18n/de.json")) {
            check(in != null, "the German dictionary is bundled");
            de = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        List<String> missing = new java.util.ArrayList<>();
        for (String text : texts) {
            String key = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\":";
            if (!de.contains(key)) {
                missing.add(text);
            }
        }
        check(missing.isEmpty(), "every security page text has a German translation; missing: " + missing.subList(0, Math.min(5, missing.size())));
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("AdmSecTest: " + what);
        }
    }
}
