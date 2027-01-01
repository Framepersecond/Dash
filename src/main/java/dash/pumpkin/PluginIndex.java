package dash.pumpkin;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Plugins of the store that a script tried on Pumpkin: start, a player joins, writes, walks and uses some commands. The list comes
 * with Dash ({@code pumpkin/plugin-index.tsv}): address on Modrinth, start of the SHA-512 of the file, result, plugins it needed.
 */
public final class PluginIndex {
    static final int HASH = 24;

    enum Outcome {
        WORKS('W', "Tested automatically", "ok"), ERRORS('E', "Errors in the test", "warn"), FAILS('N', "Failed in the test", "err"), CRASH('C', "Failed in the test", "err"),
        NEEDS('D', "Needs another plugin", "warn"), SETUP('S', "Needs setup", "warn");

        final char code;
        final String chip;
        final String tone;

        Outcome(char code, String chip, String tone) {
            this.code = code;
            this.chip = chip;
            this.tone = tone;
        }

        static Outcome of(char code) {
            for (Outcome o : values()) {
                if (o.code == code) {
                    return o;
                }
            }
            return null;
        }
    }

    /** @param paper the same went wrong on Paper */
    record Entry(String slug, String hash, Outcome outcome, boolean paper, List<String> needs) {
    }

    public record Chip(String label, String tone) {
    }

    static final String WORKS = "This version was tried automatically on Pumpkin: it started, a player could join and there were no errors.";
    static final String ERRORS = "This version was tried automatically on Pumpkin: it started, but reported errors.";
    static final String FAILS = "This version was tried automatically on Pumpkin: it did not start.";
    static final String CRASH = "This version was tried automatically on Pumpkin: the server crashed or the player could not stay on it.";
    static final String PAPER = "The same happened on Paper, so Pumpkin is not the cause. It may only have to be set up.";
    static final String SETUP = "It has to be set up first, for example with a key, so it could not be tried completely.";
    static final String NEEDED = "In the test it needed the plugin {0}.";
    static final String GONE = "It needs the plugin {0}, which was not available for this Minecraft version.";
    static final String OTHER = "Another version of it was tried automatically on Pumpkin and worked.";
    static final String OTHER_BAD = "Another version of it was tried automatically on Pumpkin and had problems.";
    static final String COUNT = "{0} plugins were tried automatically on Pumpkin, {1} of them started without errors. That is a short test and no guarantee.";
    private static final String OLDER = "Other version tested";
    static final List<String> TEXTS = List.of(WORKS, ERRORS, FAILS, CRASH, PAPER, SETUP, NEEDED, GONE, OTHER, OTHER_BAD, COUNT, OLDER,
            Outcome.WORKS.chip, Outcome.ERRORS.chip, Outcome.FAILS.chip, Outcome.NEEDS.chip, Outcome.SETUP.chip);

    private static final class Holder {
        static final PluginIndex SHIPPED = shipped();
    }

    private final Map<String, Entry> byHash = new HashMap<>();
    private final Map<String, Entry> bySlug = new HashMap<>();

    private PluginIndex() {
    }

    static PluginIndex get() {
        return Holder.SHIPPED;
    }

    private static PluginIndex shipped() {
        try (var in = PluginIndex.class.getResourceAsStream("/pumpkin/plugin-index.tsv")) {
            return in == null ? new PluginIndex() : read(new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)));
        } catch (IOException ex) {
            return new PluginIndex();
        }
    }

    static PluginIndex read(BufferedReader in) throws IOException {
        PluginIndex out = new PluginIndex();
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            String[] p = line.split("\t", -1);
            Outcome outcome = line.startsWith("#") || p.length < 4 || p[1].length() != HASH || p[2].isEmpty() ? null : Outcome.of(p[2].charAt(0));
            if (outcome != null) {
                Entry e = new Entry(p[0], p[1], outcome, p[2].endsWith("p"), p[3].isEmpty() ? List.of() : List.of(p[3].split(",")));
                out.byHash.put(e.hash(), e);
                out.bySlug.put(e.slug(), e);
            }
        }
        return out;
    }

    int size() {
        return bySlug.size();
    }

    int working() {
        return (int) bySlug.values().stream().filter(e -> e.outcome() == Outcome.WORKS).count();
    }

    Entry file(String sha512) {
        return sha512 == null || sha512.length() < HASH ? null : byHash.get(sha512.substring(0, HASH).toLowerCase(Locale.ROOT));
    }

    Entry project(String slug) {
        return slug == null ? null : bySlug.get(slug.toLowerCase(Locale.ROOT));
    }

    /** What stands on the card of a plugin in the store before anything is downloaded, or null when it was never tried. */
    public static Chip chip(String slug, String sha512) {
        return PluginCheck.known(slug) ? new Chip("Tested", "ok") : get().chipOf(slug, sha512);
    }

    Chip chipOf(String slug, String sha512) {
        Entry exact = file(sha512);
        if (exact != null) {
            return new Chip(exact.outcome().chip, exact.outcome().tone);
        }
        return project(slug) == null ? null : new Chip(OLDER, "warn");
    }

    /** What the index has to say about a file; the level is what to expect because of it. */
    static List<String> notes(Entry e) {
        List<String> out = new ArrayList<>();
        switch (e.outcome()) {
            case WORKS -> out.add(WORKS);
            case ERRORS -> out.add(ERRORS);
            case FAILS -> out.add(FAILS);
            case CRASH -> out.add(CRASH);
            case SETUP -> out.add(SETUP);
            case NEEDS -> { // named by the check, which knows what is installed
            }
        }
        if (e.paper()) {
            out.add(PAPER);
        }
        return out;
    }

    static PluginCheck.Level level(Entry e) {
        return switch (e.outcome()) {
            case WORKS -> PluginCheck.Level.GOOD;
            case ERRORS, SETUP -> PluginCheck.Level.CARE;
            case FAILS, CRASH -> e.paper() ? PluginCheck.Level.CARE : PluginCheck.Level.BAD;
            case NEEDS -> PluginCheck.Level.BAD;
        };
    }
}
