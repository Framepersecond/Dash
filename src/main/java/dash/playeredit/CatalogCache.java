package dash.playeredit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The item and enchantment lists of the running game, read once per platform instance (the registries do not change while the
 * server runs) and shared by the API and the inventory page. Nothing is cached while the platform returns no items, so a
 * platform that is still starting is asked again.
 */
public final class CatalogCache {
    private static volatile Entry entry;

    private CatalogCache() {
    }

    /** The lists of one platform instance. */
    public record Entry(PlayerEditPlatform owner, List<ItemCatalog.ItemInfo> items, Map<String, ItemCatalog.ItemInfo> byId, List<ItemCatalog.EnchantInfo> enchants) {
    }

    public static Entry of(PlayerEditPlatform p) {
        Entry e = entry;
        if (e != null && e.owner() == p) {
            return e;
        }
        List<ItemCatalog.ItemInfo> items;
        List<ItemCatalog.EnchantInfo> enchants;
        try {
            items = new ArrayList<>(p.itemCatalog());
            enchants = new ArrayList<>(p.enchantmentCatalog());
        } catch (RuntimeException ex) {
            items = new ArrayList<>();
            enchants = new ArrayList<>();
        }
        enchants.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        Map<String, ItemCatalog.ItemInfo> byId = new HashMap<>();
        for (ItemCatalog.ItemInfo i : items) {
            byId.put(i.id(), i);
        }
        e = new Entry(p, List.copyOf(items), Map.copyOf(byId), List.copyOf(enchants));
        if (!e.items().isEmpty()) {
            entry = e;
        }
        return e;
    }

    /** The category of the item with this id; {@code misc} when the game does not list it. */
    public static String category(PlayerEditPlatform p, String id) {
        ItemCatalog.ItemInfo i = of(p).byId().get(id);
        return i == null ? "misc" : i.category();
    }
}
