package dash.pumpkin;

import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.ops.OpsUi;
import dash.security.SafeHttpDownloads;
import dash.web.M3;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** What the plugin store does differently on Pumpkin: the notice, the check before an installation and the plugins that were set aside. */
public final class PumpkinStore implements Listener {
    static final String NOTICE_TITLE = "Experimental: nothing is guaranteed";
    static final String NOTICE = "These plugins were made for Paper. Pumpkin translates them automatically when it starts. Many work, some only partly and some not at all.";
    static final String GUARD = "If the server does not come up with a new plugin, the plugin is set aside automatically at the next start.";
    static final String NO_GUARD = "Start this server with NeoDash, and a new plugin that keeps it from starting is set aside automatically.";
    static final String BACKUP = "Make a backup of your world before you try a new plugin.";
    static final String CARD = "Plugins on Pumpkin";
    static final String NONE = "No other plugins are installed yet.";
    static final String ASIDE = "The server did not come up while this plugin was new.";
    static final String ONE_BY_ONE = "Several plugins were new, and only one of them may be to blame. Try them again one at a time.";
    static final String TRY = "Try again";
    static final String RETRIED = "The plugin is back. Restart the server to try it again.";
    static final String REMOVED = "The plugin was deleted.";
    static final String GONE = "That did not work. The file is gone or a plugin with the same file name is installed.";
    static final String ERRORS = "{0} errors since the start";
    static final String ERROR = "1 error since the start";
    private static final String FAILED = "The plugin could not be checked. Nothing was installed.";
    static final List<String> TEXTS = List.of(NOTICE_TITLE, NOTICE, GUARD, NO_GUARD, BACKUP, CARD, NONE, ASIDE, ONE_BY_ONE, TRY, RETRIED, REMOVED, GONE, ERRORS, ERROR, FAILED,
            "Tested", "Not tested", "Paper build {0}", "Check and install", "Checking…", "Install anyway", "Delete this plugin?", "The file is removed from the server.", "Set aside",
            "Running", "Reports errors", "Did not start", "Restart needed", "Find plugins for Pumpkin", "Paper plugins that Pumpkin translates automatically. Every download is verified and checked first.");
    private static final Set<Path> CHECKS = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private PumpkinStore() {
    }

    // ------------------------------------------------------------------ server side

    public static void start(Plugin owner) {
        Bukkit.getPluginManager().registerEvents(new PumpkinStore(), owner);
        Path data = owner.getDataFolder().toPath();
        Bukkit.getScheduler().runTaskLaterAsynchronously(owner, () -> {
            try {
                PluginWatch.settled(root().resolve("plugins"), data, startedAt());
            } catch (IOException ex) {
                owner.getLogger().warning("Could not note that the server started: " + ex);
            }
        }, PluginWatch.SETTLED_SECONDS * 20);
    }

    public static void stop(Plugin owner) {
        try {
            PluginWatch.stopped(owner.getDataFolder().toPath());
        } catch (IOException ex) {
            owner.getLogger().warning("Could not note that the server stopped: " + ex);
        }
    }

    /**
     * Pumpkin passes "//set" on as "/set", and WorldEdit then does not feel addressed. The second slash comes back when only the command
     * with two slashes exists; "//size" stays "/size", because WorldEdit has both.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        String fixed = slashes(event.getMessage(), label -> {
            var known = Bukkit.getCommandMap().getKnownCommands();
            var command = known.get(label);
            return command != null && command == known.get("/" + label) && command.getName().startsWith("/");
        });
        if (!fixed.equals(event.getMessage())) {
            event.setMessage(fixed);
        }
    }

    static String slashes(String line, java.util.function.Predicate<String> onlyWithSlash) {
        if (line == null || line.length() < 2 || line.charAt(0) != '/' || line.charAt(1) == '/') {
            return line;
        }
        int end = line.indexOf(' ');
        String label = (end < 0 ? line.substring(1) : line.substring(1, end)).toLowerCase(Locale.ROOT);
        return onlyWithSlash.test(label) ? "/" + line : line;
    }

    private static Path root() {
        return dash.Compat.serverRoot().toPath().toAbsolutePath().normalize();
    }

    private static long startedAt() {
        return ManagementFactory.getRuntimeMXBean().getStartTime();
    }

    private static List<PluginWatch.Loaded> loaded() {
        List<PluginWatch.Loaded> out = new ArrayList<>();
        for (Plugin p : Bukkit.getPluginManager().getPlugins()) {
            out.add(new PluginWatch.Loaded(p.getName(), p.isEnabled()));
        }
        return out;
    }

    // ------------------------------------------------------------------ routes, see PumpkinModule

    /** Downloads a plugin of the store into a temporary file and says what to expect from it. Nothing is installed. */
    static FeatureResponse check(FeatureRequest r) {
        Path file = null;
        try {
            URI uri = URI.create(r.form("url") == null ? "" : r.form("url"));
            String sha512 = r.form("sha512") == null ? "" : r.form("sha512").toLowerCase(Locale.ROOT);
            if (!"https".equals(uri.getScheme()) || !"cdn.modrinth.com".equals(uri.getHost()) || !sha512.matches("[a-f0-9]{128}") || CHECKS.size() >= 3) {
                return failed();
            }
            file = Files.createTempFile("dash-check-", ".jar");
            CHECKS.add(file);
            SafeHttpDownloads.downloadPublicHttpsJar(uri.toString(), file);
            MessageDigest digest = MessageDigest.getInstance("SHA-512");
            try (var in = Files.newInputStream(file)) {
                byte[] buffer = new byte[65536];
                for (int n = in.read(buffer); n > 0; n = in.read(buffer)) {
                    digest.update(buffer, 0, n);
                }
            }
            if (!HexFormat.of().formatHex(digest.digest()).equals(sha512)) {
                return failed();
            }
            Set<String> names = new HashSet<>();
            loaded().forEach(l -> names.add(l.name().toLowerCase(Locale.ROOT)));
            for (Path jar : PluginWatch.jars(root().resolve("plugins"))) {
                PluginCheck.Result there = PluginWatch.check(jar, Set.of(), java(), game());
                if (there != null) {
                    names.add(there.name().toLowerCase(Locale.ROOT));
                }
            }
            return FeatureResponse.json(json(PluginCheck.check(file, names, java(), game(), PluginIndex.get().file(sha512), PluginIndex.get().project(r.form("slug")))));
        } catch (Exception ex) {
            return failed();
        } finally {
            if (file != null) {
                CHECKS.remove(file);
                try {
                    Files.deleteIfExists(file);
                } catch (IOException ignored) {
                    // a leftover in the temporary folder
                }
            }
        }
    }

    static String json(PluginCheck.Result r) {
        StringBuilder out = new StringBuilder("{\"success\":true,\"name\":").append(FeatureResponse.quote(r.name())).append(",\"level\":\"").append(r.level())
                .append("\",\"label\":").append(FeatureResponse.quote(r.level().label)).append(",\"notes\":[");
        for (int i = 0; i < r.notes().size(); i++) {
            out.append(i == 0 ? "" : ",").append(FeatureResponse.quote(r.notes().get(i)));
        }
        return out.append("]}").toString();
    }

    private static FeatureResponse failed() {
        return FeatureResponse.json("{\"success\":false,\"error\":" + FeatureResponse.quote(FAILED) + "}");
    }

    private static int java() {
        return Runtime.version().feature();
    }

    private static String game() {
        return dash.Compat.minecraftVersion();
    }

    static FeatureResponse retry(FeatureRequest r) {
        return change(r, "PUMPKIN_PLUGIN_RETRY", RETRIED, PluginWatch::retry);
    }

    static FeatureResponse remove(FeatureRequest r) {
        return change(r, "PUMPKIN_PLUGIN_DELETE", REMOVED, PluginWatch::remove);
    }

    private interface Change {
        boolean apply(Path root, String file) throws IOException;
    }

    private static FeatureResponse change(FeatureRequest r, String audit, String done, Change change) {
        String message = GONE;
        try {
            if (change.apply(root(), r.form("file"))) {
                message = done;
                r.host().audit(audit, "file=" + r.form("file"), r.user(), r.clientIp());
            }
        } catch (IOException | RuntimeException ex) {
            message = GONE;
        }
        return FeatureResponse.redirect("/plugin-browser?msg=" + URLEncoder.encode(message, StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------ parts of the store page

    public static String notice() {
        return notice(PluginWatch.guarded(root()));
    }

    static String notice(boolean guarded) {
        return "<div role=\"note\" style=\"display:flex;align-items:flex-start;gap:14px;padding:18px 20px;border-radius:28px;background:var(--warnc);color:var(--onwarnc)\">"
                + "<span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:28px\">science</span><div style=\"flex:1;min-width:0;display:flex;flex-direction:column;gap:4px;font-size:14px;line-height:20px\">"
                + "<strong style=\"font-size:16px\">" + M3.esc(NOTICE_TITLE) + "</strong><span>" + M3.esc(NOTICE) + "</span><span>" + M3.esc(guarded ? GUARD : NO_GUARD) + "</span><span>" + M3.esc(BACKUP) + "</span>"
                + (PluginIndex.get().size() == 0 ? "" : "<span>" + M3.esc(PluginIndex.COUNT.replace("{0}", String.valueOf(PluginIndex.get().size())).replace("{1}", String.valueOf(PluginIndex.get().working()))) + "</span>") + "</div></div>";
    }

    /** Then the list belongs to the top of the page. */
    public static boolean hasAside() {
        try {
            return !PluginWatch.jars(root().resolve("plugins").resolve(PluginWatch.ASIDE_DIR)).isEmpty();
        } catch (IOException ex) {
            return false;
        }
    }

    public static String card(boolean manage) {
        try {
            return card(PluginWatch.items(root(), startedAt(), loaded(), java(), game()), manage);
        } catch (IOException ex) {
            return "";
        }
    }

    static String card(List<PluginWatch.Item> items, boolean manage) {
        if (items.isEmpty()) {
            return M3.section("nutrition", CARD, null, M3.empty("extension", NONE, null));
        }
        StringBuilder b = new StringBuilder();
        if (items.stream().filter(it -> it.state() == PluginWatch.State.ASIDE).count() > 1) {
            b.append(line(M3.esc(ONE_BY_ONE)));
        }
        b.append("<div style=\"display:flex;flex-direction:column;gap:4px\">");
        for (int i = 0; i < items.size(); i++) {
            PluginWatch.Item it = items.get(i);
            boolean aside = it.state() == PluginWatch.State.ASIDE;
            b.append("<div style=\"padding:12px 14px;border-radius:").append(M3.stackRadius(i, items.size())).append(";background:var(--bg);display:flex;flex-direction:column;gap:6px;min-width:0\">")
                    .append("<div style=\"display:flex;align-items:center;gap:8px;flex-wrap:wrap\"><strong data-i18n-skip translate=\"no\" style=\"flex:1 1 120px;min-width:0;font-size:14px;overflow-wrap:anywhere\">").append(M3.esc(it.name())).append("</strong>")
                    .append(M3.chip(it.state().label, it.state().tone)).append("</div>");
            if (aside) {
                b.append(line(M3.esc(ASIDE)));
            }
            if (it.errors() > 0) {
                b.append(line(M3.esc(it.errors() == 1 ? ERROR : ERRORS.replace("{0}", String.valueOf(it.errors())))))
                        .append("<code data-i18n-skip translate=\"no\" style=\"font-size:11px;line-height:16px;color:var(--onv);overflow-wrap:anywhere\">").append(M3.esc(it.firstError())).append("</code>");
            }
            if (it.check() != null && it.state() != PluginWatch.State.RUNS) { // what works needs no guess
                for (String note : it.check().notes()) {
                    if (it.state() == PluginWatch.State.NEW || !note.equals(PluginCheck.CLEAN)) {
                        b.append(line(M3.esc(note)));
                    }
                }
            }
            if (aside && manage) {
                String file = M3.hidden("file", it.file());
                b.append("<div style=\"display:flex;gap:8px;flex-wrap:wrap;margin-top:4px\">")
                        .append(OpsUi.post("/pumpkin/retry", file + M3.button("tonal", "refresh", TRY, null)))
                        .append(OpsUi.post("/pumpkin/remove", file + M3.button("text", "delete", "Delete", M3.confirm("delete", "Delete this plugin?", "The file is removed from the server.", "Delete", true))))
                        .append("</div>");
            }
            b.append("</div>");
        }
        return M3.section("nutrition", CARD, null, b.append("</div>").toString());
    }

    private static String line(String html) {
        return "<div style=\"font-size:12px;line-height:17px;color:var(--onv);overflow-wrap:anywhere\">" + html + "</div>";
    }

    /** Runs before the form is sent: the check, then the question with its result. */
    public static String script() {
        return "<script>(function(){document.getElementById('browser-results').addEventListener('click',function(e){var b=e.target.closest('[data-pk-check]');if(!b)return;var f=b.form;\n"
                + "m3.busy(b,true);m3.toast('Checking…');\n"
                + "fetch(m3.url('/pumpkin/check'),{method:'POST',credentials:'same-origin',headers:{'Content-Type':'application/x-www-form-urlencoded','X-Requested-With':'dash-mutation','Accept':'application/json'},body:'url='+encodeURIComponent(f.download_url.value)+'&sha512='+encodeURIComponent(f.sha512.value)+'&slug='+encodeURIComponent(b.getAttribute('data-pk-check')||'')}).then(function(r){return r.json();}).then(function(d){m3.busy(b,false);\n"
                + " if(!d.success){m3.toast(d.error||'" + FAILED + "');return;}\n"
                + " var bad=d.level==='BAD',p=m3.ask({icon:bad?'warning':d.level==='CARE'?'science':'task_alt',title:d.label,body:' ',cta:bad?'Install anyway':'Install',danger:bad}),box=document.querySelector('[data-m3-dlg-body]');\n"
                + " box.style.textAlign='left';box.style.whiteSpace='normal';box.textContent='';\n"
                + " [d.name].concat(d.notes,['" + NOTICE_TITLE + "','" + BACKUP + "']).forEach(function(t,i,a){var x=document.createElement('div');x.textContent=t;x.style.cssText='margin-top:'+(i?8:0)+'px;'+(i===0||i===a.length-2?'font-weight:700;color:var(--on)':'');if(!i){x.setAttribute('translate','no');x.setAttribute('data-i18n-skip','');}box.appendChild(x);});\n"
                + " p.then(function(ok){if(ok)f.requestSubmit();});\n"
                + "}).catch(function(){m3.busy(b,false);m3.toast('" + FAILED + "');});});})();</script>";
    }
}
