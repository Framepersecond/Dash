package dash.security;

import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureResponse;
import dash.ui.SkinModule;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/** Real player skins served from the panel's origin (issue #8: the player viewer showed Steve). */
public final class SkinModuleTest {
    private SkinModuleTest() {
    }

    private static final String TEX = "https://textures.minecraft.net/texture/0123456789abcdef0123456789abcdef";
    private static final UUID ONLINE = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final UUID OFFLINE = UUID.nameUUIDFromBytes("OfflinePlayer:Alex".getBytes(StandardCharsets.UTF_8));

    public static void run() throws Exception {
        check(SkinModule.parseUuid("069a79f444e94726a5befca90e38aaf5").equals(ONLINE), "plain UUID parsed");
        check(SkinModule.parseUuid(ONLINE.toString()).equals(ONLINE), "dashed UUID parsed");
        check(SkinModule.parseUuid("../../etc") == null && SkinModule.parseUuid("") == null, "junk UUID rejected");
        check(OFFLINE.version() == 3 && ONLINE.version() == 4, "test UUID versions");

        check(TEX.equals(SkinModule.skinUrlOf(TEX)), "texture URL kept");
        check(TEX.equals(SkinModule.skinUrlOf(TEX.replace("https", "http"))), "http texture URL upgraded to https");
        check(TEX.equals(SkinModule.skinUrlOf(property(TEX.replace("https", "http")))), "base64 textures property decoded");
        check(SkinModule.skinUrlOf("https://evil.example/texture/0123456789abcdef") == null, "other hosts rejected");
        check(SkinModule.skinUrlOf("https://textures.minecraft.net.evil.example/texture/0123456789abcdef") == null, "look-alike host rejected");
        check(SkinModule.skinUrlOf(property("https://evil.example/x.png")) == null, "property pointing elsewhere rejected");
        check(SkinModule.skinUrlOf("!!notbase64!!") == null, "junk property rejected");

        byte[] skin = skinPng(64, 0xffcc0000, 0x00000000);
        String[] out = SkinModule.images(skin);
        check(out != null, "64x64 skin accepted");
        BufferedImage face = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(out[1])));
        check(face.getWidth() == 64 && face.getHeight() == 64 && (face.getRGB(30, 30) & 0xffffff) == 0xcc0000, "face cropped and scaled");
        String[] hatted = SkinModule.images(skinPng(64, 0xffcc0000, 0xff00cc00));
        BufferedImage hf = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(hatted[1])));
        check((hf.getRGB(30, 30) & 0xffffff) == 0x00cc00, "hat layer drawn over the face");
        String[] legacy = SkinModule.images(skinPng(32, 0xffcc0000, 0xff000000));
        BufferedImage lf = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(legacy[1])));
        check(legacy != null && (lf.getRGB(30, 30) & 0xffffff) == 0xcc0000, "legacy opaque hat ignored");
        check(SkinModule.images("GIF89a....".getBytes(StandardCharsets.US_ASCII)) == null, "non-PNG rejected");
        check(SkinModule.images(png(new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB))) == null, "wrong size rejected");
        check(SkinModule.images(new byte[SkinModuleConstants.TOO_BIG]) == null, "oversized rejected");

        List<String> fetched = new CopyOnWriteArrayList<>();
        SkinModule.Fetcher net = (url, max) -> {
            fetched.add(url);
            if (url.startsWith("https://sessionserver.mojang.com/session/minecraft/profile/069a79f444e94726a5befca90e38aaf5")) {
                return ("{\"id\":\"069a79f444e94726a5befca90e38aaf5\",\"name\":\"Notch\",\"properties\":[{\"name\":\"textures\",\"value\":\""
                        + property(TEX) + "\"}]}").getBytes(StandardCharsets.UTF_8);
            }
            if (url.equals(TEX)) {
                return skin;
            }
            throw new IOException("404");
        };
        Map<String, String> serverKnows = new java.util.concurrent.ConcurrentHashMap<>();
        serverKnows.put("Alex", property(TEX));
        serverKnows.put("Mallory", "https://evil.example/skin.png");
        SkinModule m = new SkinModule((uuid, name) -> name == null ? null : serverKnows.get(name), net);
        Path dir = Files.createTempDirectory("dash-skin-test");
        FeatureHost host = UiPrefsModuleTest.host(dir);
        m.onEnable(host);
        for (FeatureModule.ApiEndpoint e : m.apiEndpoints()) {
            check("dash.web.players.read".equals(e.permission()) && e.methods().equals(java.util.Set.of("GET")), "read-only endpoint behind players.read");
        }

        FeatureResponse viaServer = get(m, host, Map.of("uuid", OFFLINE.toString(), "name", "Alex"));
        check(viaServer.body().startsWith("{\"ok\":true,\"source\":\"server\"") && viaServer.body().contains("data:image/png;base64,"),
                "server-known skin served for an offline-mode UUID: " + viaServer.body());
        check(fetched.equals(List.of(TEX)), "only the texture host was contacted: " + fetched);

        fetched.clear();
        FeatureResponse viaMojang = get(m, host, Map.of("uuid", ONLINE.toString(), "name", "Notch"));
        check(viaMojang.body().startsWith("{\"ok\":true,\"source\":\"mojang\""), "online-mode UUID resolved at Mojang");
        check(fetched.size() == 2, "profile + texture fetched");
        fetched.clear();
        get(m, host, Map.of("uuid", ONLINE.toString(), "name", "Notch"));
        check(fetched.isEmpty(), "second request answered from the cache");

        fetched.clear();
        UUID steve = UUID.nameUUIDFromBytes("OfflinePlayer:Steve2".getBytes(StandardCharsets.UTF_8));
        FeatureResponse none = get(m, host, Map.of("uuid", steve.toString(), "name", "Steve"));
        check("{\"ok\":false}".equals(none.body()) && fetched.isEmpty(), "offline-mode UUID never sent to Mojang");
        FeatureResponse evil = get(m, host, Map.of("name", "Mallory"));
        check("{\"ok\":false}".equals(evil.body()) && fetched.isEmpty(), "foreign skin URL from the server never fetched");
        check(get(m, host, Map.of("name", "bad name!")).status() == 400, "invalid name 400");
        check(get(m, host, Map.of()).status() == 400, "missing player 400");

        try (var walk = Files.walk(dir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
        System.out.println("SkinModuleTest: all checks passed");
    }

    private static final class SkinModuleConstants {
        static final int TOO_BIG = 64 * 1024 + 1;
    }

    private static FeatureResponse get(SkinModule m, FeatureHost host, Map<String, String> query) throws Exception {
        return UiPrefsModuleTest.api(m, host, "GET", "skin", query, "alice", false);
    }

    private static String property(String url) {
        return Base64.getEncoder().encodeToString(("{\"timestamp\":1,\"profileName\":\"x\",\"textures\":{\"SKIN\":{\"url\":\""
                + url + "\"}}}").getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] skinPng(int height, int faceColor, int hatColor) throws IOException {
        BufferedImage img = new BufferedImage(64, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 8; y < 16; y++) {
            for (int x = 8; x < 16; x++) {
                img.setRGB(x, y, faceColor);
            }
            for (int x = 40; x < 48; x++) {
                img.setRGB(x, y, hatColor);
            }
        }
        return png(img);
    }

    private static byte[] png(BufferedImage img) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("SkinModuleTest: " + message);
        }
    }
}
