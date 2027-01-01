<picture>
  <source media="(prefers-color-scheme: light)" srcset="docs/images/banner-light.png">
  <img src="docs/images/banner-dark.png" alt="Dash. A calm place to run your Minecraft server. A quiet landscape of blocks with a sun, water, a tree and raked sand." width="100%">
</picture>

<p align="center">
<a href="#plant-it">Install</a> &nbsp;·&nbsp;
<a href="docs/README.md">Guides</a> &nbsp;·&nbsp;
<a href="docs/features.md">All features</a> &nbsp;·&nbsp;
<a href="https://modrinth.com/plugin/dash-dashboard">Modrinth</a> &nbsp;·&nbsp;
<a href="./RELEASE_NOTES.md">Release notes</a>
</p>

<p align="center">
<img src="https://img.shields.io/badge/version-5.5.0-4dd8ec?style=flat-square&labelColor=1a2a2e" alt="version 5.5.0">
<img src="https://img.shields.io/badge/Minecraft-1.21%20to%2026.4.1-46b3a4?style=flat-square&labelColor=1a2a2e" alt="Minecraft 1.21 to 26.4.1">
<img src="https://img.shields.io/badge/Java-21%2B-5e7f83?style=flat-square&labelColor=1a2a2e" alt="Java 21%2B">
<img src="https://img.shields.io/badge/license-AGPL--3.0-5e7f83?style=flat-square&labelColor=1a2a2e" alt="license AGPL-3.0">
</p>

<br>

Dash is a web panel that lives inside your Minecraft server. Drop in one file, open one link, and console, players, files, backups and plugins are in your browser, on the desktop and on the phone, in 14 languages. There is no account with us and no extra program.

![The Dash dashboard: server online, 20 ticks per second, memory, Autopilot, four players and the live console.](docs/images/dashboard.png)

<p align="center"><i>Five elements. Each has its place, and nothing is in the way.</i></p>

<br>

<picture>
  <source media="(prefers-color-scheme: light)" srcset="docs/images/wood-light.svg">
  <img src="docs/images/wood-dark.svg" alt="A small tree on raked sand." width="100%">
</picture>

## Wood: let it grow

**26 modules** live inside Dash: ranks, teams, nicknames, vanish, homes, kits, money, a shop, a sidebar and more. All are off until you want them. One click switches one on, without a restart.

- **Try it alone first.** Test a module with a few players before everyone gets it.
- **Build your own** with clicks instead of code, and share it as a small file. **Trails** shows it as cards and lines, or use blocks like in Scratch.
- **It gets along with others**: Vault, EssentialsX money, and one balance on all servers with NeoDash.

![Module cards with switches: Vanish, Freeze, Fly and Speed, Staff Chat, Spawn, Homes and Warps.](docs/images/modules.png)

<details>
<summary>See how a module is built</summary>
<br>

![Trails: a chat quiz as cards joined by lines, with a green Yes and a red No branch.](docs/images/module-trails.png)

![The builder: when a new player joins for the first time, then show a text, give items and send a message.](docs/images/module-builder.png)

</details>

[How modules work](docs/modules.md)

<br>

<picture>
  <source media="(prefers-color-scheme: light)" srcset="docs/images/fire-light.svg">
  <img src="docs/images/fire-dark.svg" alt="A stone lantern glowing at dusk." width="100%">
</picture>

## Fire: keep people warm

A server is the people on it. Open a player to see their sessions, notes and punishments, and help them on the spot.

- **Players**: edit a single slot, health, hunger or attributes, freeze, teleport, mute and ban
- **Chat moderation** that sees through spelling tricks, in ten languages
- **Public pages** for your status, whitelist applications, support tickets and ban appeals

![The inventory editor of a player with hotbar, armor, health and hunger.](docs/images/inventory.png)

<br>

<picture>
  <source media="(prefers-color-scheme: light)" srcset="docs/images/earth-light.svg">
  <img src="docs/images/earth-dark.svg" alt="Stones stacked with care." width="100%">
</picture>

## Earth: ground to stand on

- **Backups** you can browse, compare and restore, on a schedule
- **Encrypted offsite copies** on S3, Google Drive or a folder, with a weekly restore test if you like
- **Files** in the browser: edit, upload, rename and download
- **Guardian** remembers who changed which block and shows a preview before it rolls anything back

![The entity map of a coastal world with animals, monsters, vehicles and four players.](docs/images/entities.png)

<br>

<picture>
  <source media="(prefers-color-scheme: light)" srcset="docs/images/metal-light.svg">
  <img src="docs/images/metal-dark.svg" alt="A bell hanging in a wooden gate." width="100%">
</picture>

## Metal: a quiet guard

- **Two-factor login and passkeys** for everyone on your team
- **Roles and permissions**, session overview and an alert for new devices
- **IP allow-list** that asks first whether you would lock yourself out
- **Signed audit log**: every entry is chained to the one before it

<br>

<picture>
  <source media="(prefers-color-scheme: light)" srcset="docs/images/water-light.svg">
  <img src="docs/images/water-dark.svg" alt="Rings spreading over still water." width="100%">
</picture>

## Water: let it flow

- **Autopilot** explains errors with evidence and suggests the smallest fix. It changes nothing unless you allow it, and everything can be undone.
- **Planned restarts** with a countdown, and a quiet window that waits until nobody is online
- **Lag detective** for the question "why is it slow right now?"
- **Updates** for plugins and mods with a way back
- **Your own AI assistant**, if you want one, through MCP and a token you control. Dash has no built-in AI, and this is off by default.

![The restart planner with a weekly timeline and the next planned restart.](docs/images/restarts.png)

[Every feature in detail](docs/features.md)

<br>

## Plant it

1. Put **`dash-5.5.0.jar`** from the [releases](https://github.com/Framepersecond/Dash/releases) into the `plugins` folder.
2. Restart the server once.
3. Run **`/dash register`** as an operator and open the link.

The setup assistant asks a few simple questions and does the rest. It shows its plan first, and you can undo it.

| Your server | Java |
| :--- | :--- |
| Minecraft 1.21.x | 21 |
| Minecraft 26.2, 26.3, 26.4 and 26.4.1 | 25 |

Paper, Purpur, Spigot, CraftBukkit and compatible forks. Paper only has a beta build for 26.4.1 so far.

<details>
<summary>Port, database and backup folder</summary>
<br>

These are in `plugins/Dash/config.yml`:

```yaml
port: 8080

database:
  type: sqlite
  file: dash.db

backups:
  directory: backups
  max-backups: 10
```

</details>

<details>
<summary>Behind a reverse proxy</summary>
<br>

Run Dash behind TLS or a trusted reverse proxy and limit it to staff networks. The [guide](docs/reverse-proxy.md) has ready examples for nginx and Caddy.

Set `base-path` when the panel is served below a sub-path, for example `/admin`
for `https://example.org/admin/`. Every link, form target and asset URL is then
emitted with that prefix. Configure the proxy to strip the prefix before
forwarding, for example `proxy_pass http://127.0.0.1:8080/` with the trailing slash in
nginx, or Traefik's `StripPrefix` middleware. When `base-path` is left blank, an
`X-Forwarded-Prefix` header sent by the proxy is honoured instead. Forward
`Host` (or `X-Forwarded-Host`) and `X-Forwarded-Proto` so the same-origin checks
see the browser-facing address.

</details>

<details>
<summary>Languages</summary>
<br>

English, German, Spanish, French, Italian, Portuguese, Dutch, Polish, Turkish, Russian, Japanese, Korean, Simplified and Traditional Chinese. Everyone picks their own or follows the browser.

</details>

## One family

| Project | For | In the picture |
| :--- | :--- | :--- |
| **[Dash](https://github.com/Framepersecond/Dash)** | Paper, Purpur, Spigot, CraftBukkit | the garden |
| **[FabricDash](https://github.com/Framepersecond/FabricDash)** | Fabric | the same garden in spring |
| **[ForgeDash](https://github.com/Framepersecond/ForgeDash)** | NeoForge | the same garden in autumn |
| **[NeoDash](https://github.com/Framepersecond/NeoDash)** | all your servers from one place | the shore they share |

## Thank you

Dash is partnered with **EmeraldHost**, a Minecraft server host. The code **Frxme10** gives you **10% off** your server.
If Dash saves you time, you can [buy me a coffee](https://buymeacoffee.com/frxme). Thank you!

<p align="center"><sub>Dash 5.5.0 · GNU Affero General Public License v3.0 · <a href="./API.md">API</a> · <a href="https://github.com/Framepersecond/Dash/issues">Report an issue</a></sub></p>
