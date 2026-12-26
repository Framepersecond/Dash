package dash.cmd;

import dash.cmd.Ui.Level;
import dash.cmd.Ui.Role;

import java.util.List;
import java.util.Locale;

/** {@code /dash backup}: the newest backups and "back up now" (the panel's backup button), audited as the panel account. */
public final class BackupCmd implements Sub {
    static final int SHOWN = 6;

    @Override
    public String name() {
        return "backup";
    }

    @Override
    public List<String> aliases() {
        return List.of("backups");
    }

    @Override
    public boolean visible(Ctx c) {
        return c.access.can(Perm.BACKUPS_READ);
    }

    @Override
    public String describe(Ctx c) {
        return c.t("Newest backups, and back up now");
    }

    @Override
    public String usage() {
        return "backup [list|now]";
    }

    @Override
    public Line hubButton(Ctx c) {
        return c.ui.button(c.t("Backups"), Role.SECONDARY, "/dash backup", c.t("Backups"), c.t("The newest backups, and a button to back up now."));
    }

    @Override
    public void run(Ctx c, Args args, Out out) {
        String sub = args.at(0).toLowerCase(Locale.ROOT);
        switch (sub) {
            case "", "list" -> list(c, out);
            case "now", "create" -> now(c, out);
            default -> out.add(c.ui.note(Level.ERROR, c.t("Unknown backup command. Usage: /dash {0}", usage())));
        }
    }

    private void list(Ctx c, Out out) {
        List<CmdPlatform.Backup> backups = c.platform.backups(SHOWN);
        out.add(c.ui.divider());
        Line title = c.ui.title(c.t("Backups"));
        if (c.platform.backupBusy()) {
            title.text("  ", -1).text(c.t("a backup is running"), Palette.WARN);
        }
        out.add(title);
        if (backups.isEmpty()) {
            out.add(c.ui.hint(c.t("No backup yet.")));
        }
        long now = c.now();
        for (CmdPlatform.Backup b : backups) {
            Line l = Line.empty().add(c.ui.bullet(Palette.OK)).text(c.ago(b.timestamp()), Palette.TEXT);
            l.text("  \u00B7  ", Palette.FAINT).text(Fmt.bytes(b.size()), Palette.MUTED);
            l.text("  \u00B7  ", Palette.FAINT).text(Fmt.clip(b.name(), 36), Palette.FAINT);
            out.add(l);
        }
        Line actions = Line.empty().text("  ", -1);
        if (c.access.can(Perm.BACKUPS_CREATE)) {
            actions.add(c.ui.button(c.t("Back up now"), Role.PRIMARY, "/dash backup now", c.t("Back up now"),
                    c.t("Starts a backup in the background. You get a message when it is done.")));
            actions.text(" ", -1);
        }
        actions.add(c.ui.button("\u2039 " + c.t("Hub"), Role.NEUTRAL, "/dash", c.t("Back"), null));
        out.add(actions);
    }

    private void now(Ctx c, Out out) {
        if (!c.access.can(Perm.BACKUPS_CREATE)) {
            out.add(c.ui.note(Level.ERROR, c.t("You are not allowed to create backups.")));
            return;
        }
        if (c.platform.backupBusy()) {
            out.add(c.ui.note(Level.WARN, c.t("A backup is already running.")));
            return;
        }
        if (!c.allowChange()) {
            out.add(c.ui.note(Level.WARN, c.t("Slow down a little and try again in a minute.")));
            return;
        }
        c.access.audit("BACKUP_CREATE", "Manual backup started");
        out.add(c.ui.note(Level.INFO, c.t("Backup started. This can take a while.")));
        Actor who = c.actor;
        Tr tr = c.tr;
        Ui ui = c.ui;
        CmdPlatform platform = c.platform;
        platform.startBackup(result -> {
            boolean ok = result != null && !result.isBlank() && !result.startsWith("error: ");
            String detail = result == null ? "" : result.startsWith("error: ") ? result.substring(7) : result;
            platform.tell(who, List.of(ui.note(ok ? Level.OK : Level.ERROR, ok ? tr.t("Backup finished: {0}", detail) : tr.t("The backup failed: {0}", detail))));
        });
    }

    @Override
    public List<String> complete(Ctx c, Args args) {
        if (args.size() > 1) {
            return List.of();
        }
        return c.access.can(Perm.BACKUPS_CREATE) ? List.of("list", "now") : List.of("list");
    }
}
