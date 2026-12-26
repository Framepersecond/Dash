package dash.web;

import dash.playeredit.CatalogCache;
import dash.playeredit.PlayerEditAssets;
import dash.playeredit.PlayerEditModule;
import dash.playeredit.PlayerEditPlatform;
import dash.playeredit.PlayerEditRules;

import java.util.List;
import java.util.Locale;

/**
 * Inventory and ender chest of an online player with the 3D skin, the vitals, the item picker (give), the slot editor and the
 * attributes, in the Dash M3 Expressive language. The page is server rendered once (frame, hero, slot grid); everything
 * interactive lives in the page's own files under {@code web/inventory/} (see {@link PlayerEditAssets}) and talks to the
 * {@code /api/player-edit/} endpoints. Platform free: all game data comes from {@link PlayerEditPlatform#snapshot}, so this
 * file is byte-identical in Dash, ForgeDash and FabricDash.
 */
public class InventoryPage {

    public static String render(String playerName) {
        return build(playerName, false);
    }

    public static String renderEnderChest(String playerName) {
        return build(playerName, true);
    }

    private static String build(String playerName, boolean ender) {
        PlayerEditPlatform platform = PlayerEditPlatform.Holder.current();
        PlayerEditPlatform.Snapshot snap = platform == null || !PlayerEditRules.validPlayer(playerName) ? null : platform.snapshot(playerName, ender);
        if (snap == null) {
            return notFound(playerName, ender ? "Ender chest" : "Inventory");
        }
        String html = content(platform, snap, ender, HtmlTemplate.can(PlayerEditModule.GIVE), HtmlTemplate.can(PlayerEditModule.EDIT), HtmlTemplate.can(PlayerEditModule.STATS));
        return HtmlTemplate.page(snap.name() + "'s " + (ender ? "Ender Chest" : "Inventory"), "/players", html,
                new HtmlTemplate.Header("profile", ender ? "Ender chest" : "Inventory", snap.name(), "/players/" + M3.esc(snap.name()) + "/profile"));
    }

    /** The page body (without the panel shell), with the rights as given. Public for the tests. */
    public static String content(PlayerEditPlatform platform, PlayerEditPlatform.Snapshot snap, boolean ender, boolean canGive, boolean canEdit, boolean canStats) {
        String name = M3.esc(snap.name());
        String base = "/players/" + name;
        StringBuilder h = new StringBuilder(32_000);
        h.append(PlayerEditAssets.tags());
        h.append("<div id=\"pe-root\" class=\"pe\" data-screen-label=\"Inventory\" data-player=\"").append(name).append("\" data-ender=\"").append(ender ? 1 : 0)
                .append("\" data-can-give=\"").append(canGive).append("\" data-can-edit=\"").append(canEdit).append("\" data-can-stats=\"").append(canStats)
                .append("\" data-version=\"").append(M3.esc(platform.gameVersion())).append("\">");

        // left: hero (3D skin) and vitals
        h.append("<aside class=\"pe-side\"><section class=\"pe-hero\">")
                .append(M3.shapeSvg(5, 300, "var(--p)", "position:absolute;left:50%;top:30px;margin-left:-150px;pointer-events:none;opacity:.16;animation:m3spin 40s linear infinite"))
                .append("<div class=\"pe-skin\"><canvas id=\"inv-skin\" width=\"260\" height=\"340\" data-uuid=\"").append(M3.esc(snap.uuid())).append("\" data-name=\"").append(name)
                .append("\"></canvas><img id=\"inv-skin-fallback\" hidden alt=\"\"></div>")
                .append("<h2 class=\"pe-name\">").append(name).append("</h2>")
                .append("<div class=\"pe-chips\"><span class=\"pe-chip\"><span class=\"material-symbols-rounded\">public</span>").append(M3.esc(snap.world())).append("</span>")
                .append("<span class=\"pe-chip pe-chip-ok\"><span class=\"material-symbols-rounded\">sensors</span>Online</span></div>")
                .append("<div class=\"pe-seg\"><button type=\"button\" id=\"inv-rotate\" aria-pressed=\"true\"><span class=\"material-symbols-rounded\">360</span>Rotate</button>")
                .append("<button type=\"button\" id=\"inv-anim\"><span class=\"material-symbols-rounded\">directions_walk</span>Walk</button></div></section>");
        if (!ender) {
            h.append("<section class=\"pe-card pe-vitals\" id=\"pe-vitals\" aria-live=\"polite\"><div class=\"pe-skel\" style=\"height:176px\"></div></section>");
        }
        h.append("</aside>");

        // right: tabs, give bar, slots, attributes
        h.append("<main class=\"pe-main\"><nav class=\"pe-tabs\" aria-label=\"Player\"><div class=\"pe-tabgroup\">")
                .append(tab(base + "/inventory", "backpack", "Inventory", !ender))
                .append(tab(base + "/enderchest", "inventory_2", "Ender chest", ender));
        if (!ender) {
            h.append("<button type=\"button\" class=\"pe-tab\" data-tab=\"attrs\"><span class=\"material-symbols-rounded\">tune</span>Attributes</button>");
        }
        h.append("</div><span class=\"pe-grow\"></span>").append(M3.linkButton("outline", "person", "Profile", base + "/profile", null)).append("</nav>");

        h.append("<section id=\"pe-tab-items\" class=\"pe-panel\">");
        if (!canGive) {
            h.append(M3.banner("lock", "Read-only access: you can view items, but not add new ones.", "info"));
        }
        h.append("<div class=\"pe-givebar\"><div class=\"pe-givebar-text\"><strong>").append(ender ? "Fill the ender chest" : "Give items").append("</strong><span>")
                .append("Search every item of this game, pick how many and customize it.").append("</span></div>")
                .append("<button type=\"button\" class=\"pe-btn pe-btn-filled\" id=\"pe-give-open\"").append(canGive ? "" : " disabled").append("><span class=\"material-symbols-rounded\">add</span>Give item</button></div>")
                .append("<div class=\"pe-quick\" id=\"pe-quick\"></div>")
                .append("<section class=\"pe-card pe-slots\" id=\"pe-slots\">").append(slots(platform, snap, ender, canEdit)).append("</section>")
                .append("<p class=\"pe-hint\"><span class=\"material-symbols-rounded\">").append(canEdit ? "drag_pan" : "visibility").append("</span>")
                .append(canEdit ? "Click a slot to edit it. Drag one slot onto another to swap them." : "Click a slot to see its details.").append("</p></section>");
        if (!ender) {
            h.append("<section id=\"pe-tab-attrs\" class=\"pe-panel\" hidden><div class=\"pe-skel\" style=\"height:320px\"></div></section>");
        }
        h.append("</main></div>");
        return h.toString();
    }

    private static String tab(String href, String icon, String text, boolean on) {
        return "<a href=\"" + href + "\" data-m3-soft class=\"pe-tab" + (on ? " is-on" : "") + "\"" + (on ? " aria-current=\"page\"" : "") + "><span class=\"material-symbols-rounded\">" + icon + "</span>" + text + "</a>";
    }

    private static String slots(PlayerEditPlatform platform, PlayerEditPlatform.Snapshot snap, boolean ender, boolean drag) {
        StringBuilder b = new StringBuilder();
        if (ender) {
            b.append(label("Ender chest \u00b7 27 slots")).append("<div class=\"inv-grid\">");
            for (int i = 0; i < PlayerEditRules.ENDER_SLOTS; i++) {
                b.append(cell(platform, snap.slot("ender." + i), null, null, 0, drag));
            }
            return b.append("</div>").toString();
        }
        String[] parts = {"head", "chest", "legs", "feet"};
        String[] names = {"Helmet", "Chestplate", "Leggings", "Boots"};
        String[] icons = {"sports_motorsports", "checkroom", "airline_seat_legroom_normal", "steps"};
        b.append(label("Armor & offhand")).append("<div class=\"pe-armor\">");
        for (int i = 0; i < parts.length; i++) {
            b.append(cell(platform, snap.slot("armor." + parts[i]), names[i], icons[i], 0, drag));
        }
        b.append("<span class=\"pe-gap\"></span>").append(cell(platform, snap.slot("offhand"), "Offhand", "back_hand", 0, drag)).append("</div>");
        b.append(label("Inventory")).append("<div class=\"inv-grid\">");
        for (int i = 9; i < 36; i++) {
            b.append(cell(platform, snap.slot("inv." + i), null, null, 0, drag));
        }
        b.append("</div>").append(label("Hotbar")).append("<div class=\"inv-grid pe-hotbar\">");
        for (int i = 0; i < 9; i++) {
            b.append(cell(platform, snap.slot("inv." + i), null, null, i + 1, drag));
        }
        return b.append("</div>").toString();
    }

    private static String label(String text) {
        return "<div class=\"pe-label\">" + M3.esc(text) + "</div>";
    }

    /** One slot: a button the script turns into the editor; the icon is drawn by the script from {@code data-id}. */
    private static String cell(PlayerEditPlatform platform, PlayerEditPlatform.ItemView v, String title, String placeholder, int hotbar, boolean drag) {
        String slotId = v.slot();
        String number = hotbar > 0 ? "<small>" + hotbar + "</small>" : "";
        if (v.empty()) {
            return "<button type=\"button\" class=\"inv-slot\" data-slot=\"" + M3.esc(slotId) + "\" aria-label=\"" + M3.esc((title == null ? slotId : title) + ": empty") + "\""
                    + (title != null ? " title=\"" + M3.esc(title) + "\"" : "") + ">" + number
                    + (placeholder == null ? "" : "<span class=\"material-symbols-rounded pe-ph\">" + placeholder + "</span>") + "</button>";
        }
        String custom = v.customName();
        boolean enchanted = !v.enchants().isEmpty() || !v.enchantments().isEmpty();
        StringBuilder tip = new StringBuilder();
        if (title != null) {
            tip.append(title).append(": ");
        }
        tip.append(v.name());
        if (v.amount() > 1) {
            tip.append(" \u00d7").append(v.amount());
        }
        if (!custom.isEmpty()) {
            tip.append(" \u00b7 \"").append(custom).append('"');
        }
        if (enchanted) {
            tip.append(" (enchanted)");
        }
        String cat = CatalogCache.category(platform, v.id());
        return "<button type=\"button\" class=\"inv-slot has-item" + (enchanted ? " is-ench" : "") + "\" data-slot=\"" + M3.esc(slotId) + "\" data-id=\"" + M3.esc(v.id())
                + "\" data-cat=\"" + cat + "\" data-amount=\"" + v.amount() + "\" data-max=\"" + v.maxStack() + "\" title=\"" + M3.esc(tip.toString()) + "\" aria-label=\"" + M3.esc(tip.toString()) + "\"" + (drag ? " draggable=\"true\"" : "") + ">"
                + number + "<span class=\"pe-ico\" data-id=\"" + M3.esc(v.id()) + "\" data-cat=\"" + cat + "\"></span>" + (v.amount() > 1 ? "<b>" + v.amount() + "</b>" : "") + "</button>";
    }

    private static String notFound(String playerName, String what) {
        String body = "<div style=\"max-width:520px;margin:48px auto 0;background:var(--scl);border-radius:32px;padding:16px;display:flex;flex-direction:column;gap:12px\">"
                + M3.empty("person_off", "Player not online", M3.stripFormatting(playerName == null ? "" : playerName) + " must be online to view the " + what.toLowerCase(Locale.ROOT) + ".")
                + "<div style=\"display:flex;justify-content:center;gap:8px\">" + M3.linkButton("tonal", "person", "Open profile", "/players/" + M3.esc(playerName) + "/profile", null)
                + M3.linkButton("filled", "group", "All players", "/players", null) + "</div></div>";
        return HtmlTemplate.page("Player Not Found", "/players", body,
                new HtmlTemplate.Header("profile", what, playerName == null ? "Player" : playerName, "/players"));
    }

    /** English texts of this page for the translation run. */
    public static final List<String> TEXTS = List.of("Inventory", "Ender chest", "Attributes", "Profile", "Give items", "Fill the ender chest", "Give item",
            "Search every item of this game, pick how many and customize it.", "Armor & offhand", "Hotbar", "Helmet", "Chestplate", "Leggings", "Boots", "Offhand",
            "Online", "Rotate", "Walk", "Ender chest \u00b7 27 slots", "Click a slot to edit it. Drag one slot onto another to swap them.", "Click a slot to see its details.",
            "Player not online", "Open profile", "All players", "Read-only access: you can view items, but not add new ones.");
}
