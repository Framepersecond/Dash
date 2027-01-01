package dash.pumpkin;

import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.ops.OpsUi;
import dash.web.M3;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** "Pumpkin" page: connects Dash to the server and says plainly what works there and what does not. Only exists on Pumpkin. */
public final class PumpkinModule implements FeatureModule {
    public static final String ID = "pumpkin";
    static final String PAGE = "/pumpkin";
    private static final String READ = "dash.web.settings.read";
    static final String BANNER_OFF = "Dash is not connected to Pumpkin. Bans, the whitelist and gamerules cannot be changed yet.";
    static final String BANNER_WAITING = "Pumpkin has to be restarted once before bans, the whitelist and gamerules can be changed.";
    static final String OPEN = "Open the Pumpkin page";
    private static final String EXPERIMENTAL = "Experimental";
    static final String SAVED = "Saved. Restart the server once, then Dash is connected.";
    private static final String NO_FILE = "pumpkin.toml was not found or cannot be written.";
    private static final String[][] WORKS = {
            {"gavel", "Bans, whitelist and operators", "Also from the console, the API and the ban appeals."},
            {"sports_esports", "Gamerules, difficulty, time and weather", "One set of gamerules for all worlds."},
            {"group", "Players, kicking, chat and maintenance mode", "Works as on Paper."},
            {"extension", "Dash Modules", "Homes, shop, kits, ranks, teams, nicknames, sidebar and your own modules."},
            {"travel_explore", "Paper plugins", "Pumpkin translates them automatically. The plugin store checks them first, but nothing is guaranteed."},
            {"power_settings_new", "Stopping and restarting", "Dash saves the worlds first. Your start script or host has to start it again."},
            {"speed", "TPS and MSPT", "The real values of Pumpkin."}};
    private static final String[][] MISSING = {
            {"terminal", "Other commands of the game", "Dash refuses them, because Pumpkin would not notice them. Commands of plugins work."},
            {"pets", "Creating or removing monsters, animals and dropped items", "Pumpkin can crash when a plugin does that, so Dash does not do it. Items that do not fit into an inventory wait until there is room."},
            {"public", "Moving players to other dimensions", "Dash can only move players within the same one."},
            {"grid_view", "Loaded chunks", "Pumpkin does not tell plugins which chunks are loaded."},
            {"inventory_2", "Datapacks", "They have to be installed by hand."},
            {"article", "Console lines of Pumpkin itself", "The console page shows the lines of the plugins only."}};

    private volatile long checkedAt;
    private volatile Pumpkin.State known = Pumpkin.State.OFF;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Pumpkin";
    }

    @Override
    public void onDisable() {
        Pumpkin.close();
    }

    @Override
    public List<Route> routes() {
        return List.of(Route.get(PAGE, READ, this::page), Route.post(PAGE + "/connect", "dash.web.settings.write", this::connect).adminOnly(),
                Route.post(PAGE + "/check", "dash.web.plugins.manage", PumpkinStore::check), Route.post(PAGE + "/retry", "dash.web.plugins.manage", PumpkinStore::retry),
                Route.post(PAGE + "/remove", "dash.web.plugins.manage", PumpkinStore::remove));
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("Pumpkin", PAGE, "nutrition", READ).inGroup("Server"));
    }

    @Override
    public List<PanelBanner> banners() {
        return List.of(new PanelBanner("pumpkin", "link_off", "warn", READ, () -> switch (state()) {
            case CONNECTED -> "";
            case OFF -> banner(BANNER_OFF);
            case WAITING -> banner(BANNER_WAITING);
        }));
    }

    private static String banner(String text) {
        return "<span>" + M3.esc(text) + "</span> <a href=\"" + PAGE + "\" data-m3-nav=\"" + PAGE + "\" style=\"color:inherit;font-weight:700\">" + OPEN + "</a>";
    }

    /** The banner is part of every page, so the server is asked only every few seconds. */
    private Pumpkin.State state() {
        long now = System.nanoTime();
        if (checkedAt == 0 || now - checkedAt > 5_000_000_000L) {
            known = Pumpkin.state();
            checkedAt = now;
        }
        return known;
    }

    @Override
    public List<String> translations() {
        List<String> out = new ArrayList<>(List.of(BANNER_OFF, BANNER_WAITING, OPEN, SAVED, NO_FILE, EXPERIMENTAL, Pumpkin.NOT_CONNECTED));
        out.addAll(PumpkinStore.TEXTS);
        out.addAll(PluginCheck.TEXTS);
        out.addAll(PluginIndex.TEXTS);
        for (String[][] rows : List.of(WORKS, MISSING)) {
            for (String[] row : rows) {
                out.add(row[1]);
                out.add(row[2]);
            }
        }
        return out;
    }

    private FeatureResponse connect(FeatureRequest r) {
        String note;
        try {
            if (!Pumpkin.hasConfig()) {
                throw new IOException("missing");
            }
            Pumpkin.connect();
            r.host().audit("PUMPKIN_CONNECT", "management interface enabled in pumpkin.toml", r.user(), r.clientIp());
            note = "t=" + URLEncoder.encode(SAVED, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            note = "e=" + URLEncoder.encode(NO_FILE, StandardCharsets.UTF_8);
        }
        checkedAt = 0;
        return FeatureResponse.redirect(PAGE + "?" + note);
    }

    private FeatureResponse page(FeatureRequest r) {
        checkedAt = 0;
        return FeatureResponse.page("Pumpkin", render(state(), r.isMainAdmin(), System.currentTimeMillis(), r.query("t"), r.query("e")));
    }

    static String render(Pumpkin.State state, boolean admin, long now, String ok, String error) {
        // only the two known sentences are shown, never text from the address bar
        String flash = SAVED.equals(ok) ? OpsUi.flash(SAVED, false) : NO_FILE.equals(error) ? OpsUi.flash(NO_FILE, true) : "";
        String chip = OpsUi.hchip("science", EXPERIMENTAL);
        String button = M3.button("filled", "link", "Connect Dash", null);
        String hero = switch (state) {
            case CONNECTED -> OpsUi.hero("ok", 14, chip, "link", "Pumpkin", "Connected", "Dash changes bans, the whitelist and gamerules directly on the server.", "", "");
            case WAITING -> OpsUi.hero("warn", 14, chip, "restart_alt", "Pumpkin", "Restart needed", "The connection is set up. It works after the next start of the server. If it still does not work then, another program may use the port.", "", "");
            case OFF -> OpsUi.hero("warn", 14, chip, "link_off", "Pumpkin", "Not connected",
                    "Dash switches on the management interface in pumpkin.toml. It can only be reached from this computer and gets a random password.", "",
                    admin ? OpsUi.post(PAGE + "/connect", button) : OpsUi.hchip("lock", "Only the main admin can connect it."));
        };
        return flash + OpsUi.page(null, now, hero + OpsUi.card("check_circle", "Works", null, rows(WORKS)) + OpsUi.card("block", "Does not work yet", null, rows(MISSING)));
    }

    private static String rows(String[][] rows) {
        List<String> out = new ArrayList<>();
        for (String[] row : rows) {
            out.add(OpsUi.li(row[0], M3.esc(row[1]), M3.esc(row[2]), null));
        }
        return OpsUi.list(out.toArray(new String[0]));
    }
}
