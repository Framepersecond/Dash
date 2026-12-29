# Dash documentation

Dash is the admin panel for your Minecraft server. These pages explain how to set up the things most servers want after the first sign-in. Each page matches one goal of the **Setup guide** inside the panel (menu entry **Setup guide**), and both are written from the same facts, so the panel and this folder never disagree.

The fastest way is the **Setup** button at the top of every page: answer a few questions, check the plan, and Dash changes the settings for you. You can undo the last run. The Setup guide shows the same goals one by one: it reads your real settings and ticks a step when it is really done. A **?** button in the head of a page opens the guide that belongs to that page.

Looking for a feature? [Everything Dash can do](features.md) lists them all.

## Start here

If you just registered the first account, do these in order. They are the goals the panel marks as important:

1. [Protect your account (2FA, passkey)](two-factor.md)
2. [Make the panel reachable from outside](reverse-proxy.md), only if people other than you must open it
3. [Keep backups, also outside this server](backups.md)
4. [Give your team access](team-access.md)

## All goals

| Goal | What it gives you |
| --- | --- |
| [Let players apply for the whitelist](whitelist-applications.md) | A public form; you approve with one click |
| [Show a status page](status-page.md) | A public page with the real server state |
| [Let banned players appeal](ban-appeals.md) | A form for banned players; you unban or reject |
| [Get tickets from players](tickets.md) | One inbox for questions, bug reports and player reports |
| [Filter the chat](chat-moderation.md) | Word lists per language and age level, mutes |
| [Protect your account (2FA, passkey)](two-factor.md) | A second proof at sign-in |
| [Make the panel reachable from outside](reverse-proxy.md) | Port, reverse proxy (nginx, Caddy), HTTPS, public address |
| [Keep backups, also outside this server](backups.md) | Local backups plus encrypted copies elsewhere |
| [Give your team access](team-access.md) | Own accounts, roles, invite codes |
| [Get a message in Discord](discord.md) | Webhook messages for events |
| [Plan restarts](restarts.md) | Scheduled restarts with a player countdown |
| [Use modules](modules.md) | Vanish, homes, warps, kits, money, a shop and more |
| [Manage several servers with NeoDash](neodash.md) | One panel, single sign-on |
| [Connect an AI (MCP)](mcp.md) | Let your assistant read and, if you allow it, act |

When something does not work, see [FAQ and troubleshooting](faq.md).

## Who can do what

Some switches belong to the **main admin** only (the account that registered first, or the one chosen in the user list). The pages say so at each step. An account that lacks a right sees the step with the name of the person or right needed instead of a button.

## Names in this folder

Menu names are written as they appear in the English panel, in **bold**. On a Forge or Fabric server the page *Plugin Settings* is called *Mod Settings*. Config keys are written in `code` and live in `plugins/Dash/config.yml` (`config/forgedash/config.yml` on ForgeDash, `config/fabricdash/config.yml` on FabricDash).
