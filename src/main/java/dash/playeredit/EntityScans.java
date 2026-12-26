package dash.playeredit;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * One scan of everything that is loaded for all viewers: the list, the map and the suggestions of every open page ask at about
 * the same time, and each scan costs time on the server thread. Whoever comes while a scan runs waits for its result, and for
 * {@link #KEEP_MILLIS} the result is handed out again. Changes made through the panel call {@link #drop()}. A count that a
 * removal is confirmed with never comes from here, it is always read fresh.
 */
final class EntityScans {
    static final long KEEP_MILLIS = 3_000L;

    /** {@code millis}: how long the scan took. */
    record Shared(PlayerEditPlatform.EntityScan scan, long millis, long at, long version) {
    }

    private final LongSupplier clock;
    private final AtomicLong version = new AtomicLong();
    private Shared last;

    EntityScans(LongSupplier clock) {
        this.clock = clock;
    }

    /** The scan of all worlds and types, at most {@link #KEEP_MILLIS} old; null when the server did not answer. */
    synchronized Shared all(PlayerEditPlatform p) {
        long now = clock.getAsLong();
        if (last != null && last.version == version.get() && now >= last.at && now - last.at < KEEP_MILLIS) {
            return last;
        }
        long v = version.get();
        long started = System.nanoTime();
        PlayerEditPlatform.EntityScan s;
        try {
            s = p.entities("", "", PlayerEditRules.ENTITY_SCAN_CAP);
        } catch (RuntimeException ex) {
            s = null;
        }
        if (s == null) {
            return null;
        }
        Shared shared = new Shared(s, (System.nanoTime() - started) / 1_000_000L, clock.getAsLong(), v);
        // an empty answer is what a platform gives when the server did not answer in time: ask again next time
        last = s.worlds().isEmpty() ? null : shared;
        return shared;
    }

    /** The entities of one world: from the shared scan, or read separately when that stopped at the cap. */
    PlayerEditPlatform.EntityScan world(PlayerEditPlatform p, String world) {
        Shared s = all(p);
        if (s == null) {
            return null;
        }
        if (s.scan.truncated()) {
            return p.entities(world, "", PlayerEditRules.ENTITY_SCAN_CAP);
        }
        List<PlayerEditPlatform.EntityView> own = s.scan.entities().stream().filter(e -> e.world().equals(world)).toList();
        return new PlayerEditPlatform.EntityScan(own, own.size(), false, s.scan.worlds());
    }

    /** Something changed: the next question gets a new scan. */
    void drop() {
        version.incrementAndGet();
    }
}
