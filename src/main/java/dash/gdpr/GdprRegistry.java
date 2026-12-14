package dash.gdpr;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The list of data providers. Modules register theirs when they start ({@code GdprRegistry.shared().register(...)}) and
 * unregister when they stop; registering a provider with an id that exists replaces the old one. Platform free.
 */
public final class GdprRegistry {
    private static final GdprRegistry SHARED = new GdprRegistry();

    private final List<GdprProvider> providers = new CopyOnWriteArrayList<>();

    /** The registry of this server process: what modules register in. */
    public static GdprRegistry shared() {
        return SHARED;
    }

    public GdprRegistry() {
    }

    public void register(GdprProvider provider) {
        if (provider == null || provider.id() == null || !provider.id().matches("[a-z][a-z0-9-]{1,40}")) {
            throw new IllegalArgumentException("a provider needs an id like 'player-profile'");
        }
        providers.removeIf(existing -> existing.id().equals(provider.id()));
        providers.add(provider);
    }

    public void unregister(GdprProvider provider) {
        providers.remove(provider);
    }

    public void unregister(String id) {
        providers.removeIf(existing -> existing.id().equals(id));
    }

    /** Providers in erasure order. */
    public List<GdprProvider> providers() {
        List<GdprProvider> sorted = new ArrayList<>(providers);
        sorted.sort(Comparator.comparingInt(GdprProvider::order).thenComparing(GdprProvider::id));
        return sorted;
    }

    public GdprProvider find(String id) {
        for (GdprProvider provider : providers) {
            if (provider.id().equals(id)) {
                return provider;
            }
        }
        return null;
    }
}
