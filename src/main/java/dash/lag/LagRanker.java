package dash.lag;

import dash.lag.LagDiagnosis.Suspect;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns {@link LagEvidence} into a ranked {@link LagDiagnosis} (platform free, pure function: same evidence, same answer).
 * Every suspect has an impact (how much of the tick time or load it explains), a confidence (how sure the evidence
 * is), a plain-language explanation and a recommended action that a person carries out; nothing is executed here.
 *
 * <p>With a spark profile the plugins and the parts of the server get their measured share of the server thread's busy
 * time (confidence high). Without one the ranking falls back to entity and chunk counts, memory use, plugin tasks and
 * listeners (confidence low) and says so.
 */
public final class LagRanker {
    static final double PLUGIN_MIN_PERCENT = 5.0;
    static final double CATEGORY_MIN_PERCENT = 12.0;
    static final int CROWDED_CHUNK = 100;
    static final int MANY_ENTITIES = 1500;
    static final int MAX_SUSPECTS = 8;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private LagRanker() {
    }

    public static LagDiagnosis rank(LagEvidence ev, String id, long time) {
        List<String> facts = new ArrayList<>();
        double tps = 0;
        double mspt = 0;
        List<LagEvidence.TpsPoint> history = ev.history();
        if (!history.isEmpty()) {
            int from = Math.max(0, history.size() - 3);
            for (int i = from; i < history.size(); i++) {
                tps += history.get(i).tps();
                mspt += history.get(i).mspt();
            }
            tps /= history.size() - from;
            mspt /= history.size() - from;
            facts.add(String.format(Locale.ROOT, "TPS now %.1f, MSPT %.1f (average of the last %d samples; 20 TPS and under 50 MSPT is healthy).", tps, mspt, history.size() - from));
            LagEvidence.TpsPoint worst = history.get(0);
            for (LagEvidence.TpsPoint p : history) {
                if (p.tps() < worst.tps()) {
                    worst = p;
                }
            }
            if (worst.tps() < 18.0) {
                facts.add(String.format(Locale.ROOT, "The lowest TPS in the history was %.1f at %s.", worst.tps(), STAMP.format(Instant.ofEpochMilli(worst.time()))));
                long since = 0;
                for (int i = history.size() - 1; i >= 0 && history.get(i).tps() < 18.0; i--) {
                    since = history.get(i).time();
                }
                if (since > 0 && history.get(history.size() - 1).tps() < 18.0) {
                    facts.add("TPS has been below 18 since " + STAMP.format(Instant.ofEpochMilli(since)) + ".");
                }
            }
        } else {
            facts.add("There is no performance history yet (it fills while the server runs), so the TPS and MSPT are unknown.");
        }
        facts.add(ev.players() + (ev.players() == 1 ? " player is" : " players are") + " online" + (ev.serverVersion().isBlank() ? "." : " (" + ev.serverVersion() + ")."));
        int entities = 0;
        int chunks = 0;
        for (LagEvidence.WorldStat w : ev.worlds()) {
            entities += w.entities();
            chunks += w.loadedChunks();
        }
        if (!ev.worlds().isEmpty()) {
            facts.add(chunks + " chunks are loaded and " + entities + " entities exist in " + ev.worlds().size() + (ev.worlds().size() == 1 ? " world." : " worlds."));
        }

        SparkProfile profile = ev.spark().ran() ? ev.spark().profile() : null;
        List<Suspect> suspects = new ArrayList<>();
        double profileMspt = 0;
        if (profile != null) {
            profileMspt = profile.ticks() > 0 ? profile.busyMillis() / profile.ticks() : 0;
            facts.add(String.format(Locale.ROOT, "spark profile of the %s: %.0f seconds, %d ticks, %.1f ms of work per tick.",
                    profile.threadName().isBlank() ? "server thread" : profile.threadName(), profile.durationMillis() / 1000.0, profile.ticks(), profileMspt));
            pluginSuspects(profile, suspects);
            categorySuspects(profile, suspects);
        } else {
            facts.add(ev.spark().installed() ? "spark could not give a profile this time: " + ev.spark().note()
                    : "spark is not installed, so the ranking below uses entity and chunk counts, " + dash.web.Words.pick("memory, plugin tasks and listeners", "and memory") + " only. Install spark " + dash.web.Words.pick("(Paper 1.21 and newer bundles it) for exact plugin", "for exact mod") + " attribution.");
        }
        boolean entitiesHot = profile != null && profile.categories().stream().anyMatch(c -> c.id().equals("entities") && c.percent() >= 10);
        entitySuspects(ev, entities, entitiesHot, suspects);
        memorySuspect(ev, suspects);
        chunkSuspects(ev, suspects);
        if (profile == null) {
            fallbackSuspects(ev, suspects);
        }

        suspects.sort(Comparator.comparingInt(Suspect::score).reversed());
        List<Suspect> kept = new ArrayList<>();
        for (Suspect s : suspects) {
            if ((s.score() >= 4 || kept.isEmpty()) && kept.size() < MAX_SUSPECTS) {
                kept.add(s);
            }
        }
        String severity = LagDiagnosis.OK;
        if (!history.isEmpty()) {
            severity = tps < 15.0 || mspt > 50.0 ? LagDiagnosis.CRITICAL : tps < 19.0 || mspt > 45.0 ? LagDiagnosis.WARN : LagDiagnosis.OK;
        }
        if (profileMspt > 50.0) {
            severity = LagDiagnosis.CRITICAL;
        } else if (profileMspt > 40.0 && LagDiagnosis.OK.equals(severity)) {
            severity = LagDiagnosis.WARN;
        }
        String headline;
        if (kept.isEmpty()) {
            headline = LagDiagnosis.OK.equals(severity) ? "No lag right now and nothing stands out." : "The server is slow, but no single cause stands out in the data that could be collected.";
        } else if (LagDiagnosis.OK.equals(severity) && kept.get(0).score() < 25) {
            headline = String.format(Locale.ROOT, "No lag right now (TPS %.1f, MSPT %.1f). Closest thing to a problem: %s", tps, mspt, kept.get(0).title());
        } else {
            headline = "Most likely cause: " + kept.get(0).title();
        }
        return new LagDiagnosis(id, time, ev.trigger(), severity, headline, tps, mspt, profile != null, ev.spark().note(), kept, facts);
    }

    // ------------------------------------------------------------------ spark

    private static void pluginSuspects(SparkProfile profile, List<Suspect> out) {
        for (SparkProfile.PluginCost pc : profile.plugins()) {
            if (pc.percent() < PLUGIN_MIN_PERCENT) {
                continue;
            }
            List<String> evidence = new ArrayList<>();
            for (SparkProfile.Hotspot h : pc.top()) {
                evidence.add(String.format(Locale.ROOT, "%s: %.0f ms (%.1f%% of the busy time)", h.method(), h.millis(), h.percent()));
            }
            String share = String.format(Locale.ROOT, "%.0f%%", pc.percent());
            String perTick = profile.ticks() > 0 ? String.format(Locale.ROOT, " (about %.1f ms of every 50 ms tick)", profile.msPerTick(pc.millis())) : "";
            String recommendation;
            if (pc.percent() >= 40) {
                recommendation = "This " + dash.web.Words.pick("plugin", "mod") + " alone can slow the whole server. Open its configuration and switch off or tone down expensive options (large radii, short update intervals, checks for every player), update it, and if the lag stays, disable it for a while to confirm. Give its author the methods listed here.";
            } else if (pc.percent() >= 15) {
                recommendation = "Check its configuration for expensive options and update it. If you do not really need it, remove it. Give its author the methods listed here if it stays high.";
            } else {
                recommendation = "Not the main cause. Keep it in mind if the lag persists after the bigger points are handled.";
            }
            out.add(new Suspect("plugin", pc.plugin(), (int) Math.min(100, Math.round(pc.percent())), 85,
                    pc.plugin() + " uses " + share + " of the server's work time",
                    "During the " + Math.round(profile.durationMillis() / 1000.0) + "-second profile the server thread spent " + share + " of its busy time" + perTick
                            + " in code that " + pc.plugin() + " made it run. That is measured, not guessed.",
                    recommendation, evidence));
        }
    }

    private static final Map<String, String[]> CATEGORY_TEXT = Map.of(
            "entities", new String[] {"entities", dash.web.Words.pick("Mobs, dropped items and vehicles are updated every tick. This is server code that no plugin called.", "Mobs, dropped items and vehicles are updated every tick. This is server code that no mod called."),
                    "Look at the crowded chunks listed on this page (if any): thin out animals and mobs, clear piles of dropped items, break up big mob farms." + (dash.web.Words.MODS ? "" : " In the Paper and spigot settings lower the entity activation ranges and the per-chunk mob limits.")},
            "chunks", new String[] {"chunks", "Loading, generating and unloading chunks is expensive, especially when players move fast into new terrain.",
                    "Pregenerate the world with a chunk pregenerator, lower view-distance and simulation-distance in server.properties, set a world border, and check for players flying fast or " + dash.web.Words.pick("plugins", "mods") + " that load many chunks."},
            "block-entities", new String[] {"block-entities", "Hoppers, furnaces, chests and similar blocks do work in every tick.",
                    "Reduce long hopper chains and big item-sorting systems" + dash.web.Words.pick(", and use the hopper options of Paper", "") + ". A chunk with many block entities is usually one big storage or farm."},
            "redstone", new String[] {"redstone", "Redstone contraptions and block updates run on the server thread and can chain into many updates.",
                    "Find the machine (clocks, observer loops, large redstone builds) and switch it off. The chunk list on this page and a spark profile with the thread option help to locate it."},
            "lighting", new String[] {"lighting", "Light updates are heavy after big builds, world edits or explosions.",
                    dash.web.Words.pick("Let big edits finish before the next one, avoid mass block changes at busy times, and keep Paper up to date.", "Let big edits finish before the next one and avoid mass block changes at busy times.")},
            "network", new String[] {"network", "Handling the packets of the players takes server thread time.",
                    dash.web.Words.pick("Look for clients or bots that send many packets, plugins that update many players every tick, and the anti-cheat settings.", "Look for clients or bots that send many packets, mods that update many players every tick, and the anti-cheat settings.")});

    private static void categorySuspects(SparkProfile profile, List<Suspect> out) {
        for (SparkProfile.Category c : profile.categories()) {
            String[] text = CATEGORY_TEXT.get(c.id());
            if (text == null || c.percent() < CATEGORY_MIN_PERCENT) {
                continue;
            }
            String share = String.format(Locale.ROOT, "%.0f%%", c.percent());
            List<String> evidence = new ArrayList<>();
            for (SparkProfile.Hotspot h : profile.hotspots()) {
                if (h.plugin().isEmpty() && c.id().equals(categoryOfMethod(h.method())) && evidence.size() < 3) {
                    evidence.add(String.format(Locale.ROOT, "%s: %.0f ms (%.1f%%)", h.method(), h.millis(), h.percent()));
                }
            }
            out.add(new Suspect(text[0], c.label(), (int) Math.min(100, Math.round(c.percent())), 70, c.label() + " use " + share + " of the server's work time",
                    "During the profile " + share + " of the busy time of the server thread went into this part of the server itself. " + text[1], text[2], evidence));
        }
    }

    private static String categoryOfMethod(String full) {
        int dot = full.lastIndexOf('.');
        return SparkProfileParser.categoryOf(dot < 0 ? "" : full.substring(0, dot), dot < 0 ? full : full.substring(dot + 1));
    }

    // ------------------------------------------------------------------ entities, memory, chunks

    private static void entitySuspects(LagEvidence ev, int totalEntities, boolean profileConfirms, List<Suspect> out) {
        int shown = 0;
        for (LagEvidence.ChunkStat chunk : ev.hotChunks()) {
            if (chunk.entities() < CROWDED_CHUNK || shown >= 2) {
                continue;
            }
            shown++;
            StringBuilder types = new StringBuilder();
            for (LagEvidence.TypeCount t : chunk.top()) {
                types.append(types.length() == 0 ? "" : ", ").append(t.count()).append(" ").append(t.type().toLowerCase(Locale.ROOT).replace('_', ' '));
            }
            int bx = chunk.x() * 16 + 8;
            int bz = chunk.z() * 16 + 8;
            out.add(new Suspect("entities", chunk.world() + " " + bx + "," + bz, Math.min(80, chunk.entities() / 3), profileConfirms ? 80 : 55,
                    "Crowded chunk in " + chunk.world() + " around x " + bx + ", z " + bz + ": " + chunk.entities() + " entities",
                    chunk.entities() + " entities share one chunk" + (types.length() > 0 ? " (" + types + ")" : "") + ". Every entity is updated every tick, so a crowd like this is expensive."
                            + (profileConfirms ? " The profile confirms that entities take a large part of the tick time." : ""),
                    "Go there and thin out the animals or items, or break up the farm. " + dash.web.Words.pick("A lower mob cap per chunk in the Paper settings prevents it from coming back. ", "") + "Dash does not remove anything itself.",
                    List.of(chunk.entities() + " entities at chunk " + chunk.x() + "," + chunk.z() + (types.length() > 0 ? ": " + types : ""))));
        }
        if (totalEntities >= MANY_ENTITIES) {
            LagEvidence.TypeCount top = ev.entityTypes().isEmpty() ? null : ev.entityTypes().get(0);
            boolean dominant = top != null && top.count() >= 300 && top.count() * 100 >= totalEntities * 40;
            String type = top == null ? "" : top.type().toLowerCase(Locale.ROOT).replace('_', ' ');
            out.add(new Suspect("entities", dominant ? type : "entity count", Math.min(70, totalEntities / 60), profileConfirms ? 70 : 50,
                    dominant ? "Many " + type + " entities: " + top.count() + " of " + totalEntities : "Many entities on the server: " + totalEntities,
                    totalEntities + " entities exist in all worlds together" + (dominant ? ", " + top.count() + " of them are " + type : "") + ". The more entities, the more work in every tick.",
                    dominant && top.type().equalsIgnoreCase("ITEM") ? dash.web.Words.pick("Dropped items pile up (item farms, broken sorters). Clear them, fix the farm that produces them and shorten the item despawn time in the Paper settings.", "Dropped items pile up (item farms, broken sorters). Clear them and fix the farm that produces them.")
                            : dash.web.Words.pick("Reduce the number of animals and mobs per area, remove unused farms, and lower the mob caps and entity activation ranges in the Paper settings.", "Reduce the number of animals and mobs per area and remove unused farms."),
                    top == null ? List.of() : List.of(top.count() + " " + type)));
        }
    }

    private static void memorySuspect(LagEvidence ev, List<Suspect> out) {
        List<LagEvidence.TpsPoint> h = ev.history();
        if (h.isEmpty()) {
            return;
        }
        int from = Math.max(0, h.size() - 3);
        double heap = 0;
        for (int i = from; i < h.size(); i++) {
            heap += h.get(i).heapPercent();
        }
        heap /= h.size() - from;
        if (heap < 90.0) {
            return;
        }
        out.add(new Suspect("memory", "memory", (int) Math.min(90, 40 + (heap - 90) * 5), 55,
                String.format(Locale.ROOT, "Memory is almost full (%.0f%%)", heap),
                "When the heap is nearly full, the garbage collector runs again and again and freezes the server for short moments, which feels like lag spikes.",
                "Give the server more memory (the -Xmx option), look for a " + dash.web.Words.pick("plugin", "mod") + " that keeps too much data (a spark heap summary shows it), and restart if the memory never goes down again.",
                List.of(String.format(Locale.ROOT, "heap use %.0f%% (average of the last samples)", heap))));
    }

    private static void chunkSuspects(LagEvidence ev, List<Suspect> out) {
        for (LagEvidence.WorldStat w : ev.worlds()) {
            int per = w.players() > 0 ? w.loadedChunks() / w.players() : w.loadedChunks();
            boolean many = w.players() > 0 ? per > 800 && w.loadedChunks() > 2000 : w.loadedChunks() > 3000;
            if (!many) {
                continue;
            }
            out.add(new Suspect("chunks", w.name(), Math.min(50, per / 30), 40,
                    "A lot of chunks are loaded in " + w.name() + ": " + w.loadedChunks() + (w.players() > 0 ? " for " + w.players() + (w.players() == 1 ? " player" : " players") : ""),
                    "Loaded chunks are ticked: " + w.loadedChunks() + " chunks" + (w.players() > 0 ? " are about " + per + " per player (a normal view distance needs a few hundred)." : " are loaded although nobody is in this world.")
                            + dash.web.Words.pick(" This often comes from a high view or simulation distance, chunk loaders, or a plugin that keeps chunks loaded.", " This often comes from a high view or simulation distance, chunk loaders, or a mod that keeps chunks loaded."),
                    "Lower view-distance and simulation-distance in server.properties " + dash.web.Words.pick("(and the Paper per-world settings), ", "") + "and look for chunk loaders or " + dash.web.Words.pick("plugins", "mods") + " that force-load chunks.",
                    List.of(w.loadedChunks() + " chunks, " + w.entities() + " entities, " + w.players() + " players")));
        }
    }

    private static void fallbackSuspects(LagEvidence ev, List<Suspect> out) {
        for (LagEvidence.PluginLoad t : ev.pluginTasks()) {
            if (t.count() >= 100) {
                out.add(new Suspect("tasks", t.plugin(), 20, 30, t.plugin() + " has " + t.count() + " repeating tasks on the server thread",
                        "Each task runs on the main thread in its own tick slot. Many of them can add up (" + t.detail() + "). Without a profile this is only a hint.",
                        "Check why " + t.plugin() + " needs so many tasks (per-player timers are a common reason). Install spark to see whether they really cost time.",
                        List.of(t.count() + " pending tasks")));
            }
        }
        for (LagEvidence.PluginLoad l : ev.listeners()) {
            if (l.count() >= 8) {
                out.add(new Suspect("listeners", l.plugin(), 20, 25, l.plugin() + " listens to " + l.count() + " busy events",
                        "It reacts to events that fire very often (" + l.detail() + "). Many listeners on such events can slow the server, but only a profile shows if they do. This is a hint, not a measurement.",
                        "Install spark and profile while the lag is happening to see whether " + l.plugin() + " really costs time.",
                        List.of(l.count() + " listeners: " + l.detail())));
            }
        }
    }
}
