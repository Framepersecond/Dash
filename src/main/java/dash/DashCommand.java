package dash;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import dash.cmd.Actor;
import dash.cmd.CmdPlatform;
import dash.cmd.Ctx;
import dash.cmd.DashCmd;
import dash.cmd.Line;
import dash.cmd.Palette;
import dash.cmd.Tr;
import dash.cmd.Ui;
import dash.web.PublicReportLinks;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /dash}. The hub, the help and the panel-backed sub commands (tickets, whitelist, appeals, status, players,
 * updates, backup, switch, announce, gamerule, audit, security, panel) are the shared engine in {@code dash.cmd}; what stays
 * here is what is specific to the Paper server or was operator-only before the panel roles: report and ticket links,
 * register, ui, site, offsite, api, 2fa, allowlist, restart, maintenance and the Dash self update.
 */
public class DashCommand implements CommandExecutor, TabCompleter {

    private final Dash plugin;
    private final CmdPlatform platform;
    private final DashCmd engine;

    public DashCommand(Dash plugin, CmdPlatform platform) {
        this.plugin = plugin;
        this.platform = platform;
        this.engine = DashCmd.standard().legacyHelp(this::legacyHelp);
    }

    /** The sender as the engine knows them. */
    private static Actor actorOf(CommandSender sender) {
        return sender instanceof Player p ? PaperCmdPlatform.actorOf(p) : Actor.ofConsole();
    }

    private void runEngine(CommandSender sender, String[] args) {
        PaperChat.send(sender, engine.run(actorOf(sender), args, platform));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String word = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        if (args.length == 0 || word.equals("help") || word.equals("hub")) {
            runEngine(sender, args);
            return true;
        }

        if (args[0].equalsIgnoreCase("update")) {
            return handleUpdate(sender);
        }

        // Key administration is console- and operator-only, and works from the
        // console too so a headless server can mint its first key.
        if (args[0].equalsIgnoreCase("api")) {
            return handleApi(sender, args);
        }

        // Lock-out recovery for two-step verification: console and operators only.
        if (args[0].equalsIgnoreCase("2fa")) {
            return handleTwoFactor(sender, args);
        }

        // Offsite backups: status, upload now, restore test (console and operators).
        if (args[0].equalsIgnoreCase("offsite")) {
            return handleOffsite(sender, args);
        }

        // Emergency switch for the panel IP allow-list: server console only (a locked-out admin always has it).
        if (args[0].equalsIgnoreCase("allowlist")) {
            return handleAllowList(sender, args);
        }

        // The public website: where to find it (console and operators).
        if (args[0].equalsIgnoreCase("site")) {
            boolean console = sender instanceof org.bukkit.command.ConsoleCommandSender;
            if (!console && !(sender instanceof Player op && op.isOp())) {
                sender.sendMessage("Only operators and the console can use this.");
                return true;
            }
            for (String line : dash.community.PublicSiteUi.consoleLines(dash.feature.PublicSite.any())) {
                Compat.send(sender, linkify(line));
            }
            return true;
        }

        // Plugin updates: the server console can list, check, trial, apply and roll back. In game, a player whose panel account
        // may read updates gets the engine's list; operators without such an account keep the old list.
        if (args[0].equalsIgnoreCase("updates") && !engineHandlesUpdates(sender)) {
            boolean console = sender instanceof org.bukkit.command.ConsoleCommandSender;
            if (!console && !(sender instanceof Player op && op.isOp())) {
                runEngine(sender, args);
                return true;
            }
            for (String line : dash.update.UpdateConsole.run(java.util.Arrays.copyOfRange(args, 1, args.length), console)) {
                Compat.send(sender, linkify(line));
            }
            return true;
        }

        // Operations modules: restart countdown and schedule, maintenance mode (console and operators).
        if (args[0].equalsIgnoreCase("restart")) {
            return handleRestart(sender, args);
        }
        if (args[0].equalsIgnoreCase("maintenance")) {
            return handleMaintenance(sender, args);
        }

        if (engine.handles(word)) {
            runEngine(sender, args);
            return true;
        }

        if (!(sender instanceof Player player)) {
            sender.sendMessage("This command can only be used by players.");
            return true;
        }

        if (args[0].equalsIgnoreCase("ticket") || args[0].equalsIgnoreCase("report")) {
            return openPlayerReportPage(player, args);
        }

        if (args[0].equalsIgnoreCase("ui")) {
            new DashIngameUi(plugin).open(player);
            return true;
        }

        if (!args[0].equalsIgnoreCase("register")) {
            runEngine(player, args);
            return true;
        }

        if (!player.isOp()) {
            Compat.send(player, Component.text("Only OPs can use this command.", NamedTextColor.RED));
            return true;
        }

        RegistrationManager regManager = Dash.getRegistrationManager();

        if (args.length == 1) {
            String code = regManager.generateCode(player.getUniqueId().toString(), player.getName());
            String setupUrl = new WebAuth(plugin).isSetupRequired() ? SetupNotifier.ownerSetupUrl(plugin, player, code)
                    : SetupNotifier.buildSetupUrl(plugin, player, code);

            Compat.send(player, Component.empty());
            Compat.send(player, Component.text("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━", NamedTextColor.AQUA));
            Compat.send(player, 
                    Component.text(" Dash Web Registration", NamedTextColor.WHITE).decorate(TextDecoration.BOLD));
            Compat.send(player, Component.text("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━", NamedTextColor.AQUA));
            Compat.send(player, Component.empty());
            Compat.send(player, Component.text(" Your registration code:", NamedTextColor.GRAY));
            Compat.send(player, Component.text(" " + code, NamedTextColor.GREEN).decorate(TextDecoration.BOLD));
            Compat.send(player, Component.empty());
            Compat.send(player, Component.text(" Setup URL: ", NamedTextColor.GRAY)
                    .append(link(setupUrl)));
            Compat.send(player, Component.empty());
            Compat.send(player, Component.text(" This code expires in 5 minutes.", NamedTextColor.YELLOW));
            Compat.send(player, Component.text("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━", NamedTextColor.AQUA));
            Compat.send(player, Component.empty());

            WebActionLogger.log("REGISTER_CODE_GENERATED",
                    "Player " + player.getName() + " generated registration code");
            return true;
        }

        String targetName = args[1];
        String requestedRank = args.length >= 3 ? args[2] : "MODERATOR";
        String rank = requestedRank.toUpperCase(Locale.ROOT);
        String code;
        String setupUrl;

        if ("ADMIN".equals(rank)) {
            code = regManager.generateCode("UNBOUND", targetName, "ADMIN", List.of());
        } else {
            code = regManager.generateCode("UNBOUND", targetName, rank, List.of());
        }
        setupUrl = SetupNotifier.buildSetupUrl(plugin, player, code);

        Player onlineTarget = Bukkit.getPlayerExact(targetName);
        if (onlineTarget != null) {
            Compat.send(onlineTarget, Component.empty());
            Compat.send(onlineTarget, Component.text("[Dash] ", NamedTextColor.AQUA)
                    .append(Component.text("Du wurdest von " + player.getName()
                            + " in das Dash-Panel eingeladen! Dein Rang: " + rank
                            + ". Klicke hier, um dich zu registrieren.", NamedTextColor.YELLOW)
                            .decorate(TextDecoration.BOLD)
                            .clickEvent(ClickEvent.openUrl(setupUrl))));
            Compat.send(onlineTarget, Component.text("Setup URL: ", NamedTextColor.GRAY).append(link(setupUrl)));
            Compat.send(onlineTarget, Component.text("Code expires in 5 minutes.", NamedTextColor.RED));
        }

        OfflinePlayer offlineTarget = Bukkit.getOfflinePlayer(targetName);
        Compat.send(player, Component.text("Invite generated for " + targetName + " (" + rank + ").",
                NamedTextColor.GREEN));
        Compat.send(player, Component.text("Code: " + code, NamedTextColor.AQUA));
        Compat.send(player, Component.text("Setup URL: ", NamedTextColor.AQUA).append(link(setupUrl)));
        if (onlineTarget == null && offlineTarget.getName() == null) {
            Compat.send(player, Component.text("Target player not seen before; invite remains code-based.",
                    NamedTextColor.YELLOW));
        }

        WebActionLogger.log("REGISTER_CODE_GENERATED",
                "Player " + player.getName() + " generated invite for " + targetName + " role=" + rank);

        return true;
    }

    private static final java.util.Map<java.util.UUID, Long> REPORT_COOLDOWN = new java.util.concurrent.ConcurrentHashMap<>();

    /** Tells the player something about the report page in their own language, in the red of an error. */
    private static void say(Player player, Tr tr, String english, Object... args) {
        PaperChat.send(player, List.of(new Ui(tr).note(Ui.Level.ERROR, tr.t(english, args))));
    }

    private boolean openPlayerReportPage(Player player, String[] args) {
        Tr tr = Tr.of(PaperCmdPlatform.actorOf(player).locale());
        if (!FeatureFlags.enabled("tickets")) {
            say(player, tr, "Tickets are currently disabled.");
            return true;
        }
        // Anyone can run this command, so it is rate limited per player (every link is an open credential).
        long now = System.currentTimeMillis();
        Long lastReport = REPORT_COOLDOWN.get(player.getUniqueId());
        // Configurable on the "Cooldowns & limits" settings tab (0 = no cooldown).
        long cooldownMillis = dash.community.Cooldowns.windowMillis(dash.community.Cooldowns.INGAME_REPORT);
        if (lastReport != null && now - lastReport < cooldownMillis) {
            long wait = (cooldownMillis - (now - lastReport) + 999L) / 1000L;
            say(player, tr, "Please wait {0} seconds before opening another report page.", wait);
            return true;
        }
        boolean report = args[0].equalsIgnoreCase("report");
        String target = report && args.length >= 2 ? args[1].trim() : "";
        if (!target.isEmpty() && !dash.security.InputRules.isPlayerName(target)) {
            target = "";
        }
        // The report is filed as this player (name and UUID are kept in the link); only an operator may change the name on the page.
        boolean operator = player.isOp();
        PublicReportLinks.CreatedLink link = PublicReportLinks.createIngame(plugin.getDataFolder().toPath(),
                player.getName(), player.getUniqueId().toString(), operator, 30, target, report ? "player" : "other");
        if (!link.success()) {
            if (link.reason() == null || link.reason().isBlank()) {
                say(player, tr, "The secure report page could not be created.");
            } else {
                say(player, tr, link.reason());
            }
            return true;
        }
        REPORT_COOLDOWN.put(player.getUniqueId(), now);
        String reportUrl = SetupNotifier.buildReportUrl(plugin, player, link.token());
        if (reportUrl.isBlank()) {
            say(player, tr, "Set Public Report URL to this PaperDash HTTPS domain in Plugin Settings first.");
            return true;
        }
        Ui ui = new Ui(tr);
        List<Line> lines = new ArrayList<>();
        lines.add(Line.empty());
        lines.add(Line.empty().text("\u258C ", Palette.ACCENT).add(ui.link(tr.t("Open secure report form"), Ui.Role.PRIMARY, reportUrl,
                tr.t("Secure report form"), tr.t("Opens a private page in your browser. The link works once."))));
        lines.add(Line.empty().text("  ", -1).interactive(reportUrl, Palette.MUTED, false, true, null, new Line.Click(Line.ClickKind.OPEN_URL, reportUrl)));
        Line as = Line.empty().text("  " + tr.t("Reporting as") + " ", Palette.MUTED).bold(player.getName(), Palette.TEXT);
        if (operator) {
            as.text("  " + tr.t("Operator: you can change the name on the page."), Palette.WARN);
        }
        lines.add(as);
        lines.add(Line.empty().text("  " + tr.t("This private one-time link expires in 30 minutes."), Palette.WARN));
        PaperChat.send(player, lines);
        WebActionLogger.log("PUBLIC_REPORT_LINK_PLAYER", "reporter=" + player.getName()
                + (target.isBlank() ? "" : " target=" + target));
        return true;
    }

    // ------------------------------------------------------------------ help, completion and links

    /** One entry of the legacy part of {@code /dash help}: what to type, what it does, and who may see it. */
    private record HelpEntry(String usage, String suggest, String description, java.util.function.Predicate<Actor> visible) {
    }

    private static boolean opOrConsole(Actor a) {
        return a.console() || a.op();
    }

    private static final List<HelpEntry> HELP = List.of(
            new HelpEntry("/dash ticket", "/dash ticket", "Open a private support ticket form", Actor::isPlayer),
            new HelpEntry("/dash report [player]", "/dash report ", "Report a player to the staff", Actor::isPlayer),
            new HelpEntry("/dash ui", "/dash ui", "In-game admin menu", a -> a.isPlayer() && a.op()),
            new HelpEntry("/dash register [user] [rank]", "/dash register", "Panel login code or invite", a -> a.isPlayer() && a.op()),
            new HelpEntry("/dash site", "/dash site", "Addresses of the public website", DashCommand::opOrConsole),
            new HelpEntry("/dash updates", "/dash updates", "Plugin updates (list, check, test)", DashCommand::opOrConsole),
            new HelpEntry("/dash restart", "/dash restart ", "Restart countdown and schedule", DashCommand::opOrConsole),
            new HelpEntry("/dash maintenance", "/dash maintenance ", "Maintenance mode on or off", DashCommand::opOrConsole),
            new HelpEntry("/dash offsite", "/dash offsite ", "Offsite backups", DashCommand::opOrConsole),
            new HelpEntry("/dash api", "/dash api ", "API keys", DashCommand::opOrConsole),
            new HelpEntry("/dash 2fa", "/dash 2fa ", "Two-step verification recovery", DashCommand::opOrConsole),
            new HelpEntry("/dash update", "/dash update", "Update Dash itself", DashCommand::opOrConsole),
            new HelpEntry("/dash allowlist", "/dash allowlist ", "Panel IP allow-list emergency switch", Actor::console));

    /** True when the engine's own updates list answers this sender (a player whose panel account may read updates). */
    private boolean engineHandlesUpdates(CommandSender sender) {
        return engineHandlesUpdates(actorOf(sender));
    }

    /** The entries that stay in this class, for {@code /dash help}: every entry puts its command into the chat box when clicked. */
    private List<Line> legacyHelp(Ctx c) {
        List<Line> out = new ArrayList<>();
        for (HelpEntry e : HELP) {
            if (!e.visible().test(c.actor)) {
                continue;
            }
            if (e.usage().equals("/dash updates") && engineHandlesUpdates(c.actor)) {
                continue;
            }
            Line hover = Ui.hover(e.usage(), c.t(e.description()), c.t("Click to type {0}", e.suggest().trim() + "..."));
            Line l = Line.empty().text("  ", -1);
            l.interactive(e.usage(), Palette.ACCENT_SOFT, false, false, hover, new Line.Click(Line.ClickKind.SUGGEST, e.suggest()));
            out.add(l.text("  " + c.t(e.description()), Palette.MUTED));
        }
        return out;
    }

    private boolean engineHandlesUpdates(Actor actor) {
        if (actor.console()) {
            return false;
        }
        dash.cmd.Sub updates = engine.find("updates");
        return updates != null && updates.visible(engine.context(actor, platform));
    }

    /** Names for the first word: the engine's, plus the legacy commands this sender may use. */
    private List<String> legacyWords(Actor actor) {
        List<String> out = new ArrayList<>();
        for (HelpEntry e : HELP) {
            if (e.visible().test(actor)) {
                String[] parts = e.usage().split(" ");
                out.add(parts[1]);
            }
        }
        return out;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        Actor actor = actorOf(sender);
        String first = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2 && first.equals("report") && sender instanceof Player) {
            List<String> names = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                names.add(p.getName());
            }
            return DashCmd.filter(names, args[1]);
        }
        if (args.length == 3 && first.equals("register") && actor.op()) {
            return DashCmd.filter(List.of("MODERATOR", "ADMIN"), args[2]);
        }
        if (args.length <= 1) {
            return engine.complete(actor, args, platform, legacyWords(actor));
        }
        return engine.complete(actor, args, platform, List.of());
    }

    private static final java.util.regex.Pattern URL = java.util.regex.Pattern.compile("https?://[^\\s<>\"]+");

    /** A clickable address (opens in the browser). */
    static Component link(String url) {
        return Component.text(url, NamedTextColor.AQUA).decorate(TextDecoration.UNDERLINED).clickEvent(ClickEvent.openUrl(url));
    }

    /** A plain console line with every http(s) address in it made clickable. */
    static Component linkify(String line) {
        String text = line == null ? "" : line;
        java.util.regex.Matcher m = URL.matcher(text);
        Component out = Component.empty();
        int at = 0;
        while (m.find()) {
            String url = m.group();
            while (!url.isEmpty() && ".,;:)".indexOf(url.charAt(url.length() - 1)) >= 0) {
                url = url.substring(0, url.length() - 1);
            }
            out = out.append(Component.text(text.substring(at, m.start()))).append(link(url));
            at = m.start() + url.length();
        }
        return out.append(Component.text(text.substring(at)));
    }

    /** {@code /dash offsite status | upload-now | test}: console and operators. */
    private boolean handleOffsite(CommandSender sender, String[] args) {
        if (!(sender instanceof ConsoleCommandSender) && !sender.isOp()) {
            Compat.send(sender, Component.text("Only OPs can manage offsite backups.", NamedTextColor.RED));
            return true;
        }
        dash.offsite.OffsiteService service = dash.offsite.OffsiteService.Holder.current();
        if (service == null) {
            sender.sendMessage("Offsite backups are not running (the web panel is off).");
            return true;
        }
        String actor = "console:" + sender.getName();
        String action = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        switch (action) {
            case "status" -> service.statusLines().forEach(sender::sendMessage);
            case "upload-now" -> sender.sendMessage(service.uploadNow(actor).message());
            case "test" -> sender.sendMessage(service.testNow(actor).message());
            default -> sender.sendMessage("Usage: /dash offsite status | upload-now | test");
        }
        return true;
    }

    /** {@code /dash allowlist off | status}: console only; switching off keeps the list and is audited. */
    private boolean handleAllowList(CommandSender sender, String[] args) {
        if (!(sender instanceof ConsoleCommandSender)) {
            Compat.send(sender, Component.text("Only the server console can use /dash allowlist.", NamedTextColor.RED));
            return true;
        }
        dash.access.PanelAccess access = dash.access.PanelAccess.Holder.current();
        String action = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        switch (action) {
            case "status" -> sender.sendMessage("Panel " + access.describe()
                    + (dash.access.PanelAccess.Holder.installed() ? "" : " (the panel is not running)") + ". The console is never affected.");
            case "off" -> {
                try {
                    boolean changed;
                    if (dash.access.PanelAccess.Holder.installed()) {
                        changed = access.disable();
                    } else {
                        changed = plugin.getConfig().getBoolean("features.ip-allowlist.enabled", false);
                        plugin.getConfig().set("features.ip-allowlist.enabled", false);
                        plugin.saveConfig();
                    }
                    WebActionLogger.log("IP_ALLOWLIST_DISABLED_CONSOLE", "was_enabled=" + changed + " by=console:" + sender.getName(), "console", null);
                    sender.sendMessage(changed ? "The panel IP allow-list is now OFF (the list is kept). Everybody can reach the login page again."
                            : "The panel IP allow-list was already off.");
                } catch (Exception ex) {
                    Compat.send(sender, Component.text("Failed: " + ex.getMessage(), NamedTextColor.RED));
                }
            }
            default -> sender.sendMessage("Usage: /dash allowlist off | status");
        }
        return true;
    }

    /** {@code /dash restart [schedule ...|cancel|now [seconds]]} (console and operators). */
    private boolean handleRestart(CommandSender sender, String[] args) {
        if (!(sender instanceof ConsoleCommandSender) && !sender.isOp()) {
            Compat.send(sender, Component.text("Only OPs can manage restarts.", NamedTextColor.RED));
            return true;
        }
        String actor = sender instanceof ConsoleCommandSender ? "console" : sender.getName();
        String[] rest = args.length > 1 ? java.util.Arrays.copyOfRange(args, 1, args.length) : new String[0];
        for (String line : dash.restart.RestartConsole.run(dash.restart.RestartEngine.Holder.current(), actor, rest)) {
            sender.sendMessage(line);
        }
        return true;
    }

    /** {@code /dash maintenance on [minutes]|off|status} (console and operators). */
    private boolean handleMaintenance(CommandSender sender, String[] args) {
        if (!(sender instanceof ConsoleCommandSender) && !sender.isOp()) {
            Compat.send(sender, Component.text("Only OPs can manage maintenance mode.", NamedTextColor.RED));
            return true;
        }
        String actor = sender instanceof ConsoleCommandSender ? "console" : sender.getName();
        String[] rest = args.length > 1 ? java.util.Arrays.copyOfRange(args, 1, args.length) : new String[0];
        for (String line : dash.maintenance.MaintenanceConsole.run(dash.maintenance.MaintenanceEngine.Holder.current(), actor, rest)) {
            sender.sendMessage(line);
        }
        return true;
    }

    /** {@code /dash 2fa status | reset <user> | reset-all | policy off} (console and operators). */
    private boolean handleTwoFactor(CommandSender sender, String[] args) {
        if (!(sender instanceof ConsoleCommandSender) && !sender.isOp()) {
            Compat.send(sender, Component.text("Only OPs can manage two-step verification.", NamedTextColor.RED));
            return true;
        }
        dash.mfa.TwoFactorService service = dash.mfa.TwoFactorService.forDir(plugin.getDataFolder().toPath());
        String actor = sender.getName();
        String action = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        try {
            switch (action) {
                case "status" -> sender.sendMessage("2FA store " + (service.usable() ? "ok" : "UNREADABLE (" + service.loadProblem() + ")")
                        + ", policy " + service.policy().mode() + ", " + service.usersWithMethod().size() + " account(s) with a second factor.");
                case "reset" -> {
                    if (args.length < 3) {
                        sender.sendMessage("Usage: /dash 2fa reset <user>");
                    } else {
                        sender.sendMessage(service.adminReset(args[2], "console:" + actor, null)
                                ? "Removed the second factors of " + args[2] + "." : "That user has no second factor.");
                    }
                }
                case "reset-all" -> {
                    String moved = service.resetAll("console:" + actor);
                    sender.sendMessage("The 2FA store was reset" + (moved == null ? "." : " (old file kept as " + moved + ")."));
                }
                case "policy" -> {
                    if (args.length > 2 && args[2].equalsIgnoreCase("off")) {
                        service.setPolicy(dash.mfa.TwoFactorPolicy.OFF, "console:" + actor, null);
                        sender.sendMessage("The two-step verification requirement is switched off.");
                    } else {
                        sender.sendMessage("Usage: /dash 2fa policy off");
                    }
                }
                default -> sender.sendMessage("Usage: /dash 2fa status | reset <user> | reset-all | policy off");
            }
        } catch (java.io.IOException | RuntimeException ex) {
            Compat.send(sender, Component.text("Failed: " + ex.getMessage(), NamedTextColor.RED));
        }
        return true;
    }

    /**
     * {@code /dash api create|list|revoke} -- administration for the read-only
     * HTTP API. Restricted to operators and the console; every action is
     * written to the audit log, and a new token is never echoed here (see
     * {@link dash.api.ApiKeyCommands}).
     */
    private boolean handleApi(CommandSender sender, String[] args) {
        if (!(sender instanceof ConsoleCommandSender) && !sender.isOp()) {
            Compat.send(sender, Component.text("Only OPs can manage API keys.", NamedTextColor.RED));
            return true;
        }
        String actor = sender.getName();
        java.nio.file.Path dataFolder = plugin.getDataFolder().toPath();
        dash.api.ApiKeyStore store = Dash.getApiKeyStore();

        String action = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        List<String> output;
        switch (action) {
            case "create" -> {
                if (args.length < 3) {
                    output = dash.api.ApiKeyCommands.usage();
                    break;
                }
                String scopes = args.length > 3 ? args[3] : "*";
                int days = 0;
                if (args.length > 4) {
                    try {
                        days = Integer.parseInt(args[4]);
                    } catch (NumberFormatException ignored) {
                        days = 0;
                    }
                }
                output = dash.api.ApiKeyCommands.create(store, dataFolder, args[2], scopes, days);
                WebActionLogger.log("api.key.create", "label=" + args[2] + " scopes=" + scopes
                        + " days=" + days + " by=" + actor);
            }
            case "list" -> output = dash.api.ApiKeyCommands.list(store);
            case "revoke" -> {
                if (args.length < 3) {
                    output = dash.api.ApiKeyCommands.usage();
                    break;
                }
                output = dash.api.ApiKeyCommands.revoke(store, args[2]);
                WebActionLogger.log("api.key.revoke", "id=" + args[2] + " by=" + actor);
            }
            default -> output = dash.api.ApiKeyCommands.usage();
        }
        for (String line : output) {
            sender.sendMessage(line);
        }
        return true;
    }

    private boolean handleUpdate(CommandSender sender) {
        boolean isConsole = sender instanceof ConsoleCommandSender;
        if (!isConsole && (!(sender instanceof Player player) || !player.isOp())) {
            Compat.send(sender, Component.text("Only OPs or console can use /dash update.", NamedTextColor.RED));
            return true;
        }

        GithubUpdater updater = Dash.getGithubUpdater();
        if (updater == null || !updater.isEnabled()) {
            Compat.send(sender, Component.text("Updater is currently unavailable. Check console logs for details.",
                    NamedTextColor.RED));
            return true;
        }

        Compat.send(sender, Component.text("Downloading Dash update...", NamedTextColor.YELLOW));
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean ok = updater.downloadUpdate();
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (ok) {
                    Compat.send(sender, Component.text(
                            "Update downloaded! Dash will be updated on the next server restart.",
                            NamedTextColor.GREEN));
                } else {
                    Compat.send(sender, Component.text(
                            "Update download failed. Check console logs for updater errors.",
                            NamedTextColor.RED));
                }
            });
        });
        return true;
    }
}
