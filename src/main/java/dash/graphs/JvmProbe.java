package dash.graphs;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Cheap readings from the Java runtime (no server API): processor load and what stays in memory after a cleanup. */
public final class JvmProbe {
    private static final Set<String> HEAP = heapPools();

    private JvmProbe() {
    }

    /** Load of the whole machine in percent, 0 when unknown. */
    public static double cpu() {
        double v = os() == null ? -1 : os().getCpuLoad();
        return v < 0 || Double.isNaN(v) ? 0 : v * 100.0;
    }

    /** Share of the whole machine used by this process in percent, -1 when unknown. */
    public static double cpuOwn() {
        double v = os() == null ? -1 : os().getProcessCpuLoad();
        return v < 0 || Double.isNaN(v) ? -1 : v * 100.0;
    }

    /** Heap still in use after the newest finished garbage collection in MB, -1 when there was none or the runtime hides it. */
    public static long ramAfterGc() {
        try {
            long newest = -1;
            long used = -1;
            for (java.lang.management.GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
                if (!(gc instanceof com.sun.management.GarbageCollectorMXBean full)) continue;
                com.sun.management.GcInfo info = full.getLastGcInfo();
                if (info == null || info.getEndTime() <= newest) continue;
                long sum = 0;
                for (Map.Entry<String, MemoryUsage> e : info.getMemoryUsageAfterGc().entrySet()) {
                    if (HEAP.contains(e.getKey())) sum += Math.max(0, e.getValue().getUsed());
                }
                newest = info.getEndTime();
                used = sum;
            }
            return used <= 0 ? -1 : used / 1024 / 1024;
        } catch (RuntimeException | LinkageError ex) {
            return -1;
        }
    }

    /** Start time of this Java process; tells a real restart from a plugin reload. */
    public static long startedAt() {
        return ManagementFactory.getRuntimeMXBean().getStartTime();
    }

    private static com.sun.management.OperatingSystemMXBean os() {
        return ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os ? os : null;
    }

    private static Set<String> heapPools() {
        Set<String> out = new HashSet<>();
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() == MemoryType.HEAP) out.add(pool.getName());
        }
        return out;
    }
}
