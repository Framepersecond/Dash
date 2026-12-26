# Let players apply for the whitelist

Players fill in a form on your website, you approve them with one click and they can join. Nobody has to message you on Discord to be added. The form has protection against spam, staff see every application in the panel, and an approved player gets a private status link.

**The quick way:** press **Setup** at the top of any page in the panel (or *Let Dash set this up* on this goal in the Setup guide). Answer the questions, check the plan and press *Set it all up*. The steps below do the same by hand and explain the details.

## Steps

1. **Switch the server whitelist on.** Applications only matter when the server whitelist is on. On the page **Minecraft Settings** use the switch *Toggle whitelist*, or run `/whitelist on` in the console.
2. **Optional: give the public pages their own door.** On the page **Status page**, tab **Public website**, switch on *Serve the public pages on their own port*. Without it the public pages are served by the panel port, the same door your staff use. With it they get port `8081` (`public-site.port`) and the panel stays hidden from visitors. Only the main admin can change this.
3. **Tell Dash the address players use.** Links in kick messages, tickets and status mails need your public address, for example `https://play.example.org`. Dash learns it by itself when an admin opens the panel through that address. You can also type it on the tab **Public address** and press *Test address*. Whether an ADMIN may change it is decided by the main admin (right `dash.web.status.address`).
4. **Accept applications on the public page.** On the page **Whitelist applications** open the tab **Settings** and switch on *Accept applications on the public page* (`features.whitelist-apply.enabled`). Admins can do this. Until then the page answers "not found".
5. **Tell unknown players where to apply.** With `features.whitelist-apply.join-hint` on (it is on unless you switched it off), a player who is not whitelisted is told in the kick message where to apply.

## What players see

The application form at `/apply` (on the public port if you gave the public pages their own door).

## It does not work

- **The page shows "not found".** The feature is switched off, or the visitor uses the wrong port. Check that the first switch is on. If the public website has its own port, the link has to use it (`8081` unless you changed it).
- **It works for you but not for your players.** The public website listens on `127.0.0.1` by default, which only this machine can reach. Put a reverse proxy in front (see [Make the panel reachable from outside](reverse-proxy.md)), or set the bind address to `0.0.0.0` on the tab **Public website** and open the port in your firewall.
- **Links point to localhost or an internal address.** Dash has not learned your public address yet. Open the panel once through the address your players use, or type it on the tab **Public address**.
- **Approved players still cannot join.** The server whitelist is off, or the player typed another name. Approving adds the name to the server whitelist; check it with `/whitelist list` in the console.
