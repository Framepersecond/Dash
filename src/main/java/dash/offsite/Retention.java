package dash.offsite;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Which offsite objects to delete. An object is kept when it is among the newest {@code keepLast} or younger than
 * {@code keepDays}; with both at zero nothing is deleted. The newest object is never selected, and only objects of this
 * feature (see {@link OffsiteTarget#NAME}) are ever considered. Pure function, platform free.
 */
public final class Retention {
    private Retention() {
    }

    public static List<OffsiteTarget.Obj> select(List<OffsiteTarget.Obj> objects, long now, int keepLast, int keepDays) {
        List<OffsiteTarget.Obj> victims = new ArrayList<>();
        if ((keepLast <= 0 && keepDays <= 0) || objects == null || objects.size() < 2) {
            return victims;
        }
        List<OffsiteTarget.Obj> sorted = new ArrayList<>();
        for (OffsiteTarget.Obj o : objects) {
            if (OffsiteTarget.NAME.matcher(o.name()).matches()) {
                sorted.add(o);
            }
        }
        sorted.sort(Comparator.comparingLong(OffsiteTarget.Obj::modified).reversed().thenComparing(OffsiteTarget.Obj::name, Comparator.reverseOrder()));
        long cutoff = keepDays > 0 ? now - keepDays * 86_400_000L : Long.MIN_VALUE;
        for (int i = 1; i < sorted.size(); i++) {
            OffsiteTarget.Obj o = sorted.get(i);
            boolean keptByCount = keepLast > 0 && i < keepLast;
            boolean keptByAge = keepDays > 0 && o.modified() >= cutoff;
            if (!keptByCount && !keptByAge) {
                victims.add(o);
            }
        }
        return victims;
    }
}
