# Dash

**Version 5.1 - Minecraft 26.4, Spigot and CraftBukkit, guided setup**

Dash is a self-hosted web admin dashboard for one Minecraft server. It combines live operations, player care, files, backups, plugins, Guardian investigations, an evidence-driven Intelligence Center and a careful Autopilot without giving up direct Paper-side control. FabricDash and ForgeDash bring it to Fabric and NeoForge, NeoDash manages a whole fleet.

[![Version](https://img.shields.io/badge/version-5.1.3-22d3ee)](#release-status)
[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.x%20%7C%2026.2%20%7C%2026.3%20%7C%2026.4-22c55e)](#requirements)
[![Java](https://img.shields.io/badge/Java-21%2B-f97316)](#requirements)
[![License](https://img.shields.io/badge/license-AGPL--3.0-blue)](#license)

## New in 5.1

- **Minecraft 26.4 and 26.4.1** for Paper, Spigot, CraftBukkit, Purpur, Fabric and NeoForge
- **Spigot and CraftBukkit**: every Dash module works there, not only on Paper
- **Setup assistant**: answer a few simple questions and Dash changes the settings for you, with a plan before and an undo after, and the [documentation](https://github.com/Framepersecond/Dash/tree/main/docs) explains the rest
- **Players and entities**: slot and item editor, attributes, health and hunger, entity list with map and cleanup
- **Your panel**: a navigation you can rearrange, themes, all game rules and your own switches
- **All 14 languages** are translated

## New in 5.0

Dash 5.0 is the biggest release so far: a new Material 3 Expressive interface in 14 languages, a standard MCP server instead of a built-in AI, a much more careful Autopilot, a complete security layer, and operations and community tools that run your server for you.

- **Material 3 Expressive interface** on every page, with phone layout, dark and light themes and 14 languages
- **Autopilot**: explained, guarded, undoable automatic fixes with learning statistics and your own rules
- **AI access (MCP)**: connect Claude, ChatGPT-compatible clients, Cursor or scripts through scoped API tokens, off by default
- **Security**: two-factor login and passkeys for everyone, session overview with new-device alerts, IP allow-list, signed audit log, guided secret rotation
- **Operations**: scheduled restarts with countdown, one-click maintenance mode, lag detective, update manager with trial run and rollback, encrypted offsite backups with automatic restore test
- **Community**: public status page, whitelist applications, ban appeals, chat moderation, GDPR export and erase
- **No more beta**: Intelligence, Maintenance and Guardian are regular features; the internal Dash AI is gone, replaced by MCP

The table shows what each project contains in 5.0. Loader limits on FabricDash and ForgeDash: the update manager cannot run a trial in the Shadow Boot Lab on a mod server (it says so and never reports a pass; installing needs an explicit override); the update swap on Windows with Fabric completes only after the server process ends; a restart needs a launcher script or host that starts the server again; the apply and appeal hints in the join message are Paper only; chat moderation has no bypass permission (operators can be exempt) and Fabric cannot rewrite a message, it refuses it and sends the censored text as a system line.


| Feature | Dash (Paper) | FabricDash / ForgeDash | NeoDash |
| --- | :---: | :---: | :---: |
| Material 3 Expressive UI, 14 languages | yes | yes | yes |
| Scoped API tokens and write API | yes | yes | yes |
| MCP server (AI access) | yes | yes | yes (fleet tools) |
| Autopilot core | yes | yes | fleet cards |
| Autopilot learning statistics, custom rules, snooze | yes | yes | fleet warnings |
| 2FA, passkeys, sessions, new-device alerts | yes | yes | yes |
| IP allow-list, signed audit log, secret rotation | yes | yes | yes |
| Scheduled restarts, maintenance mode, lag detective | yes | yes | not applicable |
| Update manager, offsite backups | yes | yes (no trial run) | not applicable |
| Status page, applications, appeals, chat moderation, GDPR | yes | yes | not applicable |

---

## Operations You Can Trust

These tools take over the routine work around restarts, updates and backups. They are off or in the safest mode until you switch them on, and every action is audited.

**Scheduled restarts with countdown**

- Daily, weekly or one-off schedules with time zone and daylight-saving rules
- Player warnings in chat and as titles at marks you choose (for example 10 minutes, 1 minute, 10 seconds)
- Optional quiet window: the restart waits while players are online and is forced after a limit you set
- Skip, cancel or start a countdown by hand; `/dash restart schedule|cancel|now` for the console
- Linked to the maintenance window and shown as a dashboard card and on the status page

**One-click maintenance mode**

- Turns the whitelist on, sets a maintenance message in the server list and kicks players politely after a countdown
- Staff stay in; the previous whitelist state and MOTD come back when you switch it off
- Optional automatic end time, a banner on every panel page and a state that survives restarts; `/dash maintenance on|off|status`

**Lag detective**

- Answers "why is it lagging right now?" with evidence: TPS and MSPT history, chunks, entities and tasks
- With spark installed it runs a short profile and attributes the cost to plugins; without spark it says so and uses clear heuristics
- Ranks suspects with a plain-language explanation and a recommended action, and never changes anything by itself

**Update manager with trial run and rollback**

- Finds updates through Modrinth (file hash lookup) and GitHub, with changelog, version type and compatibility
- Tests the update first on a copy of your server in the Shadow Boot Lab and reports pass or fail with evidence
- Rolls out only after a pass (or a typed override), keeps a backup of the old file and configuration
- Watches the first minutes after the restart and rolls back automatically on errors, a disabled plugin, a TPS drop or a restart loop
- Manual rollback for 30 days; downloads only from Modrinth or GitHub over HTTPS with hash verification; notify-only by default

**Encrypted offsite backups with automatic restore test**

- Upload backups to S3-compatible storage (AWS, Backblaze B2, Wasabi, MinIO), Google Drive or a local or NAS folder
- Encrypted on your server with AES-256-GCM before anything leaves it; the key stays with you
- A standalone `Decrypt.java` restores a backup without the plugin
- Optional weekly restore test: downloads the newest copy, decrypts it, unpacks it into a temporary folder and checks it, without touching the live server
- Retention, retry queue, bandwidth limit and failure alerts

---

## Autopilot: Careful Automatic Fixes

Autopilot reads your logs, finds the cause of a problem and proposes the smallest safe fix. You decide how much freedom it gets:

- **Off**, **Suggest** (default, only shows what it would do), **Approve** (waits for your click) or **Auto** (acts alone inside strict limits)
- Every finding shows its confidence, the factors behind it, the evidence lines, alternatives and what would change its mind
- Guardrails: daily action cap, cooldown, quiet hours, a deny list, and restarts only if you allow them
- Every action is journaled, verified afterwards ("was the problem really fixed?") and can be undone
- **Learning statistics**: how often Autopilot was right, how often you rejected or undid it, by problem type, with a suggested confidence threshold that is only ever applied by you
- **Your own rules**: "if this error appears, then notify me" or "then propose this action", with a test button; a rule can never do more than the guardrails allow
- **Rejected means quiet**: a rejected proposal is not made again until the evidence gets worse or your chosen pause (1 hour to forever) ends
- NeoDash adds **fleet warnings**: if a plugin causes trouble on one server, it checks every other server that runs the same plugin and warns you in advance

---

## Security That Grows With Your Team

- **Two-factor login for every user**: authenticator apps (QR code generated locally, no external service), ten one-time recovery codes, and a policy for everyone or for selected roles with a grace period
- **Passkeys**: sign in with a fingerprint, phone or security key; passkeys can replace password plus code
- **Sessions and devices**: see where you are signed in, sign out single devices, and get an alert when a new device appears; admins see everyone's sessions
- **IP allow-list**: restrict the panel to your networks (IPv4 and IPv6), with trusted-proxy support, a "would I lock myself out?" preview and a console switch (`/dash allowlist off`) for emergencies
- **Signed audit log**: every entry is chained to the one before it and signed regularly; export it and verify that nothing was changed, in the panel or offline with the included verifier
- **Guided secret rotation**: replace the bridge secret between Dash and NeoDash with an automatic connection test and rollback, re-test Discord webhooks, and see which API tokens are due for rotation
- **Scoped API tokens**: each token carries only the scopes you give it and never more than its owner may do

---

## Community Tools

- Your own public website. Switch on the public site and the status page, whitelist applications, ban appeals, support tickets and player reports are served on a separate port that exposes nothing else: login, panel, API and staff pages answer 404 there. Point your domain at it with nginx, Caddy or Cloudflare, for example https://paper.example.de/whitelist. The main admin edits every path, the site title and the public base URL in the panel and changes apply immediately. A dashboard card and copy/open buttons on the staff pages show where the site lives, and `/dash site` prints the addresses. On Paper, players who are not whitelisted are told in the kick message where to apply, and banned players where to appeal.
- Restart button: with Dash linked to NeoDash the restart no longer hangs on "restarting" (the browser now opens NeoDash's confirm page), NeoDash's own restart and stop controls send the current server, and Dash without a restart script says honestly that the server will only stop. NeoDash fleet: opening a server interface is faster and no longer needs several clicks. Lag detective: the page no longer reloads every few seconds while a diagnosis runs.

Everything here is off by default. Admins can switch it on; the Main Admin can reserve that for the main account on Status page > Public website.

- **Public status page**: real server state, uptime over 24 hours, 7 and 30 days, incidents and planned maintenance, a JSON feed and an embeddable badge; every widget is opt-in
- **Whitelist applications**: a public form with abuse protection, staff review, approve with one click and a status link for the applicant
- **Ban appeals**: banned players can appeal without learning anything about other names; staff see the ban details and can unban or reject with a cooldown
- **Chat moderation**: word filters that see through tricks like leetspeak and spacing, link protection, spam rules, an escalating mute ladder and an overview of suspicious players, with data kept only as long as you choose
- **GDPR tool**: export everything Dash knows about a player as a ZIP, or erase it with a preview and typed confirmation; the audit chain stays intact and receipts are signed

---

## AI access (MCP)

Dash does not ship its own AI. It speaks the open Model Context Protocol, so the assistant you already use can read status, console, players and diagnoses and, if you allow it, act through guarded tools. It is off by default, authenticated with scoped API tokens and fully audited. Details are in [API.md](./API.md) and the panel page **AI access**.

## Languages

14 interface languages: English, German, Spanish, French, Italian, Portuguese, Dutch, Polish, Turkish, Russian, Japanese, Korean, Simplified and Traditional Chinese. Each user picks a language or follows the browser. Pages that are new in 5.0 may show English text in some languages until their translations are complete.

## Partner

Dash is proudly partnered with **EmeraldHost**, a Minecraft server host. Use the code **Frxme10** for **10% off** your server.

If Dash saves you time, you can support its development on [Buy Me a Coffee](https://buymeacoffee.com/frxme). Thank you!

---

## Installation

1. Download `dash-5.1.3.jar` from the release page.
2. Put it in the server's `plugins` folder.
3. Restart once to create the configuration.
4. Configure `plugins/Dash/config.yml` when a different port or public panel URL is needed.
5. Run `/dash register` as an operator and complete the one-time setup link.

```yaml
port: 8080

database:
  type: sqlite
  file: dash.db

backups:
  directory: backups
  max-backups: 10
```


## Documentation

Step-by-step guides for what most servers set up after the first sign-in (public pages, appeals, tickets, backups, 2FA, reverse proxy with nginx and Caddy, Discord, restarts, NeoDash, MCP) are in the [`docs/`](docs/README.md) folder. The same guides are inside the panel under **Setup guide**.

## Hosting behind a reverse proxy

Set `base-path` when the panel is served below a sub-path, for example `/admin`
for `https://example.org/admin/`. Every link, form target and asset URL is then
emitted with that prefix. Configure the proxy to strip the prefix before
forwarding — `proxy_pass http://127.0.0.1:8080/` with the trailing slash in
nginx, or Traefik's `StripPrefix` middleware. When `base-path` is left blank, an
`X-Forwarded-Prefix` header sent by the proxy is honoured instead. Forward
`Host` (or `X-Forwarded-Host`) and `X-Forwarded-Proto` so the same-origin checks
see the browser-facing address.

## Security Model

- Authenticated cookies, CSRF checks, bounded request bodies and server-side permission checks protect state-changing routes.
- Registration and handoff tokens are short-lived, replay resistant and generated with secure randomness.
- File, archive and crash-report paths are canonicalized and protected against traversal and symlink escape.
- Downloads and updates enforce allowlists, redirect checks, size limits and digest verification where release metadata provides it.
- High-risk Intelligence actions support reason challenges, just-in-time rights, quiet hours and dual approval.
- Two-factor login with passkeys, session overview, optional IP allow-list and a signed, tamper-evident audit log.
- Audit records capture actor and source context without logging bridge secrets or passwords.

Run Dash behind TLS or a trusted reverse proxy and limit it to staff networks.

## Requirements

- Minecraft 1.21.x, 26.2, 26.3 or 26.4 (Paper only has a beta build for 26.4.1 so far)
- Paper, Purpur, Spigot, CraftBukkit or a compatible fork
- Java 21 for 1.21.x, Java 25 for 26.x

## Release Status

Current release: **Dash 5.1.3**

See [RELEASE_NOTES.md](./RELEASE_NOTES.md) and the [releases](https://github.com/Framepersecond/Dash/releases).

## License

GNU Affero General Public License v3.0. See `LICENSE` for details.
