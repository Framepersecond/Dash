package dash.guide;

import dash.guide.GuideModel.Cause;
import dash.guide.GuideModel.Check;
import dash.guide.GuideModel.Goal;
import dash.guide.GuideModel.Preview;
import dash.guide.GuideModel.State;
import dash.guide.GuideModel.Step;
import dash.web.Words;

import java.util.ArrayList;
import java.util.List;

/**
 * Every goal of the setup guide. Each statement is taken from the code: the pages and their field names, the permissions, the
 * configuration keys with their defaults and what is switched off until somebody switches it on. Where a step happens outside the
 * panel (Discord, the reverse proxy, NeoDash) it has no link and no automatic check mark. Platform free; {@link Words#pick} words
 * the plugin/mod differences.
 */
public final class GuideCatalog {
    /** Where the written docs live once they are published. */
    public static final String DOCS = "https://github.com/Framepersecond/Dash/blob/main/docs/";

    private static final Check ALWAYS_INFO = c -> State.INFO;

    private GuideCatalog() {
    }

    private static Check feature(String id) {
        return c -> c.featureOn(id) ? State.DONE : State.OPEN;
    }

    private static Check set(String key) {
        return c -> c.isSet(key) ? State.DONE : State.OPEN;
    }

    private static Step step(String id, String title, String detail, String href, String linkLabel, String permission, boolean mainAdmin,
            boolean optional, Check check) {
        return new Step(id, title, detail, href, linkLabel, permission, mainAdmin, optional, check);
    }

    private static Step info(String id, String title, String detail) {
        return step(id, title, detail, "", "", null, false, false, ALWAYS_INFO);
    }

    private static String settingsPage() {
        return Words.pick("Plugin Settings", "Mod Settings");
    }

    // ------------------------------------------------------------------ steps several goals share

    /** The public website on its own port: recommended, never required (the pages also work on the panel port). */
    private static Step publicSite() {
        return step("site", "Give your public pages their own door",
                "Switch on \"Serve the public pages on their own port\" on the tab \"Public website\". Without it the public pages are served by the panel "
                        + "port, the same door your staff use. With it they get port 8081 (you can change it) and the panel stays hidden from visitors. "
                        + "Admins can change this.",
                "/community-status?hl=site_enabled", "Open the public website settings", "dash.web.status.read", true, true,
                c -> c.siteOn() ? State.DONE : State.OPEN);
    }

    /** The address players use: learned from the main admin's browser or typed. */
    private static Step publicAddress() {
        return step("address", "Tell Dash the address players use",
                "Links in kick messages, tickets and status mails need your public address, for example https://paper.example.de. Dash learns it by itself "
                        + "when an admin opens the panel through that address. You can also type it on the tab \"Public address\" and press \"Test address\".",
                "/plugin-settings?hl=address#feature-community-status-address", "Open the public address settings", "dash.web.pluginsettings.read", false, false,
                c -> c.addressKnown() ? State.DONE : State.OPEN);
    }

    private static Cause hiddenBehindNothing() {
        return new Cause("The page shows \"not found\"",
                "The feature is switched off, or the visitor uses the wrong port. Open the page of the feature in the panel and check that the first switch is on. "
                        + "If the public website has its own port, the link has to use that port (8081 unless you changed it).");
    }

    private static Cause onlyLocal() {
        return new Cause("It works for you but not for your players",
                "The public website listens on 127.0.0.1 by default, which only this machine can reach. Put a reverse proxy in front of it "
                        + "(see \"Make the panel reachable from outside\"), or set the bind address to 0.0.0.0 on the Public website tab and open the port in your firewall.");
    }

    private static Cause wrongHost() {
        return new Cause("Links point to localhost or an internal address",
                "Dash has not learned your public address yet. Open the panel once through the address your players use, or type it on the tab \"Public address\".");
    }

    // ------------------------------------------------------------------ the goals

    public static List<Goal> all() {
        List<Goal> goals = new ArrayList<>();
        goals.add(whitelist());
        goals.add(status());
        goals.add(appeals());
        goals.add(tickets());
        goals.add(chat());
        goals.add(security());
        goals.add(network());
        goals.add(backups());
        goals.add(team());
        goals.add(discord());
        goals.add(restarts());
        goals.add(neodash());
        goals.add(mcp());
        return List.copyOf(goals);
    }

    public static Goal byId(String id) {
        for (Goal g : all()) {
            if (g.id().equals(id)) {
                return g;
            }
        }
        return null;
    }

    private static Goal whitelist() {
        return new Goal("whitelist", "how_to_reg", 3, "Players", false, "Let players apply for the whitelist",
                "Players fill in a form on your website, you approve them with one click and they can join.",
                "Good for a server that only lets known players in: nobody has to message you on Discord to be added. The form has protection against spam, "
                        + "staff see every application in the panel, and an approved player gets a private status link.",
                List.of(
                        step("whitelist-on", "Switch the server whitelist on",
                                "Applications only matter when the server whitelist is on. Use the switch \"Toggle whitelist\" on the page Minecraft Settings, or run /whitelist on in the console.",
                                "/settings?hl=Toggle%20whitelist", "Open Minecraft Settings", "dash.web.whitelist.manage", false, false,
                                c -> c.facts().whitelistEnforced() == null ? State.INFO : (c.facts().whitelistEnforced() ? State.DONE : State.OPEN)),
                        publicSite(),
                        publicAddress(),
                        step("apply-on", "Accept applications on the public page",
                                "On the page Whitelist applications open the tab \"Settings\" and switch on \"Accept applications on the public page\". Admins can do this. "
                                        + "Until then the page answers \"not found\".",
                                "/whitelist-applications?hl=enabled", "Open Whitelist applications", "dash.web.applications.read", true, false, feature("whitelist-apply")),
                        step("apply-hint", "Tell unknown players where to apply",
                                "With \"join_hint\" on (it is on unless you switched it off), a player who is not whitelisted is told in the kick message where to apply.",
                                "/whitelist-applications?hl=join_hint", "Open the join hint switch", "dash.web.applications.read", true, true,
                                c -> c.bool("features.whitelist-apply.join-hint", true) ? State.DONE : State.OPEN)),
                List.of(new Preview("The application form", "whitelist-apply", "/apply")),
                List.of(hiddenBehindNothing(), onlyLocal(), wrongHost(),
                        new Cause("Approved players still cannot join",
                                "The server whitelist is off, or the player typed another name. Approving adds the name to the server whitelist; check it with /whitelist list in the console.")),
                List.of("/whitelist-applications"), "whitelist-applications.md");
    }

    private static Goal status() {
        return new Goal("status", "monitor_heart", 5, "Players", false, "Show a status page",
                "A public page that tells players whether the server is up, with uptime and announcements.",
                "Good for fewer \"is the server down?\" questions: the page shows the real state, the uptime over 24 hours, 7 and 30 days, "
                        + "incidents and planned maintenance. Every widget is opt-in, and there is a JSON feed and an embeddable badge.",
                List.of(
                        publicSite(),
                        publicAddress(),
                        step("status-on", "Switch the status page on",
                                "On the page Status page open the tab \"Page and widgets\" and switch on the page. Admins can do this.",
                                "/community-status?hl=enabled", "Open the status page settings", "dash.web.status.read", true, false, feature("community-status")),
                        step("status-widgets", "Choose what visitors see",
                                "Each widget (players online, TPS, uptime, incidents, maintenance, the badge) has its own switch. Nothing is shown that you did not switch on.",
                                "/community-status?hl=w_uptime", "Open the widgets", "dash.web.status.read", true, true, ALWAYS_INFO),
                        step("status-incident", "Announce a problem or planned maintenance",
                                "Staff with the right to write incidents add them on the tab \"Overview\". Visitors see them at the top of the page.",
                                "/community-status", "Open the status overview", "dash.web.status.write", false, true, ALWAYS_INFO)),
                List.of(new Preview("The status page", "community-status", "/status")),
                List.of(hiddenBehindNothing(), onlyLocal(), wrongHost(),
                        new Cause("The page says the server is offline although it runs",
                                "The page is built from the live server state. If the panel was restarted a moment ago the numbers fill in after a minute; check the uptime tile on the Status overview tab.")),
                List.of("/community-status"), "status-page.md");
    }

    private static Goal appeals() {
        return new Goal("appeals", "gavel", 1, "Players", false, "Let banned players appeal",
                "Banned players tell their side on a form and you decide: unban or reject.",
                "Good for fair bans without private messages. A player can only appeal a ban that exists; the form never reveals anything about other names. "
                        + "You see the ban details next to the appeal, an accepted appeal removes the ban, and a rejection can start a cooldown.",
                List.of(
                        publicSite(),
                        publicAddress(),
                        step("appeals-on", "Accept appeals on the public page",
                                "On the page Ban appeals open the tab \"Settings\" and switch on \"Accept appeals on the public page\". Admins can do this.",
                                "/ban-appeals?hl=enabled", "Open Ban appeals", "dash.web.appeals.read", true, false, feature("ban-appeals")),
                        step("appeals-hint", "Tell banned players where to appeal",
                                "With \"join_hint\" on (the default) a banned player is told in the kick message where to appeal.",
                                "/ban-appeals?hl=join_hint", "Open the join hint switch", "dash.web.appeals.read", true, true,
                                c -> c.bool("features.ban-appeals.join-hint", true) ? State.DONE : State.OPEN),
                        step("appeals-ticket", "Get every appeal as a ticket",
                                "With \"ticket\" on (the default) each appeal also becomes a ticket on the Tickets page, so appeals are handled where the rest of your support is.",
                                "/ban-appeals?hl=ticket", "Open the ticket switch", "dash.web.appeals.read", true, true,
                                c -> c.bool("features.ban-appeals.ticket", true) ? State.DONE : State.OPEN)),
                List.of(new Preview("The appeal form", "ban-appeals", "/appeal")),
                List.of(hiddenBehindNothing(), onlyLocal(), wrongHost(),
                        new Cause("The form says the player is not banned",
                                "The form checks the real ban list. Check the name with /banlist players in the console. An IP ban is found through the IP the player used last.")),
                List.of("/ban-appeals"), "ban-appeals.md");
    }

    private static Goal tickets() {
        return new Goal("tickets", "support_agent", 2, "Players", false, "Get tickets from players",
                "Players send questions, bug reports and player reports to you, and you answer them in the panel.",
                "Good for one place for every request. A visitor picks a category, gets a private status link and sees your answer there; "
                        + "a player in game can also type /dash ticket or /dash report. Staff answer from the page Tickets and choose the new status with the reply.",
                List.of(
                        publicSite(),
                        publicAddress(),
                        step("tickets-on", "Accept tickets on the public page",
                                "On the page Public tickets switch on \"enabled\" and save. Admins can do this. The player report form of the same page opens together with it.",
                                "/public-support?hl=enabled", "Open Public tickets", "dash.web.players.moderate", true, false, feature("public-support")),
                        step("tickets-notify", "Get told about new tickets",
                                "With \"notify\" on (the default) staff get a notification for each new ticket. You can also add a Discord message, see \"Get a message in Discord\".",
                                "/public-support?hl=notify", "Open the notify switch", "dash.web.players.moderate", true, true,
                                c -> c.bool("features.public-support.notify", true) ? State.DONE : State.OPEN),
                        step("tickets-answer", "Answer your first ticket",
                                "Open the page Tickets, pick a ticket, write the answer and choose the status in the same step, for example \"Waiting for the player\". Players can only answer while the status allows it.",
                                "/staff", "Open Tickets", "dash.web.players.moderate", false, true, ALWAYS_INFO)),
                List.of(new Preview("The ticket form", "public-support", "/support"), new Preview("The player report form", "public-support-report", "/report")),
                List.of(hiddenBehindNothing(), onlyLocal(), wrongHost(),
                        new Cause("A player says they never saw your answer",
                                "Players see answers on their private status link only. Ask them to open the link they got after sending, or type /dash tickets in game, which lists their own tickets.")),
                List.of("/public-support", "/staff"), "tickets.md");
    }

    private static Goal chat() {
        return new Goal("chat", "forum", 4, "Players", false, "Filter the chat",
                "Dash can hide, replace or block bad words and mute repeat offenders.",
                "Good against swearing, scams and spam without watching the chat all day. Ready-made word lists exist for several languages and age levels "
                        + "(modelled on USK and PEGI, not an official rating). Tricks like leetspeak and spacing are seen through, and your own rules always stay yours.",
                List.of(
                        step("chat-on", "Switch chat moderation on",
                                "Open Chat moderation and use the switch at the top. Admins can switch it on or off.",
                                "/chat-moderation", "Open Chat moderation", "dash.web.chatmod.read", true, false, feature("chat-moderation")),
                        step("chat-presets", "Pick languages and who plays",
                                "On the tab \"Presets\" choose the chat languages, the age level and how strict the filter is, then save. Your own rules are not touched.",
                                "/chat-moderation?v=presets", "Open the presets", "dash.web.chatmod.write", false, false,
                                c -> c.isSet("features.chat-moderation.preset.languages") ? State.DONE : State.OPEN),
                        step("chat-test", "Try a sentence before players do",
                                "The tab \"Rules\" has a test box. Type a sentence and see what Dash would do with it, without sending anything to the chat.",
                                "/chat-moderation?v=rules", "Open the rules", "dash.web.chatmod.write", false, true, ALWAYS_INFO),
                        step("chat-mutes", "Know who was muted",
                                "The tab \"Mutes\" lists the muted players and lets you unmute; \"Latest offences\" shows what was caught.",
                                "/chat-moderation?v=mutes", "Open the mutes", "dash.web.chatmod.read", false, true, ALWAYS_INFO)),
                List.of(),
                List.of(new Cause("A bad word is not caught",
                                "Check that the language of the word is ticked on the tab \"Presets\" and that the strictness is not \"Relaxed\". You can add the word as your own rule on the tab \"Rules\"."),
                        new Cause("A harmless word is caught",
                                "Add it to \"Always allow\" on the tab \"Presets\", or lower the strictness. \"Strict\" can also hit words that only contain a bad word."),
                        new Cause("Nothing happens at all",
                                "Chat moderation is switched off until an admin switches it on. The top of the page shows the state.")),
                List.of("/chat-moderation"), "chat-moderation.md");
    }

    private static Goal security() {
        return new Goal("security", "shield_lock", 0, "Team and safety", true, "Protect your account (2FA, passkey)",
                "A second proof at sign-in, so a stolen password alone is not enough.",
                "Good for anyone with access to the console, files or bans. You can use an authenticator app, a passkey (fingerprint, face or security key), "
                        + "or both, and keep one-time recovery codes for the day you lose the phone.",
                List.of(
                        step("2fa-totp", "Add an authenticator app",
                                "On the page Security press \"Set up an authenticator app\", scan the QR code with an app such as Google Authenticator or Aegis and type the six digits it shows.",
                                "/security?hl=css:form%5Baction$%3D%27/totp/start%27%5D", "Open Security", "dash.web.account.security", false, false,
                                c -> c.twoFactor().hasTotp(c.user()) ? State.DONE : State.OPEN),
                        step("2fa-passkey", "Add a passkey",
                                "A passkey signs you in with your device unlock. It needs a secure address (HTTPS or localhost), so set up HTTPS first when the panel is open to the internet.",
                                "/security?hl=pk-btn", "Open Security", "dash.web.account.security", false, true,
                                c -> c.twoFactor().passkeyCount(c.user()) > 0 ? State.DONE : State.OPEN),
                        step("2fa-recovery", "Keep your recovery codes",
                                "After you add a method Dash shows recovery codes once. Store them somewhere safe; each works one time.",
                                "/security?hl=css:form%5Baction$%3D%27/recovery/regenerate%27%5D", "Open Security", "dash.web.account.security", false, false,
                                c -> c.twoFactor().hasAnyMethod(c.user()) && c.twoFactor().recoveryRemaining(c.user()) > 0 ? State.DONE : State.OPEN),
                        step("2fa-policy", "Ask the whole team to do the same",
                                "The main admin can require a second factor for everyone on the same page.",
                                "/security?hl=css:form%5Baction$%3D%27/security/policy%27%5D", "Open the policy", "dash.web.account.security", true, true, ALWAYS_INFO)),
                List.of(),
                List.of(new Cause("The code from the app is refused",
                                "Almost always the clock: the phone and the server need the right time. Set both to automatic time."),
                        new Cause("The passkey button does nothing",
                                "Browsers only allow passkeys on HTTPS or on localhost. Open the panel through your HTTPS address."),
                        new Cause("Locked out",
                                "Use a recovery code. If you have none, the main admin can reset your second factor on the page Security, or in the console.")),
                List.of("/security"), "two-factor.md");
    }

    private static Goal network() {
        return new Goal("network", "public", 6, "Team and safety", true, "Make the panel reachable from outside (port, reverse proxy, HTTPS, public address)",
                "Open the panel and your public pages through a domain, with HTTPS.",
                "Good when you or your players are not on the same network as the server. The usual way is a reverse proxy (nginx, Caddy, Cloudflare) "
                        + "that handles HTTPS and forwards to Dash. Never open the panel port to the whole internet without HTTPS.",
                List.of(
                        step("net-port", "Choose the panel port",
                                "The panel listens on the port \"web_port\" (8080 unless you changed it). Open it only on the proxy machine, not to everybody.",
                                "/plugin-settings?hl=web_port#general", "Open the connection settings", "dash.web.pluginsettings.read", false, true, ALWAYS_INFO),
                        info("net-proxy", "Put a reverse proxy in front",
                                "Point your domain at nginx or Caddy and forward to the panel port. Forward Host and X-Forwarded-Proto so Dash sees the address your browser uses. "
                                        + "Ready-made nginx and Caddy files are in the written docs."),
                        step("net-url", "Tell Dash the browser address of the panel",
                                "Type it as \"Panel URL\" (for example https://panel.example.com). Dash uses it in setup links and for single sign-on.",
                                "/plugin-settings?hl=panel_url#general", "Open the connection settings", "dash.web.pluginsettings.read", false, false, set("panel-url")),
                        step("net-trust", "Trust your proxy for visitor addresses",
                                "Behind a proxy that is not on the same machine, list its address in proxy.trusted-proxies in config.yml, so the panel sees the real address of each visitor "
                                        + "(logins, limits and the IP allow-list depend on it). A proxy on the same machine is trusted already.",
                                "", "", null, false, true, set("proxy.trusted-proxies")),
                        publicAddress(),
                        step("net-allow", "Limit the panel to your own addresses",
                                "The IP allow-list lets only your own addresses sign in. Preview and check it before you save so you do not lock yourself out.",
                                "/ip-allowlist", "Open the IP allow-list", "dash.web.settings.write", true, true, ALWAYS_INFO)),
                List.of(),
                List.of(new Cause("The panel page loads without styles or buttons do nothing",
                                "The proxy does not forward the right headers, or the panel is served below a sub-path. Set base-path in config.yml (for example /admin) and let the proxy strip that prefix."),
                        new Cause("Sign-in loops or says the request is not same-origin",
                                "The proxy must forward Host (or X-Forwarded-Host) and X-Forwarded-Proto, so the address Dash sees is the one in the browser."),
                        new Cause("Logs show the proxy address for every visitor",
                                "Add the proxy to proxy.trusted-proxies in config.yml, or keep the proxy on the same machine.")),
                List.of("/ip-allowlist"), "reverse-proxy.md");
    }

    private static Goal backups() {
        return new Goal("backups", "cloud_upload", 7, "Server", true, "Keep backups, also outside this server",
                "A copy of your world that survives a broken disk or a hacked machine.",
                "Good because a backup on the same disk is lost with that disk. Dash makes local backups itself and can copy them, encrypted with your passphrase, "
                        + "to a folder, an S3 bucket or Google Drive. A restore test shows that a copy really works.",
                List.of(
                        step("backup-local", "Make a first local backup",
                                "On the page Minecraft Settings press \"Backup now\" in the backups card and choose a schedule (for example every 24 hours). Dash keeps the newest copies (10 unless you change it).",
                                "/settings?hl=backup-schedule", "Open Minecraft Settings", "dash.web.backups.read", false, false, c -> c.hasLocalBackup() ? State.DONE : State.OPEN),
                        step("backup-target", "Choose where the copy goes",
                                "The setup guide on the page Offsite backups shows every button for a folder or NAS, S3 storage and Google Drive. S3 storage suits most servers; Google Drive works with every Google account, also gmail.com.",
                                "/offsite?step=where", "Open the setup guide", "dash.web.backups.read", true, false,
                                c -> c.isSet("features.offsite.target") ? State.DONE : State.OPEN),
                        step("backup-pass", "Set and confirm the passphrase",
                                "Copies are encrypted before they leave this machine. Choose a passphrase and write it down: without it nobody can open a copy, not even you.",
                                "/offsite?step=passphrase&hl=passphrase", "Open the passphrase", "dash.web.backups.read", true, false,
                                c -> c.bool("features.offsite.passphrase-confirmed", false) ? State.DONE : State.OPEN),
                        step("backup-on", "Switch offsite backups on",
                                "Test the connection in the setup guide first. The last step switches offsite backups on and sends the newest backup at once.",
                                "/offsite?step=test", "Test the connection", "dash.web.backups.read", true, false, feature("offsite")),
                        step("backup-test", "Prove that a copy can be restored",
                                "Press \"Test now\" in the restore test: Dash downloads a copy, decrypts and checks it. A backup nobody tested is a hope, not a backup.",
                                "/offsite", "Open Offsite backups", "dash.web.backups.read", true, true, ALWAYS_INFO)),
                List.of(),
                List.of(new Cause("\"Check target\" fails",
                                "The setup guide tells you below the result what to do. For a folder: Dash must be allowed to write there. For S3: endpoint, region, bucket and keys must belong together. For Google Drive: connect it again when Google has ended the connection, and check that the app is \"In production\" at Google."),
                        new Cause("No backup is created",
                                "Check the schedule on Minecraft Settings (\"Off\" means only manual) and that the disk has room."),
                        new Cause("A copy cannot be opened",
                                "The passphrase must be exactly the one you confirmed. The page Offsite backups has a small decrypt program to download (Decrypt.java) that opens a copy without the panel.")),
                List.of("/offsite"), "backups.md");
    }

    private static Goal team() {
        return new Goal("team", "group_add", 8, "Team and safety", true, "Give your team access (roles, invites)",
                "Moderators and admins sign in with their own accounts and only see what their role allows.",
                "Good so nobody shares a password: every action is written to the audit log with the name of the person. "
                        + "A moderator can kick and ban; an admin can do everything except what only the main admin may do.",
                List.of(
                        step("team-users", "Create an invite code for a teammate",
                                "On the page Users use the card \"Invite a user\": choose the role and press \"Generate invite code\". Your teammate enters the code on the sign-up page of the panel to create the account. The code works once and is short-lived. Needs the right \"Manage users, ranks and invites\".",
                                "/users", "Open Users", "dash.web.users.manage", false, false, c -> c.accounts() > 1 ? State.DONE : State.OPEN),
                        step("team-roles", "Check what each role may do",
                                "On the page Permissions you see every right, and you can build your own roles. New moderators start with player, console and Guardian rights only.",
                                "/permissions", "Open Permissions", "dash.web.users.manage", false, true, ALWAYS_INFO),
                        step("team-audit", "Look at what your team did",
                                "The page Audit Log lists every action with the account name and the address it came from.",
                                "/audit", "Open the Audit Log", "dash.web.audit.read", false, true, ALWAYS_INFO)),
                List.of(),
                List.of(new Cause("An invite link says it is not valid",
                                "Invites are short-lived and work one time. Create a new one on the page Users."),
                        new Cause("A moderator cannot see a page",
                                "The role lacks the right for it. Open Permissions and tick the right the page needs (the page tells you which one it asks for)."),
                        new Cause("Someone signs in through NeoDash but has too few rights",
                                "NeoDash signs the role of that person. When trust_neodash_roles is true, admins stay admins and everyone else becomes a moderator here.")),
                List.of("/users", "/permissions"), "team-access.md");
    }

    private static Goal discord() {
        return new Goal("discord", "webhook", 9, "Server", false, "Get a message in Discord when something happens",
                "Dash posts into a Discord channel: starts and stops, warnings, sign-in requests, Autopilot actions.",
                "Good for staff who live in Discord. You choose per webhook which events it receives: audit, chat, server_start_stop, console_warnings, sso_requests and autopilot.",
                List.of(
                        info("discord-create", "Create a webhook in Discord",
                                "In Discord open the channel settings, Integrations, Webhooks, create one and copy its URL. It must be an address on discord.com."),
                        step("discord-add", "Add it to Dash",
                                "On the page " + settingsPage() + " open the tab \"Webhooks\", press \"Add webhook\", paste the URL and tick the events. Save the page.",
                                "/plugin-settings?hl=add-webhook-btn#webhooks", "Open the webhook settings", "dash.web.pluginsettings.write", false, false,
                                c -> c.facts().discordWebhooks() < 0 ? State.INFO : (c.facts().discordWebhooks() > 0 ? State.DONE : State.OPEN)),
                        step("discord-setup", "Optional: a message when Dash needs setup",
                                "The key setup-discord-webhook-url in config.yml gets a message when the panel still waits for its first account.",
                                "", "", null, false, true, set("setup-discord-webhook-url"))),
                List.of(),
                List.of(new Cause("The URL is refused",
                                "Only Discord webhook addresses are accepted. Copy the whole URL from Discord, starting with https://discord.com/api/webhooks/."),
                        new Cause("No message arrives",
                                "Check that the events you want are ticked for that webhook and that the webhook still exists in Discord. A deleted webhook stays silent.")),
                List.of(), "discord.md");
    }

    private static Goal restarts() {
        return new Goal("restarts", "restart_alt", 10, "Server", false, "Plan restarts",
                "A restart at fixed times, with a countdown that warns your players.",
                "Good for a clean daily restart. Players are warned at the marks you choose (for example 5 minutes, 1 minute, 10 seconds), and you can wait for a quiet moment, skip the next restart or cancel one.",
                List.of(
                        step("restart-how", "Make sure a restart really restarts",
                                Words.pick("On Paper a restart runs the restart script of spigot.yml (settings.restart-script). Without that script the server only stops. A linked NeoDash counts as a restart path too.",
                                        "On a mod server a restart stops the server and something outside has to start it again: a start script that loops, the automatic restart of your host, "
                                                + "or a linked NeoDash. Dash cannot start the server by itself."),
                                "", "", null, false, false,
                                c -> c.facts().restartMode().isEmpty() ? State.INFO : (c.facts().restartMode().equals("stop-only") ? State.OPEN : State.DONE)),
                        step("restart-add", "Add a schedule",
                                "On the page Restarts add a schedule (daily at a time, on weekdays, or once). Admins can change the schedule.",
                                "/restart-schedule", "Open Restarts", "dash.web.restart.read", true, false, c -> c.restartSchedules() > 0 ? State.DONE : State.OPEN),
                        step("restart-on", "Switch scheduled restarts on",
                                "Schedules do nothing until the main switch is on.",
                                "/restart-schedule", "Open Restarts", "dash.web.restart.read", true, false, c -> c.bool("features.restart-schedule.enabled", false) ? State.DONE : State.OPEN),
                        step("restart-warn", "Choose when players are warned",
                                "The countdown tool shows exactly what players will read. The default marks are in the settings of the same page.",
                                "/restart-schedule?hl=seconds", "Open the countdown tool", "dash.web.restart.read", false, true, ALWAYS_INFO)),
                List.of(),
                List.of(new Cause("The server stops and does not come back",
                                Words.pick("There is no restart script. Set settings.restart-script in spigot.yml to your start script, or let your host or NeoDash start the server again.",
                                        "Nothing starts the server again. Use a start script that loops, let your host restart the server after it stops, or link NeoDash.")),
                        new Cause("The restart did not run at the time",
                                "The main switch is off, the time zone of the schedule is not the one you expect, or the quiet-moment option is waiting for players to leave.")),
                List.of("/restart-schedule"), "restarts.md");
    }

    private static Goal neodash() {
        return new Goal("neodash", "hub", 11, "Server", false, "Manage several servers with NeoDash",
                "One panel for all your servers, with single sign-on into each Dash.",
                "Good when you run more than one server. NeoDash runs on its own (Linux or Docker); you see which servers are up and open the right Dash panel without another password. "
                        + "Dash talks to it through the bridge.",
                List.of(
                        info("neo-install", "Install NeoDash",
                                "NeoDash is a separate program. Follow the installation steps in its own repository: https://github.com/Framepersecond/NeoDash#installation"),
                        step("neo-on", "Keep the bridge switched on",
                                "\"Bridge enabled\" lets a NeoDash master manage this server. It is on by default.",
                                "/plugin-settings?hl=bridge_enabled#bridge", "Open the NeoBridge settings", "dash.web.pluginsettings.read", false, false,
                                c -> c.bool("bridge.enabled", true) ? State.DONE : State.OPEN),
                        step("neo-secret", "Enter the shared secret",
                                "NeoDash signs the role of the person who opens this panel with the bridge secret, so both sides need the same secret. Dash never shows it again after you save it.",
                                "/plugin-settings?hl=bridge_secret#bridge", "Open the NeoBridge settings", "dash.web.pluginsettings.read", false, false, set("bridge.secret")),
                        step("neo-url", "Enter the address of NeoDash",
                                "The \"NeoDash master URL\" is used for the button \"Back to NeoDash\" for people who signed in through NeoDash.",
                                "/plugin-settings?hl=bridge_master_url#bridge", "Open the NeoBridge settings", "dash.web.pluginsettings.read", false, false, set("bridge.master_url"))),
                List.of(),
                List.of(new Cause("Opening the server from NeoDash asks for a password",
                                "The secrets differ on the two sides. Enter the same bridge secret in NeoDash and here."),
                        new Cause("People from NeoDash arrive as moderators",
                                "That is the default: with trust_neodash_roles true in config.yml, admins stay admins and everyone else becomes a moderator.")),
                List.of(), "neodash.md");
    }

    private static Goal mcp() {
        return new Goal("mcp", "smart_toy", 12, "Server", false, "Connect an AI (MCP)",
                "Let the assistant you already use read status, console and players, and act if you allow it.",
                "Good for questions like \"why is the server slow?\" answered from real data. Dash ships no AI of its own: it speaks the open Model Context Protocol. "
                        + "It is off until the main admin switches it on, uses scoped tokens and every call is written to the audit log.",
                List.of(
                        step("mcp-api", "Switch the API on",
                                "Tokens belong to the HTTP API, which is off by default. The main admin switches it on at the top of the page API access.",
                                "/api-access", "Open API access", "dash.web.api.tokens.read", true, false, c -> c.apiOn() ? State.DONE : State.OPEN),
                        step("mcp-on", "Switch MCP on",
                                "On the page AI access the main admin switches MCP on. Until then the address /mcp answers \"not found\".",
                                "/ai-access", "Open AI access", "dash.web.mcp.read", true, false, c -> c.mcpOn() ? State.DONE : State.OPEN),
                        step("mcp-token", "Create a token",
                                "The page AI access has two presets, \"MCP read-only\" and \"MCP operator\". Start with read-only. The token is shown once; nobody can pick more rights than their own.",
                                "/ai-access", "Open AI access", "dash.web.api.tokens.read", false, false, c -> c.apiTokens() > 0 ? State.DONE : State.OPEN),
                        step("mcp-connect", "Paste the connection into your assistant",
                                "The page shows the endpoint and ready-to-copy snippets for common clients. The token itself is never printed there.",
                                "/ai-access", "Open AI access", "dash.web.mcp.read", false, true, ALWAYS_INFO)),
                List.of(),
                List.of(new Cause("The client gets 404 from /mcp",
                                "MCP is switched off. The main admin switches it on at AI access."),
                        new Cause("The client gets 401 or 403",
                                "The token is missing, expired or revoked, or the tool needs a scope the token lacks. Create a new token with the right preset on AI access."),
                        new Cause("A browser based client is blocked",
                                "Add its address to the allowed origins on AI access (main admin).")),
                List.of("/ai-access", "/api-access"), "mcp.md");
    }
}
