# FAQ and troubleshooting

## The Setup guide

**Where is it?** Press **Setup** at the top of every page (on a phone: at the top of the menu). It opens over the page you are on. All goals one by one are in the menu under **Setup guide**. You need the right `dash.web.guide.read`; admins have it, moderators do not by default.

**Does it change settings?** The assistant does, but only after you saw the plan and pressed *Set it all up*. Each account can only change what it may change anyway, and every change is in the audit log. The guide with the single steps only opens pages and fields.

**Can I undo it?** Yes. *Undo everything* puts back what the last run changed. It works for admins until the next run or the next restart of the server.

**A step is ticked but I did not do it.** Some steps are already true on a fresh install (for example the NeoDash bridge is on by default, or old backups exist). The guide says *Dash found this set up* for those.

**A step has no check mark although I did it.** A few things cannot be read reliably (for example whether a Discord channel really receives messages). Those steps show no check mark on purpose; follow the "It does not work" section of the goal to verify.

**The invitation on the dashboard annoys me.** Press *Not now*. It only hides it for your own account, and it disappears for everyone once the assistant ran.

**Where can I read what is new?** Press **What's new** at the top of every page.

## Public pages

**I switched the feature on, but players get "not found".** Check the port first: with `public-site.enabled` the pages are on the public port (`8081`), not the panel port. Then check that the page's own first switch is on.

**Players cannot reach the public pages from outside.** `public-site.bind` is `127.0.0.1` by default. Put a reverse proxy in front ([guide](reverse-proxy.md)) or set the bind address to `0.0.0.0` and open the port.

**Links in kick messages point to the wrong address.** Set the public address on the page **Status page**, tab **Public address**, or open the panel once through the address your players use.

## Sign-in and security

**I lost my authenticator.** Use a recovery code. Otherwise the main admin resets your second factor on the page **Security**, or in the console.

**I locked myself out with the IP allow-list.** In the server console run `/dash allowlist off`. Next time use the preview on the page **IP allow-list** before saving.

## Reverse proxy

**The panel looks broken behind my proxy.** See [Make the panel reachable from outside](reverse-proxy.md): forward `Host` and `X-Forwarded-Proto`, and set `base-path` if you serve the panel below a sub-path.

## Still stuck?

Open an issue on the project page and describe what you did, what you expected and what the panel or the log said. Never paste secrets, tokens or webhook URLs.
