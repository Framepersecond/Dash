# Show a status page

A public page that tells players whether the server is up, with uptime and announcements. It fits servers that get many "is the server down?" questions: the page shows the real state, the uptime over 24 hours, 7 and 30 days, incidents and planned maintenance. Every widget is opt-in, and there is a JSON feed and an embeddable badge.

**The quick way:** press **Setup** at the top of any page in the panel (or *Let Dash set this up* on this goal in the Setup guide). Answer the questions, check the plan and press *Set it all up*. The steps below do the same by hand and explain the details.

## Steps

1. **Switch the status page on.** On the page **Status page** open the tab **Page and widgets** and switch on the page (`features.community-status.enabled`). Admins can do this.
2. **Choose what visitors see.** Each widget (players online, TPS, uptime, incidents, maintenance, the badge) has its own switch. Nothing is shown that you did not switch on.
3. **Announce a problem or planned maintenance.** Staff with the right to write incidents add them on the tab **Overview**. Visitors see them at the top of the page.
4. **Optional: give the public pages their own door** and **tell Dash the address players use.** Both are described in [Let players apply for the whitelist](whitelist-applications.md), steps 2 and 3, and in [Make the panel reachable from outside](reverse-proxy.md).

## What players see

The status page at `/status`.

## It does not work

- **The page says the server is offline although it runs.** The page is built from the live server state. If the panel was restarted a moment ago the numbers fill in after a minute; check the uptime tile on the tab **Overview**.
- **The page shows "not found" or only works for you.** See the causes in [Let players apply for the whitelist](whitelist-applications.md): the feature is off, the port is wrong, or the public website only listens on `127.0.0.1`.
