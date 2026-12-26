package dash.ui;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.net.URL;
import java.util.UUID;

/**
 * Paper: the skin the server shows for an online player (including skins applied by plugins such as SkinsRestorer on
 * offline-mode servers). Found by {@link SkinModule} through its class name.
 */
public final class PaperSkinSource implements SkinModule.TextureSource {
    @Override
    public String textures(UUID uuid, String name) {
        Player player = uuid != null ? Bukkit.getPlayer(uuid) : null;
        if (player == null && name != null) {
            player = Bukkit.getPlayerExact(name);
        }
        if (player == null) {
            return null;
        }
        org.bukkit.profile.PlayerProfile profile = dash.Compat.profile(player);
        URL skin = profile == null ? null : profile.getTextures().getSkin();
        return skin == null ? null : skin.toString();
    }
}
