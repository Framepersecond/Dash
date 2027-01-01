package dash;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import dash.modules.ModuleFaces;
import dash.modules.ModuleFaces.Face;
import dash.modules.ModulePlatform;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Other names and skins on Paper. The server keeps the real name; skins use the interface of Paper, so players see their own one, too. */
final class PaperFaces {
    private final JavaPlugin plugin;
    private final ModulePlatform.Listener engine;
    private final PaperRanks ranks;
    /** player → the skin they came with */
    private final Map<UUID, ProfileProperty> own = new HashMap<>();
    private final Set<UUID> skinned = new HashSet<>();
    private ModuleFaces faces;

    PaperFaces(JavaPlugin plugin, ModulePlatform.Listener engine, PaperRanks ranks) {
        this.plugin = plugin;
        this.engine = engine;
        this.ranks = ranks;
    }

    private ModuleFaces faces() {
        if (faces == null) {
            try {
                faces = new ModuleFaces(Class.forName("net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket"),
                        PaperFaces::vanilla, m -> plugin.getLogger().warning(m));
            } catch (ClassNotFoundException ex) {
                throw new dash.modules.ModuleExpr.Problem("'nick' does not work on this server");
            }
        }
        return faces;
    }

    private static java.lang.reflect.Method vanilla;

    /** A text as the game itself has it. */
    private static Object vanilla(String text) {
        try {
            if (vanilla == null) {
                vanilla = Class.forName("io.papermc.paper.adventure.PaperAdventure").getMethod("asVanilla", net.kyori.adventure.text.Component.class);
            }
            return vanilla.invoke(null, PaperModulePlatform.component(text));
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    void nick(Player p, Map<String, Object> v) {
        UUID id = p.getUniqueId();
        if (v == null && faces == null) {
            return;
        }
        Face old = faces().get(id);
        Face now = v == null ? null : new Face(p.getName(), String.valueOf(v.get("name")), String.valueOf(v.get("shown")), null, null);
        for (Player other : Bukkit.getOnlinePlayers()) {
            watch(other);
        }
        if (faces.put(id, now)) {
            ranks.renamed(p, old == null ? null : old.name(), now == null ? null : now.name());
            for (Player other : Bukkit.getOnlinePlayers()) {
                again(p, other);
            }
        }
    }

    /** The name another player sees above the head, or null. */
    String name(UUID id) {
        Face f = faces == null ? null : faces.get(id);
        return f == null ? null : f.name();
    }

    private void watch(Player viewer) {
        try {
            Object handle = viewer.getClass().getMethod("getHandle").invoke(viewer);
            faces.knows(viewer.getUniqueId(), engine.knows(viewer.getUniqueId()));
            faces.watch(viewer.getUniqueId(), handle.getClass().getField("connection").get(handle));
        } catch (ReflectiveOperationException ex) {
            plugin.getLogger().warning("Other names do not work on this server: " + ex);
        }
    }

    private void again(Player p, Player viewer) {
        if (p != viewer && viewer.canSee(p)) {
            viewer.hidePlayer(plugin, p);
            viewer.showPlayer(plugin, p);
        }
    }

    /** Someone may see the real names now, or no longer. */
    void check() {
        if (faces == null || faces.all().isEmpty()) {
            return;
        }
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (faces.knows(viewer.getUniqueId(), engine.knows(viewer.getUniqueId()))) {
                for (UUID id : faces.all().keySet()) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null) {
                        again(p, viewer);
                    }
                }
            }
        }
    }

    void joined(Player p) {
        if (faces != null && !faces.all().isEmpty()) {
            watch(p);
        }
    }

    void left(Player p) {
        own.remove(p.getUniqueId());
        skinned.remove(p.getUniqueId());
        if (faces != null) {
            Face f = faces.get(p.getUniqueId());
            if (f != null) {
                ranks.renamed(p, f.name(), null);
            }
            faces.forget(p.getUniqueId());
        }
    }

    void stop() {
        if (faces != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                try {
                    Object handle = p.getClass().getMethod("getHandle").invoke(p);
                    faces.unwatch(handle.getClass().getField("connection").get(handle));
                } catch (ReflectiveOperationException ex) {
                    // it was never watched
                }
            }
        }
    }

    void skin(Player p, Map<String, Object> v) {
        UUID id = p.getUniqueId();
        if (v == null && !skinned.contains(id)) {
            return;
        }
        PlayerProfile profile = p.getPlayerProfile();
        if (skinned.add(id)) {
            own.put(id, profile.getProperties().stream().filter(x -> x.getName().equals("textures")).findFirst().orElse(null));
        }
        profile.removeProperty("textures");
        ProfileProperty next = v == null ? own.remove(id) : new ProfileProperty("textures", String.valueOf(v.get("value")), String.valueOf(v.get("signature")));
        if (next != null) {
            profile.setProperty(next);
        }
        if (v == null) {
            skinned.remove(id);
        }
        p.setPlayerProfile(profile);
        if (dash.pumpkin.Pumpkin.active()) {
            for (Player other : Bukkit.getOnlinePlayers()) {
                again(p, other); // the hidden Paper core does not know who sees whom
            }
        }
    }
}
