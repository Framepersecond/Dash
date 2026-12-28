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
