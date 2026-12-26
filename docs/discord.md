# Get a message in Discord when something happens

Dash posts into a Discord channel: starts and stops, warnings, sign-in requests, Autopilot actions. You choose per webhook which events it receives: `audit`, `chat`, `server_start_stop`, `console_warnings`, `sso_requests` and `autopilot`.

**The quick way:** press **Setup** at the top of any page in the panel (or *Let Dash set this up* on this goal in the Setup guide). Answer the questions, check the plan and press *Set it all up*. The steps below do the same by hand and explain the details.

## Steps

1. **Create a webhook in Discord.** In Discord open the channel settings, *Integrations*, *Webhooks*, create one and copy its URL. It must be an address on `discord.com`.
2. **Add it to Dash.** On the page **Plugin Settings** open the tab **Webhooks**, press *Add webhook*, paste the URL and tick the events. Save the page.
3. **Optional: a message when Dash needs setup.** The key `setup-discord-webhook-url` in `config.yml` gets a message when the panel still waits for its first account.

**ForgeDash and FabricDash:** the page is called **Mod Settings** instead of **Plugin Settings**.

## It does not work

- **The URL is refused.** Only Discord webhook addresses are accepted. Copy the whole URL from Discord, starting with `https://discord.com/api/webhooks/`.
- **No message arrives.** Check that the events you want are ticked for that webhook and that the webhook still exists in Discord. A deleted webhook stays silent.
