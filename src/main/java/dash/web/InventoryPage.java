package dash.web;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.Locale;

/** Inventory and ender chest view with the 3D skin preview, in the "Dash M3 Expressive v2" design language. */
public class InventoryPage {

    public static String render(String playerName) {
        Player player = Bukkit.getPlayerExact(playerName);
        if (player == null) {
            return notFound(playerName, "Inventory");
        }
        boolean canWrite = HtmlTemplate.can("dash.web.players.inventory.write");
        PlayerInventory inv = player.getInventory();

        StringBuilder slots = new StringBuilder();
        ItemStack[] armor = inv.getArmorContents();
        String[] armorNames = {"Boots", "Leggings", "Chestplate", "Helmet"};
        String[] armorIcons = {"steps", "airline_seat_legroom_normal", "checkroom", "sports_motorsports"};
        slots.append(label("Armor & offhand")).append("<div style=\"display:flex;gap:6px;flex-wrap:wrap\">");
        for (int i = armor.length - 1; i >= 0; i--) {
            slots.append(slot(armor[i], armorNames[i], armorIcons[i]));
        }
        slots.append("<span style=\"width:12px\"></span>").append(slot(inv.getItemInOffHand(), "Offhand", "back_hand")).append("</div>");
        slots.append(label("Inventory")).append("<div class=\"inv-grid\">");
        for (int i = 9; i < 36; i++) {
            slots.append(slot(inv.getItem(i), null, null));
        }
        slots.append("</div>").append(label("Hotbar")).append("<div class=\"inv-grid\" style=\"padding:6px;margin:-6px;border-radius:20px;background:var(--bg)\">");
        for (int i = 0; i < 9; i++) {
            slots.append(slot(inv.getItem(i), "Slot " + (i + 1), null));
        }
        slots.append("</div>");

        String body = layout(player, playerName, true, slots.toString(), giveSection(playerName, "give_item", "diamond_sword", canWrite));
        return HtmlTemplate.page(playerName + "'s Inventory", "/players", body,
                new HtmlTemplate.Header("profile", "Inventory", playerName, "/players/" + playerName + "/profile"));
    }

    public static String renderEnderChest(String playerName) {
        Player player = Bukkit.getPlayerExact(playerName);
        if (player == null) {
            return notFound(playerName, "Ender chest");
        }
        boolean canWrite = HtmlTemplate.can("dash.web.players.inventory.write");
        StringBuilder slots = new StringBuilder(label("Ender chest · 27 slots")).append("<div class=\"inv-grid\">");
        for (int i = 0; i < 27; i++) {
            slots.append(slot(player.getEnderChest().getItem(i), null, null));
        }
        slots.append("</div>");
        String body = layout(player, playerName, false, slots.toString(), giveSection(playerName, "give_enderchest", "diamond", canWrite));
        return HtmlTemplate.page(playerName + "'s Ender Chest", "/players", body,
                new HtmlTemplate.Header("profile", "Ender chest", playerName, "/players/" + playerName + "/profile"));
    }

    private static String layout(Player player, String playerName, boolean inventory, String slots, String give) {
        String name = M3.esc(playerName);
        String uuid = player.getUniqueId().toString();
        String base = "/players/" + name;
        StringBuilder html = new StringBuilder(16_000);
        html.append("<style>.inv-grid{display:grid;grid-template-columns:repeat(9,52px);gap:6px}.inv-slot{width:52px;height:52px;border-radius:12px;background:var(--sch);display:grid;place-items:center;position:relative;transition:transform .25s var(--exp),border-radius .25s var(--exp)}")
                .append(".inv-slot.has-item:hover{transform:scale(1.12);border-radius:16px;z-index:2;box-shadow:0 4px 14px rgba(0,0,0,.3)}.inv-slot img{width:34px;height:34px;image-rendering:pixelated}.inv-slot b{position:absolute;right:4px;bottom:1px;font:700 13px 'JetBrains Mono',monospace;color:#fff;text-shadow:0 1px 2px #000,0 0 3px #000}")
                .append(".inv-slot i{font-style:normal;font-size:9px;font-weight:700;line-height:1.1;text-align:center;padding:2px;overflow:hidden}.inv-layout{display:grid;grid-template-columns:320px minmax(0,1fr);gap:16px;align-items:start}")
                .append("@media(max-width:1000px){.inv-layout{grid-template-columns:1fr}}@media(max-width:600px){.inv-grid{grid-template-columns:repeat(9,minmax(0,1fr))}.inv-slot{width:auto;aspect-ratio:1;height:auto}.inv-slot img{width:70%;height:70%}}</style>")
                .append("<div data-screen-label=\"Inventory\" class=\"inv-layout\">");

        html.append("<section style=\"background:var(--sc2);color:var(--osc2);border-radius:48px 48px 48px 16px;padding:20px;display:flex;flex-direction:column;align-items:center;gap:12px;position:relative;overflow:hidden\">")
                .append(M3.shapeSvg(5, 300, "var(--p)", "position:absolute;left:50%;top:40px;margin-left:-150px;pointer-events:none;opacity:.18;animation:m3spin 40s linear infinite"))
                .append("<div style=\"position:relative;width:260px;height:340px;display:grid;place-items:center\"><canvas id=\"inv-skin\" width=\"260\" height=\"340\" style=\"cursor:grab;touch-action:none\" data-uuid=\"").append(uuid).append("\" data-name=\"").append(name).append("\"></canvas>")
                .append("<img id=\"inv-skin-fallback\" hidden alt=\"\" style=\"max-height:320px;image-rendering:pixelated\"></div>")
                .append("<div style=\"position:relative;text-align:center\"><div style=\"font-size:28px;line-height:36px;font-weight:800;font-variation-settings:'wdth' 125\">").append(name).append("</div>")
                .append("<div style=\"display:flex;gap:6px;justify-content:center;flex-wrap:wrap;margin-top:6px\"><span style=\"height:28px;padding:0 12px;border-radius:14px;background:var(--bg);color:var(--on);display:flex;align-items:center;gap:6px;font-size:12.5px;font-weight:600\"><span class=\"material-symbols-rounded\" style=\"font-size:16px\">public</span>")
                .append(M3.esc(player.getWorld().getName())).append("</span><span style=\"height:28px;padding:0 12px;border-radius:14px;background:var(--bg);color:var(--on);display:flex;align-items:center;gap:6px;font-size:12.5px;font-weight:600\"><span class=\"material-symbols-rounded\" style=\"font-size:16px;color:var(--e)\">favorite</span>")
                .append(M3.f1(player.getHealth())).append("</span><span style=\"height:28px;padding:0 12px;border-radius:14px;background:var(--bg);color:var(--on);display:flex;align-items:center;gap:6px;font-size:12.5px;font-weight:600\"><span class=\"material-symbols-rounded\" style=\"font-size:16px;color:var(--warn)\">restaurant</span>")
                .append(player.getFoodLevel()).append("</span></div></div>")
                .append("<div style=\"display:flex;gap:2px;position:relative\"><button type=\"button\" id=\"inv-rotate\" aria-pressed=\"true\" style=\"height:40px;padding:0 14px;border:0;border-radius:20px 6px 6px 20px;background:var(--bg);color:var(--on);display:flex;align-items:center;gap:6px;font-weight:600;cursor:pointer\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">360</span>Rotate</button>")
                .append("<button type=\"button\" id=\"inv-anim\" style=\"height:40px;padding:0 14px;border:0;border-radius:6px 20px 20px 6px;background:var(--bg);color:var(--on);display:flex;align-items:center;gap:6px;font-weight:600;cursor:pointer\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">directions_walk</span>Walk</button></div>")
                .append("</section>");

        html.append("<div style=\"display:flex;flex-direction:column;gap:16px;min-width:0\"><div style=\"display:flex;gap:2px;flex-wrap:wrap\">")
                .append(tabLink(base + "/inventory", "backpack", "Inventory", inventory, true))
                .append(tabLink(base + "/enderchest", "inventory_2", "Ender chest", !inventory, false))
                .append("<span style=\"flex:1\"></span>").append(M3.linkButton("outline", "person", "Profile", base + "/profile", null)).append("</div>")
                .append("<section style=\"background:var(--scl);border-radius:32px;padding:20px;display:flex;flex-direction:column;gap:8px;overflow-x:auto\">").append(slots).append("</section>")
                .append(give).append("</div></div>");

        html.append("<script>(function(){var c=document.getElementById('inv-skin'),fb=document.getElementById('inv-skin-fallback'),viewer=null;if(!c)return;\n")
                .append("m3.skin3d({canvas:c,img:fb,name:c.getAttribute('data-name'),uuid:c.getAttribute('data-uuid'),width:260,height:340}).then(function(v){viewer=v;});\n")
                .append("var rot=document.getElementById('inv-rotate'),anim=document.getElementById('inv-anim'),walking=false;function paint(b,on){b.style.background=on?'var(--p)':'var(--bg)';b.style.color=on?'var(--op)':'var(--on)';}paint(rot,true);\n")
                .append("rot.addEventListener('click',function(){if(!viewer)return;viewer.autoRotate=!viewer.autoRotate;paint(rot,viewer.autoRotate);});\n")
                .append("anim.addEventListener('click',function(){if(!viewer)return;walking=!walking;viewer.animation=walking?new skinview3d.WalkingAnimation():new skinview3d.IdleAnimation();paint(anim,walking);});\n")
                .append("})();</script>");
        return html.toString();
    }

    private static String tabLink(String href, String icon, String text, boolean on, boolean first) {
        String radius = on ? "24px" : first ? "24px 8px 8px 24px" : "8px 24px 24px 8px";
        return "<a href=\"" + href + "\" data-m3-soft class=\"m3b\" style=\"height:48px;padding:0 18px;border-radius:" + radius + ";background:" + (on ? "var(--p)" : "var(--sch)") + ";color:" + (on ? "var(--op)" : "var(--onv)")
                + ";font-size:15px;font-weight:600;display:flex;align-items:center;gap:8px\"" + (on ? "" : " style-hover=\"border-radius:16px\"") + "><span class=\"material-symbols-rounded\" style=\"font-size:20px;font-variation-settings:'FILL' " + (on ? "1" : "0") + "\">" + icon + "</span>" + text + "</a>";
    }

    private static String label(String text) {
        return "<div style=\"font-size:12px;font-weight:600;letter-spacing:.6px;color:var(--onv);text-transform:uppercase;padding:8px 0 2px\">" + M3.esc(text) + "</div>";
    }

    private static String slot(ItemStack item, String tooltip, String placeholderIcon) {
        if (item == null || item.getType() == Material.AIR) {
            return "<div class=\"inv-slot\"" + (tooltip != null ? " title=\"" + M3.esc(tooltip) + "\"" : "") + ">"
                    + (placeholderIcon == null ? "" : "<span class=\"material-symbols-rounded\" style=\"font-size:22px;color:var(--olv)\">" + placeholderIcon + "</span>") + "</div>";
        }
        String itemName = formatMaterialName(item.getType().name());
        int amount = item.getAmount();
        String materialKey = item.getType().getKey().getKey();
        String tip = (tooltip != null ? tooltip + ": " : "") + itemName + (amount > 1 ? " ×" + amount : "")
                + (item.getEnchantments().isEmpty() ? "" : " (enchanted)");
        String iconUrl = "https://raw.githubusercontent.com/InventivetalentDev/minecraft-assets/1.21.1/assets/minecraft/textures/item/" + texture(materialKey) + ".png";
        String blockUrl = "https://raw.githubusercontent.com/InventivetalentDev/minecraft-assets/1.21.1/assets/minecraft/textures/block/" + texture(materialKey) + ".png";
        return "<div class=\"inv-slot has-item\" title=\"" + M3.esc(tip) + "\" style=\"background:" + tint(item) + "\">"
                + "<img src=\"" + iconUrl + "\" alt=\"" + M3.esc(itemName) + "\" loading=\"lazy\" onerror=\"this.onerror=function(){this.nextElementSibling.style.display='grid';this.remove();};this.src='" + blockUrl + "';\">"
                + "<i style=\"position:absolute;inset:0;display:none;place-items:center\">" + M3.esc(itemName.length() > 10 ? itemName.substring(0, 10) : itemName) + "</i>"
                + (amount > 1 ? "<b>" + amount + "</b>" : "") + "</div>";
    }

    /** Items that render with another item's texture in the asset pack. */
    private static String texture(String key) {
        return switch (key) {
            case "enchanted_golden_apple" -> "golden_apple";
            case "enchanted_book" -> "enchanted_book";
            case "debug_stick" -> "stick";
            default -> key;
        };
    }

    private static String tint(ItemStack item) {
        String name = item.getType().name().toLowerCase(Locale.ROOT);
        String color;
        if (!item.getEnchantments().isEmpty() || name.contains("enchanted")) color = "var(--t)";
        else if (name.contains("netherite")) color = "var(--onv)";
        else if (name.contains("diamond")) color = "var(--p)";
        else if (name.contains("gold")) color = "var(--warn)";
        else if (name.contains("emerald")) color = "var(--ok)";
        else if (name.contains("redstone")) color = "var(--e)";
        else if (name.contains("lapis")) color = "var(--t)";
        else if (item.getType().isEdible()) color = "var(--warn)";
        else return "var(--sch)";
        return "color-mix(in srgb," + color + " 22%,var(--sch))";
    }

    private static String giveSection(String playerName, String action, String placeholder, boolean canWrite) {
        String dis = canWrite ? "" : " disabled";
        return M3.section("add_box", "Give item", null,
                (canWrite ? "" : M3.banner("lock", "Read-only access: you can view items, but not add new ones.", "info"))
                        + "<form action=\"/action\" method=\"post\" data-toast=\"Item given\" style=\"display:flex;gap:8px;align-items:flex-end;flex-wrap:wrap;margin:8px 0 0\">"
                        + M3.hidden("action", action) + M3.hidden("player", playerName)
                        + "<div style=\"flex:1 1 220px;min-width:0\">" + M3.field("Material", "<input type=\"text\" name=\"material\" placeholder=\"" + placeholder + "\" required autocomplete=\"off\" spellcheck=\"false\"" + dis + ">", null) + "</div>"
                        + "<div style=\"width:110px\">" + M3.field("Amount", "<input type=\"number\" name=\"amount\" value=\"1\" min=\"1\" max=\"64\"" + dis + ">", null) + "</div>"
                        + M3.button("filled", "redeem", "Give", canWrite ? null : "disabled") + "</form>");
    }

    private static String notFound(String playerName, String what) {
        String body = "<div style=\"max-width:520px;margin:48px auto 0;background:var(--scl);border-radius:32px;padding:16px;display:flex;flex-direction:column;gap:12px\">"
                + M3.empty("person_off", "Player not online", M3.stripFormatting(playerName == null ? "" : playerName) + " must be online to view the " + what.toLowerCase(Locale.ROOT) + ".")
                + "<div style=\"display:flex;justify-content:center;gap:8px\">" + M3.linkButton("tonal", "person", "Open profile", "/players/" + M3.esc(playerName) + "/profile", null)
                + M3.linkButton("filled", "group", "All players", "/players", null) + "</div></div>";
        return HtmlTemplate.page("Player Not Found", "/players", body,
                new HtmlTemplate.Header("profile", what, playerName == null ? "Player" : playerName, "/players"));
    }

    private static String formatMaterialName(String name) {
        String[] parts = name.toLowerCase(Locale.ROOT).split("_");
        StringBuilder result = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) continue;
            if (result.length() > 0) result.append(" ");
            result.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return result.toString();
    }
}
