# Let banned players appeal

Banned players tell their side on a form and you decide: unban or reject. A player can only appeal a ban that exists, and the form never reveals anything about other names. You see the ban details next to the appeal, an accepted appeal removes the ban, and a rejection can start a cooldown.

**The quick way:** press **Setup** at the top of any page in the panel (or *Let Dash set this up* on this goal in the Setup guide). Answer the questions, check the plan and press *Set it all up*. The steps below do the same by hand and explain the details.

## Steps

1. **Accept appeals on the public page.** On the page **Ban appeals** open the tab **Settings** and switch on *Accept appeals on the public page* (`features.ban-appeals.enabled`). Admins can do this.
2. **Tell banned players where to appeal.** With `features.ban-appeals.join-hint` on (the default) a banned player is told in the kick message where to appeal.
3. **Get every appeal as a ticket.** With `features.ban-appeals.ticket` on (the default) each appeal also becomes a ticket on the page **Tickets**, so appeals are handled where the rest of your support is.
4. **Make sure the public address is right.** See [Let players apply for the whitelist](whitelist-applications.md), step 3.

## What players see

The appeal form at `/appeal`.

## It does not work

- **The form says the player is not banned.** The form checks the real ban list. Check the name with `/banlist players` in the console. An IP ban is found through the IP the player used last.
- **The page shows "not found".** The feature is switched off, or the visitor uses the wrong port (see [Let players apply for the whitelist](whitelist-applications.md)).
