package dash.security;

import dash.WebActionLogger;
import dash.WebAuth;
import dash.api.ApiKeyStore;
import dash.api.ApiScope;
import dash.feature.FeatureModule;
import dash.mfa.Base32;
import dash.mfa.Totp;
import dash.mfa.TwoFactorService;
import dash.neolink.OwnerLinkModule;
import dash.neolink.OwnerLinkService;
import dash.neolink.OwnerLinkStore;
import dash.sessions.DeviceTracker;
import dash.sessions.SessionAccess;
import dash.sessions.SessionsModule;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The link between the main admin and a NeoDash user: who may make it and how, what the merge removes and keeps, what a
 * sign-on through the link gives, and everything that must end it. Also the shared check of the signed sign-on links.
 */
final class OwnerLinkTest {
    private static final String OWNER = "Owner";
    private static final String NEO = "nd_alex";

    private OwnerLinkTest() {
    }

    static void run() throws Exception {
        Logger quiet = Logger.getLogger("owner-link-test");
        quiet.setLevel(Level.OFF);
        WebActionLogger.init(quiet);
        signatures();
        whoMayLink();
        merge();
        secondStep();
        signOn();
        endings();
        unclaimed();
        failedWrite();
        pages();
        System.out.println("OwnerLinkTest: all checks passed");
    }

    // ------------------------------------------------------------------ fixture

    private static final class Sessions implements SessionAccess {
        final List<Entry> open = new ArrayList<>();
        final DeviceTracker devices;

        Sessions(Path dir) {
            devices = new DeviceTracker(dir.resolve("devices.dat"), null, null, null);
        }

        void add(String id, String user, boolean bridge) {
            open.add(new Entry(id, user, "", "", 1L, 1L, Long.MAX_VALUE, bridge));
        }

        @Override
        public List<Entry> list(String user) {
            return open.stream().filter(e -> e.user().equalsIgnoreCase(user)).toList();
        }

        @Override
        public List<Entry> listAll() {
            return List.copyOf(open);
        }

        @Override
        public boolean revoke(String id) {
            return open.removeIf(e -> e.id().equals(id));
        }

        @Override
        public int revokeOthers(String user, String exceptId) {
            int before = open.size();
            open.removeIf(e -> e.user().equalsIgnoreCase(user) && !e.id().equals(exceptId));
            return before - open.size();
        }

        @Override
        public int revokeAll(String user) {
            return revokeOthers(user, null);
        }

        @Override
        public DeviceTracker devices() {
            return devices;
        }
    }

    private static final class Panel {
        final OpsTestKit.Host kit = new OpsTestKit.Host();
        final String password = "pw-" + java.util.UUID.randomUUID();
        final WebAuth auth = new WebAuth(kit.dir.toFile());
        final TwoFactorService twoFactor = TwoFactorService.forDir(kit.dir);
        final Sessions sessions = new Sessions(kit.dir);
        final OwnerLinkService service = new OwnerLinkService(auth, twoFactor, sessions, kit.host);

        Panel(boolean claimed) {
            twoFactor.setPasswordCheck(auth::check);
            if (claimed) {
                check(auth.register(OWNER, password), "the owner registers");
                check(auth.getMainAdmin().equals(OWNER), "the first admin is the main admin");
                check(auth.getOrCreateBridgeUserForSso(NEO).created(), "a NeoDash user knocks");
                check(auth.approveBridgeUserFromNeoDash(NEO, "ADMIN").success(), "NeoDash vouches for them");
            }
            sessions.add("own", OWNER, false);
            sessions.add("via", OWNER, true);
            sessions.add("neo", NEO, true);
        }

        String link(String session, String user, String pw) {
            return service.link(OWNER, session, user, pw, null, "203.0.113.4");
        }

        String file() throws Exception {
            return Files.readString(kit.dir.resolve("web-users.yml"), StandardCharsets.UTF_8);
        }

        void untouched(String what) {
            check(auth.ownerLink() == null && auth.getUsers().containsKey(NEO) && auth.linkedOwnerForSso(NEO) == null, what + " changes nothing");
        }

        boolean audited(String action) {
            return kit.audit.stream().anyMatch(line -> line.contains(action));
        }
    }

    // ------------------------------------------------------------------ sign-on signatures

    private static String hmac(String text, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static void signatures() throws Exception {
        String secret = java.util.UUID.randomUUID().toString();
        long now = 1_800_000_000_000L;
        String ts = Long.toString(now / 1000);
        String good = hmac(NEO + ":" + ts, secret);
        Map<String, Long> used = new HashMap<>();
        check(SsoSignature.verify("nd_other", ts, good, secret, now, used) == SsoSignature.Status.INVALID, "a signature is bound to the user");
        check(SsoSignature.verify(NEO, Long.toString(now / 1000 + 1), good, secret, now, used) == SsoSignature.Status.INVALID, "and to the time");
        check(SsoSignature.verify(NEO, ts, good, "another-secret", now, used) == SsoSignature.Status.INVALID, "and to the secret");
        check(SsoSignature.verify(NEO, ts, good.substring(1) + "0", secret, now, used) == SsoSignature.Status.INVALID, "a changed signature is refused");
        check(SsoSignature.verify(NEO, ts, good, " ", now, used) == SsoSignature.Status.INVALID, "no secret, no sign-on");
        check(SsoSignature.verify(NEO, "soon", good, secret, now, used) == SsoSignature.Status.INVALID, "the time must be a number");
        check(used.isEmpty(), "refused links do not fill the replay memory");
        check(SsoSignature.verify("ND_Alex ", ts, good, secret, now, used) == SsoSignature.Status.OK, "the name is signed in lower case");
        check(SsoSignature.verify(NEO, ts, good, secret, now + 1000, used) == SsoSignature.Status.REPLAYED, "a link works once");
        check(SsoSignature.verify(NEO, ts, good, secret, now + 301_000, used) == SsoSignature.Status.EXPIRED, "and only for five minutes");
        check(SsoSignature.verify(NEO, Long.toString(Long.MIN_VALUE), good, secret, now, used) == SsoSignature.Status.EXPIRED, "absurd times are refused");
        String ahead = Long.toString(now / 1000 + 290);
        String early = hmac(NEO + ":" + ahead, secret);
        check(SsoSignature.verify(NEO, ahead, early, secret, now, used) == SsoSignature.Status.OK, "a clock that runs ahead is fine");
        check(SsoSignature.verify(NEO, ahead, early, secret, now + 400_000, used) == SsoSignature.Status.REPLAYED,
                "a link stamped in the future cannot be used again after five minutes");

        String grant = hmac(NEO + ":" + ts + ":ADMIN", secret);
        check(SsoSignature.grant(NEO, ts, "admin", grant, secret) == SsoSignature.Grant.VALID, "a role is signed too");
        check(SsoSignature.grant(NEO, ts, null, null, secret) == SsoSignature.Grant.ABSENT, "a role may be missing");
        check(SsoSignature.grant(NEO, ts, "MODERATOR", grant, secret) == SsoSignature.Grant.BROKEN, "a changed role is noticed");
        check(SsoSignature.grant(NEO, ts, "ADMIN", null, secret) == SsoSignature.Grant.BROKEN, "a role without a signature is noticed");

        String neo = "https://neo.example/server?id=1", back = "https://neo.example/server/restart-from-plugin?id=1";
        String evil = "https://evil.example/?id=1";
        String ret = hmac(NEO + ":" + ts + ":ret:" + neo + "\n" + back, secret);
        check(SsoSignature.mayStoreUrls(NEO, ts, neo, back, ret, secret, ""), "addresses NeoDash signed may be saved");
        check(!SsoSignature.mayStoreUrls(NEO, ts, evil, back, ret, secret, ""), "a changed address breaks that signature");
        check(!SsoSignature.mayStoreUrls(NEO, ts, neo, evil, ret, secret, neo), "also the restart address");
        check(!SsoSignature.mayStoreUrls(NEO, ts, evil, "", null, secret, ""), "an unsigned address is not taken when none is set");
        check(!SsoSignature.mayStoreUrls(NEO, ts, evil, evil, null, secret, neo), "nor instead of the known NeoDash");
        check(!SsoSignature.mayStoreUrls(NEO, ts, "https://neo.example@evil.example/", "", null, secret, neo), "nor with a trick in the address");
        check(!SsoSignature.mayStoreUrls(NEO, ts, "https://neo.example:8443/", "", null, secret, neo), "another port is another place");
        check(SsoSignature.mayStoreUrls(NEO, ts, "https://NEO.example:443/server?id=2", back, null, secret, neo), "an older NeoDash at the known place still works");
    }

    // ------------------------------------------------------------------ making the link

    private static void whoMayLink() throws Exception {
        Panel p = new Panel(true);
        check("password".equals(p.link("own", NEO, "wrong-password-123")), "a wrong password is refused");
        check("password".equals(p.link("own", NEO, null)), "a missing password is refused");
        p.untouched("a wrong password");
        check("session".equals(p.link("via", NEO, p.password)), "a session from NeoDash cannot link, even with the password");
        check("session".equals(p.link("neo", NEO, p.password)), "somebody else's session does not count");
        check("session".equals(p.link("", NEO, p.password)), "an unknown session does not count");
        p.untouched("a session from NeoDash");
        check("not_main".equals(p.service.link(NEO, "neo", NEO, p.password, null, "")), "another admin cannot link");
        check("not_main".equals(p.service.link("owner", "own", NEO, p.password, null, "")), "a look-alike name is not the main admin");
        check("not_main".equals(p.auth.linkOwner(NEO, NEO)) && "not_main".equals(p.auth.linkOwner(null, NEO)), "the store checks the main admin itself");
        check("account".equals(p.link("own", "nd_nobody", p.password)), "the account must exist");
        check("account".equals(p.link("own", OWNER, p.password)), "the main admin cannot be linked with themself");
        check(p.auth.register("Local", "pw-" + java.util.UUID.randomUUID()), "a local admin");
        check("account".equals(p.link("own", "Local", p.password)) && "account".equals(p.auth.linkOwner(OWNER, "Local")), "a local account is refused");
        check(p.auth.getUsers().containsKey("Local"), "and stays");
        p.kit.config.put("bridge.enabled", false);
        check("bridge_off".equals(p.link("own", NEO, p.password)), "no link while NeoDash is switched off");
        p.kit.config.put("bridge.enabled", true);
        p.untouched("every refused attempt");
        check(p.audited("MAIN_ADMIN_LINK_REFUSED"), "refused attempts are in the audit log");
        check(p.kit.audit.stream().noneMatch(line -> line.contains(p.password)), "never with the password");
        for (int i = 0; i < 5; i++) {
            p.link("own", NEO, "wrong-password-123");
        }
        check("locked".equals(p.link("own", NEO, p.password)), "guessing locks, also for the right password");
        p.untouched("a locked attempt");

        for (FeatureModule.Route route : new OwnerLinkModule().routes()) {
            check(route.mainAdminOnly(), route.path() + " is for the main admin only");
            check(route.methods().equals(Set.of(route.path().endsWith("neodash-link") ? "GET" : "POST")), route.path() + " changes nothing by GET");
        }
        OwnerLinkModule module = new OwnerLinkModule();
        check(module.actions().isEmpty() && module.apiEndpoints().isEmpty(), "no action and no API way to link");
    }

    private static void merge() throws Exception {
        Panel p = new Panel(true);
        // Two spellings of one NeoDash name are the same person.
        check(p.auth.getOrCreateBridgeUserForSso("nd_Alex").created(), "another spelling");
        p.auth.setUserLanguage(NEO, "de");
        ApiKeyStore keys = ApiKeyStore.forFile(p.kit.dir.resolve("api-keys.txt"));
        ApiKeyStore.IssuedKey theirs = keys.issueToken(new ApiKeyStore.TokenRequest(NEO, "bot", Set.of(ApiScope.values()[0]), 30, List.of(), 60));
        ApiKeyStore.IssuedKey own = keys.issueToken(new ApiKeyStore.TokenRequest(OWNER, "mine", Set.of(ApiScope.values()[0]), 30, List.of(), 60));
        String enrol = p.twoFactor.beginTotp(NEO, "t").secretBase32();
        check(p.twoFactor.confirmTotp(NEO, code(enrol, 0), "") != null, "the NeoDash account has a second step here");
        List<String> dropped = new ArrayList<>();
        OwnerLinkStore.Holder.install(p.auth, dropped::add);
        check(p.link("own", NEO, p.password) == null, "the main admin links");
        OwnerLinkStore.Holder.uninstall(p.auth);

        check(!p.auth.getUsers().containsKey(NEO) && !p.auth.getUsers().containsKey("nd_Alex"), "the NeoDash account is gone in every spelling");
        check(p.auth.ownerLink() != null && p.auth.ownerLink().neoUser().equals(NEO) && p.auth.ownerLink().since() > 0, "the link is stored");
        check(new WebAuth(p.kit.dir.toFile()).ownerLink() != null, "and survives a restart");
        check(p.sessions.list(NEO).isEmpty(), "its sessions ended");
        check(p.sessions.list(OWNER).stream().anyMatch(e -> e.id().equals("own")), "the main admin stays signed in");
        check(keys.find(theirs.key().id()).orElseThrow().revoked(), "its API token is revoked");
        check(!keys.find(own.key().id()).orElseThrow().revoked(), "the main admin's token stays");
        check(!p.twoFactor.hasAnyMethod(NEO) && !p.twoFactor.hasAnyMethod(OWNER), "its second step is dropped, not carried over");
        check(dropped.equals(List.of(NEO)), "lent rights are dropped");
        check(p.auth.getUserLanguage(OWNER).equals("de"), "a language the main admin never chose is taken over");
        check(p.auth.check(OWNER, p.password), "the main admin's password is unchanged");
        check(p.audited("MAIN_ADMIN_LINKED"), "the link is in the audit log");
        check(p.sessions.devices().alerts(OWNER).stream().anyMatch(a -> a.kind().equals("neodash-link") && !a.seen()), "the main admin gets an alert");
        check("already".equals(p.link("own", NEO, p.password)), "there is only one link");
        check(p.auth.getOrCreateBridgeUserForSso("nd_other").created() && "already".equals(p.link("own", "nd_other", p.password)), "also for another user");

        Panel q = new Panel(true);
        q.auth.setUserLanguage(NEO, "de");
        q.auth.setUserLanguage(OWNER, "fr");
        String strong = "pw-" + java.util.UUID.randomUUID();
        check(q.auth.nameTaken(OWNER.toUpperCase()) && !q.auth.register(OWNER.toUpperCase(), strong) && !q.auth.register(OWNER.toLowerCase(), strong),
                "nobody becomes the main admin with the same name in other letters");
        check(q.auth.register("nd_ALEX", "pw-" + java.util.UUID.randomUUID()), "a local account with the same name");
        check("same_name".equals(q.link("own", NEO, q.password)), "a local account of the same name is never swept away");
        check(q.auth.deleteUserSafe(OWNER, "nd_ALEX").success() && q.link("own", NEO, q.password) == null, "without it the link works");
        check(q.auth.getUserLanguage(OWNER).equals("fr"), "the main admin's own settings win");
    }

    private static String code(String secret, long offset) {
        return Totp.code(Base32.decode(secret), System.currentTimeMillis() / 30_000L + offset);
    }

    private static void secondStep() {
        Panel p = new Panel(true);
        String secret = p.twoFactor.beginTotp(OWNER, "t").secretBase32();
        List<String> recovery = p.twoFactor.confirmTotp(OWNER, code(secret, 0), "");
        check(recovery != null, "the main admin has a second step");
        check("code".equals(p.link("own", NEO, p.password)), "the password alone is not enough");
        check("code".equals(p.service.link(OWNER, "own", NEO, p.password, "000 000", "")), "a wrong code is refused");
        p.untouched("a wrong code");
        check("password".equals(p.service.link(OWNER, "own", NEO, "wrong-password-123", recovery.get(0), "")), "the code alone is not enough");
        check(p.service.link(OWNER, "own", NEO, p.password, recovery.get(0), "") == null, "password and code link");
        check(p.twoFactor.hasTotp(OWNER), "the main admin's second step stays");
    }

    // ------------------------------------------------------------------ signing in

    private static void signOn() {
        Panel p = new Panel(true);
        check(p.auth.linkedOwnerForSso(NEO) == null, "without a link nobody becomes the main admin");
        check(p.auth.linkedOwnerForSso(OWNER) == null, "not even a NeoDash user with the same name");
        check(p.link("own", NEO, p.password) == null, "link");
        check(OWNER.equals(p.auth.linkedOwnerForSso(NEO)) && OWNER.equals(p.auth.linkedOwnerForSso("ND_ALEX")), "the linked user is the main admin");
        check(p.auth.ownerLinkCovers(NEO, OWNER) && !p.auth.ownerLinkCovers(NEO, "Other") && !p.auth.ownerLinkCovers("nd_bob", OWNER), "sessions are bound to the link");
        for (String other : new String[] {OWNER, "owner", "nd_owner", "alex", "nd_alex2", "nd_ale", "", null}) {
            check(p.auth.linkedOwnerForSso(other) == null, "not linked: " + other);
        }
        WebAuth.BridgeSsoResult sameName = p.auth.getOrCreateBridgeUserForSso(OWNER);
        WebAuth.UserInfo owner = p.auth.getUsers().get(sameName.username());
        check(!sameName.created() && !(owner.bridgeUser() && owner.bridgeApproved()), "the main admin's name alone is no approved NeoDash user");
        WebAuth.BridgeSsoResult again = p.auth.getOrCreateBridgeUserForSso(NEO);
        check(!again.created() && !again.approved() && !p.auth.getUsers().containsKey(NEO), "the linked user never gets a second account");
        check(!p.auth.approveBridgeUserFromNeoDash(NEO, "ADMIN").success(), "and there is nothing to approve");
    }

    private static void endings() throws Exception {
        Panel p = new Panel(true);
        check(p.link("own", NEO, p.password) == null, "link");
        check("password".equals(p.service.unlink(OWNER, "via", null, "")) && p.auth.ownerLink() != null, "from NeoDash the password is needed");
        check("not_main".equals(p.service.unlink("Local", "own", null, "")) && "not_main".equals(p.auth.unlinkOwner("Local")), "only the main admin unlinks");
        check(p.service.unlink(OWNER, "own", null, "") == null, "a normal session unlinks without it");
        check(p.auth.linkedOwnerForSso(NEO) == null && !p.auth.ownerLinkCovers(NEO, OWNER), "the link is over at once");
        check(!p.file().contains("main-admin-neodash-link"), "nothing is left in the file");
        check(p.sessions.list(OWNER).stream().noneMatch(SessionAccess.Entry::bridge), "sessions from NeoDash ended");
        check(p.audited("MAIN_ADMIN_UNLINKED"), "unlinking is in the audit log");
        WebAuth.BridgeSsoResult back = p.auth.getOrCreateBridgeUserForSso(NEO);
        check(back.created() && !back.approved(), "afterwards they are a new user who waits for approval");
        check("not_linked".equals(p.service.unlink(OWNER, "own", null, "")), "nothing left to unlink");

        check(p.auth.register("Next", "pw-" + java.util.UUID.randomUUID()) && p.link("own", NEO, p.password) == null, "linked again");
        check(p.auth.transferMainAdmin(OWNER, "Next").success(), "transfer");
        check(p.auth.linkedOwnerForSso(NEO) == null && !p.file().contains("main-admin-neodash-link"), "a transfer ends the link");
        check(p.auth.transferMainAdmin("Next", OWNER).success() && p.auth.linkedOwnerForSso(NEO) == null, "it does not come back with the role");

        // A hand-edited or restored file: the link counts only for the main admin it names.
        Panel q = new Panel(true);
        check(q.link("own", NEO, q.password) == null && q.auth.register("Next", "pw-" + java.util.UUID.randomUUID()), "link");
        Path file = q.kit.dir.resolve("web-users.yml");
        Files.writeString(file, q.file().replaceAll("(?m)^main-admin: .*$", "main-admin: Next"), StandardCharsets.UTF_8);
        check(q.auth.linkedOwnerForSso(NEO) == null, "a link of a previous main admin is void");
        q.auth.reload();
        check(!q.file().contains("main-admin-neodash-link"), "and is removed on load");
    }

    private static void unclaimed() throws Exception {
        Panel p = new Panel(false);
        check(p.auth.isSetupRequired(), "nobody owns this panel");
        Files.writeString(p.kit.dir.resolve("web-users.yml"),
                "main-admin: Ghost\nmain-admin-neodash-link:\n  user: nd_alex\n  main-admin: Ghost\n  since: 5\n", StandardCharsets.UTF_8);
        check(p.auth.linkedOwnerForSso(NEO) == null, "a link in an unclaimed panel is void");
        check("not_main".equals(p.auth.linkOwner("Ghost", NEO)), "and none can be made");
        p.auth.reload();
        check(!p.file().contains("neodash-link"), "it is removed on load");
        check(!p.auth.getOrCreateBridgeUserForSso(NEO).created() && p.auth.getUsers().isEmpty(), "sign-on still creates nobody");
        check(p.auth.register("Ghost", "pw-" + java.util.UUID.randomUUID()) && p.auth.linkedOwnerForSso(NEO) == null, "a new owner starts without a link");
    }

    /** The write fails: both accounts are still there, no link, and the memory agrees with the file. */
    private static void failedWrite() throws Exception {
        Panel p = new Panel(true);
        Path blocked = p.kit.dir.resolve("web-users.yml.new");
        Files.createDirectories(blocked.resolve("in-the-way"));
        String before = p.file();
        java.io.PrintStream err = System.err;
        System.setErr(new java.io.PrintStream(java.io.OutputStream.nullOutputStream()));
        try {
            check("save".equals(p.link("own", NEO, p.password)), "a failed write is reported");
        } finally {
            System.setErr(err);
        }
        check(p.file().equals(before), "the file is unchanged");
        p.untouched("a failed write");
        check(!p.sessions.list(NEO).isEmpty(), "nobody was signed out");
        Files.delete(blocked.resolve("in-the-way"));
        Files.delete(blocked);
        check(p.link("own", NEO, p.password) == null, "afterwards it works");
    }

    private static void pages() {
        Panel p = new Panel(true);
        OwnerLinkStore.Holder.install(p.auth, null);
        SessionAccess before = SessionAccess.Holder.current();
        SessionAccess.Holder.install(p.sessions);
        try {
            String open = OwnerLinkModule.card(p.kit.host, OWNER, "own");
            check(open.contains("value=\"nd_alex\"") && open.contains("Continue"), "the card offers the NeoDash account");
            check(!OwnerLinkModule.card(p.kit.host, OWNER, "via").contains("value=\"nd_alex\""), "not in a session from NeoDash");
            check(p.link("own", NEO, p.password) == null, "link");
            String linked = OwnerLinkModule.card(p.kit.host, OWNER, "own");
            check(linked.contains("Linked with alex") && linked.contains("Remove the link") && !linked.contains("type=\"password\""), "the linked card");
            check(OwnerLinkModule.card(p.kit.host, OWNER, "via").contains("type=\"password\""), "from NeoDash it asks for the password");
            check(OwnerLinkModule.notice("<script>").isEmpty(), "unknown notices show nothing");
        } finally {
            SessionAccess.Holder.uninstall(p.sessions);
            if (before != null) {
                SessionAccess.Holder.install(before);
            }
            OwnerLinkStore.Holder.uninstall(p.auth);
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("OwnerLinkTest: " + what);
        }
    }
}
