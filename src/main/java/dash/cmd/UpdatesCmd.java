package dash.cmd;

import dash.cmd.Ui.Level;
import dash.cmd.Ui.Role;
import dash.update.UpdateModels;
import dash.update.UpdateService;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/**
 * {@code /dash updates}: the plugin updates the last scan found, and a new scan for staff who may start one. Installing is not
 * done from chat: an update goes through the trial in the panel (lab boot, backup, rollback), the page is one click away.
 */
public final class UpdatesCmd implements Sub {
    static final int PAGE_SIZE = 6;

    @Override
    public String name() {
        return "updates";
    }

    @Override
    public boolean visible(Ctx c) {
        return c.access.can(Perm.UPDATES_READ) && UpdateService.current() != null;
    }

    @Override
    public String describe(Ctx c) {
        return c.t(c.platform.worded("Pending plugin updates, and scan for new ones", "Pending mod updates, and scan for new ones"));
    }

    @Override
    public String usage() {
        return "updates [page|scan]";
    }

    /** The plugins with a usable update in the last scan. */
    static List<UpdateModels.Row> pending(UpdateService service) {
        List<UpdateModels.Row> out = new ArrayList<>();
        UpdateModels.Discovery d = service.discovery();
        if (d != null) {
            for (UpdateModels.Row row : d.rows()) {
                if (row.status() == UpdateModels.Status.UPDATE && !row.denied()) {
                    out.add(row);
                }
            }
        }
        out.sort((a, b) -> a.plugin().name().compareToIgnoreCase(b.plugin().name()));
        return out;
    }

    @Override
    public void run(Ctx c, Args args, Out out) {
        UpdateService service = UpdateService.current();
        if (service == null) {
            out.add(c.ui.note(Level.WARN, c.t("The update manager is not running.")));
            return;
        }
        String sub = args.at(0).toLowerCase(Locale.ROOT);
        if (sub.equals("scan") || sub.equals("check")) {
            scan(c, out, service);
            return;
        }
        list(c, out, service, Pager.parsePage(sub));
    }

    private void list(Ctx c, Out out, UpdateService service, int page) {
        List<UpdateModels.Row> rows = pending(service);
        UpdateModels.Discovery d = service.discovery();
        Pager<UpdateModels.Row> pager = new Pager<>(rows, PAGE_SIZE, page);
        out.add(c.ui.divider());
        Line title = c.ui.title(c.t(c.platform.worded("Plugin updates", "Mod updates"))).text("  (" + pager.total() + ")", Palette.MUTED);
        out.add(title);
        if (d == null || d.checkedAt() <= 0) {
            out.add(c.ui.hint(c.t("No scan yet.")));
        } else {
            out.add(c.ui.hint(c.t("Last scan {0}", c.ago(d.checkedAt()))
                    + (d.error().isBlank() ? "" : " \u00B7 " + Fmt.clip(d.error(), 60))));
        }
        if (rows.isEmpty() && d != null && d.checkedAt() > 0) {
            out.add(c.ui.note(Level.OK, c.t(c.platform.worded("Every plugin is up to date.", "Every mod is up to date."))));
        }
        for (UpdateModels.Row r : pager.slice()) {
            Line l = Line.empty().add(c.ui.bullet(r.patchUpdate() ? Palette.OK : Palette.WARN)).bold(r.plugin().name(), Palette.TEXT);
            l.text("  " + r.currentVersion() + " \u00BB ", Palette.MUTED).text(r.latest() == null ? "?" : r.latest().versionNumber(), Palette.ACCENT_SOFT);
            if (!r.compatible()) {
                l.text("  " + c.t("may not fit this server"), Palette.WARN);
            }
            out.add(l);
        }
        Line footer = c.ui.pager(pager, "/dash updates");
        if (!footer.isEmpty()) {
            out.add(footer);
        }
        Line actions = Line.empty().text("  ", -1);
        String panel = c.panelUrl();
        if (!panel.isBlank() && !rows.isEmpty() && c.access.can(Perm.UPDATES_WRITE)) {
            actions.add(c.ui.link(c.t("Install in the panel"), Role.PRIMARY, panel + "/plugin-updates", c.t("Open in the panel"),
                    c.t(service.trialAvailable() ? "Updates are tried in a lab and backed up before they go live. That happens in the panel."
                            : "Updates are verified and backed up before they go live. That happens in the panel.")));
            actions.text(" ", -1);
        } else if (!panel.isBlank()) {
            actions.add(c.ui.link(c.t("Panel"), Role.NEUTRAL, panel + "/plugin-updates", c.t("Open in the panel"), null));
            actions.text(" ", -1);
        }
        if (c.access.can(Perm.UPDATES_WRITE)) {
            actions.add(c.ui.button(c.t("Scan now"), Role.SECONDARY, "/dash updates scan", c.t("Scan for updates"),
                    c.t(c.platform.worded("Asks Modrinth and GitHub about every plugin. This takes a moment.", "Asks Modrinth and GitHub about every mod. This takes a moment."))));
            actions.text(" ", -1);
        }
        actions.add(c.ui.button("\u2039 " + c.t("Hub"), Role.NEUTRAL, "/dash", c.t("Back"), null));
        out.add(actions);
    }

    private void scan(Ctx c, Out out, UpdateService service) {
        if (!c.access.can(Perm.UPDATES_WRITE)) {
            out.add(c.ui.note(Level.ERROR, c.t("You are not allowed to start a scan.")));
            return;
        }
        if (!c.allowChange()) {
            out.add(c.ui.note(Level.WARN, c.t("Slow down a little and try again in a minute.")));
            return;
        }
        out.add(c.ui.note(Level.INFO, c.t("Scanning for updates. This takes a moment.")));
        String who = c.access.actorName();
        Actor actor = c.actor;
        Ui ui = c.ui;
        Tr tr = c.tr;
        CmdPlatform platform = c.platform;
        CompletableFuture.runAsync(() -> {
            try {
                UpdateModels.Discovery d = service.discover(who, actor.console() ? "console" : "ingame", false);
                int n = 0;
                for (UpdateModels.Row row : d.rows()) {
                    if (row.status() == UpdateModels.Status.UPDATE && !row.denied()) {
                        n++;
                    }
                }
                List<Line> done = new ArrayList<>();
                if (!d.error().isBlank()) {
                    done.add(ui.note(Level.WARN, Fmt.clip(d.error(), 120)));
                }
                done.add(ui.note(n == 0 ? Level.OK : Level.INFO, n == 0 ? tr.t(platform.worded("Every plugin is up to date.", "Every mod is up to date."))
                        : tr.t(platform.worded("{0} plugin updates found.", "{0} mod updates found."), n)));
                if (n > 0) {
                    done.add(Ui.buttons(ui.button(tr.t("Show"), Role.PRIMARY, "/dash updates", tr.t(platform.worded("Plugin updates", "Mod updates")), null)));
                }
                platform.tell(actor, done);
            } catch (RuntimeException ex) {
                platform.tell(actor, List.of(ui.note(Level.ERROR, tr.t("The scan failed: {0}", ex.getClass().getSimpleName()))));
            }
        });
    }

    @Override
    public List<String> complete(Ctx c, Args args) {
        return args.size() <= 1 && c.access.can(Perm.UPDATES_WRITE) ? List.of("scan") : List.of();
    }
}
