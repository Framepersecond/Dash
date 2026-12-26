# Manage several servers with NeoDash

One panel for all your servers, with single sign-on into each Dash. NeoDash runs on its own (Linux or Docker); you see which servers are up and open the right Dash panel without another password. Dash talks to it through the bridge.

## Steps

1. **Install NeoDash.** NeoDash is a separate program. Follow the installation steps in its own repository: <https://github.com/Framepersecond/NeoDash#installation>.
2. **Keep the bridge switched on.** *Bridge enabled* (`bridge.enabled`) lets a NeoDash master manage this server. It is on by default. You find it on the page **Plugin Settings**, tab **NeoBridge**.
3. **Enter the shared secret.** NeoDash signs the role of the person who opens this panel with the bridge secret (`bridge.secret`), so both sides need the same secret. Dash never shows it again after you save it.
4. **Enter the address of NeoDash.** The *NeoDash master URL* (`bridge.master_url`) is used for the button *Back to NeoDash* for people who signed in through NeoDash.

**ForgeDash and FabricDash:** the page is called **Mod Settings** instead of **Plugin Settings**.

## It does not work

- **Opening the server from NeoDash asks for a password.** The secrets differ on the two sides. Enter the same bridge secret in NeoDash and here.
- **People from NeoDash arrive as moderators.** That is the default: with `bridge.trust_neodash_roles` true in `config.yml`, admins stay admins and everyone else becomes a moderator.
