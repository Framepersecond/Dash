# Use modules

Modules add features to the game, such as vanish, homes, warps, kits, money or a shop. 26 of them are inside Dash. All are off until you switch them on, and nothing needs a restart. You find them at the end of the sidebar under **All modules**.

## Steps

1. **Pick a module or a set.** A set switches on several modules that belong together.
2. **Try it alone first** (optional). The module works only for the players you enter. A test takes no command away from another plugin.
3. **Switch it on for everyone.** The page of the module shows its commands. Choose who may use each one: everyone, the team (operators) or nobody. Permission tools such as LuckPerms can use the names shown at the end of the page.
4. **Change settings and texts.** Players see the texts in their own language; a text you change is the same for everyone.

## Money, Vault and EssentialsX

The module **Economy** keeps the money of your players. With Vault on the server, other plugins can use it. If another plugin already keeps the money, for example EssentialsX, Dash uses those accounts instead. Balances are not copied when you change from one to the other.

## Ranks, prefixes and nicknames

**Ranks** gives players ranks with a prefix and rights. The highest rank is at the top; when two ranks disagree, the higher one counts. While LuckPerms is on the server, it keeps deciding: take its data over on the page of the module, then take LuckPerms off and restart.

**Chat Format** decides which prefix a player has. The first line that fits counts, and a line can ask for a permission, a rank or a role in Dash. For a role in Dash, the Dash account must be linked to the Minecraft name. Without a line, the prefix of the rank counts.

**Nicknames and Skins** never shows the real prefix, rank or team tag of a player with another name. The team still sees who it is. Players with a changed game client may find out too.

## The same on several servers

With NeoDash 3.2.0 or newer, linked servers can share money, daily rewards, kits, vanish and private messages. Switch on **Same on all your servers** in the module on each server. The servers keep working while NeoDash is not running. Each one then counts for itself and compares notes later. Money that was spent twice in that time becomes a debt, which the player earns back.

## Build your own

The main admin has three ways to build a module. All of them work with clicks:

- **Build a module** on the modules page is the simplest one: pick what starts it, and then what happens.
- **Trails** (**Module builder** in the sidebar) shows the module as cards joined by lines and can do everything. Click a card to change it and a plus to add the next one.
- **Blocks** is the second view of the same builder, with blocks to put together like in Scratch.

The **Guide** on the modules page explains the file behind it. A module can only do what its page shows.

## It does not work

- **Players get the answer of another plugin.** Both have the same command. Players can write `/dash:<command>`, or press **Use the commands of this module** on the page of the module.
- **Dash switched the module off.** It failed again and again. The log on its page says why.
- **A module cannot be switched on.** Its page names what this server does not support.
