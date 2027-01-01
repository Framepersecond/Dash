# Dash Release Notes

## 5.5.0 - 2027-01-01

Back up your server before updating. Replace the old jar with the new one and restart.

### New: three modules

- **Ranks:** ranks with a prefix, colours and rights, for ever, for some days or only in one world. Search for a right, click it, done. Dash explains why a player may do something, and it can take over ranks and players from a LuckPerms export.
- **Teams:** players found a team, invite friends, and get a team chat, a menu and a home. Members cannot hurt each other.
- **Nicknames and Skins:** another name, a random name or another skin. The team still sees who it is. A nickname never shows the real prefix, rank or team tag, and names of known players are refused.

### Better modules

- **Chat Format:** the prefix can come from a permission, from a rank or from the role in Dash, and it can also be shown above the head and in the player list. For a role in Dash, the account must be linked to the Minecraft name.
- **Sidebar:** several boards for worlds and ranks, moving titles, lines that are only there sometimes, and a live preview while you edit.
- **Custom Commands:** a command can now do something in Dash, such as a backup, a restart or the maintenance mode. It only works for players whose own Dash account may do it.
- **Module builder:** cards and blocks for ranks, name tags, nicknames, skins and actions in Dash.

### Experimental: Pumpkin

Dash runs on [Pumpkin](https://github.com/Pumpkin-MC/Pumpkin), the Minecraft server written in Rust, through PatchBukkit. The page "Pumpkin" connects Dash with the server and shows what works.

- **Works:** bans, whitelist, operators, gamerules, difficulty, time, weather, players, chat, maintenance mode, the modules, and stopping with saved worlds.
- **Does not work yet:** creating or removing monsters and dropped items, teleports into another dimension, datapacks, and most console commands of the game.
- **Plugin store on Pumpkin:** find Paper plugins, let Dash check them and install them. Pumpkin translates them when it starts. 4,866 plugins were tried automatically, and 4,045 of them started without errors. The store shows the result for each one. It was a short test, so nothing is guaranteed.
- **If a new plugin keeps the server from starting,** it is set aside at the next start (servers started by NeoDash).
- Tested with Pumpkin 0.2.2 and PatchBukkit 0.2.2, both built from source together. The ready-made files of these versions crashed on start.

### Fixed

- Sign-in: password managers such as Bitwarden fill in the 6-digit code. Recovery codes have their own field.
- Phone: the page can be scrolled while a text field is open.
- Custom Commands: `{args}` was empty in the texts of your own commands.
- Paper: changing several modules at once could cause an error while the list of commands was sent to players.

### Good to know

- While LuckPerms is on the server, it keeps deciding about rights. The ranks of Dash start to count when you take it off.
- A nickname hides the name in the normal game. Players with a changed game client may still find out who it is.

## 5.4.0 - 2026-12-29

Back up your server before updating. Replace the old jar with the new one and restart.

### New: build your own modules more easily

- **Trails** shows a module as cards joined by lines. You follow the trail from the start to the result, a check splits into Yes and No, and a click on a card opens its settings in plain words. It works on a phone too.
- **Blocks** shows the same module as blocks to put together, like in Scratch. Switch between Trails, blocks and the file whenever you want. Nothing gets lost.
- **More in the simple builder:** more starts, conditions and actions, still without anything to learn.
- **24 new events**, for example mining, placing, crafting, fishing, eating, picking up, fighting, reaching a level, day and night, or entering an area.
- **New steps:** place blocks, call monsters, boss bars, loops, waiting for later, your own steps, signals between parts of a module and messages to Discord.
- **Examples** you can open and change: treasure hunt, boss fight, chat quiz, king of the hill, wheel of fortune, protected area, elevator and more.
- **Easy to find:** the builder has its own entry in the sidebar, and **Open Trails** is at the top of the modules page.

As before, only the main admin can build modules, and you can try each one alone before everyone gets it. Modules that use the new steps need 5.4 or newer.

### Fixed

- The sidebar marks only the page you are on. On the page of a module, "All modules" was marked as well.
- "What's new" is easy to read on phones. The texts were squeezed into a narrow column.

## 5.3.0 - 2026-12-29

Back up your server before updating. Replace the old jar with the new one and restart.

### New: modules

23 features are now inside Dash. All of them are off until you switch them on, no restart is needed, and you find them at the end of the sidebar.

- **Team:** vanish, freeze, fly and speed, heal, feed and god, staff chat
- **Travel:** spawn, homes, warps, teleport requests, back and random teleport
- **Players:** kits, daily rewards, private messages, AFK, welcome texts
- **Look:** chat format, sidebar, tab list, server menu
- **Money:** economy and a shop to click on
- **More:** your own commands, sleep vote

What you can do with them:

- **Sets** switch on several modules that belong together with one click.
- **Try it alone first:** a module works only for the players you choose until you switch it on for everyone.
- **You decide who may use each command**, and you can change every text players see.
- **Build your own** in the panel, with clicks instead of code, or as a JSON file. The guide is on the modules page. A module can only do what its page shows, and Dash switches it off when it keeps failing.
- **The same on all servers:** money, daily rewards, kits, vanish and private messages can be shared between servers. This needs NeoDash 3.2.0.
- **Commands another plugin has too:** they stay with that plugin, and players can use `/dash:<command>`. One click gives them to the module, another click gives them back.
- **Vault:** other plugins can use the money of Dash through Vault. If another plugin such as EssentialsX already keeps the money, Dash uses those accounts.

### Fixed

- The chat filter no longer takes the English words "title" and "titles" and the Dutch words "negeer" and "negeren" for insults.
- The title of the browser tab was sometimes translated twice.

## 5.2.4 - 2026-12-28

Back up your server before updating. Replace the old jar with the new one and restart.

### Security

Please update if other people have access to your panel. All of these needed a signed-in account.

- The file manager no longer opens Dash's own folder. Its files with accounts, tokens and the bridge secret could be read with the files right alone.
- Only the main admin can change the connection to NeoDash (bridge secret, address, on/off).
- Addresses inside a NeoDash sign-on link are only saved when NeoDash signed them or when they belong to the NeoDash that is already set.
- `/dash` commands in the web console and in scheduled tasks need the main admin. Switching on a stored command task needs the same rights as typing the command.
- A new account cannot use the name of an existing one in different upper and lower case.
- Unknown addresses no longer show the dashboard to accounts without the right to see it.

If somebody you do not fully trust had the files right, change the bridge secret afterwards on the page **Secret rotation**.

### New

- **Server console:** the main admin chooses which Dash actions appear in the Minecraft console (Plugin settings, Server console). From now on only security, problems, restarts and updates are shown; everything else can be switched on. The audit log and Discord still receive everything.
- **Setup remembers:** the Setup button in the sidebar skips what is already set up. The Setup button on a page such as Ban appeals only sets up that page.

### Fixed

- **Restarts with NeoDash:** a restart from the panel starts the server again when NeoDash runs it. This needs NeoDash 3.1.1, and the server has to be started once from NeoDash after that update.
- The update message no longer comes back after updating. The 5.1.3 jar for Paper still reported version 5.1.2.
- The "What's new" window opens once per version and account, not on every page.
- Switches, sliders, check boxes, chips and numbers in circles line up on every page, on phones too.

## 5.1.3 - 2026-12-27

Back up your server before updating. Replace the old jar with the new one and restart.

### Offsite backups and Google Drive

- Added the required **Branding** step (home page URL, privacy policy URL and matching authorized domain) to the Google Drive setup guide before **Publish app**, plus a note when a project already has a sign-in page.
- Fixed the Google device code box layout so 12-character codes stay cleanly inside the card in narrow and split-screen windows.
- Fixed Offsite page formatting: long headings hyphenate cleanly instead of breaking mid-word, the 4-step protection strip wraps cleanly on narrower cards, and long badges wrap inside Step 2 cards.
- Cleared stale failed restore-test warnings when enabling offsite backups or switching targets, and added automatic page refresh while an upload or restore test is running.
- Fixed German wording on the Offsite hero (`0 hochgeladen`, `Bestanden gerade eben`).

## 5.1.2 - 2026-12-27

Back up your server before updating. Replace the old jar with the new one and restart.

### Dash sets itself up

- New setup assistant: answer a few simple questions and Dash changes the settings itself. It shows the plan first, reports every change and can undo the whole run.
- It leads you through all player pages: the questions and rules of the whitelist application, what the status page shows, how support tickets and ban appeals work, and the name and address of your website. A picture beside the questions shows what players will see.
- Admins can use all of it, not only the main admin. The main admin can reserve it on Status page, Public website.
- It starts by itself after the first registration, opens from the "Setup" button at the top of every page and does not reload the panel. Each part can be set up on its own, as often as you like.

### Sign in with NeoDash as the main admin

- The main admin can link a NeoDash account with their own account on the Security page. Whoever comes in through that NeoDash account is signed in as the main admin; the second account in Dash is deleted. It needs the password and, when set up, the second step, and can be removed at any time.
- Protect that NeoDash account with two-factor login: it then has full control of the server.

### Graphs

- The Graphs page now explains what happened: a short summary, players, lag, restarts, backups and changes on one time line, the quietest hours, and an estimate of how many players the server can take.
- TPS, MSPT, RAM and CPU show the worst moments, not only averages. Gaps in the data stay gaps.

### Offsite backups

- New page and a step-by-step guide for folder, S3 storage and Google Drive. It names every click and checks each step.
- Google Drive now works with a normal Google account, also gmail.com: sign in with a short code and Dash makes its own folder. Service accounts stay available for Google Workspace shared drives.

### Teleport

- The map on the teleport page shows the real ground. A click picks a spot with a safe height. Players on the map are markers and no longer in the way.

### Pages redrawn

- Journal, Learning, Custom rules and Settings on the Intelligence page, and the plugin updates page.
- "What's new" at the top of every page shows the changes of the last releases.

### Fixed

- The address in links for players follows when the player pages move to their own port or back.
- A NeoDash sign-in link with a time slightly in the future could be used twice. Used links are now remembered long enough.

## 5.1.1 - 2026-12-26

- Health, hunger and the Attributes tab stay visible when the ender chest of a player is open.
- Switching from Attributes straight to the ender chest opens the ender chest.

## 5.1.0 - 2026-12-26

Dash 5.1 brings Minecraft 26.4, full Spigot and CraftBukkit support, a guided setup and most of what the community asked for since 5.0.

Back up your server before updating. Replace the old jar with the new one and restart.

### Minecraft 26.4 and 26.4.1

- FabricDash and ForgeDash (NeoForge) have native builds for Minecraft 26.4 and 26.4.1; Dash runs on Paper, Purpur, Spigot and CraftBukkit 26.4.1. Requested in Dash issue #10.
- Paper and NeoForge only offer beta builds for 26.4.x so far.

### Spigot and CraftBukkit

- Dash now works fully on plain Spigot and CraftBukkit. In 5.0 the panel started there, but chat moderation and the feature modules did not.
- `/dash` in the game keeps its colours and clickable buttons on both.

### Guided setup and documentation

- New setup guide: a "Set up" button on every page that has one leads you step by step to the real fields. You can repeat it whenever you want.
- Choose the visible pages (Light, Normal, Full) at any time under Settings, Pages.
- New documentation in the [docs folder](https://github.com/Framepersecond/Dash/tree/main/docs): public pages, reverse proxy, tickets, whitelist applications, appeals, chat moderation, backups, two-factor login and more. Requested in Dash issue #9.

### Requested in Dash issue #8

- Players: edit single inventory slots, items with name, lore, enchantments and components, stacks above 64, attributes, health, hunger and saturation.
- Entities: a list of all entities with filters, a map, a cleanup suggestion and removal by radius or type. Named and otherwise protected entities are kept unless you say so.
- Game rules: every rule the server knows, plus your own switches that run one command for on and one for off.
- Navigation in groups that every user can rearrange, hide or sort into own categories, and colour themes.
- `/dash` is a menu with clickable links.
- Plugins can be installed without the trial run, and the page no longer reloads while a trial runs.
- Fixed: settings such as webhooks were not saved; the player viewer showed Steve instead of the real skin.

### Chat moderation

- Word presets for several languages with age levels and strictness, and better detection of spelling tricks without blocking normal sentences.

### More tools

- Sign-in alerts, a security check, console history, actions for several players at once, scheduled announcements, backup comparison and display options.

### Languages

- The interface texts are now translated in all 14 languages.

### Security and fixes

- Updated bundled libraries with known vulnerabilities, stricter single sign-on between NeoDash and Dash, a login limiter and protection against unsafe archive paths.
- The number in the server log at startup now always matches the installed version.

### Good to know

- FabricDash and ForgeDash cannot run a trial in the Shadow Boot Lab, and a restart needs a start script or host that starts the server again.
- CraftBukkit has no restart script: a restart from the panel stops the server and your start script, host or NeoDash has to start it again.
- Quilt on Minecraft 26.4.x cannot load the needed Fabric API yet.

## 5.0.0 - 2026-10-25

Dash 5.0 is the biggest release so far. It also includes everything from 4.5.1 (the Minecraft 26.3 release that was never published on Modrinth), so you can update straight from 4.5.

Every feature below is in Dash for Paper, FabricDash and ForgeDash. Loader limits on FabricDash and ForgeDash: the update manager cannot run a trial in the Shadow Boot Lab on a mod server (it says so and never reports a pass; installing needs an explicit override); the update swap on Windows with Fabric completes only after the server process ends; a restart needs a launcher script or host that starts the server again; the apply and appeal hints in the join message are Paper only; chat moderation has no bypass permission (operators can be exempt) and Fabric cannot rewrite a message, it refuses it and sends the censored text as a system line.

### Material 3 Expressive interface and 14 languages

- Rebuilt every page on Material 3 Expressive: navigation rail and drawer, phone layout with bottom bar, dark and light themes, shared components and Material tooltips.
- Added a language switcher with 14 languages: English, German, Spanish, French, Italian, Portuguese, Dutch, Polish, Turkish, Russian, Japanese, Korean, Simplified and Traditional Chinese. Each user keeps a personal choice or follows the browser; the sign-in page respects it too.
- Pages that are new in 5.0 show English text in some languages until their translations are complete.
- Stylesheets, scripts and dictionaries are served under content-hashed paths, so a new release is never shown with stale cached assets.
- Sessions survive panel restarts, and the restart watcher recognises the panel as soon as it answers.

### Autopilot

- Explained findings: confidence with the factors behind it, evidence lines, alternatives and what would change the diagnosis.
- Modes Off, Suggest (default), Approve and Auto, with guardrails: daily cap, cooldown, quiet hours, deny list, restarts only when allowed.
- Every action is journaled, verified afterwards and can be undone; the Autopilot card is shown on the dashboard.
- Paper: learning statistics with a suggested confidence threshold (never applied automatically), custom rules ("if this error then notify or propose"), and a pause after you reject a proposal.
- NeoDash: fleet warnings check every server that runs the same plugin when one server has a problem.

### AI access (MCP) replaces the internal Dash AI

- The internal Dash AI and its Gemini integration are removed; stored provider keys are deleted at the first start.
- New MCP server (`POST /mcp`, Streamable HTTP, JSON-RPC 2.0) with read and action tools for status, console, players, Guardian, diagnoses, Autopilot, backups, plugins, files, audit log and tickets. Off by default; only the Main Admin switches it on.
- Scoped API tokens (`dash_pat_...`) with a read and write API under `/api/v1`: a token never does more than its owner may do. Tokens expire, can be rotated and are shown only once.
- Per-tool switches, a kill switch, rate limits, output masking and an audit entry for every call.
- NeoDash offers fleet tools over MCP as well.

### Security

- Two-factor login for every user (authenticator app with locally generated QR code, ten recovery codes, policy for everyone or selected roles) and passkeys.
- Session overview with sign-out of single devices and alerts for new devices.
- IP allow-list with trusted proxies, lock-out preview and the console switch `/dash allowlist off`.
- Signed audit log: hash chain with signed checkpoints, export and verification in the panel or offline.
- Guided secret rotation for the bridge secret (with connection test and automatic rollback), Discord webhooks and API tokens.

### Operations

- Scheduled restarts with countdown, player warnings and an optional quiet window.
- One-click maintenance mode with whitelist, server-list message, polite kick and automatic end.
- Lag detective: evidence, spark profile when available, ranked suspects, no automatic changes.
- Update manager: trial run in the Shadow Boot Lab, rollout only after a pass, automatic rollback on errors, 30 days of manual rollback.
- Encrypted offsite backups (S3-compatible, Google Drive, local or NAS folder) with a standalone decrypt tool and an automatic restore test.

### Community

- Your own public website. Switch on the public site and the status page, whitelist applications, ban appeals, support tickets and player reports are served on a separate port that exposes nothing else: login, panel, API and staff pages answer 404 there. Point your domain at it with nginx, Caddy or Cloudflare, for example https://paper.example.de/whitelist. The main admin edits every path, the site title and the public base URL in the panel and changes apply immediately. A dashboard card and copy/open buttons on the staff pages show where the site lives, and `/dash site` prints the addresses. On Paper, players who are not whitelisted are told in the kick message where to apply, and banned players where to appeal.
- Restart button: with Dash linked to NeoDash the restart no longer hangs on "restarting" (the browser now opens NeoDash's confirm page), NeoDash's own restart and stop controls send the current server, and Dash without a restart script says honestly that the server will only stop. NeoDash fleet: opening a server interface is faster and no longer needs several clicks. Lag detective: the page no longer reloads every few seconds while a diagnosis runs.

- Public status page with real state, uptime history, incidents and planned maintenance.
- Whitelist applications and ban appeals as public forms with abuse protection and staff review.
- Chat moderation with word filters, link protection, spam rules and an escalating mute ladder.
- GDPR tool: export or erase all data about a player, with preview and signed receipt, without breaking the audit chain.

### Changes carried over from 4.5.1

- Verified against Minecraft 26.3.
- Fixed same-origin form actions such as Restart and Stop being rejected as cross-site requests over plain HTTP.
- Added `base-path` so the panel can be served below a sub-path of a reverse proxy.
- Hardened HTML and JavaScript escaping in the file manager and page renderers.
- Sessions of a deleted user are dropped immediately.

### Other changes

- Intelligence, Maintenance and Guardian are no longer beta features. Installs that had them switched off only because of the beta gate get them switched on once (not with the Light profile).
- Guardian is organised in top tabs; the read permission of Guardian also grants inspect and preview.
- Fixed Discord webhooks being lost on every restart in FabricDash and ForgeDash.
- NeoDash: opening a server interface while the server is still starting now shows a "starting" page instead of an error.
- Removed the unused 4.3 stylesheet, Tailwind and Chart.js remnants.

### Compatibility

- One Paper-family artifact for Minecraft 1.21.x, 26.2 and 26.3 (Java 21 or 25 as before).
- FabricDash and ForgeDash for Minecraft 1.21 through 1.21.11, 26.1, 26.1.1, 26.1.2, 26.2 and 26.3.
- NeoDash 3.0.

### Partner

Dash is partnered with EmeraldHost. Use the code Frxme10 for 10% off your server.

## 4.5.1 - 2026-09-17

Dash 4.5.1 is the Minecraft 26.3 companion release.

- Verified against Minecraft 26.3 servers; the plugin stays a single artifact for every supported server version.
- Fixed same-origin form actions such as Restart and Stop being rejected as cross-site requests over plain HTTP.
- Added `base-path` so the panel can be served below a sub-path of a reverse proxy.
- Hardened HTML and JavaScript escaping in the file manager and page renderers.
- Sessions of a deleted user are now dropped immediately instead of surviving until their TTL.

## 4.5 - 2026-08-31

Dash 4.5 replaces Dash Doctor with an optional, consent-first Dash AI workspace and brings Tickets, Notifications, Graphs, and Guardian into the compact Intelligence interface.

### Dash AI

- Fixed Test Key blocking the single HTTP worker and freezing the entire dashboard; AI configuration now uses a bounded background request and the web server remains responsive.
- Added backend-only Google Gemini Interactions support with Flash and Pro model choices; provider keys never enter browser responses.
- Added environment-key overrides and an AES-256-GCM local vault with masked fingerprints, connection testing, rotation, and removal.
- Added versioned owner and operator consent, 30-day local conversations, sanitized context selection, SSE responses, cancellation, bounded retries, and user-isolated history.
- Limited automatic tools to read operations. Every mutation is an expiring, hashed proposal with permission checks, CSRF enforcement, reason capture, typed confirmation for high-risk work, restore points where applicable, idempotency, and audit metadata without prompt contents.
- Redirected `/doctor` to `/ai`; deterministic crash and log diagnostics remain available in Maintenance without Google.

### Unified workspaces

- Rebuilt Tickets around Inbox, My Tickets, New Report, and Staff Notes with filtering, validation, pagination, detail controls, and permission-aware updates.
- Organized Notifications into Overview, Destinations, Events, and Delivery Health while retaining real Discord delivery and testing.
- Added responsive Graph ranges, pause/live control, tooltips, empty states, and JSON/CSV export.
- Shortened Guardian into Investigate, Cases, Protection, Recovery, and Retention with paged activity and guarded destructive actions.
- Added compact radii, full-width tabs, stable loading/error states, smoother transitions, and reduced-motion behavior across the release.
- Expanded the shared language layer across current workspaces: English remains the complete authored default and Spanish now covers Dash AI, Intelligence, Guardian, Tickets, Notifications, Graphs, Maintenance, forms, states, and errors.

## 4.3 - 2026-07-13

Dash 4.3 is the Intelligence Center release. It adds 25 persistent, permission-aware operator features and completes the animation, file, Guardian, Paper interface and action-safety work started in 4.0.

### Intelligence Center

- Added Shadow Boot Lab, Root Cause Explorer, Performance Regression Radar, Plugin Resource Attribution, Guided Safe Mode and Dependency and Impact Map.
- Added State Time Machine, Backup Content Explorer, Adaptive Maintenance Window and Action Guardrails.
- Added Player Journey Replay, Support and Appeals Inbox, Cross-Server Player Identity and Player Experience Score.
- Added Just-in-Time Staff Access, Dual-Control Actions and Retention Center.
- Added Supply Chain Center, Config Schema Assistant and Universal Search.
- Added World Health Center, Storage Intelligence and Service Level Dashboard.
- Added Operator War Room and a standalone Public Status Page.

### Recovery and action safety

- Made Shadow Boot input copies independent from live configuration.
- Made state restore staged and integrity verified, with automatic safety snapshots, removal of later-added tracked files and rollback on failure.
- Added generic guardrail enforcement to all Intelligence mutations, including an AJAX reason challenge and a safe full-page fallback.
- Tightened configuration, retention, support, war-room, status, JIT-access and performance input validation.

### Motion and workflow completion

- Reworked SPA swaps so the current page remains usable until fetched content is ready and incoming sections never start from a blank frame.
- Shortened and softened card stagger timing while retaining reduced-motion behavior and meaningful loading feedback.
- Replaced the browser-side Tailwind compiler with a minified, immutable local stylesheet for faster and more deterministic first paint.
- Retained scroll during in-place uploads, whole-bubble file navigation, paged Guardian activity and full-width Guardian tools.
- Verified every Intelligence action, select option, support type/status, incident severity/kind, public status state and persistence path across the shared Dash variants.

### Release metadata

- Updated Maven, `plugin.yml`, downloader and plugin-browser identities to `4.3`.
- Added publication-ready GitHub and Modrinth copy for the full release history since 3.1.

## 4.2 - 2026-07-12

Dash 4.2 introduces a durable Operations Center for Paper and Bukkit-family servers. Every control is backed by persistent state or an existing production service; Deployment Rings are intentionally not part of this release.

### Plan and respond

- Added Maintenance Planner, Change Preview, verified-backup preflight and Maintenance Calendar.
- Added Incident Mode with ownership, severity, resolution capture and generated Post-Incident Reports.
- Added Shift Handover, Contextual Quick Actions and acknowledgeable Smart Alert Bundles.

### Recover and verify

- Added non-destructive Restore Drills with archive path, duplicate-entry, entry-count, size, full-stream and CRC validation.
- Added Configuration Drift baselines and Capacity Forecasting with retained samples.
- Added Compatibility Center checks for loader descriptors, unreadable JARs and duplicate artifacts.

### Security and daily workflow

- Added Permission Simulator, security evidence JSON export and fingerprint-only secret visibility.
- Added coordinated live bridge-secret rotation support for NeoDash 2.2.
- Added real Automation Recipes for backups, restart, save and maintenance notices.
- Added Player 360, Mobile Operations Mode and action-aware command palette search.
- Added SQLite to the Paper artifact explicitly and a cross-variant end-to-end operations regression suite.

## 4.1 - 2026-07-12

Dash 4.1 is the completion release for the 4.x dashboard refresh. It keeps the smooth 4.0 interface while turning the exposed beta areas into clear, end-to-end tools.

### Completed beta workflows

- Replaced unsupported email, mobile and cloud placeholders with a focused Delivery Center.
- Added live Discord destination counts and test delivery through the production webhook transport.
- Made Staff tickets and notes use bounded input, validated states, atomic file replacement and honest failure messages.
- Added Spark availability reporting while keeping the existing Paper profiler launch flow.
- Hardened Dash Doctor review and delete operations against symlink-backed crash files.

### Reliability fixes

- Fixed Paper dashboard HTML responses to always declare `text/html; charset=utf-8`, preventing browsers with `nosniff` from showing the interface as source code.
- Removed unload-triggered logout, so refreshes and direct navigation keep the authenticated session.
- Rebuilt backups around verified partial archives, excluded the backup directory from its own input, retained plugin JARs, and made create/delete results report the real completed outcome.
- Verified every visible backup interval, Staff priority and status, Dash Doctor action, profiler action, upload path and beta gate in a real Paper runtime.

### Product introduction and motion

- Added an accessible, once-per-version introduction explaining the 4.1 motion, beta and security changes.
- Kept the smoother route and content-swap layer, loading states, whole-row file interaction, in-place uploads and reduced-motion behavior introduced in 4.0.

### Security and release metadata

- Preserved CSRF enforcement, RBAC, canonical path checks, protected-file rules, bounded request bodies, SSRF defenses, webhook validation and digest-verified updates.
- Updated Maven metadata, `plugin.yml`, downloader identity and release documentation to `4.1`.

## 4.0 - 2026-07-06

Dash 4.0 is the major Paper/Bukkit-family release after 3.1. It turns the dashboard into a smoother, more complete operations surface while keeping the familiar single-server workflow.

### Motion and interface polish

- Rebuilt the shared dashboard animation layer around smoother route changes, content swaps, card entrance timing, row reveals, hover lift, press feedback, status flips and value flashes.
- Removed the bumpy pre-exit navigation feel that made page switches feel delayed or disconnected from user input.
- Kept reduced-motion behavior available for operators who prefer less animation.
- Tuned interaction feedback toward transform/opacity patterns for better browser performance.

### Guardian

- Shortened the Guardian activity area with a bounded table height and sticky headers.
- Added client-side paging for Timeline, Blocks and Containers so Guardian no longer stretches into an extremely long page.
- Moved Guardian investigation tools out of the right-side tower into a full-width responsive tool grid.
- Kept Selection, Status, Insights, Cases, Notes, Rollback, Regions, Rules, Retention, Purge and CoreProtect tools available with less scrolling.
- Added subtle row motion when paging or switching Guardian activity tabs.

### Files and uploads

- File and folder rows now behave like clickable bubbles, so opening a folder no longer requires clicking only the filename.
- File-manager actions keep the existing guarded path handling for protected lock and pid files.
- Upload, edit, rename, download and delete flows remain inside the browser experience without forcing unnecessary navigation.

### GitHub and update workflows

- Expanded GitHub-backed update checks and release visibility for Dash.
- Preserved staged update behavior so downloads can be applied cleanly on restart.
- Kept rate-limit aware update scanning and manual retry behavior.

### Maintenance and staff tools

- Continued the local maintenance split: Paper plugin work belongs in Dash, while fleet orchestration belongs in NeoDash.
- Kept Advanced Backups, Plugin Manager, Plugin Browser, Dash Doctor, Staff, Notifications and Graphs as plugin-local tools.
- Improved the release narrative around Modrinth search, startup inventory scans, plugin update hints and local server diagnostics.

### NeoDash bridge

- Restart actions from NeoDash SSO sessions delegate back to NeoDash's configured start path.
- Restart now routes into the NeoDash startup-log flow so operators can watch the server come back online.
- Bridge sessions keep the master dashboard URL and restart callback for future lifecycle actions.

### Release metadata

- Maven project version updated to `4.0`.
- `plugin.yml` version updated to `4.0`.

## 3.1 - Previous Release

Dash 3.1 introduced the first premium motion pass, local maintenance pages, the plugin browser, notifications, staff workflow, graph snapshots, mobile navigation fixes and NeoDash restart handoff.
# 4.4

- Minecraft 1.21.x and 26.2 compatibility from one Paper-family plugin.
- Operations removed in favor of the complete Intelligence Center.
- Legacy Operations routes redirect safely to Intelligence.
