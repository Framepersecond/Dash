package dash.data;

import dash.data.AutopilotModels.AutopilotEvent;
import dash.data.AutopilotModels.EventKind;
import dash.data.AutopilotModels.Notifier;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Delivery policy of the Autopilot notifications: one message per fingerprint and cooldown for the repeating kinds
 * (new diagnosis, approval needed, failed action), exactly one message per journal entry for the discrete kinds
 * (executed, verified, undone, escalated) and a hard cap per sink so a misbehaving log can never flood Discord or the
 * operators' chat. Pure Java: the platform supplies the two sinks (Discord webhook, in-game message) and the audit line.
 * Identical in Dash, ForgeDash and FabricDash.
 */
public final class AutopilotNotifications implements Notifier {

    /** Receives a ready-to-send, already shortened event; the sink applies its own masking and threading. */
    @FunctionalInterface
    public interface Sink {
        void send(AutopilotEvent event);
    }

    @FunctionalInterface
    public interface AuditSink {
        void audit(String actor, String action, String detail);
    }

    static final int MAX_REMEMBERED = 400;
    static final long CAP_WINDOW_MILLIS = 10L * 60_000L;
    static final int DISCORD_CAP = 20;
    static final int INGAME_CAP = 8;

    private final Sink discord;
    private final Sink ingame;
    private final AuditSink audit;
    private final Clock clock;
    private final LongSupplier cooldownMillis;
    private final Map<String, Long> sent = new LinkedHashMap<>();
    private final Deque<Long> discordTimes = new ArrayDeque<>();
    private final Deque<Long> ingameTimes = new ArrayDeque<>();
    private volatile boolean discordEnabled = true;
    private volatile boolean ingameEnabled = true;

    public AutopilotNotifications(Sink discord, Sink ingame, AuditSink audit, Clock clock, LongSupplier cooldownMillis) {
        this.discord = discord;
        this.ingame = ingame;
        this.audit = audit;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.cooldownMillis = cooldownMillis == null ? () -> 15L * 60_000L : cooldownMillis;
    }

    public void setDiscordEnabled(boolean enabled) {
        this.discordEnabled = enabled;
    }

    public void setIngameEnabled(boolean enabled) {
        this.ingameEnabled = enabled;
    }

    /** True for the kinds that repeat for the same finding and are therefore limited per fingerprint and cooldown. */
    static boolean repeating(EventKind kind) {
        return kind == EventKind.DIAGNOSIS || kind == EventKind.APPROVAL_NEEDED || kind == EventKind.ACTION_FAILED;
    }

    /** Key of the de-duplication window for an event. */
    static String key(AutopilotEvent event) {
        String kind = event.kind().name().toLowerCase(Locale.ROOT);
        if (repeating(event.kind())) {
            String fingerprint = event.fingerprint() == null || event.fingerprint().isBlank()
                    ? String.valueOf(event.diagnosisId()) : event.fingerprint();
            return kind + "|" + fingerprint;
        }
        String journal = event.journalId() == null || event.journalId().isBlank()
                ? String.valueOf(event.diagnosisId()) : event.journalId();
        return kind + "|" + journal;
    }

    @Override
    public void notify(AutopilotEvent event) {
        if (event == null) return;
        long now = clock.millis();
        if (!admit(event, now)) return;
        deliver(discord, discordEnabled, discordTimes, DISCORD_CAP, event, now);
        deliver(ingame, ingameEnabled, ingameTimes, INGAME_CAP, event, now);
    }

    @Override
    public void audit(String actor, String action, String detail) {
        if (audit == null) return;
        try {
            audit.audit(actor, action, detail);
        } catch (RuntimeException ignored) {
            // an audit failure never affects the engine
        }
    }

    private synchronized boolean admit(AutopilotEvent event, long now) {
        String key = key(event);
        Long previous = sent.get(key);
        long window = repeating(event.kind()) ? Math.max(0L, cooldownMillis.getAsLong()) : Long.MAX_VALUE;
        if (previous != null && now - previous < window) return false;
        sent.remove(key);
        sent.put(key, now);
        while (sent.size() > MAX_REMEMBERED) {
            String eldest = sent.keySet().iterator().next();
            sent.remove(eldest);
        }
        return true;
    }

    private void deliver(Sink sink, boolean enabled, Deque<Long> times, int cap, AutopilotEvent event, long now) {
        if (sink == null || !enabled) return;
        synchronized (times) {
            while (!times.isEmpty() && now - times.peekFirst() > CAP_WINDOW_MILLIS) times.pollFirst();
            if (times.size() >= cap) return;
            times.addLast(now);
        }
        try {
            sink.send(event);
        } catch (RuntimeException ignored) {
            // delivery failures are bounded and never reach the engine
        }
    }
}
