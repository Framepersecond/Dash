package dash.modules;

import dash.mcp.McpJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The money of the players, one purse for all modules. When another plugin already keeps the money of the server, that one is used
 * instead ({@link Outside}). Other plugins may ask from any thread, so every access is synchronized.
 */
public final class ModuleBank {
    static final double MAX = 1e12;

    /** Another plugin that keeps the money. */
    public interface Outside {
        String name();

        double get(UUID player);

        boolean add(UUID player, double amount);

        boolean take(UUID player, double amount);
    }

    public record Account(UUID id, String name, double money) {
    }

    private static final class Purse {
        private String name = "";
        private double money;
    }

    private final Path file; // null: only in memory (test mode)
    private final Supplier<Outside> outside;
    private final Map<UUID, Purse> purses = new LinkedHashMap<>();
    private boolean dirty;
    /** Hears about every change of the own money, for {@link ModuleShare}. */
    private volatile java.util.function.BiConsumer<UUID, Double> listener = (id, change) -> { };

    ModuleBank(Path file, Supplier<Outside> outside, Consumer<String> warn) {
        this.file = file;
        this.outside = outside;
        if (file == null || !Files.exists(file)) {
            return;
        }
        try {
            McpJson.parseObject(Files.readString(file, StandardCharsets.UTF_8)).forEach((id, value) -> {
                Map<String, Object> saved = McpJson.asObject(value);
                Purse p = new Purse();
                p.name = String.valueOf(saved.get("name"));
                p.money = round(((Number) saved.get("money")).doubleValue());
                purses.put(UUID.fromString(id), p);
            });
        } catch (IOException | RuntimeException ex) {
            Path kept = file.resolveSibling(file.getFileName() + ".damaged-" + System.currentTimeMillis());
            try {
                Files.copy(file, kept);
            } catch (IOException ignored) {
                // reported below
            }
            warn.accept("The money of the players could not be read completely. The file was kept as " + kept.getFileName() + ".");
        }
    }

    private static double round(double amount) {
        return Double.isFinite(amount) ? Math.max(0, Math.min(MAX, Math.round(amount * 100) / 100.0)) : 0;
    }

    /** Who keeps the money: null for Dash itself. */
    public Outside other() {
        return outside.get();
    }

    private Purse purse(UUID id) {
        return purses.computeIfAbsent(id, k -> new Purse());
    }

    /** Whose money cannot be spent right now. */
    private volatile java.util.function.Predicate<UUID> blocked = id -> false;

    void block(java.util.function.Predicate<UUID> b) {
        blocked = b;
    }

    void listen(java.util.function.BiConsumer<UUID, Double> l) {
        listener = l;
    }

    synchronized String nameOf(UUID id) {
        Purse p = purses.get(id);
        return p == null ? "" : p.name;
    }

    /** Null when nothing is kept about this player. */
    synchronized String personal(UUID id, boolean erase) {
        Purse p = purses.get(id);
        if (p == null) {
            return null;
        }
        String out = p.name + ": " + p.money;
        if (erase) {
            purses.remove(id);
            dirty = true;
        }
        return out;
    }

    synchronized Map<UUID, Double> all() {
        Map<UUID, Double> out = new LinkedHashMap<>();
        purses.forEach((id, p) -> out.put(id, p.money));
        return out;
    }

    /** The amount all servers agree on, plus what moved here in the meantime ({@code open}; null: leave the own amount). */
    synchronized void put(UUID id, String name, double amount, Supplier<Double> open) {
        Double more = open.get();
        if (more == null) {
            return;
        }
        if (name.isEmpty() && amount + more <= 0) { // erased on another server
            dirty |= purses.remove(id) != null;
            return;
        }
        Purse p = purse(id);
        p.name = name.isEmpty() ? p.name : name;
        p.money = round(amount + more);
        dirty = true;
    }

    /** Remembers the name for the list of the richest. */
    synchronized void name(UUID id, String name) {
        Purse p = purse(id);
        if (!p.name.equals(name)) {
            p.name = name;
            dirty = true;
        }
    }

    public synchronized UUID byName(String name) {
        return purses.entrySet().stream().filter(e -> e.getValue().name.equalsIgnoreCase(name)).map(Map.Entry::getKey).findFirst().orElse(null);
    }

    public double get(UUID id) {
        Outside o = outside.get();
        return o != null ? o.get(id) : own(id);
    }

    /** The money Dash itself keeps for this player. */
    public synchronized double own(UUID id) {
        Purse p = purses.get(id);
        return p == null ? 0 : p.money;
    }

    /** Gives money; a negative amount takes at most what is there. */
    public boolean add(UUID id, double amount) {
        if (!Double.isFinite(amount)) {
            return false;
        }
        Outside o = outside.get();
        if (o != null) {
            return amount >= 0 ? o.add(id, amount) : o.take(id, Math.min(-amount, o.get(id)));
        }
        return addOwn(id, amount);
    }

    public synchronized boolean addOwn(UUID id, double amount) {
        Purse p = purse(id);
        if (!Double.isFinite(amount) || p.money + amount > MAX) {
            return false;
        }
        double before = p.money;
        p.money = round(p.money + amount);
        dirty = true;
        listener.accept(id, p.money - before);
        return true;
    }

    /** Takes money only when there is enough of it. */
    public boolean take(UUID id, double amount) {
        if (!(amount >= 0) || !Double.isFinite(amount)) {
            return false;
        }
        Outside o = outside.get();
        return o != null ? o.get(id) >= amount && o.take(id, amount) : takeOwn(id, amount);
    }

    public synchronized boolean takeOwn(UUID id, double amount) {
        // rounded up, so a fraction of a cent is never free
        double price = Math.ceil(amount * 100 - 1e-6) / 100;
        if (!(amount >= 0) || own(id) < price || price > 0 && blocked.test(id)) {
            return false;
        }
        if (price > 0) {
            Purse p = purse(id);
            p.money = round(p.money - price);
            dirty = true;
            listener.accept(id, -price);
        }
        return true;
    }

    /** The accounts with the most money. */
    List<Account> richest(int count) {
        List<Account> all = new ArrayList<>();
        synchronized (this) {
            purses.forEach((id, p) -> all.add(new Account(id, p.name, p.money)));
        }
        Outside o = outside.get();
        if (o != null) {
            // asking another plugin costs time: only the players Dash saw last
            List<Account> some = new ArrayList<>(all.subList(Math.max(0, all.size() - 300), all.size()));
            all.clear();
            some.forEach(a -> all.add(new Account(a.id(), a.name(), o.get(a.id()))));
        }
        return all.stream().filter(a -> a.money() > 0 && !a.name().isEmpty()).sorted((a, b) -> Double.compare(b.money(), a.money())).limit(count).toList();
    }

    /** "1,250.50" */
    public static String amount(double amount) {
        return String.format(Locale.ROOT, amount == Math.rint(amount) ? "%,.0f" : "%,.2f", amount);
    }

    void save(Consumer<String> warn) {
        String json;
        synchronized (this) {
            if (!dirty || file == null) {
                return;
            }
            Map<String, Object> out = new LinkedHashMap<>();
            purses.forEach((id, p) -> out.put(id.toString(), McpJson.obj("name", p.name, "money", p.money)));
            json = McpJson.write(out);
            dirty = false;
        }
        try {
            ModuleData.write(file, json);
        } catch (IOException ex) {
            synchronized (this) {
                dirty = true;
            }
            warn.accept("The money of the players could not be saved: " + ex.getMessage());
        }
    }
}
