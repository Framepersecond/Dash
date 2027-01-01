package dash.modules;

import dash.mcp.McpJson;
import dash.modules.ModuleEngine.Installed;
import dash.modules.ModuleEngine.State;
import dash.ops.OpsUi;
import dash.web.M3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The pages of the modules: the list with everything to install and one page per module. */
final class ModulesPage {
    static final String OFFICIAL = "Dash official";
    private static final String[][] CAN = {{"teleport", "near_me", "Teleports players"}, {"spread", "near_me", "Teleports players"}, {"give", "redeem", "Gives items"},
            {"heal", "favorite", "Heals and feeds players"}, {"feed", "favorite", "Heals and feeds players"}, {"fly", "flight", "Lets players fly"},
            {"speed", "speed", "Changes how fast players move"}, {"god", "shield", "Protects players from damage"}, {"freeze", "ac_unit", "Stops players from moving"},
            {"vanish", "visibility_off", "Hides players"}, {"mode", "sports_esports", "Changes the game mode"}, {"effect", "science", "Gives potion effects"},
            {"kick", "logout", "Kicks players"}, {"sound", "volume_up", "Plays sounds and shows titles"}, {"title", "volume_up", "Plays sounds and shows titles"},
            {"actionbar", "volume_up", "Plays sounds and shows titles"}, {"sidebar", "view_sidebar", "Shows a sidebar"}, {"tablist", "list", "Changes the tab list"},
            {"tabname", "list", "Changes the tab list"}, {"open", "inventory_2", "Opens inventories"}, {"skipnight", "bedtime", "Skips the night"},
            {"chat", "chat", "Changes chat, join and leave messages"}, {"inventory", "backpack", "Reads what players carry"},
            {"money", "payments", "Gives and takes the money of the server"}, {"take", "backpack", "Takes items from players"},
            {"menu", "grid_view", "Shows menus to click on"},
            {"dash", "dashboard", "Lets players use Dash, only with the rights of their own Dash account"},
            {"block", "deployed_code", "Changes blocks in the world"}, {"fill", "deployed_code", "Changes blocks in the world"}, {"summon", "pets", "Creates animals and monsters"},
            {"drop", "redeem", "Gives items"}, {"explode", "explosion", "Makes explosions"}, {"lightning", "bolt", "Makes lightning"},
            {"weather", "partly_cloudy_day", "Changes the weather and the time"}, {"clock", "partly_cloudy_day", "Changes the weather and the time"},
            {"xp", "stars", "Changes levels, hearts and hunger"}, {"levels", "stars", "Changes levels, hearts and hunger"}, {"health", "stars", "Changes levels, hearts and hunger"},
            {"food", "stars", "Changes levels, hearts and hunger"}, {"hurt", "heart_broken", "Hurts players"}, {"burn", "heart_broken", "Hurts players"},
            {"push", "open_with", "Throws players through the air"}, {"clearitems", "backpack", "Takes items from players"}, {"equip", "redeem", "Gives items"},
            {"respawnpoint", "bed", "Changes where players respawn"}, {"particle", "auto_awesome", "Shows particles and bars"}, {"bossbar", "auto_awesome", "Shows particles and bars"},
            {"rank", "military_tech", "Gives players ranks and takes them away"}, {"nametag", "badge", "Changes what stands around the names of players"},
            {"nick", "theater_comedy", "Shows players with another name or another skin"}, {"skin", "theater_comedy", "Shows players with another name or another skin"},
            {"discord", "forum", "Writes to a Discord channel you enter in the settings"}, {"typed", "keyboard", "Reads the commands players type (never passwords)"}};

    /** Sets of modules that belong together: name, about, icon, modules. */
    record Pack(String id, String name, String about, String icon, List<String> modules) {
    }

    static final List<Pack> PACKS = List.of(
            new Pack("survival", "Survival starter", "Everything players expect: a spawn, homes, teleport requests, a way back and a starter kit.", "forest",
                    List.of("spawn", "homes", "tpa", "back", "kits", "welcome")),
            new Pack("community", "Lively server", "A nice chat, a board at the side, private messages and a daily present.", "celebration",
                    List.of("chat", "sidebar", "tablist", "messages", "daily", "afk", "sleep")),
            new Pack("team", "Team tools", "For you and your helpers: be invisible, stop players, talk in private, heal and fly.", "shield_person",
                    List.of("vanish", "freeze", "staffchat", "heal", "fly")),
            new Pack("economy", "Money and shop", "Players earn money, buy and sell in a shop and find everything in one menu.", "storefront",
                    List.of("economy", "shop", "menu")));

    /** Texts the actions answer with; the texts of the pages are found in the source below. */
    static final List<String> TEXTS = texts();

    private static List<String> texts() {
        java.util.Set<String> out = new java.util.LinkedHashSet<>(List.of("Modules", "All modules", OFFICIAL, "Community", "On", "Off", "Testing", "Test", "Installed", "Running",
                "Small extras for your server. Switch one on, and it works at once, without a restart.", "Search modules", "All", "Team", "Teleport", "Players", "Server", "Fun", "Other", "Install", "Open", "Nothing found",
                "Try another word or another category.", "How it works", "Pick a module", "Or take a whole set with one click.", "Switch it on", "It works at once. Nobody has to join again.", "Play",
                "The page of each module shows the commands for the game.", "Ready-made sets", "Switch on the whole set", "Everything is on", "{0} of {1} are on", "Show the module", "Switch on or off",
                "Modules of the community", "Anyone can build modules. Dash checks every file, and a module can only do what its page shows.", "Check again",
                "No community modules yet", "As soon as others share their modules, you find them here.", "The community list cannot be reached right now.", "The community list is up to date.",
                "Build a module", "Module builder", "Build your own module", "Put it together from ready-made blocks: when something happens, do this. No programming.", "Start building", "Guide for experts", "Example file",
                "Your own modules", "Add a module from a file", "Choose file", "Only add modules from people you trust.", "Only the main admin can add modules that are not from Dash.",
                "Switch on for everyone", "Try it alone first", "Stop the test", "Switch off", "Remove", "Remove this module?", "Its settings are deleted.", "Also delete saved data (for example homes)",
                "More", "Download file", "Update to {0}", "Who tries it?", "Player names, separated by spaces", "Only these players notice the module. The test keeps its own data, and console commands are only written down.",
                "Start the test", "Change testers", "Settings", "All texts for players", "Other rights", "Everyone", "Team (operators)", "Nobody", "Names for permission tools",
                "Only needed for tools such as LuckPerms. They can allow or deny each entry with this name.",
                "Players see these texts in their own language. A text you change is the same for everyone. An empty text is not shown.",
                "Save", "Saved.", "In the game", "Players type this in the chat. Choose who may use each command.", "Runs by itself. Players do not have to type anything.", "Your own commands from the settings below",
                "What this module can do", "Log", "Nothing has happened yet.", "Nothing here yet.", "Add entry", "Remove entry", "one per line", "Change in the builder",
                "Something else on this server already has these commands. Until you change that, players have to write /dash:{0}.", "Use the commands of this module", "This module took over these commands. When you give them back, everything is as before.", "Give them back", "The commands now belong to this module.", "The commands are given back.",
                "Lets players run commands with their own rights", "Can stop what players do, for example a chat message", "Its settings already contain console commands", "You need the console permission to change commands.",
                "This version can do more than the one before. Please look at what it can do and switch it on again.",
                "The money is kept by {0}. Dash uses the same accounts. Sharing it with your other servers works only without that plugin.", "Added: {0}.", "{0}: enter a number from {1} to {2}.", "This module does not work on this server.", "Another module already has this command, so it does not work here.", "Dash switched this module off", "Page of the module",
                "This page was made by the author of the module. It is closed off from Dash.", "This module changes nothing on players or the server.", "and {0} more",
                "Runs console commands", "Runs console commands you write in the settings",
                "The module is now on for everyone.", "The test is running.", "The module is off.", "The module was removed.", "Done.", "This module is not installed.", "{0} modules are now on.", "This set does not exist.",
                "Enter the name of at least one player who tests the module.", "You need the console permission to change console commands.", "The server is busy. Please try again.",
                "Modules are not ready yet. Please try again in a moment.", "The list has changed. Please try again.", "The module could not be downloaded.", "A module with this name already exists. Please choose another name.",
                "The file does not match the community list. It was not installed.", "Something went wrong. The console has the details.", "The file is not a Dash module.", "The module has unsaved changes.",
                "What Dash modules saved about a player (for example homes or rewards), and the money of the player.", "Connecting to NeoDash ...", "Connected. Changes arrive within a few seconds.", "NeoDash cannot be reached. Changes are kept and sent later.", "Please update NeoDash. This version cannot do it yet.",
                "NeoDash refuses the connection. Please connect this server again in NeoDash.", "Same on all your servers", "Players have the same money on every server where this is on. When you switch it on, the higher amount counts.",
                "What players did here also counts on every server where this is on.", "Only this server", "Switch on", "The data is now the same on all your servers.", "This server keeps its own data again.",
                "Guide", "This page is for experts. The builder does the same without a file.", "Open the builder", "Block builder", "Cards joined by lines. You follow the trail from the start to the result and see at once what happens. Everything is possible.", "Open Trails", "Advanced builder", "Copy into the advanced builder", "For experts: everything is possible, with blocks to put together like in Scratch.", "Open the block builder", "Open in the block builder", "Copy into the block builder", "Started. The log shows what happens.",
                "This player is not online.", "This cannot be started.", "Start the test first.", "This command is made from the settings. Type it in the game.", "In Discord: channel settings, Integrations, Webhooks, copy the address.",
                "Up to " + ModuleRanks.MAX_RANKS + " ranks are possible.", "Up to " + ModuleRanks.MAX_RIGHTS + " rights are possible.", "The short name can have up to 32 letters, numbers, - and _.", "Enter a name with up to 40 characters.",
                "The text before and after the name can have up to 100 characters.", "Two ranks cannot build on each other.", "Everybody has this rank. Choose another one for that first.",
                "The ranks have changed in the meantime. Please reload the page.", "This rank does not exist."));
        for (Pack p : PACKS) {
            out.add(p.name());
            out.add(p.about());
        }
        for (String[] c : CAN) {
            out.add(c[2]);
        }
        // the script marks every text it shows with t('...')
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\bt\\('((?:[^'\\\\]|\\\\.)+)'").matcher(OpsUi.asset("modules-edit.js") + OpsUi.asset("modules-blocks.js") + OpsUi.asset("modules-trails.js") + OpsUi.asset("modules-ranks.js") + OpsUi.asset("modules-sidebar.js"));
        while (m.find()) {
            out.add(m.group(1).replace("\\'", "'"));
        }
        for (Object example : examples()) {
            out.add(String.valueOf(McpJson.asObject(example).get("name")));
            out.add(String.valueOf(McpJson.asObject(example).get("about")));
        }
        return List.copyOf(out);
    }

    /** Finished modules to start from in the block builder. */
    static List<Object> examples() {
        return McpJson.asArray(McpJson.parseObject(ModuleCatalog.resource("examples.json")).get("examples"));
    }

    private ModulesPage() {
    }

    private static String page(String body) {
        return page(body, null);
    }

    /** {@code worlds}: the names for the choosers of the visual editors; null for a page without them. */
    private static String page(String body, Object worlds) {
        return "<style>" + OpsUi.asset("modules.css") + "</style>" + OpsUi.page(null, System.currentTimeMillis(), "<div class=\"mod\">" + (worlds == null ? "" : "<i hidden data-worlds=\"" + M3.esc(McpJson.write(worlds)) + "\"></i>") + body + "</div>")
                + "<script>" + OpsUi.asset("modules.js") + "</script>" + (worlds == null ? "" : "<script>" + OpsUi.asset("modules-edit.js") + "</script>");
    }

    /** The builder; {@code def} is the module to change or null for a new one. */
    static String builder(ModuleEngine e, ModuleDef def, String user) {
        return page("<a class=\"mod-back\" href=\"/modules" + (def == null ? "" : "/" + def.id) + "\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">arrow_back</span>" + (def == null ? "All modules" : "<span translate=\"no\" data-i18n-skip>" + M3.esc(def.name) + "</span>") + "</a>"
                + "<div class=\"mod-stage\" data-mod-builder data-user=\"" + M3.esc(user) + "\"" + (def == null ? "" : " data-id=\"" + def.id + "\" data-model=\"" + M3.esc(McpJson.write(model(def))) + "\"") + "></div>", e.platform.server("worlds"));
    }

    /** The block builder; {@code def} is the module to open or null for a new one. */
    static String blocks(ModuleEngine e, ModuleDef def, Installed m, String user) {
        List<Object> foreign = new ArrayList<>();
        ModuleSteps.names().stream().filter(n -> ModulePlatform.EFFECTS.contains(n) && !e.platform.supports(n)).forEach(foreign::add);
        Map<String, Object> data = McpJson.obj("user", user, "module", def == null ? null : McpJson.parseObject(def.json), "copy", def != null && (m == null || m.official), "state", m == null ? "" : m.state.name(),
                "ids", ids(e), "missing", foreign, "examples", examples());
        return page("<div class=\"mod-studio\" data-studio translate=\"no\" data-i18n-skip><script type=\"application/json\">" + McpJson.write(data).replace("<", "\\u003c") + "</script></div>", e.platform.server("worlds"))
                + "<style>" + OpsUi.asset("modules-blocks.css") + OpsUi.asset("modules-trails.css") + "</style><script>" + OpsUi.asset("modules-trails.js") + "</script><script>" + OpsUi.asset("modules-blocks.js") + "</script>";
    }

    private static List<Object> ids(ModuleEngine e) {
        java.util.Set<Object> out = new java.util.LinkedHashSet<>(e.bundled().keySet());
        e.all().forEach(x -> out.add(x.def.id));
        return new ArrayList<>(out);
    }

    /** The blocks a module was made of in the builder, or null when somebody wrote the file by hand. */
    static Object model(ModuleDef def) {
        try {
            Map<String, Object> note = McpJson.asObject(McpJson.parseObject(def.json).get("//"));
            return note != null && note.get("builder") != null ? McpJson.asObject(note.get("model")) : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    static String guide(String language) {
        return page(ModuleGuide.html(language));
    }

    static String notReady(String text) {
        return page(OpsUi.callout("warn", "hourglass_top", M3.esc(text)));
    }

    private static String stateChip(Installed m) {
        return m == null ? "" : switch (m.state) {
            case ON -> M3.chip("On", "ok");
            case TEST -> M3.chip("Testing", "tertiary");
            case OFF -> M3.chip("Off", m.problem.isEmpty() ? "neutral" : "err");
        };
    }

    private static String tile(String icon, boolean official) {
        return "<span class=\"mod-ico" + (official ? "" : " alt") + "\" aria-hidden=\"true\"><span class=\"material-symbols-rounded\">" + M3.esc(icon) + "</span></span>";
    }

    // ------------------------------------------------------------------ list

    static String list(ModuleEngine e, ModuleCatalog.Community community, boolean manage, boolean admin) {
        long on = e.all().stream().filter(m -> m.state == State.ON).count();
        long testing = e.all().stream().filter(m -> m.state == State.TEST).count();
        StringBuilder b = new StringBuilder();
        b.append(OpsUi.hero("primary", 8, "", "extension", "", "Modules", "Small extras for your server. Switch one on, and it works at once, without a restart.",
                on + testing == 0 ? "" : OpsUi.fact("Running", String.valueOf(on)) + (testing == 0 ? "" : OpsUi.fact("Testing", String.valueOf(testing))),
                admin ? M3.linkButton("filled", "route", "Open Trails", ModulesModule.PAGE + "/blocks?view=trails", null) + M3.linkButton("tonal", "build", "Build a module", ModulesModule.PAGE + "/build", null) : ""));
        if (on + testing == 0) {
            b.append("<section class=\"mod-how\" aria-label=\"How it works\">").append(how(1, "Pick a module", "Or take a whole set with one click.")).append(how(2, "Switch it on", "It works at once. Nobody has to join again."))
                    .append(how(3, "Play", "The page of each module shows the commands for the game.")).append("</section>");
        }
        if (manage) {
            packs(b, e);
        }
        b.append("<div class=\"mod-bar\"><label class=\"mod-search\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">search</span><input type=\"search\" data-mod-search placeholder=\"Search modules\" aria-label=\"Search modules\"></label><div class=\"mod-cats\" role=\"group\">");
        for (String c : List.of("All", "Team", "Teleport", "Players", "Server")) {
            b.append("<button type=\"button\" class=\"mod-cat\" data-mod-cat=\"").append(c.equals("All") ? "" : c).append("\" aria-pressed=\"").append(c.equals("All")).append("\">").append(c).append("</button>");
        }
        b.append("</div></div>");

        b.append("<div class=\"mod-grid\">");
        for (ModuleDef def : e.bundled().values()) {
            Installed m = e.get(def.id);
            boolean mine = m != null && m.official;
            b.append(card(def.id, def.name, def.about, def.icon, def.category, OFFICIAL, true, mine ? m : null, commandLine(def), manage && (m == null || mine) ? toggle(def, m) : ""));
        }
        b.append("</div><div data-mod-none hidden>").append(OpsUi.empty("search_off", "Nothing found", "Try another word or another category.", null)).append("</div>");

        List<Installed> own = e.all().stream().filter(m -> !m.official).toList();
        StringBuilder mine = new StringBuilder();
        if (!own.isEmpty()) {
            mine.append("<div class=\"mod-grid\">");
            for (Installed m : own) {
                mine.append(card(m.def.id, m.def.name, m.def.about, m.def.icon, m.def.category, m.def.author, false, m, commandLine(m.def), manage ? toggle(m.def, m) : ""));
            }
            mine.append("</div>");
        }
        if (admin) {
            mine.append("<a class=\"mod-new\" href=\"/modules/build\"><span class=\"mod-ico alt\" aria-hidden=\"true\"><span class=\"material-symbols-rounded\">build</span></span><span><b>Build your own module</b><small>Put it together from ready-made blocks: when something happens, do this. No programming.</small></span><span class=\"mod-pick\">Start building</span></a>");
            mine.append("<a class=\"mod-new\" href=\"/modules/blocks?view=trails\"><span class=\"mod-ico\" aria-hidden=\"true\"><span class=\"material-symbols-rounded\">route</span></span><span><b translate=\"no\" data-i18n-skip>Trails</b><small>Cards joined by lines. You follow the trail from the start to the result and see at once what happens. Everything is possible.</small></span><span class=\"mod-pick\">Open Trails</span></a>");
            mine.append("<a class=\"mod-new\" href=\"/modules/blocks?view=blocks\"><span class=\"mod-ico\" aria-hidden=\"true\"><span class=\"material-symbols-rounded\">extension</span></span><span><b>Block builder</b><small>For experts: everything is possible, with blocks to put together like in Scratch.</small></span><span class=\"mod-pick\">Open the block builder</span></a>");
            mine.append("<form action=\"/action\" method=\"post\" class=\"mod-upload\" data-mod-upload>").append(M3.hidden("action", "modules_upload")).append(M3.hidden("return_to", ModulesModule.PAGE))
                    .append("<input type=\"hidden\" name=\"file\"><label class=\"mod-drop\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">upload_file</span><span><b>Add a module from a file</b><small>Only add modules from people you trust.</small></span>")
                    .append("<span class=\"mod-pick\">Choose file</span><input type=\"file\" accept=\".json,application/json\" data-mod-file data-max=\"").append(ModuleDef.MAX_FILE).append("\"></label></form>");
        } else {
            mine.append("<p class=\"ops-note\">Only the main admin can add modules that are not from Dash.</p>");
        }
        b.append(OpsUi.card("folder_open", "Your own modules", null, mine.toString()));

        StringBuilder others = new StringBuilder("<p class=\"ops-sub\">Anyone can build modules. Dash checks every file, and a module can only do what its page shows.</p>");
        List<ModuleCatalog.Entry> offered = community.entries().stream().filter(x -> !e.bundled().containsKey(x.id())).toList();
        if (!community.problem().isEmpty()) {
            others.append(OpsUi.callout("warn", "cloud_off", M3.esc(community.problem())));
        } else if (offered.isEmpty()) {
            others.append(OpsUi.empty("groups", "No community modules yet", "As soon as others share their modules, you find them here.", null));
        }
        if (!offered.isEmpty()) {
            others.append("<div class=\"mod-grid\">");
            for (ModuleCatalog.Entry x : offered) {
                Installed m = e.get(x.id());
                boolean update = m != null && !m.def.version.equals(x.version());
                String button = !admin || m != null && !update ? "" : M3.actionForm("modules_download", "", M3.button("tonal", m == null ? "download" : "upgrade", m == null ? "Install" : "Update to " + x.version(), "data-m3-nobusy"),
                        "id", x.id(), "return_to", ModulesModule.PAGE + (m == null ? "" : "/" + x.id()));
                others.append(card(x.id(), x.name(), x.about(), x.icon(), x.category(), x.author(), false, m, "", button));
            }
            others.append("</div>");
        }
        others.append("<div class=\"ops-row\">").append(M3.linkButton("text", "menu_book", "Guide for experts", ModulesModule.PAGE + "/guide", null)).append(M3.linkButton("text", "download", "Example file", "/api/modules/example", "download data-m3-full")).append("</div>");
        b.append(OpsUi.card("groups", "Modules of the community", M3.actionForm("modules_refresh", "", M3.button("text", "refresh", "Check again", null), "return_to", ModulesModule.PAGE), others.toString()));
        return page(b.toString());
    }

    private static String how(int number, String title, String text) {
        return "<div><i aria-hidden=\"true\">" + number + "</i><span><b>" + title + "</b><small>" + text + "</small></span></div>";
    }

    private static void packs(StringBuilder b, ModuleEngine e) {
        StringBuilder out = new StringBuilder();
        boolean open = false;
        for (Pack p : PACKS) {
            List<ModuleDef> defs = p.modules().stream().map(e.bundled()::get).filter(java.util.Objects::nonNull).toList();
            long on = defs.stream().filter(d -> e.get(d.id) != null && e.get(d.id).state == State.ON).count();
            open |= on < defs.size();
            StringBuilder names = new StringBuilder();
            defs.forEach(d -> names.append("<li><span class=\"material-symbols-rounded\" aria-hidden=\"true\">").append(M3.esc(d.icon)).append("</span><span translate=\"no\" data-i18n-skip>").append(M3.esc(d.name)).append("</span></li>"));
            out.append("<article class=\"mod-pack\"><div class=\"mod-pack-h\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">").append(p.icon()).append("</span><h3>").append(p.name()).append("</h3></div><p>").append(p.about()).append("</p><ul>").append(names).append("</ul>")
                    .append(on == defs.size() ? "<span class=\"mod-done\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">check_circle</span>Everything is on</span>"
                            : "<div class=\"mod-pack-f\">" + M3.actionForm("modules_pack", "", M3.button("filled", "bolt", "Switch on the whole set", "data-m3-nobusy"), "id", p.id(), "return_to", ModulesModule.PAGE) + (on == 0 ? "" : "<small>" + on + " of " + defs.size() + " are on</small>") + "</div>")
                    .append("</article>");
        }
        if (open) {
            b.append("<h2 class=\"mod-h2\">Ready-made sets</h2><div class=\"mod-packs\">").append(out).append("</div><h2 class=\"mod-h2\">All modules</h2>");
        }
    }

    /** The switch on a card: one press, no other page. */
    private static String toggle(ModuleDef def, Installed m) {
        boolean on = m != null && m.state != State.OFF;
        return M3.actionForm("modules_state", "", "<button type=\"submit\" class=\"mod-switch\" role=\"switch\" aria-checked=\"" + on + "\" aria-label=\"Switch on or off\" title=\"Switch on or off\" data-m3-nobusy><i aria-hidden=\"true\"></i></button>",
                "id", def.id, "to", on ? "off" : "on", "return_to", ModulesModule.PAGE);
    }

    private static String commandLine(ModuleDef def) {
        List<String> names = new ArrayList<>();
        def.commands.forEach(c -> {
            if (c.name() != null) {
                names.add("/" + c.name());
            }
        });
        return String.join("  ", names.subList(0, Math.min(4, names.size())));
    }

    private static String card(String id, String name, String about, String icon, String category, String by, boolean official, Installed m, String commands, String button) {
        boolean opens = official || m != null;
        String href = ModulesModule.PAGE + "/" + M3.esc(id);
        // texts of other authors are never sent through the translation of Dash
        String skip = official ? "" : " translate=\"no\" data-i18n-skip";
        boolean special = m != null && (m.state == State.TEST || !m.problem.isEmpty());
        return "<article class=\"mod-card" + (m != null && m.state == State.ON ? " on" : "") + "\" data-mod-item data-cat=\"" + M3.esc(category) + "\" data-find=\"" + M3.esc((name + " " + about + " " + commands).toLowerCase(java.util.Locale.ROOT)) + "\">"
                + "<div class=\"mod-card-h\">" + tile(icon, official) + "<div class=\"mod-card-t\"><h3 translate=\"no\" data-i18n-skip>" + (opens ? "<a href=\"" + href + "\">" + M3.esc(name) + "</a>" : M3.esc(name)) + "</h3>"
                + (official ? "" : "<small><span" + skip + ">" + M3.esc(by) + "</span></small>") + "</div>" + (special ? stateChip(m) : "") + button + "</div>"
                + "<p" + skip + ">" + M3.esc(about) + "</p>" + (commands.isEmpty() ? "" : "<code translate=\"no\" data-i18n-skip>" + M3.esc(commands) + "</code>") + "</article>";
    }

    // ------------------------------------------------------------------ one module

    static String detail(ModuleEngine e, Installed m, ModuleDef def, ModuleCatalog.Community community, boolean manage, boolean admin, boolean ranks, List<String> online) {
        boolean official = m == null ? true : m.official;
        String skip = official ? "" : " translate=\"no\" data-i18n-skip";
        String self = ModulesModule.PAGE + "/" + def.id;
        State state = m == null ? State.OFF : m.state;
        List<String> missing = def.effects.stream().filter(x -> !e.platform.supports(x)).toList();

        StringBuilder actions = new StringBuilder();
        if (manage && missing.isEmpty()) {
            if (state != State.ON) {
                actions.append(M3.actionForm("modules_state", "", M3.button("filled", "check_circle", "Switch on for everyone", null), "id", def.id, "to", "on", "return_to", self));
            } else {
                actions.append(M3.actionForm("modules_state", "", M3.button("outline", "power_settings_new", "Switch off", null), "id", def.id, "to", "off", "return_to", self));
            }
            if (state == State.TEST) {
                actions.append(M3.actionForm("modules_state", "", M3.button("outline", "stop_circle", "Stop the test", null), "id", def.id, "to", "off", "return_to", self));
            } else if (state == State.OFF) {
                actions.append(M3.button("tonal", "science", "Try it alone first", "type=\"button\" data-mod-open=\"mod-test\""));
            }
        }
        if (m != null && !m.official && admin && community != null) {
            community.entries().stream().filter(x -> x.id().equals(def.id) && !x.version().equals(def.version)).findFirst().ifPresent(x ->
                    actions.append(M3.actionForm("modules_download", "", M3.button("tonal", "upgrade", "Update to " + x.version(), null), "id", x.id(), "return_to", self)));
        }
        if (m != null && !m.official && admin && model(def) != null) {
            actions.append(M3.linkButton("tonal", "edit", "Change in the builder", ModulesModule.PAGE + "/build?id=" + def.id, null));
        }
        if (admin && (official || model(def) == null)) {
            actions.append(M3.linkButton(official ? "text" : "tonal", "route", official ? "Copy into the advanced builder" : "Open in the advanced builder", ModulesModule.PAGE + "/blocks?id=" + def.id, null));
        }
        StringBuilder b = new StringBuilder();
        b.append("<a class=\"mod-back\" href=\"/modules\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">arrow_back</span>All modules</a>");
        String chips = OpsUi.hchip(official ? "verified" : "person", official ? OFFICIAL : def.author) + OpsUi.hline("v" + def.version);
        b.append(OpsUi.hero(state == State.ON ? "ok" : state == State.TEST ? "tertiary" : "neutral", 8, chips, def.icon, state == State.ON ? "On" : state == State.TEST ? "Testing" : m == null ? "" : "Off",
                "<span translate=\"no\" data-i18n-skip>" + M3.esc(def.name) + "</span>", "<span" + skip + ">" + M3.esc(def.about) + "</span>", "", actions.toString()));
        if (!missing.isEmpty()) {
            b.append(OpsUi.callout("warn", "block", "<b>This module does not work on this server.</b> <span translate=\"no\" data-i18n-skip>" + M3.esc(String.join(", ", missing)) + "</span>"));
        }
        if (m != null && !m.problem.isEmpty()) {
            b.append(OpsUi.callout("err", "error", "<b>Dash switched this module off</b><br><span" + (m.problem.startsWith("This version") ? "" : " translate=\"no\" data-i18n-skip") + ">" + M3.esc(m.problem) + "</span>"));
        }
        if (state != State.OFF) {
            List<String> taken = e.taken(m);
            if (!taken.isEmpty()) {
                boolean ours = m.first && state == State.ON;
                b.append(OpsUi.callout(ours ? "ok" : "warn", "terminal", "<b translate=\"no\" data-i18n-skip>/" + String.join(" · /", taken) + "</b><br><span>" + (ours
                        ? "This module took over these commands. When you give them back, everything is as before."
                        : "Something else on this server already has these commands. Until you change that, players have to write /dash:" + taken.get(0) + ".") + "</span>"
                        + (manage && state == State.ON ? "<div class=\"mod-first\">" + M3.actionForm("modules_first", "", M3.button(ours ? "text" : "tonal", ours ? "undo" : "swap_horiz",
                        ours ? "Give them back" : "Use the commands of this module", null), "id", def.id, "to", ours ? "off" : "on", "return_to", self) + "</div>" : "")));
            }
            if (def.id.equals(ModuleEngine.ECONOMY) && e.bank().other() != null) {
                b.append(OpsUi.callout(null, "account_balance", "<span>The money is kept by " + M3.esc(e.bank().other().name()) + ". Dash uses the same accounts. Sharing it with your other servers works only without that plugin.</span>"));
            }
        }
        e.doubled(def.id).forEach((command, owner) -> b.append(OpsUi.callout("warn", "terminal", "<b translate=\"no\" data-i18n-skip>/" + command + " · " + M3.esc(owner)
                + "</b><br>Another module already has this command, so it does not work here.")));
        if (manage && missing.isEmpty() && state != State.ON) {
            b.append(test(def, m, state, online, self));
        }

        StringBuilder main = new StringBuilder();
        boolean editor = official && def.id.equals(ModuleEngine.RANKS);
        if (editor) {
            main.append("<div data-mod-ranks><script type=\"application/json\">").append(McpJson.write(ranks(e, ranks)).replace("<", "\\u003c")).append("</script></div>");
        }
        if (m == null) {
            main.append(game(def, null, false, skip));
        } else {
            if (def.page != null) {
                main.append(OpsUi.card("web", "Page of the module", null, "<p class=\"ops-note\">This page was made by the author of the module. It is closed off from Dash.</p>" + frame(m)));
            }
            String saved = lists(e, m, manage, self);
            main.append(form(m, manage, skip, self)).append(saved);
        }
        StringBuilder side = new StringBuilder();
        if (m != null && def.share && e.share() != null && e.share().linked() && m.state != State.TEST
                && !(def.id.equals(ModuleEngine.ECONOMY) && e.bank().other() != null)) { // another plugin keeps the money
            boolean on = e.share().isOn(def.id);
            String now = switch (e.share().health()) {
                case WAITING -> "Connecting to NeoDash ...";
                case OK -> "Connected. Changes arrive within a few seconds.";
                case DOWN -> "NeoDash cannot be reached. Changes are kept and sent later.";
                case OLD -> "Please update NeoDash. This version cannot do it yet.";
                case DENIED -> "NeoDash refuses the connection. Please connect this server again in NeoDash.";
            };
            side.append(OpsUi.card("sync", "Same on all your servers", null, "<p class=\"ops-sub\">" + (def.id.equals(ModuleEngine.ECONOMY) ? "Players have the same money on every server where this is on. When you switch it on, the higher amount counts."
                    : "What players did here also counts on every server where this is on.") + "</p>"
                    + (on ? "<p class=\"mod-sync " + (e.share().health() == ModuleShare.Health.OK ? "ok" : "") + "\">" + now + "</p>" : "")
                    + (manage ? M3.actionForm("modules_share", "", M3.button(on ? "text" : "tonal", on ? "sync_disabled" : "sync", on ? "Only this server" : "Switch on", null), "id", def.id, "to", on ? "off" : "on", "return_to", self) : "")));
        }
        side.append(OpsUi.card("policy", "What this module can do", null, abilities(def)));
        if (m != null) {
            side.append(log(m));
            if (manage) {
                side.append(OpsUi.card("folder_managed", "More", null, M3.linkButton("tonal", "download", "Download file", "/api/modules/export?id=" + def.id, "download data-m3-full")
                        + "<form action=\"/action\" method=\"post\" class=\"mod-remove\">" + M3.hidden("action", "modules_remove") + M3.hidden("id", def.id) + M3.hidden("return_to", ModulesModule.PAGE)
                        + OpsUi.check("data", false, false, "Also delete saved data (for example homes)", null)
                        + M3.button("danger", "delete", "Remove", M3.confirm("delete", "Remove this module?", "Its settings are deleted.", "Remove", true)) + "</form>"));
            }
        }
        b.append(main.isEmpty() ? "<div class=\"ops-stack\">" + side + "</div>" : "<div class=\"ops-cols\"><div class=\"ops-main\">" + main + "</div><div class=\"ops-side\">" + side + "</div></div>");
        return page(b + groups(e), e.platform.server("worlds")) + (editor ? "<style>" + OpsUi.asset("modules-ranks.css") + "</style><script>" + OpsUi.asset("modules-ranks.js") + "</script>" : "")
                + (official && m != null && def.id.equals("sidebar") ? "<style>" + OpsUi.asset("modules-sidebar.css") + "</style><script>" + OpsUi.asset("modules-sidebar.js") + "</script>" : "");
    }

    /** Names for the fields where an admin picks a role of the panel or a rank. */
    private static String groups(ModuleEngine e) {
        dash.cmd.PanelBridge.Link link = dash.cmd.PanelBridge.link();
        return "<i hidden data-groups=\"" + M3.esc(McpJson.write(McpJson.obj("role", link == null ? List.of() : java.util.stream.Stream.concat(java.util.stream.Stream.of(ModuleEngine.MAIN), link.roles().stream()).toList(), "rank", e.ranks.all().stream().map(ModuleRanks.Rank::name).toList(), "id", e.ranks.all().stream().map(ModuleRanks.Rank::id).toList()))) + "\"></i>";
    }

    /** Everything the editor of the ranks shows; {@code edit}: this account may change them. */
    static Map<String, Object> ranks(ModuleEngine e, boolean edit) {
        Map<String, Map<String, Object>> known = new java.util.LinkedHashMap<>();
        for (Installed m : e.all()) {
            for (ModuleDef.Permission p : m.def.permissions) {
                known(known, "dash.module." + m.def.id + "." + p.node(), m.def.name + ": " + p.label(), "Dash", m.accessOf(p));
            }
        }
        e.platform.knownRights().forEach(k -> known(known, k.node(), k.about(), k.by(), k.who()));
        Map<String, Object> counts = new java.util.HashMap<>();
        for (ModuleRanks.Person p : e.ranks.people()) {
            p.ranks().forEach(x -> counts.merge(x.rank(), 1, (a, b) -> (Integer) a + (Integer) b));
        }
        List<Object> worlds = McpJson.asArray(e.platform.server("worlds"));
        return McpJson.obj("ranks", e.ranks.all().stream().map(ModuleRanks::json).toList(), "standard", e.ranks.standard(), "known", new ArrayList<Object>(known.values()), "counts", counts,
                "worlds", worlds == null ? List.of() : worlds, "other", e.platform.otherRights(), "edit", edit);
    }

    private static void known(Map<String, Map<String, Object>> to, String node, String about, String by, String who) {
        String name = node.toLowerCase(java.util.Locale.ROOT);
        to.putIfAbsent(name, McpJson.obj("node", name, "about", about == null ? "" : about, "by", by, "who", who));
    }

    private static String arguments(ModuleDef.Command c) {
        StringBuilder out = new StringBuilder();
        c.arguments().forEach(a -> out.append(a.optional() ? " [" : " &lt;").append(M3.esc(a.name())).append(a.optional() ? "]" : "&gt;"));
        return out.toString();
    }

    private static String test(ModuleDef def, Installed m, State state, List<String> online, String self) {
        String names = m == null ? "" : String.join(" ", m.testers);
        StringBuilder picks = new StringBuilder();
        online.stream().limit(12).forEach(n -> picks.append("<button type=\"button\" class=\"mod-cat\" data-mod-add=\"").append(M3.esc(n)).append("\" translate=\"no\" data-i18n-skip>").append(M3.esc(n)).append("</button>"));
        String body = "<p class=\"ops-sub\">Only these players notice the module. The test keeps its own data, and console commands are only written down.</p>"
                + "<form action=\"/action\" method=\"post\" class=\"ops-stack\">" + M3.hidden("action", "modules_state") + M3.hidden("id", def.id) + M3.hidden("to", "test") + M3.hidden("return_to", self)
                + OpsUi.field("Player names, separated by spaces", "<input name=\"testers\" data-mod-testers autocomplete=\"off\" value=\"" + M3.esc(names) + "\">")
                + (picks.isEmpty() ? "" : "<div class=\"mod-cats\">" + picks + "</div>")
                + "<div class=\"ops-row\">" + M3.button("filled", "science", state == State.TEST ? "Change testers" : "Start the test", null) + "</div></form>";
        return "<div id=\"mod-test\"" + (state == State.TEST ? "" : " hidden") + ">" + OpsUi.card("science", "Who tries it?", null, body) + "</div>";
    }

    /** The author's page without access to anything: no address of the panel, no cookies, no network. */
    private static String frame(Installed m) {
        Map<String, Object> settings = new java.util.LinkedHashMap<>();
        m.def.settings.stream().filter(s -> !s.type().equals("commands") && !s.type().equals("webhook") && s.columns().stream().noneMatch(c -> c.type().equals("commands")))
                .forEach(s -> settings.put(s.id(), m.settings.getOrDefault(s.id(), s.standard())));
        String data = McpJson.write(McpJson.obj("name", m.def.name, "version", m.def.version, "state", m.state.name(), "settings", settings, "data", m.data.server())).replace("<", "\\u003c");
        String document = "<!doctype html><meta charset=\"utf-8\"><meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:; font-src data:; media-src data:\">"
                + "<script>window.dashModule=" + data + ";</script>" + m.def.page;
        return "<iframe class=\"mod-frame\" sandbox=\"allow-scripts\" referrerpolicy=\"no-referrer\" title=\"" + M3.esc(m.def.name) + "\" srcdoc=\"" + M3.esc(document) + "\"></iframe>";
    }

    private static String lists(ModuleEngine e, Installed m, boolean manage, String self) {
        StringBuilder out = new StringBuilder();
        String skip = m.official ? "" : " translate=\"no\" data-i18n-skip";
        int l = 0;
        for (ModuleEngine.Shown shown : e.lists(m)) {
            List<String> rows = new ArrayList<>();
            for (ModuleEngine.Row row : shown.rows()) {
                StringBuilder buttons = new StringBuilder();
                for (int i = 0; manage && i < shown.buttons().size(); i++) {
                    ModuleDef.Button x = shown.buttons().get(i);
                    buttons.append(M3.actionForm("modules_press", "", "<button type=\"submit\" class=\"ops-iconbtn" + (x.danger() ? " danger" : "") + "\" aria-label=\"" + M3.esc(x.label()) + "\" title=\"" + M3.esc(x.label()) + "\" "
                            + (x.danger() ? M3.confirm(x.icon(), x.label() + "?", row.line(), x.label(), true) : "") + "><span class=\"material-symbols-rounded\">" + x.icon() + "</span></button>",
                            "id", m.def.id, "list", String.valueOf(l), "button", String.valueOf(i), "row", row.key(), "return_to", self));
                }
                rows.add(OpsUi.li(null, "<span translate=\"no\" data-i18n-skip>" + M3.esc(row.line()) + "</span>", "<span translate=\"no\" data-i18n-skip>" + M3.esc(row.sub()) + "</span>", buttons.toString()));
            }
            String body = rows.isEmpty() ? "<p class=\"ops-note\"" + skip + ">" + M3.esc(shown.empty().isEmpty() ? "Nothing here yet." : shown.empty()) + "</p>"
                    : OpsUi.list(rows.toArray(new String[0])) + (shown.more() > 0 ? "<p class=\"ops-note\">and " + shown.more() + " more</p>" : "");
            out.append(OpsUi.card(shown.icon(), shown.title(), M3.chip(String.valueOf(shown.rows().size() + shown.more()), "neutral"), body));
            l++;
        }
        return out.toString();
    }

    /** What players do with the module: its commands, each with the choice who may use it. */
    private static String game(ModuleDef def, Installed m, boolean manage, String skip) {
        if (def.commands.isEmpty()) {
            return OpsUi.card("sports_esports", "In the game", null, "<p class=\"ops-sub\">Runs by itself. Players do not have to type anything.</p>");
        }
        StringBuilder a = new StringBuilder("<p class=\"ops-sub\">Players type this in the chat. Choose who may use each command.</p><div class=\"mod-access\">");
        for (ModuleDef.Command c : def.commands) {
            boolean named = c.name() != null;
            a.append("<div class=\"mod-cmd\"><span><b").append(named ? " class=\"mod-type\" translate=\"no\" data-i18n-skip>/" + c.name() + arguments(c) : ">Your own commands from the settings below").append("</b>");
            if (named) {
                a.append("<small").append(skip).append('>').append(M3.esc(c.about())).append("</small>");
            }
            a.append("</span>");
            def.permissions.stream().filter(p -> named && m != null && p.node().equals(c.node())).findFirst().ifPresent(p -> a.append(who(m, p, manage, "/" + c.name())));
            a.append("</div>");
        }
        return OpsUi.card("sports_esports", "In the game", null, a.append("</div>").toString());
    }

    private static String who(Installed m, ModuleDef.Permission p, boolean manage, String label) {
        StringBuilder a = new StringBuilder("<select name=\"a.").append(p.node()).append("\" aria-label=\"").append(M3.esc(label)).append('"').append(manage ? "" : " disabled").append('>');
        for (String[] o : new String[][]{{"everyone", "Everyone"}, {"team", "Team (operators)"}, {"nobody", "Nobody"}}) {
            a.append("<option value=\"").append(o[0]).append('"').append(o[0].equals(m.accessOf(p)) ? " selected" : "").append('>').append(o[1]).append("</option>");
        }
        return a.append("</select>").toString();
    }

    private static String form(Installed m, boolean manage, String skip, String self) {
        ModuleDef def = m.def;
        StringBuilder f = new StringBuilder(game(def, m, manage, skip));
        if (!def.settings.isEmpty()) {
            StringBuilder s = new StringBuilder("<div class=\"mod-fields\"").append(skip).append('>');
            for (ModuleDef.Setting setting : def.settings) {
                s.append(control("s." + setting.id(), setting, m.settings.getOrDefault(setting.id(), setting.standard()), !manage));
            }
            f.append(OpsUi.card("tune", "Settings", null, s.append("</div>").toString()));
        }
        List<ModuleDef.Permission> others = def.permissions.stream().filter(p -> def.commands.stream().noneMatch(c -> c.name() != null && c.node().equals(p.node()))).toList();
        if (!others.isEmpty()) {
            StringBuilder a = new StringBuilder("<div class=\"mod-access\">");
            for (ModuleDef.Permission p : others) {
                a.append("<div class=\"mod-cmd\"><span><b").append(skip).append('>').append(M3.esc(p.label())).append("</b></span>").append(who(m, p, manage, p.label())).append("</div>");
            }
            f.append(OpsUi.card("lock_open", "Other rights", null, a.append("</div>").toString()));
        }
        if (!def.texts.isEmpty()) {
            StringBuilder t = new StringBuilder("<p class=\"ops-note\">Players see these texts in their own language. A text you change is the same for everyone. An empty text is not shown.</p><div class=\"mod-fields\" translate=\"no\" data-i18n-skip>");
            def.texts.forEach((key, standard) -> {
                String value = m.texts.getOrDefault(key, standard);
                String rich = " data-pick=\"rich\" data-values=\"" + M3.esc(McpJson.write(values(standard))) + "\"" + (manage ? "" : " disabled");
                t.append("<div class=\"mod-field wide\">").append(value.contains("\n")
                        ? "<textarea name=\"t." + key + "\" rows=\"3\" aria-label=\"" + key + "\"" + rich + ">" + M3.esc(value) + "</textarea>"
                        : "<input name=\"t." + key + "\" value=\"" + M3.esc(value) + "\" autocomplete=\"off\" aria-label=\"" + key + "\"" + rich + ">").append("</div>");
            });
            f.append(OpsUi.details("chat", "All texts for players", String.valueOf(def.texts.size()), false, t.append("</div>").toString()));
        }
        if (!def.permissions.isEmpty()) {
            StringBuilder n = new StringBuilder("<p class=\"ops-note\">Only needed for tools such as LuckPerms. They can allow or deny each entry with this name.</p><div class=\"mod-nodes\">");
            def.permissions.forEach(p -> n.append("<div><span").append(skip).append(p.label().startsWith("/") ? " translate=\"no\" data-i18n-skip" : "").append('>').append(M3.esc(p.label())).append("</span><code translate=\"no\">dash.module.").append(def.id).append('.').append(p.node()).append("</code></div>"));
            f.append(OpsUi.details("key", "Names for permission tools", String.valueOf(def.permissions.size()), false, n.append("</div>").toString()));
        }
        return "<form action=\"/action\" method=\"post\" class=\"ops-stack\" data-mod-form>" + M3.hidden("action", "modules_save") + M3.hidden("id", def.id) + M3.hidden("return_to", self) + f
                + (manage ? "<div class=\"mod-save\"><span>The module has unsaved changes.</span>" + M3.button("filled", "save", "Save", null) + "</div>" : "") + "</form>";
    }

    /** The values a text uses, so the editor can offer them ("target.name"). */
    private static List<Object> values(String text) {
        List<Object> out = new ArrayList<>();
        java.util.regex.Matcher v = java.util.regex.Pattern.compile("(?<!\\{)\\{([^{}]+)\\}").matcher(text);
        while (v.find()) {
            if (!out.contains(v.group(1))) {
                out.add(v.group(1));
            }
        }
        return out;
    }

    /** One input. {@code name} empty: a cell of a table, collected by the script. */
    private static String control(String name, ModuleDef.Setting s, Object value, boolean locked) {
        String n = name.isEmpty() ? " data-col=\"" + s.id() + "\" data-type=\"" + s.type() + "\"" : " name=\"" + M3.esc(name) + "\"";
        String off = locked ? " disabled" : "";
        String pick = s.pick().isEmpty() ? s.type().equals("text") || s.type().equals("lines") ? "rich" : "" : s.pick().equals("command") ? "" : s.pick();
        if (!pick.isEmpty()) {
            off += " data-pick=\"" + pick + "\"";
        }
        if (pick.equals("rich")) {
            off += " data-values=\"" + M3.esc(McpJson.write(values(s.standard() instanceof List<?> l ? String.join("\n", l.stream().map(String::valueOf).toList()) : ModuleExpr.text(s.standard())))) + "\"";
        }
        String help = s.help().isEmpty() ? "" : "<small>" + M3.esc(s.help()) + "</small>";
        String head = "<span>" + M3.esc(s.label()) + "</span>";
        switch (s.type()) {
            case "toggle" -> {
                return "<label class=\"mod-toggle\"><span><b>" + M3.esc(s.label()) + "</b>" + help + "</span><input type=\"checkbox\" value=\"true\"" + n + (Boolean.TRUE.equals(value) ? " checked" : "") + off + "><i aria-hidden=\"true\"></i></label>";
            }
            case "number" -> {
                return "<label class=\"mod-field\">" + head + "<input type=\"number\" step=\"any\"" + n + " min=\"" + ModuleExpr.text(s.min()) + "\" max=\"" + ModuleExpr.text(s.max()) + "\" value=\"" + ModuleExpr.text(value) + "\"" + off + ">" + help + "</label>";
            }
            case "choice" -> {
                StringBuilder o = new StringBuilder();
                for (int i = 0; i < s.options().size(); i++) {
                    String x = s.options().get(i);
                    o.append("<option value=\"").append(M3.esc(x)).append('"').append(x.equals(value) ? " selected" : "").append('>').append(M3.esc(s.names().isEmpty() ? x : s.names().get(i))).append("</option>");
                }
                return "<label class=\"mod-field\">" + head + "<select" + n + off + ">" + o + "</select>" + help + "</label>";
            }
            case "lines", "words", "commands" -> {
                List<String> lines = new ArrayList<>();
                ((List<?>) value).forEach(x -> lines.add(x.toString()));
                return "<div class=\"mod-field wide\">" + head + "<textarea aria-label=\"" + M3.esc(s.label()) + "\"" + n + " rows=\"" + Math.max(3, Math.min(12, lines.size() + 1)) + "\" spellcheck=\"false\" translate=\"no\" data-i18n-skip" + off + ">" + M3.esc(String.join("\n", lines)) + "</textarea>"
                        + (help.isEmpty() && s.type().equals("commands") ? "<small>one per line</small>" : help) + "</div>";
            }
            case "table" -> {
                StringBuilder rows = new StringBuilder();
                for (Object row : (List<?>) value) {
                    rows.append(row(s, McpJson.asObject(row), locked));
                }
                return "<div class=\"mod-table\" data-mod-table><div class=\"mod-table-h\"><b>" + M3.esc(s.label()) + "</b>" + help + "</div><input type=\"hidden\"" + n + " value=\"" + M3.esc(McpJson.write(value)) + "\"><div data-mod-rows>" + rows + "</div>"
                        + "<template>" + row(s, Map.of(), locked) + "</template>" + (locked ? "" : M3.button("tonal", "add", "Add entry", "type=\"button\" data-mod-addrow")) + "</div>";
            }
            case "webhook" -> {
                // whoever knows the address can write to the channel, so only people who may change it see it
                return "<label class=\"mod-field wide\">" + head + "<input type=\"password\"" + n + " value=\"" + (locked ? "" : M3.esc(ModuleExpr.text(value))) + "\" autocomplete=\"off\" spellcheck=\"false\" placeholder=\"https://discord.com/api/webhooks/...\"" + off + ">"
                        + (help.isEmpty() ? "<small>In Discord: channel settings, Integrations, Webhooks, copy the address.</small>" : help) + "</label>";
            }
            default -> {
                return "<div class=\"mod-field" + (s.type().equals("text") ? " wide" : "") + "\">" + head + "<input aria-label=\"" + M3.esc(s.label()) + "\"" + n + " value=\"" + M3.esc(ModuleExpr.text(value)) + "\" autocomplete=\"off\" translate=\"no\" data-i18n-skip" + off + ">" + help + "</div>";
            }
        }
    }

    private static String row(ModuleDef.Setting table, Map<String, Object> cells, boolean locked) {
        StringBuilder out = new StringBuilder("<div class=\"mod-rowbox\"><div class=\"mod-fields\">");
        for (ModuleDef.Setting c : table.columns()) {
            out.append(control("", c, cells.getOrDefault(c.id(), c.standard()), locked));
        }
        return out.append("</div>").append(locked ? "" : "<button type=\"button\" class=\"ops-iconbtn danger\" data-mod-delrow aria-label=\"Remove entry\" title=\"Remove entry\"><span class=\"material-symbols-rounded\">delete</span></button>").append("</div>").toString();
    }

    private static String abilities(ModuleDef def) {
        List<String> rows = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (String[] c : CAN) {
            if (def.effects.contains(c[0]) && !seen.contains(c[2])) {
                seen.add(c[2]);
                rows.add(OpsUi.li(c[1], c[2], null, null));
            }
        }
        List<String> roots = def.consoleCommands.stream().filter(x -> !x.equals("*")).toList();
        if (!roots.isEmpty()) {
            rows.add(0, OpsUi.li("terminal", "Runs console commands", "<span translate=\"no\" data-i18n-skip>" + M3.esc(String.join(", ", roots)) + "</span>", null));
        }
        List<String> own = def.performs.stream().filter(x -> !x.equals("*")).sorted().toList();
        if (def.effects.contains("perform")) {
            rows.add(0, OpsUi.li("terminal", "Lets players run commands with their own rights", own.isEmpty() ? null : "<span translate=\"no\" data-i18n-skip>" + M3.esc(String.join(", ", own)) + "</span>", null));
        }
        if (def.cancels) {
            rows.add(OpsUi.li("block", "Can stop what players do, for example a chat message", null, null));
        }
        if (!def.suggested.isEmpty()) {
            rows.add(0, OpsUi.li("terminal", "Its settings already contain console commands", "<span translate=\"no\" data-i18n-skip>" + M3.esc(String.join(", ", new java.util.TreeSet<>(def.suggested))) + "</span>", null));
        }
        if (def.consoleCommands.contains("*")) {
            rows.add(0, OpsUi.li("terminal", "Runs console commands you write in the settings", null, null));
        }
        return rows.isEmpty() ? "<p class=\"ops-note\">This module changes nothing on players or the server.</p>" : OpsUi.list(rows.toArray(new String[0]));
    }

    private static String log(Installed m) {
        StringBuilder rows = new StringBuilder();
        m.notes().forEach(n -> rows.append("<div class=\"").append(n.level().equals("error") ? "err" : "").append("\"><time data-at=\"").append(n.time()).append("\"></time><span>").append(M3.esc(n.text())).append("</span></div>"));
        return OpsUi.card("receipt_long", "Log", null, "<div class=\"mod-log\" data-mod-log=\"" + m.def.id + "\" data-live=\"" + (m.state == State.TEST) + "\" translate=\"no\" data-i18n-skip>" + rows + "</div>"
                + "<p class=\"ops-note\" data-mod-nolog" + (rows.isEmpty() ? "" : " hidden") + ">Nothing has happened yet.</p>");
    }
}
