package dash.securitycheck;

import dash.adm.SecUi;
import dash.web.M3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The page of the security check: a posture score ring, the checks grouped by area (worst first, each with its severity and a
 * one-click link to where it is fixed) and a "fix first" queue. Pure markup over {@link SecurityCheck.Item}; no check runs here.
 */
final class SecurityCheckView {
    private SecurityCheckView() {
    }

    /** Area of a check: id, title, icon. */
    private record Area(String id, String title, String icon) {
    }

    private static final List<Area> AREAS = List.of(
            new Area("access", "Sign-in and access", "passkey"),
            new Area("network", "Network and exposure", "lan"),
            new Area("secrets", "Secrets and keys", "key"),
            new Area("software", "Software", "system_update"),
            new Area("settings", "Settings", "tune"));

    private static String areaOf(String itemId) {
        return switch (itemId) {
            case "twofa" -> "access";
            case "proxy", "https", "ports" -> "network";
            case "secrets" -> "secrets";
            case "version", "java" -> "software";
            default -> "settings";
        };
    }

    /** 0..100: good counts 1, a warning half, a failure nothing; items that only inform are left out. */
    static int score(List<SecurityCheck.Item> items) {
        double sum = 0;
        int n = 0;
        for (SecurityCheck.Item i : items) {
            switch (i.status()) {
                case OK -> { sum += 1; n++; }
                case WARN -> { sum += 0.5; n++; }
                case BAD -> n++;
                default -> { }
            }
        }
        return n == 0 ? 100 : (int) Math.round(sum * 100.0 / n);
    }

    static String tone(int[] c, int score) {
        int bad = c[SecurityCheck.Status.BAD.ordinal()];
        int warn = c[SecurityCheck.Status.WARN.ordinal()];
        if (bad > 0) {
            return score < 60 ? "err" : "warn";
        }
        return warn > 0 ? "warn" : "ok";
    }

    private static String grade(int[] c, int score) {
        int bad = c[SecurityCheck.Status.BAD.ordinal()];
        int warn = c[SecurityCheck.Status.WARN.ordinal()];
        if (bad == 0 && warn == 0) {
            return "Strong";
        }
        if (score >= 75) {
            return "Good";
        }
        return score >= 50 ? "Needs work" : "At risk";
    }

    static String render(List<SecurityCheck.Item> items, String intro) {
        int[] c = SecurityCheck.counts(items);
        int bad = c[SecurityCheck.Status.BAD.ordinal()];
        int warn = c[SecurityCheck.Status.WARN.ordinal()];
        int ok = c[SecurityCheck.Status.OK.ordinal()];
        int info = c[SecurityCheck.Status.INFO.ordinal()];
        int score = score(items);
        String tone = tone(c, score);

        String title;
        if (bad > 0) {
            title = bad + (bad == 1 ? " item needs attention now" : " items need attention now");
        } else if (warn > 0) {
            title = warn + (warn == 1 ? " item is worth a look" : " items are worth a look");
        } else {
            title = "Everything checked looks good";
        }
        StringBuilder aside = new StringBuilder();
        aside.append(SecUi.ring(score, Integer.toString(score), grade(c, score), 176));
        aside.append("<div class=\"sx-stats sx-stats-col\">")
                .append(SecUi.stat(Integer.toString(ok), "Good", "ok"))
                .append(SecUi.stat(Integer.toString(warn), "Check", "warn"))
                .append(SecUi.stat(Integer.toString(bad), "Fix now", "err"))
                .append("</div>");

        StringBuilder html = new StringBuilder(12_000);
        html.append(SecUi.open("check"));
        html.append(SecUi.hero(tone, bad > 0 ? "gpp_bad" : warn > 0 ? "gpp_maybe" : "verified_user", 3, "Security posture", title, M3.esc(intro), null, aside.toString()));

        // the queue of things to fix, worst first
        List<SecurityCheck.Item> queue = new ArrayList<>();
        for (SecurityCheck.Item i : items) {
            if (i.status() == SecurityCheck.Status.BAD) {
                queue.add(i);
            }
        }
        for (SecurityCheck.Item i : items) {
            if (i.status() == SecurityCheck.Status.WARN) {
                queue.add(i);
            }
        }

        html.append("<div class=\"sx-cols\"><div class=\"sx-stack\">");
        html.append("<div class=\"sx-seg\" role=\"group\" aria-label=\"Filter the checks\" data-sx-filter=\"#sx-checks\">")
                .append(filterChip("all", "All", items.size(), true))
                .append(filterChip("attention", "Needs attention", bad + warn, false))
                .append(filterChip("ok", "Good", ok + info, false)).append("</div>");
        html.append("<div class=\"sx-stack\" id=\"sx-checks\">");
        Map<String, List<SecurityCheck.Item>> byArea = new LinkedHashMap<>();
        for (Area a : AREAS) {
            byArea.put(a.id(), new ArrayList<>());
        }
        for (SecurityCheck.Item i : items) {
            byArea.get(areaOf(i.id())).add(i);
        }
        for (Area a : AREAS) {
            List<SecurityCheck.Item> list = byArea.get(a.id());
            if (list.isEmpty()) {
                continue;
            }
            list.sort((x, y) -> Integer.compare(severity(y.status()), severity(x.status())));
            html.append("<section class=\"sx-card sx-area\" data-sx-group><header class=\"sx-head\"><span class=\"sx-ico\" data-tone=\"")
                    .append(areaTone(list)).append("\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">").append(a.icon()).append("</span></span><h2>")
                    .append(M3.esc(a.title())).append("</h2>").append(SecUi.chip(areaSummary(list), areaTone(list))).append("</header><ul class=\"sx-checklist\">");
            for (SecurityCheck.Item i : list) {
                html.append(checkRow(i));
            }
            html.append("</ul></section>");
        }
        html.append("</div><div data-sx-none hidden>").append(SecUi.empty("filter_alt_off", "No check matches", "Pick another filter.", null)).append("</div></div>");

        // side: fix first
        html.append("<aside class=\"sx-stack sx-sticky\">");
        if (queue.isEmpty()) {
            html.append(SecUi.card("task_alt", "Fix first", "ok", null,
                    SecUi.empty("verified_user", "Nothing to fix", "All checks pass. Run the check again after you change a setting.",
                            SecUi.link("tonal", "refresh", "Check again", "/security-check", null))));
        } else {
            StringBuilder q = new StringBuilder("<ol class=\"sx-queue\">");
            int n = 1;
            for (SecurityCheck.Item i : queue) {
                q.append("<li data-status=\"").append(i.status().name().toLowerCase(Locale.ROOT)).append("\"><span class=\"n\">").append(n++).append("</span><div class=\"tx\"><b>")
                        .append(M3.esc(i.title())).append("</b><small>").append(M3.esc(shortText(i.explanation()))).append("</small></div>");
                if (i.fixHref() != null && !i.fixHref().isBlank()) {
                    q.append(SecUi.link(i.status() == SecurityCheck.Status.BAD ? "filled sm" : "tonal sm", "arrow_forward", i.fixLabel(), i.fixHref(), null));
                }
                q.append("</li>");
            }
            q.append("</ol>");
            html.append(SecUi.card("priority_high", "Fix first", bad > 0 ? "err" : "warn", SecUi.chip(Integer.toString(queue.size()), bad > 0 ? "err" : "warn"), q.toString()));
        }
        html.append(SecUi.card("lightbulb", "How the score works", "info", null,
                "<p class=\"sx-note\">Every check counts the same: good is a full point, a warning half a point, a failure none. Items that only inform are left out. Nothing here changes a setting by itself; each link opens the page where the item is fixed.</p>"));
        html.append("</aside></div>");
        html.append(SecUi.close());
        return html.toString();
    }

    private static String filterChip(String value, String label, int count, boolean on) {
        return "<button type=\"button\" class=\"sx-fc\" data-f=\"" + value + "\" aria-pressed=\"" + on + "\">" + M3.esc(label) + " <b>" + count + "</b></button>";
    }

    private static int severity(SecurityCheck.Status s) {
        return switch (s) {
            case BAD -> 3;
            case WARN -> 2;
            case INFO -> 1;
            default -> 0;
        };
    }

    private static String areaTone(List<SecurityCheck.Item> list) {
        int worst = 0;
        for (SecurityCheck.Item i : list) {
            worst = Math.max(worst, severity(i.status()));
        }
        return worst >= 3 ? "err" : worst == 2 ? "warn" : "ok";
    }

    private static String areaSummary(List<SecurityCheck.Item> list) {
        long attention = list.stream().filter(i -> i.status() == SecurityCheck.Status.BAD || i.status() == SecurityCheck.Status.WARN).count();
        return attention == 0 ? "All good" : attention + " to look at";
    }

    private static String shortText(String text) {
        if (text == null) {
            return "";
        }
        int dot = text.indexOf(". ");
        String first = dot > 0 ? text.substring(0, dot + 1) : text;
        return first.length() > 150 ? first.substring(0, 147) + "..." : first;
    }

    private static String tone(SecurityCheck.Status s) {
        return switch (s) {
            case OK -> "ok";
            case WARN -> "warn";
            case BAD -> "err";
            default -> "info";
        };
    }

    private static String checkRow(SecurityCheck.Item item) {
        String attention = item.status() == SecurityCheck.Status.BAD || item.status() == SecurityCheck.Status.WARN ? "attention" : "ok";
        String label = switch (item.status()) {
            case OK -> "Good";
            case WARN -> "Check";
            case BAD -> "Fix now";
            default -> "Info";
        };
        StringBuilder b = new StringBuilder(900);
        b.append("<li class=\"sx-check\" data-check=\"").append(M3.esc(item.id())).append("\" data-status=\"").append(item.status().name().toLowerCase(Locale.ROOT))
                .append("\" data-k=\"").append(attention).append("\" data-tone=\"").append(tone(item.status())).append("\"><span class=\"stripe\"></span>")
                .append("<span class=\"sx-ico\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">").append(M3.esc(item.icon())).append("</span></span>")
                .append("<div class=\"tx\"><div class=\"top\"><b>").append(M3.esc(item.title())).append("</b>").append(SecUi.dotChip(label, tone(item.status())))
                .append("</div><p>").append(M3.esc(item.explanation())).append("</p></div>");
        if (item.fixHref() != null && !item.fixHref().isBlank()) {
            String kind = item.status() == SecurityCheck.Status.BAD ? "filled sm" : item.status() == SecurityCheck.Status.WARN ? "tonal sm" : "text sm";
            b.append("<div class=\"fix\">").append(SecUi.link(kind, "arrow_forward", item.fixLabel(), item.fixHref(), null)).append("</div>");
        }
        return b.append("</li>").toString();
    }
}
