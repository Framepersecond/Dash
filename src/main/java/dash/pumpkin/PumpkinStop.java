package dash.pumpkin;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/**
 * Stops Pumpkin. Its own remote stop and the one of PatchBukkit wait forever for tasks that only end with the console command, and
 * the signal to end is taken by Java, which would end the program without saving. So Dash says goodbye to the players, saves,
 * waits until the files are written, switches the plugins off and ends the program.
 */
public final class PumpkinStop {
    private static final long QUIET = 1_500;
    private static final long LONGEST = 60_000;
    private static final AtomicBoolean RUNNING = new AtomicBoolean();

    private PumpkinStop() {
    }

    public static void run(Plugin plugin) {
        if (!RUNNING.compareAndSet(false, true)) {
            return;
        }
        Thread thread = new Thread(() -> stop(plugin), "Dash-stop");
        thread.setDaemon(false);
        thread.start();
    }

    private static void stop(Plugin plugin) {
        plugin.getLogger().info("Stopping the server: saving the worlds.");
        try {
            onMain(plugin, () -> {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    p.kick(Component.translatable("multiplayer.disconnect.server_shutdown"));
                }
            });
            Thread.sleep(1_000); // Pumpkin keeps the data of a player when they leave
            long begin = System.currentTimeMillis();
            if (Pumpkin.save() != null) {
                PumpkinTicks.saveWorlds();
            }
            Path worlds = Pumpkin.worlds();
            long until = begin + LONGEST;
            Thread.sleep(QUIET);
            while (System.currentTimeMillis() < until && System.currentTimeMillis() - newest(worlds) < QUIET) {
                Thread.sleep(250);
            }
            onMain(plugin, () -> Bukkit.getPluginManager().disablePlugins());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (Exception | LinkageError ex) {
            plugin.getLogger().log(Level.WARNING, "The server stops, but not everything could be finished before", ex);
        }
        System.exit(0);
    }

    private static void onMain(Plugin plugin, Runnable run) throws Exception {
        CountDownLatch done = new CountDownLatch(1); // a future would end early: switching Dash off cancels its tasks
        Bukkit.getScheduler().runTask(plugin, () -> {
            try {
                run.run();
            } finally {
                done.countDown();
            }
        });
        if (!done.await(15, TimeUnit.SECONDS)) {
            plugin.getLogger().warning("The server is busy; it stops anyway.");
        }
    }

    /** When something in this folder was last written, 0 when there is nothing. */
    static long newest(Path folder) {
        long[] newest = {0};
        try {
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    newest[0] = Math.max(newest[0], attributes.lastModifiedTime().toMillis());
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException ex) {
                    return FileVisitResult.CONTINUE; // renamed while saving
                }
            });
        } catch (IOException ex) {
            return newest[0];
        }
        return newest[0];
    }
}
