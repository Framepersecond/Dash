package dash.ui;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The real skin of a player for the panel's 3D viewer and head icons, served from the panel's own origin.
 *
 * <p>Order: the textures the server itself knows (online players; also what skin plugins applied on offline-mode
 * servers), then - only for real online-mode (version 4) UUIDs - Mojang's session server. The PNG is fetched only from
 * {@code textures.minecraft.net}, capped in size, decoded and re-encoded (so the browser never receives bytes the
 * panel did not check), and cached in memory. The answer is JSON with {@code data:} URLs, so no third-party request
 * leaves the browser for players the server can resolve. Name-based services stay a browser-side fallback.
 *
 * <p>Platform free: the platform's lookup is found by class name ({@code dash.ui.PaperSkinSource} in Dash,
 * {@code dash.ui.ModSkinSource} in the mods); without one only the Mojang lookup runs.
 */
public final class SkinModule implements FeatureModule {
    public static final String ID = "skins";
    static final String PERMISSION = "dash.web.players.read";
    static final int MAX_PNG = 64 * 1024;
    static final int MAX_JSON = 32 * 1024;
    static final long HIT_TTL = 30 * 60_000L;
    static final long MISS_TTL = 10 * 60_000L;
    static final int CACHE_SIZE = 512;
    static final int MOJANG_PER_MINUTE = 30;
    private static final Pattern UUID_RE = Pattern.compile("[0-9a-fA-F]{8}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{12}");
    private static final Pattern NAME_RE = Pattern.compile("[.*]?[A-Za-z0-9_]{1,16}");
    private static final Pattern TEXTURE_URL = Pattern.compile("https?://textures\\.minecraft\\.net/texture/([0-9a-f]{16,128})");
    private static final Pattern PROPERTY_VALUE = Pattern.compile("\"name\"\\s*:\\s*\"textures\"\\s*,\\s*\"value\"\\s*:\\s*\"([A-Za-z0-9+/=]+)\"");
    private static final Pattern PROPERTY_VALUE_ANY = Pattern.compile("\"value\"\\s*:\\s*\"([A-Za-z0-9+/=]+)\"");
    private static final Pattern FACE_FIELD = Pattern.compile("\"face\":\"(data:image/png;base64,[A-Za-z0-9+/=]+)\"");
    private static final Pattern SKIN_URL = Pattern.compile("\"SKIN\"\\s*:\\s*\\{[^}]*?\"url\"\\s*:\\s*\"([^\"]+)\"");

    /** The platform's view of a player's textures. */
    public interface TextureSource {
        /** The skin URL or the base64 "textures" property of the player, or null when the server does not know it. */
        String textures(UUID uuid, String name) throws Exception;
    }

    /** Fetches a URL (tests replace the network). */
    public interface Fetcher {
        byte[] get(String url, int maxBytes) throws IOException;
    }

    /** One cached answer; {@code json} is what the endpoint returns. */
    private record CacheEntry(String json, long until) {
    }

    private final Map<String, CacheEntry> cache = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> eldest) {
            return size() > CACHE_SIZE;
        }
    };
    private final Deque<Long> mojangCalls = new ArrayDeque<>();
    private static volatile SkinModule active;
    private volatile TextureSource source;
    private volatile Fetcher fetcher;
    private volatile FeatureHost host;

    public SkinModule() {
        this(null, null);
    }

    /** For tests: a fixed texture source and network. */
    public SkinModule(TextureSource source, Fetcher fetcher) {
        this.source = source;
        this.fetcher = fetcher;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Player skins";
    }

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
        if (source == null) {
            source = platformSource();
        }
        if (fetcher == null) {
            fetcher = httpFetcher();
        }
        active = this;
    }

    @Override
    public void onDisable() {
        if (active == this) {
            active = null;
        }
    }

    /**
     * The 64x64 face of a player as a {@code data:image/png;base64,...} URL for the public pages (no session there), or null
     * when the skin is unknown or the module is not running. Same sources, size caps and cache as the panel endpoint: the
     * server's own textures first, then Mojang for a real online-mode UUID. The caller is responsible for rate limiting.
     */
    public static String publicFace(UUID uuid, String name) {
        SkinModule module = active;
        if (module == null || module.fetcher == null) {
            return null;
        }
        String clean = name == null || !NAME_RE.matcher(name.trim()).matches() ? null : name.trim();
        if (uuid == null && clean == null) {
            return null;
        }
        Matcher m = FACE_FIELD.matcher(module.json(uuid, clean));
        return m.find() ? m.group(1) : null;
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(ApiEndpoint.get("skin", PERMISSION, this::skin));
    }

    // ------------------------------------------------------------------ handler

    private FeatureResponse skin(FeatureRequest r) {
        UUID uuid = parseUuid(r.query("uuid"));
        String name = r.query("name");
        name = name == null || !NAME_RE.matcher(name.trim()).matches() ? null : name.trim();
        if (uuid == null && name == null) {
            return FeatureResponse.error(400, "A player UUID or name is required.");
        }
        return FeatureResponse.json(json(uuid, name));
    }

    /** The cached answer for a player, resolved on a miss. */
    private String json(UUID uuid, String name) {
        String key = uuid != null ? uuid.toString() : "n:" + name.toLowerCase(Locale.ROOT);
        long now = System.currentTimeMillis();
        synchronized (cache) {
            CacheEntry hit = cache.get(key);
            if (hit != null && hit.until() > now) {
                return hit.json();
            }
        }
        String json = resolve(uuid, name);
        boolean found = json.startsWith("{\"ok\":true");
        synchronized (cache) {
            cache.put(key, new CacheEntry(json, now + (found ? HIT_TTL : MISS_TTL)));
        }
        return json;
    }

    private String resolve(UUID uuid, String name) {
        String textureUrl = null;
        String via = "server";
        TextureSource s = source;
        if (s != null) {
            try {
                textureUrl = skinUrlOf(s.textures(uuid, name));
            } catch (Exception | LinkageError ex) {
                warn("Skin lookup on the server failed", ex);
            }
        }
        if (textureUrl == null && uuid != null && uuid.version() == 4 && mojangAllowed()) {
            via = "mojang";
            try {
                String profile = new String(fetcher.get("https://sessionserver.mojang.com/session/minecraft/profile/"
                        + uuid.toString().replace("-", "") + "?unsigned=true", MAX_JSON), StandardCharsets.UTF_8);
                Matcher m = PROPERTY_VALUE.matcher(profile);
                if (!m.find()) {
                    m = PROPERTY_VALUE_ANY.matcher(profile);
                    if (!m.find()) {
                        m = null;
                    }
                }
                textureUrl = m == null ? null : skinUrlOf(m.group(1));
            } catch (IOException | RuntimeException ex) {
                // unknown player, Mojang down or rate limited: the browser falls back to other services
            }
        }
        if (textureUrl == null) {
            return "{\"ok\":false}";
        }
        try {
            byte[] png = fetcher.get(textureUrl, MAX_PNG);
            String[] images = images(png);
            if (images == null) {
                return "{\"ok\":false}";
            }
            return "{\"ok\":true,\"source\":\"" + via + "\",\"skin\":\"data:image/png;base64," + images[0]
                    + "\",\"face\":\"data:image/png;base64," + images[1] + "\"}";
        } catch (IOException | RuntimeException ex) {
            return "{\"ok\":false}";
        }
    }

    // ------------------------------------------------------------------ helpers (public for tests)

    /** A dashed or plain UUID, or null. */
    public static UUID parseUuid(String raw) {
        if (raw == null) {
            return null;
        }
        String v = raw.trim();
        if (!UUID_RE.matcher(v).matches()) {
            return null;
        }
        v = v.replace("-", "");
        try {
            return UUID.fromString(v.substring(0, 8) + "-" + v.substring(8, 12) + "-" + v.substring(12, 16) + "-"
                    + v.substring(16, 20) + "-" + v.substring(20));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /**
     * The https skin URL on textures.minecraft.net from either a URL or a base64 "textures" property; null for anything
     * else (other hosts, malformed values).
     */
    public static String skinUrlOf(String texturesOrUrl) {
        if (texturesOrUrl == null || texturesOrUrl.isBlank()) {
            return null;
        }
        String v = texturesOrUrl.trim();
        if (!v.startsWith("http")) {
            try {
                String decoded = new String(Base64.getDecoder().decode(v), StandardCharsets.UTF_8);
                Matcher m = SKIN_URL.matcher(decoded);
                if (!m.find()) {
                    return null;
                }
                v = m.group(1).replace("\\/", "/");
            } catch (IllegalArgumentException ex) {
                return null;
            }
        }
        Matcher m = TEXTURE_URL.matcher(v);
        return m.matches() ? "https://textures.minecraft.net/texture/" + m.group(1) : null;
    }

    /**
     * Checks a skin PNG (64x64 or legacy 64x32) and returns {skin, face} as base64 PNGs: the skin re-encoded and a 64x64
     * face with the hat layer. Null when the bytes are not such an image.
     */
    public static String[] images(byte[] png) throws IOException {
        if (png == null || png.length < 8 || png.length > MAX_PNG || (png[0] & 0xff) != 0x89 || png[1] != 'P' || png[2] != 'N' || png[3] != 'G') {
            return null;
        }
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(png));
        if (img == null || img.getWidth() != 64 || (img.getHeight() != 64 && img.getHeight() != 32)) {
            return null;
        }
        BufferedImage skin = new BufferedImage(64, img.getHeight(), BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < 64; x++) {
                skin.setRGB(x, y, img.getRGB(x, y));
            }
        }
        // Legacy 64x32 skins: a hat layer without any transparent pixel is ignored, like the game does ("Notch hack").
        boolean useHat = img.getHeight() == 64;
        for (int y = 8; y < 16 && !useHat; y++) {
            for (int x = 40; x < 48 && !useHat; x++) {
                useHat = (skin.getRGB(x, y) >>> 24) < 128;
            }
        }
        BufferedImage face = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                int base = skin.getRGB(8 + x, 8 + y) | 0xff000000;
                int hat = useHat ? skin.getRGB(40 + x, 8 + y) : 0;
                int a = hat >>> 24;
                int rgb = a == 0 ? base : a == 255 ? hat : blend(base, hat, a);
                for (int dy = 0; dy < 8; dy++) {
                    for (int dx = 0; dx < 8; dx++) {
                        face.setRGB(x * 8 + dx, y * 8 + dy, rgb);
                    }
                }
            }
        }
        return new String[] {Base64.getEncoder().encodeToString(png(skin)), Base64.getEncoder().encodeToString(png(face))};
    }

    private static int blend(int base, int top, int a) {
        int r = (((top >> 16) & 0xff) * a + ((base >> 16) & 0xff) * (255 - a)) / 255;
        int g = (((top >> 8) & 0xff) * a + ((base >> 8) & 0xff) * (255 - a)) / 255;
        int b = ((top & 0xff) * a + (base & 0xff) * (255 - a)) / 255;
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    private static byte[] png(BufferedImage img) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(img, "png", out)) {
            throw new IOException("no PNG writer");
        }
        return out.toByteArray();
    }

    private boolean mojangAllowed() {
        long now = System.currentTimeMillis();
        synchronized (mojangCalls) {
            while (!mojangCalls.isEmpty() && mojangCalls.peekFirst() < now - 60_000L) {
                mojangCalls.pollFirst();
            }
            if (mojangCalls.size() >= MOJANG_PER_MINUTE) {
                return false;
            }
            mojangCalls.addLast(now);
            return true;
        }
    }

    private void warn(String message, Throwable error) {
        FeatureHost h = host;
        if (h != null) {
            h.warn(message, error);
        }
    }

    private static TextureSource platformSource() {
        for (String name : new String[] {"dash.ui.PaperSkinSource", "dash.ui.ModSkinSource"}) {
            try {
                Object o = Class.forName(name).getDeclaredConstructor().newInstance();
                if (o instanceof TextureSource ts) {
                    return ts;
                }
            } catch (ReflectiveOperationException | LinkageError ignored) {
                // not this platform
            }
        }
        return null;
    }

    /** Only the two Mojang hosts, https, no redirects, a short timeout and a size cap. */
    private static Fetcher httpFetcher() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        return (url, maxBytes) -> {
            URI uri = URI.create(url);
            String hostName = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if (!"https".equals(uri.getScheme()) || !("textures.minecraft.net".equals(hostName) || "sessionserver.mojang.com".equals(hostName))) {
                throw new IOException("host not allowed");
            }
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5)).header("User-Agent", "Dash-Panel").GET().build();
            try {
                HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream in = response.body()) {
                    if (response.statusCode() != 200) {
                        throw new IOException("HTTP " + response.statusCode());
                    }
                    byte[] data = in.readNBytes(maxBytes + 1);
                    if (data.length > maxBytes) {
                        throw new IOException("too large");
                    }
                    return data;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", ex);
            }
        };
    }
}
