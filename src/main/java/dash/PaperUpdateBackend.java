package dash;

import dash.data.IntelligenceManager;
import dash.update.UpdateBackend;
import dash.update.UpdateModels.ConsoleLine;
import dash.update.UpdateModels.ConsoleTail;
import dash.update.UpdateModels.InstalledPlugin;
import dash.update.UpdateModels.LabRun;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Paper adapter of the plugin update manager: installed plugins from the plugin manager, the console tail of the panel's
 * log appender, TPS from Paper, the isolated boot from the Intelligence module's Shadow Boot Lab (the lab runs without the
 * panel itself, so no second panel binds a port or sends notifications), and the restart through Bukkit.
 */
final class PaperUpdateBackend implements UpdateBackend {
    private final JavaPlugin plugin;
    private final IntelligenceManager intelligence;

    PaperUpdateBackend(JavaPlugin plugin, IntelligenceManager intelligence) {
        this.plugin = plugin;
        this.intelligence = intelligence;
    }

    @Override
    public List<InstalledPlugin> installed() {
        List<InstalledPlugin> out = new ArrayList<>();
        for (Plugin p : Bukkit.getPluginManager().getPlugins()) {
            out.add(new InstalledPlugin(p.getName(), p.getPluginMeta().getVersion(), jarOf(p), p.getDataFolder().toPath(), p.isEnabled()));
        }
        return out;
    }

    private static Path jarOf(Plugin p) {
        try {
            var source = p.getClass().getProtectionDomain().getCodeSource();
            if (source == null) {
                return null;
            }
            Path path = Path.of(source.getLocation().toURI());
            // Paper loads a remapped copy from plugins/.paper-remapped; the real jar is the file with the same name in plugins/.
            if (path.getParent() != null && path.getParent().getFileName() != null && path.getParent().getFileName().toString().equals(".paper-remapped")) {
                Path real = path.getParent().getParent().resolve(path.getFileName());
                if (Files.isRegularFile(real)) {
                    path = real;
                }
            }
            return Files.isRegularFile(path) && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar") ? path : null;
        } catch (URISyntaxException | RuntimeException ex) {
            return null;
        }
    }

    @Override
    public String minecraftVersion() {
        return Bukkit.getMinecraftVersion();
    }

    @Override
    public List<String> loaders() {
        return List.of("bukkit", "spigot", "paper", "purpur");
    }

    @Override
    public Path pluginsDir() {
        return plugin.getDataFolder().toPath().toAbsolutePath().normalize().getParent();
    }

    @Override
    public String ownPluginName() {
        return plugin.getName();
    }

    @Override
    public Path dataFolder(String pluginName) {
        Plugin p = Bukkit.getPluginManager().getPlugin(pluginName);
        return p != null ? p.getDataFolder().toPath() : pluginsDir().resolve(pluginName);
    }

    @Override
    public boolean isPluginEnabled(String pluginName) {
        return Bukkit.getPluginManager().isPluginEnabled(pluginName);
    }

    @Override
    public ConsoleTail console(long afterSeq) {
        List<ConsoleLine> lines = new ArrayList<>();
        long last = afterSeq;
        for (ConsoleLogAppender.Entry e : ConsoleLogAppender.getEntries(afterSeq)) {
            if ("CMD".equals(e.level())) {
                continue;
            }
            lines.add(new ConsoleLine(e.seq(), e.level(), e.display()));
            last = Math.max(last, e.seq());
        }
        return new ConsoleTail(lines, last);
    }

    @Override
    public double tps() {
        try {
            double[] tps = Bukkit.getTPS();
            return tps == null || tps.length == 0 ? -1 : Math.min(20.0, tps[0]);
        } catch (RuntimeException ex) {
            return -1;
        }
    }

    @Override
    public int onlinePlayers() {
        return Bukkit.getOnlinePlayers().size();
    }

    @Override
    public LabRun runLab(LabRequest request) {
        IntelligenceManager.LabOptions options = new IntelligenceManager.LabOptions(workspace -> prepareLab(workspace, request),
                List.of("cache", "versions"), request.timeoutSeconds(), request.settleSeconds(), 1024, 600_000);
        IntelligenceManager.LabResult r = intelligence.runLab(options);
        return new LabRun(r.reachedReady(), r.timedOut(), r.launched(), r.durationMillis(), r.lines(), r.note());
    }

    /** The lab gets the updated jars, and neither the panel nor the update staging (no second panel, no notifications). */
    private void prepareLab(Path workspace, LabRequest request) {
        Path plugins = workspace.resolve("plugins");
        try {
            Files.createDirectories(plugins);
            try (Stream<Path> stream = Files.list(plugins)) {
                for (Path p : stream.toList()) {
                    String name = p.getFileName().toString();
                    boolean ownJar = name.toLowerCase(Locale.ROOT).endsWith(".jar") && sameJar(p, plugin.getName());
                    boolean ownData = name.equals(plugin.getName());
                    boolean removed = request.removeJars().stream().anyMatch(name::equalsIgnoreCase);
                    if (ownJar || removed) {
                        Files.deleteIfExists(p);
                    } else if (ownData || name.startsWith(".dash")) {
                        deleteTree(p);
                    }
                }
            }
            for (var e : request.addJars().entrySet()) {
                Files.copy(e.getValue(), plugins.resolve(e.getKey()), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("The lab workspace could not be prepared: " + ex.getMessage(), ex);
        }
    }

    private static boolean sameJar(Path jar, String pluginName) {
        try (var zip = new java.util.zip.ZipFile(jar.toFile())) {
            var entry = zip.getEntry("plugin.yml");
            if (entry == null) {
                return false;
            }
            try (var in = zip.getInputStream(entry)) {
                String yml = new String(in.readNBytes(65_536), java.nio.charset.StandardCharsets.UTF_8);
                return yml.lines().anyMatch(l -> l.matches("^name:\\s*['\"]?" + java.util.regex.Pattern.quote(pluginName) + "['\"]?\\s*$"));
            }
        } catch (IOException | RuntimeException ex) {
            return false;
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (Stream<Path> stream = Files.walk(root)) {
            for (Path p : stream.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    @Override
    public boolean disablePlugin(String pluginName) {
        try {
            Plugin p = Bukkit.getPluginManager().getPlugin(pluginName);
            if (p == null || !p.isEnabled()) {
                return false;
            }
            Bukkit.getPluginManager().disablePlugin(p);
            return true;
        } catch (RuntimeException | LinkageError ex) {
            return false;
        }
    }

    @Override
    public void requestRestart(String reason, String actor) {
        boolean stopOnly = "stop".equalsIgnoreCase(plugin.getConfig().getString("features.plugin-updates.restart-mode", "restart"));
        Bukkit.getScheduler().runTask(plugin, () -> {
            Bukkit.broadcast(Component.text("[Dash] The server restarts in 10 seconds: " + reason, NamedTextColor.YELLOW));
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (stopOnly) {
                    Bukkit.shutdown();
                } else {
                    Bukkit.spigot().restart();
                }
            }, 200L);
        });
    }
}
