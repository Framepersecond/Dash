package dash.chatmod;

import java.util.List;
import java.util.Locale;

/**
 * The "suspicious player" score: every offending message, strike, mute and rapid join adds points that fade away with a half
 * life of three days; the sum is capped at 100. Pure and clock free (the caller passes {@code now}). Platform free.
 */
public final class Scoring {
    public static final long HALF_LIFE_MILLIS = 72L * 3_600_000L;

    private Scoring() {
    }

    /** One logged event of a player. */
    public record Event(long time, ChatEngine.Category category) {
    }

    public enum Level { LOW, MEDIUM, HIGH }

    public record Score(int points, Level level, int blocked, int mutes, int rapidJoins) {
    }

    /** Points of one event before fading. */
    public static double weight(ChatEngine.Category category) {
        return switch (category) {
            case WORD -> 8;
            case INVITE -> 12;
            case LINK -> 10;
            case IP -> 10;
            case FLOOD -> 5;
            case REPEAT -> 4;
            case SIMILAR -> 3;
            case CAPS -> 2;
            case MUTE -> 15;
            case JOIN -> 6;
            case MUTED -> 1;
        };
    }

    public static Score compute(List<Event> events, long now) {
        double sum = 0;
        int blocked = 0;
        int mutes = 0;
        int joins = 0;
        for (Event event : events) {
            double age = Math.max(0, now - event.time());
            sum += weight(event.category()) * Math.pow(0.5, age / HALF_LIFE_MILLIS);
            switch (event.category()) {
                case MUTE -> mutes++;
                case JOIN -> joins++;
                case MUTED -> { }
                default -> blocked++;
            }
        }
        int points = (int) Math.min(100, Math.round(sum));
        Level level = points >= 50 ? Level.HIGH : points >= 20 ? Level.MEDIUM : Level.LOW;
        return new Score(points, level, blocked, mutes, joins);
    }

    public static String label(Level level) {
        return level.name().toLowerCase(Locale.ROOT);
    }
}
