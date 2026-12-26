package dash.community;

import dash.feature.FeatureResponse;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * The faces ("heads") the public pages show next to a player name: a small JSON endpoint {@code {"ok":true,"name":"...","face":"data:image/png;base64,..."}}
 * that the page script loads while the visitor types. It exists so no visitor's browser has to ask a third-party avatar service
 * about the players being reported (names and IP addresses would leave the server), and so the pages also work on a LAN.
 *
 * <p>What it can and cannot do: it only ever answers with the 64x64 face that the panel's skin module produces (re-encoded PNG,
 * size capped, texture host fixed to {@code textures.minecraft.net}); it takes a Minecraft name (3-16 letters, digits,
 * underscores) and nothing else, never a URL or host, so there is nothing to forge a request with. Lookups: the server's own
 * textures first (online players, skin plugins), then Mojang's name lookup and session server, both behind a global limit and a
 * cache. Every answer costs the caller one hit of a per-address limit, and the page that serves it must itself refuse
 * visitors without a valid link or form token (anonymous probing is the page's job to prevent, see SupportModule).
 *
 * <p>The anonymous variant {@link #serveAnonymous} is for pages that have no token to ask for (the whitelist application and the
 * ban appeal, where the visitor is a stranger by definition). It adds what a token would have given: a stricter limit per address
 * ({@link #ANON_PER_ADDRESS}), a limit for all anonymous lookups together ({@link #ANON_GLOBAL}) and a short cache of the answer, so
 * the same name asked by many visitors is looked up once. It answers {@code {"ok":false}} for everything that is not a 3-16
 * character name without touching the skin source, takes no URL, host or any other parameter, and never fetches anything but the
 * texture host that the skin module has fixed. The Mojang lookup stays behind its own global limit ({@link #MOJANG_PER_MINUTE}).
 * Platform free: the face source is injected ({@code dash.ui.SkinModule::publicFace} in production).
 */
public final class PublicHeads {
    /** Returns the face of a player as a data URL, or null when the skin is unknown. */
    @FunctionalInterface
    public interface Faces {
        String face(UUID uuid, String name);
    }

    public static final int PER_ADDRESS = 40;
    public static final int MOJANG_PER_MINUTE = 20;
    /** Anonymous lookups: per address and minute, and for every visitor together (only lookups that are not answered from the cache count). */
    public static final int ANON_PER_ADDRESS = 30;
    public static final int ANON_GLOBAL = 120;
    private static final long FOUND_TTL = 30 * 60_000L;
    private static final long MISS_TTL = 10 * 60_000L;
    private static final long ANSWER_TTL = 2 * 60_000L;

    private static volatile PublicHeads shared;

    /** The instance the anonymous pages share, so their limits are shared too (one global budget for the whole server). */
    public static PublicHeads shared() {
        PublicHeads h = shared;
        if (h == null) {
            synchronized (PublicHeads.class) {
                h = shared;
                if (h == null) {
                    h = new PublicHeads();
                    shared = h;
                }
            }
        }
        return h;
    }

    private record Answer(String json, long until) {
    }

    private record Cached(UUID uuid, long until) {
    }

    private final KeyedLimiter perAddress;
    private final KeyedLimiter anonPerAddress;
    private final KeyedLimiter anonGlobal;
    private final KeyedLimiter mojangCalls;
    private final MojangClient mojang;
    private final Faces faces;
    private final LongSupplier clock;
    private final Map<String, Cached> names = new LinkedHashMap<>(64, .75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest) {
            return size() > 256;
        }
    };

    public PublicHeads() {
        this(System::currentTimeMillis, new MojangClient(), dash.ui.SkinModule::publicFace);
    }

    private final Map<String, Answer> answers = new LinkedHashMap<>(64, .75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Answer> eldest) {
            return size() > 256;
        }
    };

    public PublicHeads(LongSupplier clock, MojangClient mojang, Faces faces) {
        this.clock = clock;
        this.mojang = mojang;
        this.faces = faces;
        this.perAddress = new KeyedLimiter(PER_ADDRESS, 60_000L, 20_000, clock);
        this.anonPerAddress = new KeyedLimiter(ANON_PER_ADDRESS, 60_000L, 20_000, clock);
        this.anonGlobal = new KeyedLimiter(ANON_GLOBAL, 60_000L, 4, clock);
        this.mojangCalls = new KeyedLimiter(MOJANG_PER_MINUTE, 60_000L, 16, clock);
    }

    /**
     * The JSON answer for {@code name} (optionally with the player's known {@code uuid}, which the page took from its own link,
     * never from the visitor). Always a JSON body: {@code {"ok":false}} when there is no face.
     */
    public FeatureResponse serve(String ip, String name, String uuid) {
        if (!perAddress.allow("ip|" + ip)) {
            return FeatureResponse.json("{\"ok\":false}").withStatus(429).withHeader("Retry-After", Long.toString(perAddress.retryAfterSeconds("ip|" + ip)))
                    .withHeader("Cache-Control", "no-store");
        }
        String clean = NameRules.cleanName(name);
        String face = clean == null ? null : face(clean, uuid);
        String json = face == null ? "{\"ok\":false}"
                : "{\"ok\":true,\"name\":" + FeatureResponse.quote(clean) + ",\"face\":" + FeatureResponse.quote(face) + "}";
        return FeatureResponse.json(json).withHeader("Cache-Control", "no-store");
    }

    /**
     * The face for a stranger's typed name (no token): {@code {"ok":true,"name":...,"face":"data:image/png;base64,..."}} or
     * {@code {"ok":false}}. {@code name} is checked first: anything but 3-16 letters, digits or underscores is answered without any
     * lookup and without costing a limit hit. For a valid name the visitor's address pays one hit of {@link #ANON_PER_ADDRESS};
     * answers cached for two minutes are free of the global budget, new lookups also cost one of {@link #ANON_GLOBAL}. A
     * refusal is HTTP 429 with {@code Retry-After}, which the page shows as "the preview needs a short break".
     */
    public FeatureResponse serveAnonymous(String ip, String name) {
        String clean = NameRules.cleanName(name);
        if (clean == null) {
            return FeatureResponse.json("{\"ok\":false}").withHeader("Cache-Control", "no-store");
        }
        String ipKey = "anon|" + ip;
        if (!anonPerAddress.allow(ipKey)) {
            return refused(anonPerAddress.retryAfterSeconds(ipKey));
        }
        String key = NameRules.key(clean);
        long now = clock.getAsLong();
        synchronized (answers) {
            Answer hit = answers.get(key);
            if (hit != null && hit.until() > now) {
                return FeatureResponse.json(hit.json()).withHeader("Cache-Control", "no-store");
            }
        }
        if (!anonGlobal.allow("all")) {
            return refused(anonGlobal.retryAfterSeconds("all"));
        }
        String face = face(clean, null);
        String json = face == null ? "{\"ok\":false}"
                : "{\"ok\":true,\"name\":" + FeatureResponse.quote(clean) + ",\"face\":" + FeatureResponse.quote(face) + "}";
        synchronized (answers) {
            answers.put(key, new Answer(json, now + ANSWER_TTL));
        }
        return FeatureResponse.json(json).withHeader("Cache-Control", "no-store");
    }

    private static FeatureResponse refused(long retryAfterSeconds) {
        return FeatureResponse.json("{\"ok\":false}").withStatus(429).withHeader("Retry-After", Long.toString(Math.max(1, retryAfterSeconds)))
                .withHeader("Cache-Control", "no-store");
    }

    private String face(String name, String rawUuid) {
        UUID known = null;
        String normalized = NameRules.normalizeUuid(rawUuid);
        if (normalized != null) {
            known = UUID.fromString(normalized);
        }
        String face = null;
        try {
            if (known != null) {
                face = faces.face(known, name);
            }
            if (face == null) {
                face = faces.face(null, name);        // the server itself knows the player (online, skin plugin)
            }
            if (face == null && known == null) {
                UUID id = accountOf(name);            // a real account: Mojang's session server
                if (id != null) {
                    face = faces.face(id, name);
                }
            }
        } catch (RuntimeException ex) {
            return null;
        }
        return face;
    }

    /** The Mojang account behind a name, cached, behind a global limit; null when unknown or unavailable. */
    private UUID accountOf(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        long now = clock.getAsLong();
        synchronized (names) {
            Cached hit = names.get(key);
            if (hit != null && hit.until() > now) {
                return hit.uuid();
            }
        }
        if (!mojangCalls.allow("mojang")) {
            return null;
        }
        MojangClient.Lookup found = mojang.lookup(name);
        UUID id = null;
        if (found.kind() == MojangClient.Kind.FOUND) {
            String normalized = NameRules.normalizeUuid(found.uuid());
            id = normalized == null ? null : UUID.fromString(normalized);
        }
        if (found.kind() != MojangClient.Kind.UNAVAILABLE) {
            synchronized (names) {
                names.put(key, new Cached(id, now + (id == null ? MISS_TTL : FOUND_TTL)));
            }
        }
        return id;
    }
}
