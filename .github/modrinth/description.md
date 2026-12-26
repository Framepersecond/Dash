# Run your Minecraft server from your browser

When someone says “the server is lagging,” open Dash. Read the tick-time graph, jump into the live console and see who’s online. The panel runs on your Minecraft server and works on desktop and phone.

<picture>
  <source media="(max-width: 560px)" srcset="https://cdn.modrinth.com/data/zSrTJvUl/images/916224a184aa7ac901847eec668e495a88892f79.png">
  <img src="https://cdn.modrinth.com/data/zSrTJvUl/images/d6954e58062d1be68ae5e9e5b6b45372d0549360.png" alt="Dash 5.0 on a Paper test server, showing online status, tick rate, memory and server controls.">
</picture>

**Choose your server software** · [Paper / Spigot / Purpur / Bukkit](https://modrinth.com/plugin/dash-dashboard/versions?l=paper) · [Fabric](https://modrinth.com/plugin/dash-dashboard/versions?l=fabric) · [NeoForge](https://modrinth.com/plugin/dash-dashboard/versions?l=neoforge)

## From a console error to a decision

A plugin fails during startup. Which file is involved? What in the log points to it? Open **Intelligence** to see Autopilot’s diagnosis, its confidence and the lines behind it. In this test-server example, the evidence points to a plugin called `QaBroken`. **Suggest** is the default mode, so you can read the finding before deciding whether to act.

![Dash Intelligence on a Paper test server showing the QaBroken plugin diagnosis, confidence and supporting log evidence.](https://cdn.modrinth.com/data/zSrTJvUl/images/54e2981739a6019c5b131259c0d48aeff2fe3637.png)

For a slowdown, **Lag Detective** compares tick times with loaded chunks, entities and scheduled work. On Paper, an available spark profile helps narrow down the cause. For a moderation incident, **Guardian** brings the events, staff notes and recovery preview into one case.

<details>
<summary>What happens after a finding?</summary>

Leave Autopilot in Suggest to investigate at your own pace. Switch to Approve if a member of staff should review each proposed action. Auto mode can act within the limits you set. Open the action journal to see what ran, how the follow-up check turned out and which actions you can undo.

</details>

## See which mods your server loaded

**FabricDash** shows what actually loaded, including the individual Fabric API modules. When adding a mod, search Modrinth from the panel to see files that match the server’s loader and Minecraft version.

![FabricDash showing the loaded mods and individual Fabric API modules on a test server.](https://cdn.modrinth.com/data/zSrTJvUl/images/592efec73782f1d2b3ab3f1cedbebf9d50fb7731.png)

**ForgeDash** brings the panel to **NeoForge** servers. Staff can inspect an Autopilot finding and review a proposed restart. Set quiet hours, cooldowns and a daily action limit to fit the times people play.

![ForgeDash on NeoForge showing an incident on a test server and a proposed restart awaiting approval.](https://cdn.modrinth.com/data/zSrTJvUl/images/d439fd6f43f44e5eb478bd36c31d55b5e6b8cad4.png)

## Test an update before game night

On **Paper**, the Update Manager can start a copy of your server in the **Shadow Boot Lab** to test an update. Read the result before rollout and keep the previous file available for rollback. On **Fabric and NeoForge**, the trial is unavailable and installing through the Update Manager requires an explicit override.

Schedule maintenance with an in-game countdown. Send encrypted backups to S3-compatible storage, Google Drive or a local backup folder. An optional restore test downloads a copy, decrypts it and unpacks it in a temporary directory so you can check recovery while the live world stays online.

<details>
<summary>Files, maintenance and recovery</summary>

Need yesterday’s configuration? Browse a backup, inspect its contents and choose a scoped restore. For smaller changes, edit a config file in the browser or download a folder as a ZIP. Roles control who can read, upload or change files. When a restart is due, schedule a countdown and warn players in chat. Automatic startup after the stop requires a launcher or host that brings the server back.

</details>

## Give players a front door and staff their own workspace

Players can check server status, apply for the whitelist, open a support ticket or appeal a ban on your public site. The public pages have a separate listener. Staff handle the requests inside Dash, where each role has its own permissions. Player profiles bring session history, moderation notes and linked dashboard accounts together.

![A player report form with a category, incident details and optional contact information. Players can send a report without a staff login.](https://cdn.modrinth.com/data/zSrTJvUl/images/2e8619aefef5b713a631f1fd24f8d498d46fdb5c.png)

Staff can sign in with a passkey or enable two-factor authentication. Use the signed audit log to review actions. If you connect your own assistant through MCP, start with a read-only token. The Main Admin chooses which tools to enable. MCP is off by default.

<details>
<summary>From an in-game report to a staff response</summary>

A player runs <code>/dash report &lt;player&gt;</code> to get a short-lived, one-use report link. The submission appears in the tickets workspace. Staff can review its context, set priority, reply and keep internal notes. The public status page can announce an incident or planned maintenance while the team works on it.

</details>

## Growing beyond one server? Add NeoDash.

**NeoDash** is an optional fleet manager that runs separately on your Linux host or in Docker. See which instances are up, open the right server’s Dash panel through signed single sign-on, or inspect files while a server is stopped. A shared plugin causes trouble on one server? Fleet warnings can flag the other servers that have it installed.

![NeoDash 3.0 fleet overview with three example Minecraft servers in one browser panel.](https://cdn.modrinth.com/data/zSrTJvUl/images/c34b4222043f3acedd7a279f73851e6a9746e2f0.png)

[Get NeoDash 3.1](https://github.com/Framepersecond/NeoDash/releases/tag/v3.1.0) · [Linux and Docker setup](https://github.com/Framepersecond/NeoDash#installation)

## Install the right edition

| Your server | What to install |
| --- | --- |
| Paper, Purpur, Spigot or CraftBukkit | Download [Dash](https://modrinth.com/plugin/dash-dashboard/versions?l=paper) and place the JAR in `plugins/`. |
| Fabric | Download [FabricDash](https://modrinth.com/plugin/dash-dashboard/versions?l=fabric) for your exact Minecraft version. Place it and the matching [Fabric API](https://modrinth.com/mod/fabric-api) in `mods/`. |
| NeoForge | Download [ForgeDash](https://modrinth.com/plugin/dash-dashboard/versions?l=neoforge) for your exact Minecraft version and place it in `mods/`. |

1. Restart the Minecraft server with the appropriate Java runtime. The Fabric and NeoForge 1.21.x builds target Java 21. The 26.x builds target Java 25.
2. In game, run `/dash register` as an operator. Open the one-time setup link and create your first admin account.
3. Open the dashboard. For staff access over the internet, put it behind HTTPS and give each person a role that fits their work.

The interface supports 14 languages, including English and German.

[Dash 5.1 release notes](https://github.com/Framepersecond/Dash/releases/tag/v5.1.0) · [FabricDash](https://github.com/Framepersecond/FabricDash) · [ForgeDash](https://github.com/Framepersecond/ForgeDash) · [Report an issue](https://github.com/Framepersecond/Dash/issues)

Dash partners with **EmeraldHost**. Use **Frxme10** for 10% off your server, or [support development directly](https://buymeacoffee.com/frxme).
