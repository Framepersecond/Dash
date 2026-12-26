package dash.community;

import dash.feature.FeatureHost;
import dash.feature.FeatureRequest;
import dash.feature.PublicSite;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the setup assistant can ask about each public page: one table with the name of the answer, the config key, the kind of
 * value and its limits. Reading, checking and previewing all use this table, so an answer always means the same thing.
 */
public final class PageOptions {
    public enum Kind { LINE, TEXT, LINES, FLAG, NUMBER, CHOICE }

    /** {@code label} is what the plan calls it; {@code max} = characters, lines of a list ({@link Kind#LINES}) or the largest number. */
    public record Option(String name, String key, Kind kind, Object standard, int min, int max, String label, List<String> choices) {
        /** The value set now. */
        public Object read(FeatureHost h) {
            return switch (kind) {
                case FLAG -> h.configBoolean(key, (Boolean) standard);
                case NUMBER -> h.configLong(key, ((Number) standard).longValue());
                default -> h.configString(key, (String) standard);
            };
        }

        /** The cleaned answer, or null when it is not valid. */
        public Object parse(String raw) {
            String v = raw == null ? "" : raw;
            return switch (kind) {
                case LINE -> NameRules.line(v, max);
                case TEXT -> NameRules.text(v, max);
                case FLAG -> v.equals("1") ? Boolean.TRUE : v.equals("0") ? Boolean.FALSE : null;
                case CHOICE -> choices.contains(v) ? v : null;
                case NUMBER -> {
                    try {
                        long n = Long.parseLong(v.trim());
                        yield n < min || n > max ? null : (Object) n;
                    } catch (NumberFormatException ex) {
                        yield null;
                    }
                }
                case LINES -> {
                    List<String> out = new ArrayList<>();
                    for (String line : v.split("\n")) {
                        String t = NameRules.line(line, 160);
                        if (!t.isEmpty() && out.size() < max) {
                            out.add(t);
                        }
                    }
                    yield String.join("\n", out);
                }
            };
        }
    }

    public static final String APPLY = "whitelist-apply";
    public static final String STATUS = "community-status";
    public static final String SUPPORT = "public-support";
    public static final String APPEALS = "ban-appeals";
    /** Not a module: the name of the website, shown on every page. */
    public static final String LOOK = "look";

    private static final Map<String, List<Option>> ALL = new LinkedHashMap<>();

    static {
        String a = WhitelistApplyModule.P;
        ALL.put(APPLY, List.of(line("a_title", a + "title", "Apply for the whitelist", 80, "Title"), text("a_intro", a + "intro", "", 600, "Introduction"),
                new Option("a_questions", a + "questions", Kind.LINES, "", 0, ApplicationStore.MAX_ANSWERS, "Questions", List.of()),
                new Option("a_discord", a + "discord", Kind.CHOICE, "optional", 0, 0, "Discord name", List.of("off", "optional", "required")),
                flag("a_lookup", a + "uuid-lookup", false, "Name check"), text("a_rules", a + "rules", "", 1200, "Rules"), flag("a_must", a + "rules-required", true, "Accept the rules"),
                flag("a_hint", a + "join-hint", true, "Message when joining"), flag("a_notify", a + "notify", true, "Message to the team"),
                flag("a_welcome", a + "welcome-enabled", true, "Greeting"), text("a_greet", a + "welcome", WhitelistApplyModule.DEFAULT_WELCOME, 600, "Greeting"),
                number("a_keep", a + "retention-days", 30, 0, 3650, "Keep the data")));
        String s = StatusView.Settings.P;
        ALL.put(STATUS, List.of(line("s_name", s + "name", "Server", 60, "Name of the server"), flag("s_players", s + "w.players", false, "Players online"),
                flag("s_max", s + "w.max-players", false, "Free places"), flag("s_uptime", s + "w.uptime", true, "Availability"), flag("s_incidents", s + "w.incidents", true, "Problems"),
                flag("s_maintenance", s + "w.maintenance", true, "Maintenance"), flag("s_tps", s + "w.tps", false, "Speed of the server"), flag("s_badge", s + "w.badge", false, "Badge for other websites"),
                flag("s_auto", s + "auto-incidents", true, "Automatic reports")));
        String t = SupportModule.P;
        ALL.put(SUPPORT, List.of(line("t_title", t + "title", "Contact the team", 80, "Title"), text("t_intro", t + "intro", "", 600, "Introduction"),
                line("t_answer", t + "answer-time", "1-2 days", 40, "Answer time"), flag("t_notify", t + "notify", true, "Message to the team"),
                number("t_max", t + "max-open", 100, 1, 500, "Open tickets")));
        String b = AppealsModule.P;
        ALL.put(APPEALS, List.of(line("b_title", b + "title", "Ban appeal", 80, "Title"), text("b_intro", b + "intro", "", 600, "Introduction"),
                number("b_wait", b + "cooldown-days", 14, 0, 365, "Waiting time"), flag("b_hint", b + "join-hint", true, "Message when joining"),
                flag("b_ticket", b + "ticket", true, "Ticket for the team"), flag("b_notify", b + "notify", true, "Message to the team"), number("b_keep", b + "retention-days", 30, 0, 3650, "Keep the data")));
        ALL.put(LOOK, List.of(line("l_title", PublicSite.K + "title", "", 60, "Name of the website"), line("l_tagline", PublicSite.K + "tagline", "", 200, "Short sentence")));
    }

    private PageOptions() {
    }

    private static Option line(String name, String key, String standard, int max, String label) {
        return new Option(name, key, Kind.LINE, standard, 0, max, label, List.of());
    }

    private static Option text(String name, String key, String standard, int max, String label) {
        return new Option(name, key, Kind.TEXT, standard, 0, max, label, List.of());
    }

    private static Option flag(String name, String key, boolean standard, String label) {
        return new Option(name, key, Kind.FLAG, standard, 0, 1, label, List.of());
    }

    private static Option number(String name, String key, long standard, int min, int max, String label) {
        return new Option(name, key, Kind.NUMBER, standard, min, max, label, List.of());
    }

    public static List<Option> of(String page) {
        return ALL.getOrDefault(page, List.of());
    }

    /** Every answer as it is set now, for the browser. */
    public static Map<String, Object> now(FeatureHost h) {
        Map<String, Object> out = new LinkedHashMap<>();
        ALL.values().forEach(list -> list.forEach(o -> out.put(o.name(), o.read(h))));
        return out;
    }

    /** Writes values by config key; the pages show them at once. */
    public static void write(FeatureHost h, Map<String, Object> values) {
        values.forEach(h::configSet);
        if (values.containsKey(PublicSite.K + "title")) {
            PublicUi.setBrand(h.configString(PublicSite.K + "title", ""));
        }
    }

    /**
     * The real page as visitors would see it with the answers of {@code r}; nothing is stored and the form in it cannot be sent.
     * Null for an unknown page or while its feature does not run.
     */
    public static String preview(String page, FeatureRequest r, FeatureHost host) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (Option o : of(page)) {
            Object v = r.form(o.name()) == null ? null : o.parse(r.form(o.name()));
            if (v != null) {
                values.put(o.key(), v);
            }
        }
        FeatureHost with = overlay(host, values);
        return switch (page) {
            case APPLY -> WhitelistApplyModule.sample(with, "rules".equals(r.form("part")));
            case STATUS -> StatusModule.sample(with);
            case SUPPORT -> SupportModule.sample(with);
            case APPEALS -> AppealsModule.sample(with);
            default -> null;
        };
    }

    /** {@code host} with some config values replaced; reading only, a write through it fails. */
    private static FeatureHost overlay(FeatureHost host, Map<String, Object> values) {
        return (FeatureHost) Proxy.newProxyInstance(FeatureHost.class.getClassLoader(), new Class<?>[] {FeatureHost.class}, (proxy, method, args) -> {
            if (method.getName().equals("configSet")) {
                throw new UnsupportedOperationException("read only");
            }
            if (args != null && args.length == 2 && method.getName().startsWith("config") && args[0] instanceof String key && values.containsKey(key)) {
                return values.get(key);
            }
            try {
                return method.invoke(host, args);
            } catch (InvocationTargetException ex) {
                throw ex.getCause();
            }
        });
    }
}
