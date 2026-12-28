# Plan restarts

A restart at fixed times, with a countdown that warns your players. It is good for a clean daily restart. Players are warned at the marks you choose (for example 5 minutes, 1 minute, 10 seconds), and you can wait for a quiet moment, skip the next restart or cancel one.

**The quick way:** press **Setup** at the top of any page in the panel (or *Let Dash set this up* on this goal in the Setup guide). Answer the questions, check the plan and press *Set it all up*. The steps below do the same by hand and explain the details.

## Steps

1. **Make sure a restart really restarts.** On Paper a restart runs the restart script of `spigot.yml` (`settings.restart-script`). Without that script the server only stops. A server that NeoDash 3.1.1 or newer started needs no script: NeoDash starts it again after every restart. After updating NeoDash, start the server once from NeoDash.
2. **Add a schedule.** On the page **Restarts** add a schedule (daily at a time, on weekdays, or once). Admins can change the schedule.
3. **Switch scheduled restarts on.** Schedules do nothing until the main switch is on (`features.restart-schedule.enabled`).
4. **Choose when players are warned.** The countdown tool shows exactly what players will read. The default marks are in the settings of the same page.

**ForgeDash and FabricDash:** there is no `spigot.yml`; a restart stops the server and your start script, host or a linked NeoDash has to start it again, so the guide cannot tick step 1 for you unless NeoDash is linked.

## It does not work

- **The server stops and does not come back.** There is no restart script, or NeoDash is older than 3.1.1, or the server was not started from NeoDash since its update. Set `settings.restart-script` in `spigot.yml` to your start script, or let your host or NeoDash start the server again.
- **The restart did not run at the time.** The main switch is off, the time zone of the schedule is not the one you expect, or the quiet-moment option is waiting for players to leave.
