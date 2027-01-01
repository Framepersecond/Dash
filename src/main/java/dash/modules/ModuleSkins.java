package dash.modules;

import dash.mcp.McpJson;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

/** The skins of Minecraft accounts, asked from Mojang by name and kept for a day. Only the name that was typed is sent. */
final class ModuleSkins {
    record Skin(String value, String signature) {
    }

    private record Kept(Skin skin, long at) {
    }

    private static final long DAY = 86_400_000L;
    private static final int MOST = 1000;

    private final Path file;
    private final Consumer<String> warn;
    private final Map<String, Kept> known = new ConcurrentHashMap<>();
    private volatile ExecutorService worker;
    private volatile boolean dirty;
    /** Replaced in tests. */
    Function<String, String> web = ModuleSkins::get;

    ModuleSkins(Path file, Consumer<String> warn) {
        this.file = file;
        this.warn = warn;
        if (file != null && Files.exists(file)) {
            try {
                McpJson.parseObject(Files.readString(file, StandardCharsets.UTF_8)).forEach((name, x) -> {
                    Map<String, Object> s = McpJson.asObject(x);
                    known.put(name, new Kept(new Skin(String.valueOf(s.get("value")), String.valueOf(s.get("signature"))), ((Number) s.get("at")).longValue()));
                });
            } catch (IOException | RuntimeException ex) {
                known.clear(); // everything in here can be asked again
            }
        }
    }

    /** The skin of an account; null in the result when there is no such account or Mojang does not answer. */
    CompletableFuture<Skin> find(String account) {
        String name = account.toLowerCase(Locale.ROOT);
        if (!name.matches("[a-z0-9_]{1,16}")) {
            return CompletableFuture.completedFuture(null);
        }
        Kept kept = known.get(name);
        if (kept != null && System.currentTimeMillis() - kept.at() < DAY) {
            return CompletableFuture.completedFuture(kept.skin());
        }
        CompletableFuture<Skin> out = new CompletableFuture<>();
        try {
            worker().execute(() -> {
                Skin skin = null;
                try {
                    skin = ask(name);
                } catch (RuntimeException ex) {
                    warn.accept("The skin of " + name + " could not be loaded: " + ex.getMessage());
                }
                if (skin != null) {
                    if (known.size() >= MOST) {
                        known.entrySet().stream().min(java.util.Comparator.comparingLong(e -> e.getValue().at())).ifPresent(e -> known.remove(e.getKey()));
                    }
                    known.put(name, new Kept(skin, System.currentTimeMillis()));
                    dirty = true;
                }
                out.complete(skin != null ? skin : kept == null ? null : kept.skin()); // an old skin is better than none
            });
        } catch (java.util.concurrent.RejectedExecutionException ex) {
            out.complete(null); // too many at once
        }
        return out;
    }

    private synchronized ExecutorService worker() {
        if (worker == null) {
            ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(50), r -> {
                Thread t = new Thread(r, "Dash skins");
                t.setDaemon(true);
                return t;
            });
            pool.allowCoreThreadTimeOut(true);
            worker = pool;
        }
        return worker;
    }

    private Skin ask(String name) {
        String account = web.apply("https://api.mojang.com/users/profiles/minecraft/" + name);
        Object id = account == null ? null : McpJson.parseObject(account).get("id");
        if (id == null || !id.toString().matches("[0-9a-f]{32}")) {
            return null;
        }
        String profile = web.apply("https://sessionserver.mojang.com/session/minecraft/profile/" + id + "?unsigned=false");
        java.util.List<Object> properties = profile == null ? null : McpJson.asArray(McpJson.parseObject(profile).get("properties"));
        for (Object p : properties == null ? java.util.List.of() : properties) {
            Map<String, Object> one = McpJson.asObject(p);
            if ("textures".equals(one.get("name")) && one.get("signature") != null) {
                return new Skin(String.valueOf(one.get("value")), String.valueOf(one.get("signature")));
            }
        }
        return null;
    }

    /** The answer, or null when there is none. */
    private static String get(String address) {
        try {
            HttpURLConnection c = (HttpURLConnection) URI.create(address).toURL().openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(5_000);
            c.setReadTimeout(5_000);
            c.setRequestProperty("Accept", "application/json");
            if (c.getResponseCode() != 200) {
                return null;
            }
            try (InputStream in = c.getInputStream()) {
                return new String(in.readNBytes(64 * 1024), StandardCharsets.UTF_8);
            }
        } catch (IOException ex) {
            throw new IllegalStateException(ex.getMessage(), ex);
        }
    }

    void write() {
        if (!dirty || file == null) {
            return;
        }
        dirty = false;
        Map<String, Object> out = new java.util.TreeMap<>();
        known.forEach((name, k) -> out.put(name, McpJson.obj("value", k.skin().value(), "signature", k.skin().signature(), "at", k.at())));
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, McpJson.write(out), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            warn.accept("The skins could not be saved: " + ex.getMessage());
        }
    }

    void stop() {
        write();
        ExecutorService w = worker;
        if (w != null) {
            w.shutdownNow();
            worker = null;
        }
    }
}
