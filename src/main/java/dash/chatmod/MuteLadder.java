package dash.chatmod;

import java.util.List;

/**
 * The escalating automatic mute: the first automatic mute within the memory window is the first step, the next one the second,
 * and so on; the last step repeats. Pure function of the number of earlier mutes. Platform free.
 */
public final class MuteLadder {
    private MuteLadder() {
    }

    /** Minutes of the next mute after {@code earlierMutes} mutes inside the memory window. */
    public static int minutesFor(List<Integer> steps, int earlierMutes) {
        if (steps == null || steps.isEmpty()) {
            return 1;
        }
        int index = Math.max(0, Math.min(steps.size() - 1, earlierMutes));
        return steps.get(index);
    }
}
