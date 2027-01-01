package dash.pumpkin;

import java.lang.reflect.Method;
import java.util.List;

/**
 * Tick times of the real Pumpkin server. The hidden Paper core has its own loop that always looks healthy, so its numbers say
 * nothing. PatchBukkit offers them through its bridge class, which exists only there and is therefore called by reflection.
 */
public final class PumpkinTicks {
    public record Ticks(double tps, double mspt, long[] nanos) {
    }

    private static volatile Method read;
    private static volatile Object request;
    private static volatile boolean broken;
    private static volatile long at;
    private static volatile Ticks last;

    private PumpkinTicks() {
    }

    /** Asks PatchBukkit to save the real worlds (runs in the background). */
    public static void saveWorlds() {
        try {
            Class<?> empty = Class.forName("patchbukkit.common.EmptyRequest");
            Class.forName("patchbukkit.bridge.NativeBridgeFfi").getMethod("saveAllWorlds", empty).invoke(null, empty.getMethod("getDefaultInstance").invoke(null));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // an other version of PatchBukkit: Pumpkin saves by itself every few minutes
        }
    }

    /** Moves a player within their world so that their game is told too; false when PatchBukkit does not offer that. */
    public static boolean teleport(java.util.UUID player, org.bukkit.Location to) {
        try {
            Class<?> utils = Class.forName("org.patchbukkit.bridge.BridgeUtils");
            Class<?> type = Class.forName("patchbukkit.entity.TeleportEntityRequest");
            Object id = utils.getMethod("convertUuid", java.util.UUID.class).invoke(null, player);
            Object place = utils.getMethod("convertLocation", org.bukkit.Location.class).invoke(null, to);
            Object builder = type.getMethod("newBuilder").invoke(null);
            builder.getClass().getMethod("setUuid", id.getClass()).invoke(builder, id);
            builder.getClass().getMethod("setLocation", place.getClass()).invoke(builder, place);
            Object wanted = builder.getClass().getMethod("build").invoke(builder);
            Class.forName("patchbukkit.bridge.NativeBridgeFfi").getMethod("teleportEntity", type).invoke(null, wanted);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            return false;
        }
    }

    /** Null when PatchBukkit does not offer them. */
    public static Ticks now() {
        Ticks known = last;
        if (known != null && System.nanoTime() - at < 500_000_000L) {
            return known;
        }
        if (broken) {
            return null;
        }
        try {
            if (read == null) {
                Class<?> empty = Class.forName("patchbukkit.common.EmptyRequest");
                request = empty.getMethod("getDefaultInstance").invoke(null);
                read = Class.forName("patchbukkit.bridge.NativeBridgeFfi").getMethod("getServerTickInfo", empty);
            }
            Object answer = read.invoke(null, request);
            if (answer == null) {
                return null;
            }
            List<?> tps = (List<?>) answer.getClass().getMethod("getTpsList").invoke(answer);
            List<?> times = (List<?>) answer.getClass().getMethod("getTickTimesNanosList").invoke(answer);
            double mspt = (Double) answer.getClass().getMethod("getAverageTickTime").invoke(answer);
            Ticks fresh = new Ticks(tps.isEmpty() ? 20.0 : ((Number) tps.get(0)).doubleValue(), mspt,
                    times.stream().mapToLong(t -> ((Number) t).longValue()).toArray());
            last = fresh;
            at = System.nanoTime();
            return fresh;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            broken = true;
            return null;
        }
    }
}
