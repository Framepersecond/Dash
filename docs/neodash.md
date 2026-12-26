# Manage several servers with NeoDash

One panel for all your servers, with single sign-on into each Dash. NeoDash runs on its own (Linux or Docker); you see which servers are up and open the right Dash panel without another password. Dash talks to it through the bridge.

## Steps

1. **Install NeoDash.** NeoDash is a separate program. Follow the installation steps in its own repository: <https://github.com/Framepersecond/NeoDash#installation>.
2. **Keep the bridge switched on.** *Bridge enabled* (`bridge.enabled`) lets a NeoDash master manage this server. It is on by default. You find it on the page **Plugin Settings**, tab **NeoBridge**.
3. **Enter the shared secret.** NeoDash signs the role of the person who opens this panel with the bridge secret (`bridge.secret`), so both sides need the same secret. Dash never shows it again after you save it.
4. **Enter the address of NeoDash.** The *NeoDash master URL* (`bridge.master_url`) is used for the button *Back to NeoDash* for people who signed in through NeoDash.

**ForgeDash and FabricDash:** the page is called **Mod Settings** instead of **Plugin Settings**.

## Sign in as the main admin through NeoDash

People from NeoDash never become the main admin by themselves. If you are the main admin and also have a NeoDash account, you can link the two. Your NeoDash user is then signed in here as the main admin.

1. **Open this server once from NeoDash.** Use the NeoDash account you want to link, so that it appears in Dash.
2. **Sign in with your Dash password.** Linking does not work in a session that came through NeoDash.
3. **Choose the account.** Open the page **Security**, card **Sign in through NeoDash**, select the account and press **Continue**.
4. **Confirm.** Enter your Dash password and, if you use two-step verification, a code from the app or a recovery code. Press **Link the accounts**.

**What happens to the other account:** it is deleted in this panel. Its sessions end and its API tokens stop working. The account in NeoDash stays. Your own settings, the audit log and notes stay as they are.

**Undo it:** press **Remove the link** on the same card. Sessions that came in through NeoDash as the main admin end at once. If you signed in through NeoDash yourself, your Dash password is needed for this. The deleted account does not come back; when that NeoDash user opens the server again, they get a new one. Giving the main admin role to someone else also removes the link.

**Before you link, know this:**

- **Protect the NeoDash account.** Whoever controls that NeoDash user, or the NeoDash server, gets full control of this server. Dash asks for no password and no second step on this way in, so turn on two-step verification in NeoDash.
- **The link belongs to the user name.** If that user is deleted in NeoDash and someone creates one with the same name, the new person signs in here as the main admin. Remove the link before you delete the NeoDash user.
- **API tokens stay.** Tokens created while you were signed in through NeoDash keep working after you remove the link. Revoke the ones you do not need yourself.

## It does not work

- **Opening the server from NeoDash asks for a password.** The secrets differ on the two sides. Enter the same bridge secret in NeoDash and here.
- **People from NeoDash arrive as moderators.** That is the default: with `bridge.trust_neodash_roles` true in `config.yml`, admins stay admins and everyone else becomes a moderator.
