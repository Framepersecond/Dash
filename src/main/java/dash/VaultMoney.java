package dash;

import dash.modules.ModuleBank;
import dash.modules.ModulePlatform;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.UUID;

/**
 * The bridge to Vault, without needing it: shop plugins can use the money of Dash, and when another plugin already keeps the money
 * (EssentialsX, CMI, ...), the modules use that one.
 */
final class VaultMoney {
    private final JavaPlugin plugin;
    private final ModulePlatform.Listener engine;
    private Class<?> economy;
    private Object ours;
    private Object known;
    private ModuleBank.Outside outside;

    VaultMoney(JavaPlugin plugin, ModulePlatform.Listener engine) {
        this.plugin = plugin;
        this.engine = engine;
    }

    /** Looks what changed: call every few seconds on the server thread. */
    void check() {
        Plugin vault = Bukkit.getPluginManager().getPlugin("Vault");
        if (vault == null || !vault.isEnabled()) {
            economy = null;
            known = null;
            ours = null;
            outside = null;
            return;
        }
        try {
            if (economy == null) {
                economy = Class.forName("net.milkbowl.vault.economy.Economy", true, vault.getClass().getClassLoader());
            }
            other();
            if (engine.economy() && ours == null) {
                ours = Proxy.newProxyInstance(economy.getClassLoader(), new Class<?>[]{economy}, (proxy, method, args) -> answer(proxy, method, args == null ? new Object[0] : args));
                register(economy, ours);
            } else if (!engine.economy()) {
                stop();
            }
        } catch (ReflectiveOperationException | LinkageError ex) {
            plugin.getLogger().fine("Vault cannot be used: " + ex);
        }
    }

    /** Lowest priority: a real economy plugin always wins. */
    @SuppressWarnings("unchecked")
    private <T> void register(Class<T> type, Object provider) {
        Bukkit.getServicesManager().register(type, (T) provider, plugin, ServicePriority.Lowest);
    }

    void stop() {
        if (ours != null) {
            Bukkit.getServicesManager().unregister(economy, ours);
            ours = null;
        }
    }

    ModuleBank.Outside outside() {
        return outside;
    }

    private void other() {
        Object found = null;
        for (RegisteredServiceProvider<?> r : Bukkit.getServicesManager().getRegistrations(economy)) {
            if (r.getProvider() != ours && r.getPlugin().isEnabled() && Boolean.TRUE.equals(call(r.getProvider(), "isEnabled", new Class<?>[0]))) {
                found = r.getProvider(); // sorted by priority, the first one is the most important
                break;
            }
        }
        if (found == known) {
            return;
        }
        known = found;
        Object provider = found;
        outside = found == null ? null : new ModuleBank.Outside() {
            private final String name = String.valueOf(call(provider, "getName", new Class<?>[0]));

            @Override
            public String name() {
                return name;
            }

            @Override
            public double get(UUID id) {
                return call(provider, "getBalance", new Class<?>[]{OfflinePlayer.class}, Bukkit.getOfflinePlayer(id)) instanceof Number n ? n.doubleValue() : 0;
            }

            @Override
            public boolean add(UUID id, double amount) {
                return success(call(provider, "depositPlayer", new Class<?>[]{OfflinePlayer.class, double.class}, Bukkit.getOfflinePlayer(id), amount));
            }

            @Override
            public boolean take(UUID id, double amount) {
                return success(call(provider, "withdrawPlayer", new Class<?>[]{OfflinePlayer.class, double.class}, Bukkit.getOfflinePlayer(id), amount));
            }
        };
    }

    private Object call(Object on, String name, Class<?>[] types, Object... values) {
        try {
            return economy.getMethod(name, types).invoke(on, values);
        } catch (InvocationTargetException ex) {
            throw new IllegalStateException("the plugin that keeps the money failed: " + ex.getCause());
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("the plugin that keeps the money cannot be used: " + ex);
        }
    }

    private static boolean success(Object response) {
        try {
            return response != null && Boolean.TRUE.equals(response.getClass().getMethod("transactionSuccess").invoke(response));
        } catch (ReflectiveOperationException ex) {
            return false;
        }
    }

    // ------------------------------------------------------------------ what other plugins ask

    private Object answer(Object proxy, Method method, Object[] a) throws ReflectiveOperationException {
        ModuleBank bank = engine.bank();
        double amount = a.length > 0 && a[a.length - 1] instanceof Double d ? d : 0;
        return switch (method.getName()) {
            case "isEnabled" -> engine.economy();
            case "getName" -> "Dash";
            case "hasBankSupport" -> false;
            case "fractionalDigits" -> 2;
            case "format" -> engine.price(amount);
            case "currencyNamePlural", "currencyNameSingular" -> engine.price(0).replaceFirst("^0 ?", "");
            case "hasAccount" -> id(a[0]) != null;
            case "createPlayerAccount" -> true;
            case "getBalance" -> id(a[0]) == null ? 0.0 : bank.own(id(a[0]));
            case "has" -> id(a[0]) != null && bank.own(id(a[0])) >= amount;
            case "depositPlayer" -> move(method, id(a[0]), amount, true);
            case "withdrawPlayer" -> move(method, id(a[0]), amount, false);
            case "getBanks" -> List.of();
            case "equals" -> proxy == a[0];
            case "hashCode" -> System.identityHashCode(proxy);
            case "toString" -> "Dash economy";
            default -> method.getReturnType().getSimpleName().equals("EconomyResponse") ? response(method.getReturnType(), 0, 0, "NOT_IMPLEMENTED", "Dash has no banks") : null;
        };
    }

    /** Never asks the internet: only players this server knows. */
    private UUID id(Object player) {
        if (player instanceof OfflinePlayer p) {
            return p.getUniqueId();
        }
        Player online = Bukkit.getPlayerExact(String.valueOf(player));
        return online != null ? online.getUniqueId() : engine.bank().byName(String.valueOf(player));
    }

    private Object move(Method method, UUID id, double amount, boolean give) throws ReflectiveOperationException {
        ModuleBank bank = engine.bank();
        boolean ok = id != null && amount >= 0 && (give ? bank.addOwn(id, amount) : bank.takeOwn(id, amount));
        return response(method.getReturnType(), ok ? amount : 0, id == null ? 0 : bank.own(id), ok ? "SUCCESS" : "FAILURE",
                ok ? null : id == null ? "This player is not known" : amount < 0 ? "The amount is negative" : give ? "The purse is full" : "Not enough money");
    }

    private static Object response(Class<?> type, double amount, double balance, String result, String message) throws ReflectiveOperationException {
        for (java.lang.reflect.Constructor<?> c : type.getConstructors()) {
            if (c.getParameterCount() == 4) {
                Object kind = null;
                for (Object one : c.getParameterTypes()[2].getEnumConstants()) {
                    kind = one.toString().equals(result) ? one : kind;
                }
                return c.newInstance(amount, balance, kind, message);
            }
        }
        throw new NoSuchMethodException("EconomyResponse");
    }
}
