<div align="center">

# Your Minecraft server, in your browser

**Console, players, files, backups and plugins in one self-hosted panel.**
For Paper, Purpur, Spigot, CraftBukkit, Fabric and NeoForge. Minecraft 1.21 to 26.4.1.

<picture>
  <source media="(max-width: 560px)" srcset="https://raw.githubusercontent.com/Framepersecond/Dash/main/docs/images/dashboard-phone.png">
  <img src="https://raw.githubusercontent.com/Framepersecond/Dash/main/docs/images/dashboard.png" alt="Dash 5.1 on a Paper 26.4.1 server with four players online, tick health, memory and the live console.">
</picture>

[**Paper / Spigot / Purpur / Bukkit**](https://modrinth.com/plugin/dash-dashboard/versions?l=paper) · [**Fabric**](https://modrinth.com/plugin/dash-dashboard/versions?l=fabric) · [**NeoForge**](https://modrinth.com/plugin/dash-dashboard/versions?l=neoforge) · [**Documentation**](https://github.com/Framepersecond/Dash/tree/main/docs)

</div>

Drop one file into your server, run `/dash register` in the game and open the link. There is no account with us and no extra program to install. Dash runs inside your server and works on desktop and phone, in 14 languages.

## New in 5.1

- **Minecraft 26.4 and 26.4.1** on every supported platform
- **Spigot and CraftBukkit** run every Dash module, not only the basics
- **Set up buttons** walk you through a page step by step, as often as you like
- **Player and entity tools**: edit single slots, attributes, health and hunger, see every entity on a map

## See who is on, and help them

Open a player to see their sessions, notes and punishments. Edit a single inventory slot with name, lore and enchantments, or change health, hunger and attributes.

![The inventory editor for a player with hotbar, armor slots, health and hunger controls.](https://raw.githubusercontent.com/Framepersecond/Dash/main/docs/images/inventory.png)

## Find what fills your world

The entity page shows animals, monsters, items and vehicles on a map of your world. It suggests a cleanup only when something stands out and leaves named and protected entities alone.

![The entity map of a coastal world with animals, monsters, vehicles and four players.](https://raw.githubusercontent.com/Framepersecond/Dash/main/docs/images/entities.png)

## Keep the chat friendly

Pick your languages and the age of your players, and Dash brings the word lists. It checks messages before anyone sees them and recognizes common spelling tricks. You can add your own rules at any time.

![Chat moderation presets with ten languages and age levels.](https://raw.githubusercontent.com/Framepersecond/Dash/main/docs/images/chat-moderation.png)

## Restart without surprises

Plan restarts by day and time. Players get warnings in chat and as titles, and an optional quiet window waits until nobody is online. Your start script or host has to start the server again after it stops.

![The restart planner with a weekly timeline and the next planned restart.](https://raw.githubusercontent.com/Framepersecond/Dash/main/docs/images/restarts.png)

## Everything else you would expect

| | |
| --- | --- |
| **Problems** | Autopilot explains errors with evidence and suggests a fix. It changes nothing unless you allow it. The lag detective looks for the cause of low TPS. |
| **Safety** | Backups you can browse and compare, encrypted offsite copies with a restore test, maintenance mode. |
| **Plugins and mods** | Search Modrinth from the panel, check updates and roll back. On Paper you can test an update on a copy of your server first. |
| **Your team** | Roles and permissions, two-factor login, passkeys, session overview and a signed audit log. |
| **Your players** | Public status page, whitelist applications, support tickets and ban appeals. |
| **Your style** | Dark and light themes, accent colors and a navigation you can rearrange. |

<details>
<summary><b>More pictures</b></summary>

**Players**
![Four players online with world, position and playtime.](https://raw.githubusercontent.com/Framepersecond/Dash/main/docs/images/players.png)

**Player profile**
![A player profile with sessions, notes and quick actions.](https://raw.githubusercontent.com/Framepersecond/Dash/main/docs/images/profile.png)

**Game rules and your own switches**
![Minecraft settings with a list of game rules.](https://raw.githubusercontent.com/Framepersecond/Dash/main/docs/images/settings.png)

**Status page**
![The status page workspace with incidents and uptime.](https://raw.githubusercontent.com/Framepersecond/Dash/main/docs/images/status.png)

**Console**
![The live server console with filters and quick commands.](https://raw.githubusercontent.com/Framepersecond/Dash/main/docs/images/console.png)

</details>

<details>
<summary><b>What about AI?</b></summary>

Dash has no built-in AI and sends nothing to an AI service. If you want to, you can connect your own assistant through MCP with a token you control. This is off by default, and only the main admin can switch it on.

</details>

## Fabric and NeoForge

**FabricDash** and **ForgeDash** bring the same panel to mod servers. You see every loaded mod with its version and can search Modrinth for files that match your loader and Minecraft version.

![FabricDash listing the installed mods of a Fabric 26.4.1 server.](https://raw.githubusercontent.com/Framepersecond/Dash/main/docs/images/fabric-mods.png)

## More than one server? NeoDash

**NeoDash** is an optional, separate program for your Linux host or Docker. It installs Paper, Purpur, Fabric, Quilt, NeoForge, Vanilla, Spigot and CraftBukkit servers, picks the right Java and opens each server's panel with one sign-in.

![NeoDash with four Minecraft servers online in one overview.](https://raw.githubusercontent.com/Framepersecond/Dash/main/docs/images/neodash-fleet.png)

[Get NeoDash 3.1.1](https://github.com/Framepersecond/NeoDash/releases/tag/v3.1.1)

## Install

| Your server | File | Folder |
| --- | --- | --- |
| Paper, Purpur, Spigot, CraftBukkit | [Dash](https://modrinth.com/plugin/dash-dashboard/versions?l=paper) | `plugins/` |
| Fabric | [FabricDash](https://modrinth.com/plugin/dash-dashboard/versions?l=fabric) for your exact Minecraft version, plus [Fabric API](https://modrinth.com/mod/fabric-api) | `mods/` |
| NeoForge | [ForgeDash](https://modrinth.com/plugin/dash-dashboard/versions?l=neoforge) for your exact Minecraft version | `mods/` |

1. Restart the server. Minecraft 1.21.x needs Java 21, Minecraft 26.x needs Java 25.
2. Run `/dash register` in the game as an operator and open the link to create the first admin.
3. Is the panel reachable from the internet? Put it behind HTTPS, the [reverse proxy guide](https://github.com/Framepersecond/Dash/blob/main/docs/reverse-proxy.md) shows how.

Limits to know: Paper and NeoForge only offer beta builds for Minecraft 26.4.x so far. Mod servers cannot test an update on a copy of the server.

<div align="center">

[Release notes](https://github.com/Framepersecond/Dash/releases/tag/v5.2.4) · [FabricDash](https://github.com/Framepersecond/FabricDash) · [ForgeDash](https://github.com/Framepersecond/ForgeDash) · [Report an issue](https://github.com/Framepersecond/Dash/issues) · [Support development](https://buymeacoffee.com/frxme)

**Partnered with EmeraldHost. Use code Frxme10 for 10% off!**

</div>
