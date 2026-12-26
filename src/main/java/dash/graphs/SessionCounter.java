package dash.graphs;

import java.util.Arrays;
import java.util.List;
import java.util.function.LongToIntFunction;

/** Counts how many recorded player sessions were open at a moment. Platform free. */
public final class SessionCounter {
    private SessionCounter() {
    }

    /**
     * @param spans {@code {join, leave}} of every session; leave 0 = still open
     * @return players online at a time, or -1 for times before the first known session (nothing was recorded then)
     */
    public static LongToIntFunction of(List<long[]> spans, long now) {
        long[] joins = spans.stream().mapToLong(s -> s[0]).sorted().toArray();
        long[] leaves = spans.stream().mapToLong(s -> s[1] <= 0 ? now : Math.max(s[0], s[1])).sorted().toArray();
        return t -> joins.length == 0 || t < joins[0] ? -1 : upTo(joins, t) - upTo(leaves, t);
    }

    /** How many entries are at or before {@code t}. */
    private static int upTo(long[] sorted, long t) {
        int i = Arrays.binarySearch(sorted, t);
        if (i < 0) return -i - 1;
        while (i + 1 < sorted.length && sorted[i + 1] == t) i++;
        return i + 1;
    }
}
