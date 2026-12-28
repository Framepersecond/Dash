package dash.guide;

import dash.guide.GuideModel.Goal;
import dash.guide.GuideModel.Rated;
import dash.guide.GuideModel.Rating;
import dash.guide.GuideModel.State;
import dash.guide.GuideModel.Step;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Rates the goals for one viewer (what is done, what is open, what that person may do) and remembers per user who dismissed the
 * "Set up Dash" card on the dashboard. Reads only; nothing it does changes a setting.
 */
public final class GuideService {
    private static final String DISMISSED = "dismissed.txt";
    private static final String NEWS = "news-seen.properties";

    private GuideService() {
    }

    /** All goals rated for {@code context}. A check that throws counts as "cannot tell" and never breaks the page. */
    public static List<Rated> rateAll(GuideContext context) {
        List<Rated> out = new ArrayList<>();
        for (Goal g : GuideCatalog.all()) {
            out.add(rate(g, context));
        }
        return out;
    }

    public static Rated rate(Goal goal, GuideContext c) {
        List<Rating> ratings = new ArrayList<>();
        int done = 0;
        int required = 0;
        for (Step s : goal.steps()) {
            State state;
            try {
                state = s.check() == null ? State.INFO : s.check().run(c);
            } catch (RuntimeException ex) {
                state = State.INFO;
            }
            boolean allowed = allowed(s, c);
            String who = allowed ? "" : who(s, c);
            ratings.add(new Rating(s, state, allowed, who));
            if (!s.optional() && state != State.INFO) {
                required++;
                if (state == State.DONE) {
                    done++;
                }
            }
        }
        return new Rated(goal, List.copyOf(ratings), done, required);
    }

    /** Whether this viewer may do the step: the right of the page and, for main admin steps, being the main admin. */
    public static boolean allowed(Step s, GuideContext c) {
        if (s.mainAdmin() && !maySetUp(s, c)) {
            return false;
        }
        return c.can(s.permission());
    }

    /** Pages whose settings every admin may change, see {@link dash.feature.Manage}. */
    private static final java.util.regex.Pattern SHARED = java.util.regex.Pattern.compile("^/(community-status|whitelist-applications|ban-appeals|public-support|chat-moderation|restart-schedule)\\b");

    private static boolean maySetUp(Step s, GuideContext c) {
        return c.mainAdmin() || s.href() != null && SHARED.matcher(s.href()).find() && c.manager();
    }

    /** Who can do a step the viewer cannot: the main admin by name, or somebody holding the right. */
    public static String who(Step s, GuideContext c) {
        if (s.mainAdmin() && !maySetUp(s, c)) {
            String name = c.mainAdminName();
            return name.isEmpty() ? "main admin" : "main admin:" + name;
        }
        return "right:" + (s.permission() == null ? "" : s.permission());
    }

    /** The recommended goals that are not finished, in catalog order: what the dashboard card asks the viewer to do next. */
    public static List<Rated> next(List<Rated> rated) {
        List<Rated> out = new ArrayList<>();
        for (Rated r : rated) {
            if (r.goal().recommended() && !r.finished()) {
                out.add(r);
            }
        }
        return out;
    }

    public static int finishedCount(List<Rated> rated) {
        int n = 0;
        for (Rated r : rated) {
            if (r.finished()) {
                n++;
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ dismissal per user

    private static Path file(Path dir) {
        return dir.resolve(DISMISSED);
    }

    public static Set<String> dismissed(Path dir) {
        Set<String> out = new LinkedHashSet<>();
        try {
            if (Files.isRegularFile(file(dir)) && Files.size(file(dir)) < 64 * 1024L) {
                for (String line : Files.readAllLines(file(dir), StandardCharsets.UTF_8)) {
                    if (!line.isBlank()) {
                        out.add(line.strip().toLowerCase(Locale.ROOT));
                    }
                }
            }
        } catch (IOException ignored) {
            // nothing dismissed
        }
        return out;
    }

    /** True when this person already saw the news of {@code version}; kept with the account, so no browser asks again. */
    public static boolean newsSeen(Path dir, String user, String version) {
        return user != null && news(dir).getProperty(user.strip().toLowerCase(Locale.ROOT), "").equals(version);
    }

    public static synchronized void markNewsSeen(Path dir, String user, String version) throws IOException {
        if (user == null || user.isBlank()) {
            return;
        }
        java.util.Properties all = news(dir);
        all.setProperty(user.strip().toLowerCase(Locale.ROOT), version);
        Files.createDirectories(dir);
        try (java.io.Writer out = Files.newBufferedWriter(dir.resolve(NEWS), StandardCharsets.UTF_8)) {
            all.store(out, null);
        }
    }

    private static java.util.Properties news(Path dir) {
        java.util.Properties all = new java.util.Properties();
        if (Files.isRegularFile(dir.resolve(NEWS))) {
            try (java.io.Reader in = Files.newBufferedReader(dir.resolve(NEWS), StandardCharsets.UTF_8)) {
                all.load(in);
            } catch (IOException | IllegalArgumentException ignored) {
                // nobody has seen anything
            }
        }
        return all;
    }

    public static boolean isDismissed(Path dir, String user) {
        return user != null && dismissed(dir).contains(user.strip().toLowerCase(Locale.ROOT));
    }

    /** Hides the dashboard card for this user (or shows it again). The list is small and written whole. */
    public static synchronized void setDismissed(Path dir, String user, boolean hidden) throws IOException {
        if (user == null || user.isBlank()) {
            return;
        }
        Set<String> all = dismissed(dir);
        String key = user.strip().toLowerCase(Locale.ROOT);
        if (hidden) {
            all.add(key);
        } else {
            all.remove(key);
        }
        Files.createDirectories(dir);
        Files.write(file(dir), String.join("\n", all).getBytes(StandardCharsets.UTF_8));
    }
}
