# Filter the chat

Dash can hide, replace or block bad words and mute repeat offenders, so you do not have to watch the chat all day. Ready-made word lists exist for several languages and age levels (modelled on USK and PEGI, not an official rating). Tricks like leetspeak and spacing are seen through, and your own rules always stay yours.

**The quick way:** press **Setup** at the top of any page in the panel (or *Let Dash set this up* on this goal in the Setup guide). Answer the questions, check the plan and press *Set it all up*. The steps below do the same by hand and explain the details.

## Steps

1. **Switch chat moderation on.** Open the page **Chat moderation** and use the switch at the top (`features.chat-moderation.enabled`). Admins can switch it on or off.
2. **Pick languages and who plays.** On the tab **Presets** choose the chat languages (`features.chat-moderation.preset.languages`), the age level and how strict the filter is, then save. Your own rules are not touched.
3. **Try a sentence before players do.** The tab **Rules** has a test box. Type a sentence and see what Dash would do with it, without sending anything to the chat.
4. **Know who was muted.** The tab **Mutes** lists the muted players and lets you unmute; *Latest offences* shows what was caught.

## It does not work

- **A bad word is not caught.** Check that the language of the word is ticked on the tab **Presets** and that the strictness is not *Relaxed*. You can add the word as your own rule on the tab **Rules**.
- **A harmless word is caught.** Add it to *Always allow* on the tab **Presets**, or lower the strictness. *Strict* can also hit words that only contain a bad word.
- **Nothing happens at all.** Chat moderation is switched off until an admin switches it on. The top of the page shows the state.
