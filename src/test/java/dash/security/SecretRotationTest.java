package dash.security;

import dash.api.ApiKeyStore;
import dash.api.ApiScope;
import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.rotation.BridgePeer;
import dash.rotation.BridgeRotation;
import dash.rotation.SecretRotationModule;
import dash.rotation.SecretTools;
import dash.rotation.WebhookStore;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Wave 2 / H4: secret generation and format, fingerprints, NeoDash link parsing, webhook URL rule and masking, the bridge
 * rotation state machine against a fake NeoDash (success, refusal, lost answers, failed test with rollback, failed save,
 * unreachable rollback), and the module handlers (confirmation, rate limit, webhook test/save/override, no secret in
 * pages or audit, token age).
 */
final class SecretRotationTest {
    private static final String OLD = "OLDsecret_OLDsecret_OLDsecret_OLDsecret_1234";
    private static final String HOOK = "https://discord.com/api/webhooks/123456789012345678/AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-abcd";
    private static final String HOOK2 = "https://discord.com/api/webhooks/987654321098765432/ZyXwVuTsRqPoNmLkJiHgFeDcBa9876543210_-wxyz";

    private SecretRotationTest() {
    }

    static void run() throws Exception {
        generation();
        fingerprints();
        links();
        webhookRule();
        rotation();
        module();
        System.out.println("SecretRotationTest: all checks passed");
    }

    // ------------------------------------------------------------------ pure helpers

    private static void generation() {
        Set<String> seen = new HashSet<>();
        Set<Character> chars = new HashSet<>();
        for (int i = 0; i < 2000; i++) {
            String s = SecretTools.newSecret();
            check(s.length() == 64 && s.matches("[A-Za-z0-9_-]{64}"), "format of a generated secret: " + s.length());
            check(SecretTools.validSecret(s), "generated secret is valid");
            check(seen.add(s), "no duplicates");
            for (char c : s.toCharArray()) {
                chars.add(c);
            }
            check(new HashSet<>(s.chars().mapToObj(c -> (char) c).toList()).size() >= 20, "a secret uses many different characters");
        }
        check(chars.size() == 64, "all 64 URL-safe characters occur over many secrets");
        check(!SecretTools.validSecret(null) && !SecretTools.validSecret("") && !SecretTools.validSecret("short")
                && !SecretTools.validSecret("x".repeat(31)) && SecretTools.validSecret("x".repeat(32)) && !SecretTools.validSecret("x".repeat(257))
                && !SecretTools.validSecret("a".repeat(31) + " ") && !SecretTools.validSecret("a".repeat(31) + "+")
                && !SecretTools.validSecret("your-super-secret-key"), "secret format rules");
    }

    private static void fingerprints() {
        check(SecretTools.fingerprint("abc").equals("ba7816bf8f01cfea"), "fingerprint = first 16 hex of SHA-256 (vector)");
        check(SecretTools.fingerprint(" abc ").equals("ba7816bf8f01cfea"), "trimmed");
        check(SecretTools.fingerprint("").equals("Not configured") && SecretTools.fingerprint(null).equals("Not configured"), "blank");
        check(!SecretTools.fingerprint("abd").equals(SecretTools.fingerprint("abc")), "different secrets differ");
        check(!SecretTools.fingerprint(OLD).contains("OLD"), "no readable part");
    }

    private static void links() {
        SecretTools.NeoDashLink l = SecretTools.parseMasterUrl("http://127.0.0.1:18095/server?id=1&native=1");
        check(l != null && l.origin().equals("http://127.0.0.1:18095") && l.serverId() == 1, "master url");
        l = SecretTools.parseMasterUrl("https://nd.example.org/server?native=1&server_id=42");
        check(l != null && l.origin().equals("https://nd.example.org") && l.serverId() == 42, "https, server_id, no port");
        for (String bad : new String[] {null, "", "  ", "ftp://x/server?id=1", "http://u:p@host/server?id=1", "http://host/server", "http://host/server?id=0",
                "http://host/server?id=abc", "not a url", "http:///server?id=1", "javascript:alert(1)"}) {
            check(SecretTools.parseMasterUrl(bad) == null, "no link for: " + bad);
        }
    }

    private static void webhookRule() {
        check(SecretTools.webhookProblem(HOOK) == null, "valid webhook");
        check(SecretTools.webhookProblem("https://canary.discord.com/api/webhooks/123456789012345678/AbCdEfGhIjKlMnOpQrStUvWx") == null, "canary host");
        check(SecretTools.webhookProblem("https://discordapp.com/api/webhooks/123456789012345678/AbCdEfGhIjKlMnOpQrStUvWx") == null, "discordapp host");
        for (String bad : new String[] {null, "", "   ", "http://discord.com/api/webhooks/123456789012345678/AbCdEfGhIjKlMnOpQrStUvWx",
                "https://evil.example/api/webhooks/123456789012345678/AbCdEfGhIjKlMnOpQrStUvWx",
                "https://discord.com.evil.example/api/webhooks/123456789012345678/AbCdEfGhIjKlMnOpQrStUvWx",
                "https://evil.example/discord.com/api/webhooks/123456789012345678/AbCdEfGhIjKlMnOpQrStUvWx",
                "https://user@discord.com/api/webhooks/123456789012345678/AbCdEfGhIjKlMnOpQrStUvWx",
                "https://discord.com:8443/api/webhooks/123456789012345678/AbCdEfGhIjKlMnOpQrStUvWx",
                "https://discord.com/api/webhooks/123456789012345678/AbCdEfGhIjKlMnOpQrStUvWx?wait=true",
                "https://discord.com/api/webhooks/123456789012345678/AbCdEfGhIjKlMnOpQrStUvWx#x",
                "https://discord.com/api/webhooks/123456789012345678/short", "https://discord.com/api/webhooks/123456789012345678",
                "https://discord.com/api/webhooks/", "https://discord.com/api/webhooks/abc/AbCdEfGhIjKlMnOpQrStUvWx",
                "https://discord.com/api/webhooks/123456789012345678/../x/AbCdEfGhIjKlMnOpQrStUvWx",
                "https://discord.com/api/webhooks/123456789012345678/AbCdEfGhIjKlMnOpQrStUvWx\nHost: evil",
                "https://discord.com/api/webhooks/123456789012345678/AbCdEfGhIjKl MnOpQrStUvWx", "file:///etc/passwd", "discord.com/api/webhooks/1/2",
                "https://discord.com/api/webhooks/123456789012345678/" + "A".repeat(500)}) {
            check(SecretTools.webhookProblem(bad) != null, "rejected: " + bad);
        }
        String masked = SecretTools.maskWebhook(HOOK);
        check(masked.startsWith("https://discord.com/api/webhooks/123456") && masked.endsWith("abcd") && !masked.contains("AbCdEfGh") && !masked.contains("123456789012345678"),
                "masked webhook shows neither token nor full id: " + masked);
        check(SecretTools.maskWebhook("").isEmpty() && !SecretTools.maskWebhook("garbage-token-value").contains("garbage"), "mask of odd values");
    }

    // ------------------------------------------------------------------ the state machine

    private static final class FakePeer implements BridgePeer {
        String secret;               // what the "NeoDash" accepts now
        boolean down;                // nothing answers
        boolean refusePush;          // 403 on push
        boolean losePushAnswer;      // push applied (if applyOnLoss) but no answer
        boolean applyOnLoss;
        boolean readsPanel = true;   // NeoDash -> panel works with its stored secret
        boolean downAfterPush;       // NeoDash goes away right after the first push
        int pushes;
        final List<String> bearer = new ArrayList<>();

        FakePeer(String secret) {
            this.secret = secret;
        }

        @Override
        public boolean reachable(SecretTools.NeoDashLink link) {
            return !down;
        }

        @Override
        public Reply push(SecretTools.NeoDashLink link, String current, String fresh) {
            pushes++;
            bearer.add(current);
            if (down) {
                return Reply.down("ConnectException");
            }
            if (refusePush || !current.equals(secret)) {
                return new Reply(false, 403, false, "HTTP 403");
            }
            if (losePushAnswer) {
                if (applyOnLoss) {
                    secret = fresh;
                }
                return Reply.down("SocketTimeoutException");
            }
            secret = fresh;
            if (downAfterPush) {
                down = true;
            }
            return new Reply(true, 200, false, "");
        }

        @Override
        public Reply check(SecretTools.NeoDashLink link, String s) {
            if (down) {
                return Reply.down("ConnectException");
            }
            if (!s.equals(secret)) {
                return new Reply(false, 403, false, "HTTP 403");
            }
            return new Reply(true, 200, readsPanel, "");
        }
    }

    private static final class FakeStore implements BridgeRotation.Store {
        String value;
        boolean failSave;

        FakeStore(String value) {
            this.value = value;
        }

        @Override
        public String current() {
            return value;
        }

        @Override
        public boolean save(String s) {
            if (failSave) {
                return false;
            }
            value = s;
            return true;
        }
    }

    private static final SecretTools.NeoDashLink LINK = new SecretTools.NeoDashLink("http://127.0.0.1:18095", 1);

    private static void noSecretIn(BridgeRotation.Outcome out, String... secrets) {
        StringBuilder all = new StringBuilder(out.headline()).append(out.oldFingerprint()).append(out.newFingerprint());
        out.steps().forEach(s -> all.append(s.name()).append(s.detail()));
        for (String secret : secrets) {
            check(secret == null || secret.isEmpty() || !all.toString().contains(secret), "a secret value appears in the report");
        }
    }

    private static void rotation() {
        // local only
        FakeStore store = new FakeStore(OLD);
        BridgeRotation.Outcome out = new BridgeRotation(store, new FakePeer("x"), SecretTools::newSecret, null).rotate(null);
        check(out.success() && out.changed() && !out.rolledBack() && SecretTools.validSecret(out.manualSecret()) && out.manualSecret().equals(store.value)
                && !store.value.equals(OLD), "local rotation saves and returns the secret once");
        check(out.oldFingerprint().equals(SecretTools.fingerprint(OLD)) && out.newFingerprint().equals(SecretTools.fingerprint(store.value)), "fingerprints reported");
        noSecretIn(out, OLD);
        store = new FakeStore("");
        out = new BridgeRotation(store, new FakePeer("x"), SecretTools::newSecret, null).rotate(null);
        check(out.success() && SecretTools.validSecret(store.value), "local rotation also works when no secret was configured");
        store = new FakeStore(OLD);
        store.failSave = true;
        out = new BridgeRotation(store, new FakePeer("x"), SecretTools::newSecret, null).rotate(null);
        check(!out.success() && !out.changed() && store.value.equals(OLD) && out.manualSecret().isEmpty(), "failed local save changes nothing and shows no secret");
        out = new BridgeRotation(new FakeStore(OLD), new FakePeer("x"), () -> "short", null).rotate(null);
        check(!out.success() && !out.changed(), "a bad generator result is refused");
        out = new BridgeRotation(new FakeStore(OLD), new FakePeer("x"), () -> OLD, null).rotate(null);
        check(!out.success() && !out.changed(), "the same secret again is refused");

        // linked: success
        store = new FakeStore(OLD);
        FakePeer peer = new FakePeer(OLD);
        out = new BridgeRotation(store, peer, SecretTools::newSecret, null).rotate(LINK);
        check(out.success() && out.changed() && out.manualSecret().isEmpty(), "linked rotation succeeds and shows nothing");
        check(!store.value.equals(OLD) && store.value.equals(peer.secret), "both sides use the new secret");
        check(peer.bearer.get(0).equals(OLD), "the push was authenticated with the old secret");
        check(out.steps().stream().allMatch(BridgeRotation.Step::ok) && out.steps().stream().anyMatch(s -> s.name().equals("Test the connection")), "all steps ok incl. the test");
        noSecretIn(out, OLD, store.value);

        // push refused
        store = new FakeStore(OLD);
        peer = new FakePeer(OLD);
        peer.refusePush = true;
        out = new BridgeRotation(store, peer, SecretTools::newSecret, null).rotate(LINK);
        check(!out.success() && !out.changed() && store.value.equals(OLD) && peer.secret.equals(OLD), "refused push: nothing changed");
        peer = new FakePeer("some-other-secret-some-other-secret-1234");
        store = new FakeStore(OLD);
        out = new BridgeRotation(store, peer, SecretTools::newSecret, null).rotate(LINK);
        check(!out.success() && !out.changed() && store.value.equals(OLD) && peer.secret.startsWith("some-other"), "NeoDash with another secret: nothing changed");

        // NeoDash down
        store = new FakeStore(OLD);
        peer = new FakePeer(OLD);
        peer.down = true;
        out = new BridgeRotation(store, peer, SecretTools::newSecret, null).rotate(LINK);
        check(!out.success() && !out.changed() && store.value.equals(OLD) && out.headline().contains("Nothing was changed"), "NeoDash down: nothing changed");

        // answer lost
        store = new FakeStore(OLD);
        peer = new FakePeer(OLD);
        peer.losePushAnswer = true;
        out = new BridgeRotation(store, peer, SecretTools::newSecret, null).rotate(LINK);
        check(!out.success() && !out.changed() && store.value.equals(OLD) && peer.secret.equals(OLD), "push lost without effect: nothing changed");
        store = new FakeStore(OLD);
        peer = new FakePeer(OLD);
        peer.losePushAnswer = true;
        peer.applyOnLoss = true;
        out = new BridgeRotation(store, peer, SecretTools::newSecret, null).rotate(LINK);
        check(out.success() && store.value.equals(peer.secret) && !store.value.equals(OLD), "push applied but answer lost: resolved by asking NeoDash, rotation completes");

        // test fails -> rollback both
        store = new FakeStore(OLD);
        peer = new FakePeer(OLD);
        peer.readsPanel = false;
        out = new BridgeRotation(store, peer, SecretTools::newSecret, null).rotate(LINK);
        check(!out.success() && out.rolledBack() && !out.changed() && store.value.equals(OLD) && peer.secret.equals(OLD), "failed test: both sides back on the old secret");
        check(out.steps().stream().anyMatch(s -> s.name().equals("Roll back NeoDash") && s.ok()) && out.steps().stream().anyMatch(s -> s.name().equals("Roll back this panel") && s.ok())
                && out.steps().stream().anyMatch(s -> s.name().equals("Verify the old secret") && s.ok()), "rollback steps reported and verified");
        check(peer.bearer.size() >= 2 && !peer.bearer.get(1).equals(OLD), "the rollback push used the new secret");
        noSecretIn(out, OLD);

        // forced failure hook
        store = new FakeStore(OLD);
        peer = new FakePeer(OLD);
        out = new BridgeRotation(store, peer, SecretTools::newSecret, () -> true).rotate(LINK);
        check(out.rolledBack() && store.value.equals(OLD) && peer.secret.equals(OLD), "test hook forces the rollback path");

        // local save fails after the push
        store = new FakeStore(OLD);
        store.failSave = true;
        peer = new FakePeer(OLD);
        out = new BridgeRotation(store, peer, SecretTools::newSecret, null).rotate(LINK);
        check(!out.success() && peer.secret.equals(OLD) && store.value.equals(OLD), "local save failure rolls NeoDash back");

        // NeoDash vanishes right after the push: the rollback cannot be completed
        store = new FakeStore(OLD);
        peer = new FakePeer(OLD);
        peer.downAfterPush = true;
        out = new BridgeRotation(store, peer, SecretTools::newSecret, null).rotate(LINK);
        check(!out.success() && !out.rolledBack() && out.changed() && store.value.equals(peer.secret) && !store.value.equals(OLD),
                "unreachable rollback: both sides keep agreeing on the new secret, reported as incomplete");
        check(out.headline().contains("incomplete"), "headline says incomplete");

        // no valid old secret with a link
        out = new BridgeRotation(new FakeStore(""), new FakePeer(OLD), SecretTools::newSecret, null).rotate(LINK);
        check(!out.success() && !out.changed(), "linked rotation needs a valid current secret");
    }

    // ------------------------------------------------------------------ module

    private static void module() throws Exception {
        Path dir = Files.createTempDirectory("dash-rotation-test");
        try {
            Map<String, Object> config = new LinkedHashMap<>();
            config.put("bridge.secret", OLD);
            config.put("bridge.master_url", "http://127.0.0.1:18095/server?id=1&native=1");
            List<String> audit = new ArrayList<>();
            List<String> notes = new ArrayList<>();
            FeatureHost host = host(dir, config, audit, notes);
            FakePeer peer = new FakePeer(OLD);
            List<String> sent = new ArrayList<>();
            boolean[] webhookOk = {true};
            WebhookStore.Sender sender = (url, json, base) -> {
                sent.add(url + "|" + base);
                if (!webhookOk[0]) {
                    throw new java.io.IOException("down");
                }
                return 204;
            };
            AtomicLong clock = new AtomicLong(System.currentTimeMillis());
            ApiKeyStore tokens = ApiKeyStore.forFile(dir.resolve("api-keys.txt"));
            tokens.issueToken(new ApiKeyStore.TokenRequest("root", "Old script", Set.of(ApiScope.READ_STATUS), 365, List.of(), 0));
            SecretRotationModule module = new SecretRotationModule(peer, sender, clock::get);
            module.onEnable(host);
            FakeHooks hooks = new FakeHooks();
            hooks.list.add(new WebhookStore.Hook(HOOK, List.of("audit", "chat")));
            WebhookStore.Holder.install(hooks);
            try {
                check(module.navItems().size() == 1 && module.navItems().get(0).path().equals("/secret-rotation"), "nav entry");
                check(module.routes().stream().allMatch(FeatureModule.Route::mainAdminOnly), "every route is main-admin-only");
                check(module.routes().stream().allMatch(r -> r.permission().equals("dash.web.settings.write")), "permission");
                check(module.routes().stream().filter(r -> r.methods().contains("POST")).count() == 3, "three POST routes");

                // page: no secrets
                String html = call(module, "GET", "/secret-rotation", Map.of(), Map.of()).body();
                check(html.contains("This panel") && html.contains(SecretTools.fingerprint(OLD)) && html.contains("http://127.0.0.1:18095") && html.contains("server #1"), "page shows fingerprint and link");
                check(!html.contains(OLD) && !html.contains("AbCdEfGhIjKl") && !html.contains("123456789012345678"), "page shows no secret and no webhook token");
                check(html.contains("webhooks/123456") && html.contains("audit, chat"), "masked webhook with events");
                check(!html.contains("Rotation recommended"), "fresh token is not flagged");
                clock.addAndGet(100L * 86_400_000L);
                html = call(module, "GET", "/secret-rotation", Map.of(), Map.of()).body();
                check(html.contains("Old script") && html.contains("Rotation recommended") && html.contains("1 to rotate") && html.contains("/api-access"), "token older than 90 days is flagged");
                clock.addAndGet(-100L * 86_400_000L);

                // check connection
                FeatureResponse r = call(module, "POST", "/secret-rotation/bridge-check", Map.of(), Map.of());
                check(r.body().contains("m=linkok") && !r.body().contains("e=1"), "connection check ok");
                peer.readsPanel = false;
                r = call(module, "POST", "/secret-rotation/bridge-check", Map.of(), Map.of());
                check(r.body().contains("m=linkbad") && r.body().contains("e=1"), "connection check bad");
                peer.readsPanel = true;
                peer.down = true;
                r = call(module, "POST", "/secret-rotation/bridge-check", Map.of(), Map.of());
                check(r.body().contains("m=unreachable"), "connection check: unreachable");
                peer.down = false;
                check(audit.stream().anyMatch(s -> s.startsWith("BRIDGE_CONNECTION_CHECKED|")), "check audited");

                // confirmation
                r = call(module, "POST", "/secret-rotation/bridge-rotate", Map.of(), Map.of("confirm", "rotate"));
                check(r.body().contains("m=confirm") && config.get("bridge.secret").equals(OLD) && peer.pushes == 0, "wrong confirmation does nothing");

                // failed test -> rollback, via the hook
                config.put(SecretRotationModule.KEY_TEST_FAIL, true);
                r = call(module, "POST", "/secret-rotation/bridge-rotate", Map.of(), Map.of("confirm", "ROTATE"));
                check(r.status() == 200 && r.body().contains("both sides were rolled back") && config.get("bridge.secret").equals(OLD) && peer.secret.equals(OLD), "rollback through the page");
                config.remove(SecretRotationModule.KEY_TEST_FAIL);
                check(audit.stream().anyMatch(s -> s.startsWith("BRIDGE_ROTATION_ROLLED_BACK|")) && audit.stream().anyMatch(s -> s.startsWith("BRIDGE_ROTATION_STARTED|")), "rollback audited");

                // success
                r = call(module, "POST", "/secret-rotation/bridge-rotate", Map.of(), Map.of("confirm", "ROTATE"));
                String newSecret = String.valueOf(config.get("bridge.secret"));
                check(r.status() == 200 && r.body().contains("connection works") && !newSecret.equals(OLD) && newSecret.equals(peer.secret), "rotation through the page, both sides new");
                check(!r.body().contains(newSecret) && !r.body().contains(OLD), "linked rotation never shows a secret");
                check(audit.stream().anyMatch(s -> s.startsWith("BRIDGE_ROTATION_DONE|")), "success audited");
                check(audit.stream().noneMatch(s -> s.contains(newSecret) || s.contains(OLD)), "audit has no secret value");
                check(notes.stream().noneMatch(s -> s.contains(newSecret) || s.contains(OLD)), "notifications have no secret value");

                // rate limit: 5 per window, 4 used (3 checks + ... counts), exhaust
                int refused = 0;
                for (int i = 0; i < 8; i++) {
                    FeatureResponse x = call(module, "POST", "/secret-rotation/bridge-check", Map.of(), Map.of());
                    if (x.body().contains("m=rate")) {
                        refused++;
                    }
                }
                check(refused >= 3, "the wizard is rate limited");
                clock.addAndGet(11 * 60_000L);
                r = call(module, "POST", "/secret-rotation/bridge-check", Map.of(), Map.of());
                check(!r.body().contains("m=rate"), "the limit is a window");

                // local-only rotation shows the secret once
                config.put("bridge.master_url", "");
                config.put("bridge-secret", config.get("bridge.secret"));
                clock.addAndGet(11 * 60_000L);
                r = call(module, "POST", "/secret-rotation/bridge-rotate", Map.of(), Map.of("confirm", "ROTATE"));
                String local = String.valueOf(config.get("bridge.secret"));
                check(r.body().contains(local) && r.body().contains("shown only once") && config.get("bridge-secret").equals(local), "local rotation shows the new secret once and keeps the legacy key in step");
                check(audit.stream().noneMatch(s -> s.contains(local)), "audit has no local secret");
                html = call(module, "GET", "/secret-rotation", Map.of(), Map.of()).body();
                check(!html.contains(local) && html.contains("Not linked"), "the page does not show it again");

                // webhooks
                check(call(module, "POST", "/secret-rotation/webhook", Map.of(), Map.of("index", "0", "new_url", "https://evil.example/api/webhooks/1/2", "mode", "save"))
                        .body().contains("m=whinvalid") && sent.isEmpty() && hooks.list.get(0).url().equals(HOOK), "invalid URL is rejected before anything is sent");
                check(call(module, "POST", "/secret-rotation/webhook", Map.of(), Map.of("index", "5", "new_url", HOOK2, "mode", "save")).body().contains("m=whunknown"), "unknown index");
                check(call(module, "POST", "/secret-rotation/webhook", Map.of(), Map.of("index", "x", "new_url", HOOK2, "mode", "save")).body().contains("m=whunknown"), "bad index");
                r = call(module, "POST", "/secret-rotation/webhook", Map.of(), Map.of("index", "0", "new_url", HOOK2, "mode", "test"));
                check(r.body().contains("m=whtestok") && hooks.list.get(0).url().equals(HOOK) && sent.size() == 1, "test only does not save");
                webhookOk[0] = false;
                r = call(module, "POST", "/secret-rotation/webhook", Map.of(), Map.of("index", "0", "new_url", HOOK2, "mode", "save"));
                check(r.body().contains("m=whnotsaved") && r.body().contains("e=1") && hooks.list.get(0).url().equals(HOOK), "failed test: not saved");
                r = call(module, "POST", "/secret-rotation/webhook", Map.of(), Map.of("index", "0", "new_url", HOOK2, "mode", "save", "override", "1"));
                check(r.body().contains("m=whsavedoverride") && hooks.list.get(0).url().equals(HOOK2) && hooks.list.get(0).events().equals(List.of("audit", "chat")), "override saves and keeps the events");
                check(audit.stream().anyMatch(s -> s.startsWith("WEBHOOK_ROTATION_SAVED|") && s.contains("override=true")), "override audited");
                webhookOk[0] = true;
                r = call(module, "POST", "/secret-rotation/webhook", Map.of(), Map.of("index", "0", "new_url", HOOK, "mode", "save"));
                check(r.body().contains("m=whsaved") && hooks.list.get(0).url().equals(HOOK), "successful test saves");
                config.put(SecretRotationModule.KEY_TEST_WEBHOOK_BASE, "http://127.0.0.1:9");
                sent.clear();
                call(module, "POST", "/secret-rotation/webhook", Map.of(), Map.of("index", "0", "new_url", HOOK2, "mode", "test"));
                check(sent.size() == 1 && sent.get(0).endsWith("|http://127.0.0.1:9"), "the test override base is passed to the sender");
                check(audit.stream().noneMatch(s -> s.contains("AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-abcd") || s.contains("ZyXwVuTsRqPoNmLkJiHgFeDcBa9876543210_-wxyz")),
                        "audit never contains a webhook token");
                html = call(module, "GET", "/secret-rotation", Map.of(), Map.of()).body();
                check(!html.contains("AbCdEfGh") && !html.contains("ZyXwVuTs"), "page never contains a webhook token");

                // no store installed
                WebhookStore.Holder.uninstall(hooks);
                check(call(module, "POST", "/secret-rotation/webhook", Map.of(), Map.of("index", "0", "new_url", HOOK2, "mode", "save")).body().contains("m=whunavailable"), "no store: unavailable");
            } finally {
                WebhookStore.Holder.uninstall(hooks);
            }
        } finally {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private static final class FakeHooks implements WebhookStore {
        final List<Hook> list = new ArrayList<>();

        @Override
        public List<Hook> list() {
            return new ArrayList<>(list);
        }

        @Override
        public boolean replaceUrl(int index, String newUrl) {
            if (index < 0 || index >= list.size()) {
                return false;
            }
            list.set(index, new Hook(newUrl, list.get(index).events()));
            return true;
        }
    }

    private static FeatureHost host(Path dir, Map<String, Object> config, List<String> audit, List<String> notes) {
        return (FeatureHost) Proxy.newProxyInstance(SecretRotationTest.class.getClassLoader(), new Class<?>[] {FeatureHost.class}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "configString" -> {
                    Object v = config.get((String) args[0]);
                    return v == null ? args[1] : String.valueOf(v);
                }
                case "configBoolean" -> {
                    Object v = config.get((String) args[0]);
                    return v == null ? args[1] : Boolean.valueOf(String.valueOf(v));
                }
                case "configSet" -> {
                    config.put((String) args[0], args[1]);
                    return null;
                }
                case "dataDir" -> {
                    return dir;
                }
                case "audit" -> {
                    audit.add(args[0] + "|" + args[1] + "|" + args[2]);
                    return null;
                }
                case "notifyStaff" -> {
                    notes.add(args[0] + "|" + args[1]);
                    return null;
                }
                case "isMainAdmin" -> {
                    return "root".equalsIgnoreCase(String.valueOf(args[0]));
                }
                default -> {
                }
            }
            Class<?> type = method.getReturnType();
            if (type == boolean.class) {
                return false;
            }
            if (type == int.class || type == long.class) {
                return 0;
            }
            return null;
        });
    }

    private static FeatureResponse call(SecretRotationModule m, String method, String path, Map<String, String> query, Map<String, String> form) throws Exception {
        FeatureRequest request = new FeatureRequest(method, path, query, form, "", Map.of(), "root", "198.51.100.1", true, null, "");
        for (FeatureModule.Route route : m.routes()) {
            if (route.path().equals(path) && route.methods().contains(method)) {
                return route.handler().handle(request);
            }
        }
        throw new AssertionError("no route " + method + " " + path);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("SecretRotationTest: " + message);
        }
    }
}
