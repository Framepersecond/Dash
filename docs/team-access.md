# Give your team access

Moderators and admins sign in with their own accounts and only see what their role allows. Nobody shares a password, and every action is written to the audit log with the name of the person. A moderator can kick and ban; an admin can do everything except what only the main admin may do.

## Steps

1. **Create an invite code for a teammate.** On the page **Users** use the card *Invite a user*: choose the role and press *Generate invite code*. Your teammate enters the code on the sign-up page of the panel to create the account. The code works once and is short-lived. You need the right *Manage users, ranks and invites*.
2. **Check what each role may do.** On the page **Permissions** you see every right, and you can build your own roles. New moderators start with player, console and Guardian rights only.
3. **Look at what your team did.** The page **Audit Log** lists every action with the account name and the address it came from.

## It does not work

- **An invite link says it is not valid.** Invites are short-lived and work one time. Create a new one on the page **Users**.
- **A moderator cannot see a page.** The role lacks the right for it. Open **Permissions** and tick the right the page needs (the page tells you which one it asks for).
- **Someone signs in through NeoDash but has too few rights.** NeoDash signs the role of that person. When `bridge.trust_neodash_roles` is true, admins stay admins and everyone else becomes a moderator here.
