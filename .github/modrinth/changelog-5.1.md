# Dash 5.1

Dash 5.1 brings Minecraft 26.4, full Spigot and CraftBukkit support, a guided setup and most of what the community asked for since 5.0.

Back up your server before updating. Replace the old jar with the new one and restart.

## Minecraft 26.4 and 26.4.1

- FabricDash and ForgeDash (NeoForge) have native builds for Minecraft 26.4 and 26.4.1; Dash runs on Paper, Purpur, Spigot and CraftBukkit 26.4.1. Requested in Dash issue #10.
- Paper and NeoForge only offer beta builds for 26.4.x so far.

## Spigot and CraftBukkit

- Dash now works fully on plain Spigot and CraftBukkit. In 5.0 the panel started there, but chat moderation and the feature modules did not.
- `/dash` in the game keeps its colours and clickable buttons on both.

## Guided setup and documentation

- New setup guide: a "Set up" button on every page that has one leads you step by step to the real fields. You can repeat it whenever you want.
- Choose the visible pages (Light, Normal, Full) at any time under Settings, Pages.
- New documentation in the [docs folder](https://github.com/Framepersecond/Dash/tree/main/docs): public pages, reverse proxy, tickets, whitelist applications, appeals, chat moderation, backups, two-factor login and more. Requested in Dash issue #9.

## Requested in Dash issue #8

- Players: edit single inventory slots, items with name, lore, enchantments and components, stacks above 64, attributes, health, hunger and saturation.
- Entities: a list of all entities with filters, a map, a cleanup suggestion and removal by radius or type. Named and otherwise protected entities are kept unless you say so.
- Game rules: every rule the server knows, plus your own switches that run one command for on and one for off.
- Navigation in groups that every user can rearrange, hide or sort into own categories, and colour themes.
- `/dash` is a menu with clickable links.
- Plugins can be installed without the trial run, and the page no longer reloads while a trial runs.
- Fixed: settings such as webhooks were not saved; the player viewer showed Steve instead of the real skin.

## Chat moderation

- Word presets for several languages with age levels and strictness, and better detection of spelling tricks without blocking normal sentences.

## More tools

- Sign-in alerts, a security check, console history, actions for several players at once, scheduled announcements, backup comparison and display options.

## Languages

- The interface texts are now translated in all 14 languages.

## Security and fixes

- Updated bundled libraries with known vulnerabilities, stricter single sign-on between NeoDash and Dash, a login limiter and protection against unsafe archive paths.
- The number in the server log at startup now always matches the installed version.

## Good to know

- FabricDash and ForgeDash cannot run a trial in the Shadow Boot Lab, and a restart needs a start script or host that starts the server again.
- CraftBukkit has no restart script: a restart from the panel stops the server and your start script, host or NeoDash has to start it again.
- Quilt on Minecraft 26.4.x cannot load the needed Fabric API yet.
