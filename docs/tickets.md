# Get tickets from players

Players send questions, bug reports and player reports to you, and you answer them in the panel. A visitor picks a category, gets a private status link and sees your answer there. A player in game can also type `/dash ticket` (opens the form) or `/dash report`.

**The quick way:** press **Setup** at the top of any page in the panel (or *Let Dash set this up* on this goal in the Setup guide). Answer the questions, check the plan and press *Set it all up*. The steps below do the same by hand and explain the details.

## Steps

1. **Accept tickets on the public page.** On the page **Public tickets** switch on `enabled` (`features.public-support.enabled`) and save. Admins can do this. The player report form of the same page opens together with it.
2. **Get told about new tickets.** With `features.public-support.notify` on (the default) staff get a notification for each new ticket. You can also add a Discord message, see [Get a message in Discord](discord.md).
3. **Answer your first ticket.** Open the page **Tickets**, pick a ticket, write the answer and choose the status in the same step, for example *Waiting for the player*. Players can only answer while the status allows it.
4. **Make sure the public address is right.** See [Let players apply for the whitelist](whitelist-applications.md), step 3.

## What players see

The ticket form at `/support` and the player report form at `/report`.

## It does not work

- **A player says they never saw your answer.** Players see answers on their private status link only. Ask them to open the link they got after sending, or type `/dash tickets` in game, which lists their own tickets.
- **The page shows "not found".** The feature is switched off, or the visitor uses the wrong port (see [Let players apply for the whitelist](whitelist-applications.md)).
