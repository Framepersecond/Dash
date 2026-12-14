package dash.security;

import dash.mfa.Base32;
import dash.mfa.Cbor;
import dash.mfa.MiniJson;
import dash.mfa.QrCode;
import dash.mfa.RecoveryCodes;
import dash.mfa.SecretVault;
import dash.mfa.Totp;
import dash.mfa.TwoFactorHttp;
import dash.mfa.TwoFactorPolicy;
import dash.mfa.TwoFactorService;
import dash.mfa.WebAuthn;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Wave 2 / H1: TOTP (RFC 6238 vectors, replay, window), Base32, QR encoder, recovery codes, encryption at rest, the
 * 2FA service (enrolment, login tickets, rate limits, migration), the policy and WebAuthn verification with
 * self-generated ES256 / RS256 test authenticators (wrong origin, challenge, rpId, counter, signature).
 */
final class TwoFactorTest {
    private static final String ORIGIN = "https://panel.example.org";
    private static final String RP_ID = "panel.example.org";
    private static final Set<String> ORIGINS = Set.of(ORIGIN);

    private TwoFactorTest() {
    }

    static void run() throws Exception {
        totpVectors();
        base32();
        qr();
        recovery();
        vault();
        policy();
        service();
        webauthn();
        passkeyService();
        originRules();
        httpEndpoints();
        System.out.println("TwoFactorTest: all checks passed");
    }

    // ------------------------------------------------------------------ TOTP

    private static void totpVectors() {
        byte[] sha1 = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
        byte[] sha256 = "12345678901234567890123456789012".getBytes(StandardCharsets.US_ASCII);
        byte[] sha512 = "1234567890123456789012345678901234567890123456789012345678901234".getBytes(StandardCharsets.US_ASCII);
        long[] times = {59L, 1111111109L, 1111111111L, 1234567890L, 2000000000L, 20000000000L};
        String[] e1 = {"94287082", "07081804", "14050471", "89005924", "69279037", "65353130"};
        String[] e256 = {"46119246", "68084774", "67062674", "91819424", "90698825", "77737706"};
        String[] e512 = {"90693936", "25091201", "99943326", "93441116", "38618901", "47863826"};
        for (int i = 0; i < times.length; i++) {
            long step = times[i] / 30;
            check(Totp.code(sha1, step, 8, "HmacSHA1").equals(e1[i]), "RFC 6238 SHA-1 vector T=" + times[i]);
            check(Totp.code(sha256, step, 8, "HmacSHA256").equals(e256[i]), "RFC 6238 SHA-256 vector T=" + times[i]);
            check(Totp.code(sha512, step, 8, "HmacSHA512").equals(e512[i]), "RFC 6238 SHA-512 vector T=" + times[i]);
        }
        check(Totp.code(sha1, 59 / 30).equals("287082"), "6 digit code is the last 6 digits of the 8 digit vector");

        long now = 1_700_000_000_000L;
        long step = Totp.stepAt(now);
        check(Totp.verify(sha1, Totp.code(sha1, step), now, -1) == step, "current code accepted");
        check(Totp.verify(sha1, Totp.code(sha1, step - 1), now, -1) == step - 1, "previous step accepted (drift -1)");
        check(Totp.verify(sha1, Totp.code(sha1, step + 1), now, -1) == step + 1, "next step accepted (drift +1)");
        check(Totp.verify(sha1, Totp.code(sha1, step - 2), now, -1) < 0, "two steps old refused");
        check(Totp.verify(sha1, Totp.code(sha1, step + 2), now, -1) < 0, "two steps ahead refused");
        check(Totp.verify(sha1, Totp.code(sha1, step), now, step) < 0, "replay of an accepted step refused");
        check(Totp.verify(sha1, Totp.code(sha1, step - 1), now, step) < 0, "older step than the last accepted refused");
        check(Totp.verify(sha1, Totp.code(sha1, step + 1), now, step) == step + 1, "a later step is still fine");
        String c = Totp.code(sha1, step);
        check(Totp.verify(sha1, c.substring(0, 3) + " " + c.substring(3), now, -1) == step, "spaces in the input are ignored");
        check(Totp.verify(sha1, "12345", now, -1) < 0 && Totp.verify(sha1, "abcdef", now, -1) < 0
                && Totp.verify(sha1, null, now, -1) < 0 && Totp.verify(sha1, "1234567", now, -1) < 0, "malformed input refused");
        String uri = Totp.otpauthUri("Dash Panel", "Alex Q", sha1);
        check(uri.startsWith("otpauth://totp/Dash%20Panel:Alex%20Q?secret=" + Base32.encode(sha1) + "&issuer=Dash%20Panel"),
                "otpauth URI: " + uri);
    }

    private static void base32() {
        check(Base32.encode("foobar".getBytes(StandardCharsets.US_ASCII)).equals("MZXW6YTBOI"), "RFC 4648 vector");
        check(new String(Base32.decode("mzxw 6ytb-oi=="), StandardCharsets.US_ASCII).equals("foobar"), "lenient decode");
        byte[] raw = Totp.newSecret();
        check(java.util.Arrays.equals(raw, Base32.decode(Base32.encode(raw))), "round trip");
        boolean threw = false;
        try {
            Base32.decode("not base32!");
        } catch (IllegalArgumentException ex) {
            threw = true;
        }
        check(threw, "invalid characters rejected");
    }

    // ------------------------------------------------------------------ QR

    private static void qr() {
        QrCode small = QrCode.encode("HELLO");
        check(small.version() == 1 && small.size() == 21, "short text is version 1");
        for (int[] corner : new int[][] {{0, 0}, {20, 0}, {0, 20}}) {
            int x0 = corner[0] == 0 ? 0 : 14;
            int y0 = corner[1] == 0 ? 0 : 14;
            check(small.get(x0, y0) && small.get(x0 + 6, y0 + 6) && small.get(x0 + 3, y0 + 3) && !small.get(x0 + 1, y0 + 1),
                    "finder pattern at " + x0 + "," + y0);
        }
        String uri = Totp.otpauthUri("Dash Panel", "Alex", Totp.newSecret());
        QrCode code = QrCode.encode(uri);
        check(code.version() >= 4 && code.version() <= 10, "otpauth URI fits a small version: " + code.version());
        String svg = code.toSvg(240);
        check(svg.startsWith("<svg") && svg.contains("<path") && !svg.contains("<script") && !svg.contains("href"),
                "SVG is plain, self-contained markup");
        check(QrCode.encode(uri).toSvg(240).equals(svg), "encoding is deterministic");
        boolean tooLong = false;
        try {
            QrCode.encode("x".repeat(3000));
        } catch (IllegalArgumentException ex) {
            tooLong = true;
        }
        check(tooLong, "oversized text is refused");
    }

    // ------------------------------------------------------------------ recovery codes, vault

    private static void recovery() {
        List<String> codes = RecoveryCodes.generate();
        check(codes.size() == 10 && new HashSet<>(codes).size() == 10, "ten distinct recovery codes");
        check(codes.stream().allMatch(c -> c.matches("[a-z2-9]{5}-[a-z2-9]{5}") && RecoveryCodes.looksLikeRecoveryCode(c)), "display format");
        check(!RecoveryCodes.looksLikeRecoveryCode("123456") && !RecoveryCodes.looksLikeRecoveryCode("12345-67890"), "TOTP codes are not recovery codes");
        List<String> stored = new ArrayList<>();
        codes.forEach(c -> stored.add(RecoveryCodes.hash(c)));
        check(stored.stream().noneMatch(h -> codes.stream().anyMatch(c -> h.contains(RecoveryCodes.normalize(c)))), "only hashes are stored");
        check(RecoveryCodes.match(stored, codes.get(3).toUpperCase().replace("-", " ")) == 3, "case, space and hyphen are ignored");
        check(RecoveryCodes.match(stored, "aaaaa-aaaaa") < 0, "a wrong code does not match");
        check(!RecoveryCodes.hash(codes.get(0)).equals(RecoveryCodes.hash(codes.get(0))), "salted: same code hashes differently");
    }

    private static void vault() throws Exception {
        Path dir = Files.createTempDirectory("dash-2fa-vault");
        SecretVault v = SecretVault.open(dir.resolve("twofa.key"));
        String enc = v.encrypt("secret data".getBytes(StandardCharsets.UTF_8));
        check(!enc.contains("secret") && new String(v.decrypt(enc), StandardCharsets.UTF_8).equals("secret data"), "encrypt / decrypt");
        check(!v.encrypt("x".getBytes()).equals(v.encrypt("x".getBytes())), "random IV per encryption");
        String tampered = enc.substring(0, enc.length() - 6) + (enc.charAt(enc.length() - 6) == 'A' ? "B" : "A") + enc.substring(enc.length() - 5);
        check(v.decrypt(tampered) == null && v.decrypt("v1:AAAA") == null && v.decrypt(null) == null && v.decrypt("plain") == null,
                "tampered or foreign input is refused");
        check(SecretVault.open(dir.resolve("twofa.key")).decrypt(enc) != null, "the key file is reused");
        check(SecretVault.ofKey(new byte[32]).decrypt(enc) == null, "another key cannot decrypt");
        check(Files.size(dir.resolve("twofa.key")) < 100, "key file holds just the key");
    }

    // ------------------------------------------------------------------ policy

    private static void policy() {
        long now = 1000L;
        TwoFactorPolicy off = TwoFactorPolicy.OFF;
        check(off.standing("ADMIN", false, false, now) == TwoFactorPolicy.Standing.NOT_REQUIRED, "policy off");
        TwoFactorPolicy all = new TwoFactorPolicy(TwoFactorPolicy.Mode.ALL, Set.of(), 5000L, true);
        check(all.standing("VIEWER", false, false, now) == TwoFactorPolicy.Standing.GRACE, "everybody, grace running");
        check(all.standing("VIEWER", false, false, 6000L) == TwoFactorPolicy.Standing.ENFORCED, "grace over");
        check(all.standing("VIEWER", false, true, 6000L) == TwoFactorPolicy.Standing.SATISFIED, "method present satisfies it");
        check(all.standing("VIEWER", true, false, 6000L) == TwoFactorPolicy.Standing.NOT_REQUIRED, "bridge (SSO) users are exempt by default");
        check(new TwoFactorPolicy(TwoFactorPolicy.Mode.ALL, Set.of(), 0, false).standing("VIEWER", true, false, 1L) == TwoFactorPolicy.Standing.ENFORCED,
                "bridge users can be included");
        TwoFactorPolicy roles = new TwoFactorPolicy(TwoFactorPolicy.Mode.ROLES, Set.of("admin", " moderator "), 0, true);
        check(roles.appliesTo("ADMIN") && roles.appliesTo("moderator") && !roles.appliesTo("VIEWER") && !roles.appliesTo(null), "per role, case-insensitive");
        check(roles.standing("VIEWER", false, false, 1L) == TwoFactorPolicy.Standing.NOT_REQUIRED, "other roles untouched");
        check(roles.standing("ADMIN", false, false, 1L) == TwoFactorPolicy.Standing.ENFORCED, "no grace: enforced at once");
    }

    // ------------------------------------------------------------------ service

    private static void service() throws Exception {
        Path dir = Files.createTempDirectory("dash-2fa-service");
        long[] now = {1_700_000_000_000L};
        TwoFactorService svc = TwoFactorService.open(dir, () -> now[0]);
        List<String> audit = new ArrayList<>();
        svc.setAudit((a, d, u, ip) -> audit.add(a + " " + d));
        svc.setPasswordCheck((u, p) -> p.equals("pw-" + u));
        check(svc.usable() && !svc.hasAnyMethod("alex") && svc.beginLogin("alex") == null, "no method, no ticket");
        check(svc.checkPassword("alex", "pw-alex") && !svc.checkPassword("alex", "nope"), "password check hook");
        check(svc.confirmPassword("alex", "pw-alex", "1") && !svc.confirmPassword("alex", "x", "1"), "password confirmation");
        for (int i = 0; i < 6; i++) {
            svc.confirmPassword("alex", "x", "1");
        }
        check(!svc.confirmPassword("alex", "pw-alex", "1") && svc.passwordLocked("alex"), "wrong passwords lock the confirmation (even the right one then)");
        svc.setDirectory(new TwoFactorService.Directory() {
            public List<String> roles() { return List.of("ADMIN"); }
            public List<String> users() { return List.of(); }
            public String roleOf(String user) { return "ADMIN"; }
            public boolean bridgeUser(String user) { return false; }
            public boolean mainAdmin(String user) { return false; }
            public boolean hasPassword(String user) { return !user.equals("sso-user"); }
        });
        check(svc.confirmPassword("sso-user", null, "1"), "accounts without a local password confirm with the session alone");

        TwoFactorService.TotpEnrolment enr = svc.beginTotp("Alex", "Dash Panel");
        byte[] secret = Base32.decode(enr.secretBase32());
        check(enr.uri().contains("secret=" + enr.secretBase32()) && !svc.hasTotp("Alex"), "enrolment pending, not yet active");
        check(svc.confirmTotp("Alex", "000000", "1.1.1.1") == null && !svc.hasTotp("Alex"), "wrong confirmation code");
        List<String> codes = svc.confirmTotp("Alex", Totp.code(secret, Totp.stepAt(now[0])), "1.1.1.1");
        check(codes != null && codes.size() == 10 && svc.hasTotp("Alex") && svc.recoveryRemaining("Alex") == 10, "confirmation activates TOTP and issues 10 codes");
        check(svc.hasAnyMethod("alex") && svc.hasTotp("ALEX"), "user names are case-insensitive");

        String file = Files.readString(dir.resolve("twofa.dat"));
        check(!file.contains(enr.secretBase32()) && !file.contains("Alex") && !file.contains(codes.get(0).replace("-", "")) && file.startsWith("v1:"),
                "the store is encrypted as a whole (no secret, no name, no code in clear)");
        TwoFactorService again = TwoFactorService.open(dir, () -> now[0]);
        check(again.usable() && again.hasTotp("Alex") && again.recoveryRemaining("Alex") == 10, "state survives a restart");

        // login ticket + replay protection
        now[0] += 30_000L;
        String ticket = svc.beginLogin("Alex");
        check(ticket != null && "Alex".equals(svc.ticketUser(ticket)) && svc.ticketHasTotp(ticket), "ticket after the password");
        String code = Totp.code(secret, Totp.stepAt(now[0]));
        check(svc.submitCode(ticket, code, "2.2.2.2").status() == TwoFactorService.Status.OK, "correct TOTP code completes the login");
        check(svc.submitCode(ticket, code, "2.2.2.2").status() == TwoFactorService.Status.EXPIRED, "a ticket works once");
        String t2 = svc.beginLogin("Alex");
        check(svc.submitCode(t2, code, "2.2.2.2").status() == TwoFactorService.Status.WRONG, "the same code again is a replay and refused");
        now[0] += 30_000L;
        check(svc.submitCode(t2, Totp.code(secret, Totp.stepAt(now[0])), "2.2.2.2").status() == TwoFactorService.Status.OK, "next step works");
        check(svc.submitCode("bogus", code, "2.2.2.2").status() == TwoFactorService.Status.EXPIRED, "unknown ticket");

        // recovery code: once, and a TOTP-shaped input never matches a recovery code
        now[0] += 30_000L;
        String t3 = svc.beginLogin("Alex");
        TwoFactorService.Outcome rec = svc.submitCode(t3, codes.get(0), "3.3.3.3");
        check(rec.status() == TwoFactorService.Status.OK && rec.usedRecoveryCode() && rec.recoveryLeft() == 9, "recovery code completes the login");
        String t4 = svc.beginLogin("Alex");
        check(svc.submitCode(t4, codes.get(0), "3.3.3.3").status() == TwoFactorService.Status.WRONG, "a recovery code works only once");
        check(audit.stream().anyMatch(a -> a.startsWith("2FA_RECOVERY_USED")) && audit.stream().anyMatch(a -> a.startsWith("2FA_FAILED"))
                && audit.stream().anyMatch(a -> a.startsWith("2FA_TOTP_ENABLED")), "audit trail");

        // attempts per ticket and rate limit per user
        String t5 = svc.beginLogin("Alex");
        for (int i = 0; i < 4; i++) {
            check(svc.submitCode(t5, "000000", "4.4.4." + i).status() == TwoFactorService.Status.WRONG, "wrong attempt " + (i + 1));
        }
        check(svc.submitCode(t5, "000000", "4.4.4.9").status() == TwoFactorService.Status.WRONG && svc.ticketUser(t5) == null,
                "the fifth wrong attempt kills the ticket");
        TwoFactorService limited = TwoFactorService.open(Files.createTempDirectory("dash-2fa-limit"), () -> now[0]);
        byte[] s2 = Base32.decode(limited.beginTotp("Bob", "Dash").secretBase32());
        limited.confirmTotp("Bob", Totp.code(s2, Totp.stepAt(now[0])), "9.9.9.9");
        int locked = 0;
        for (int i = 0; i < 12; i++) {
            String t = limited.beginLogin("Bob");
            if (limited.submitCode(t, "111111", "5.5.5." + i).status() == TwoFactorService.Status.LOCKED) {
                locked++;
            }
        }
        check(locked >= 3, "after 8 failures the user is locked even from new addresses: " + locked);

        // ticket expiry
        String t6 = svc.beginLogin("Alex");
        now[0] += TwoFactorService.TICKET_TTL_MS + 1;
        check(svc.submitCode(t6, "123456", "7.7.7.7").status() == TwoFactorService.Status.EXPIRED, "tickets expire");

        // regenerate, disable, reset, policy persistence, owner secret migration
        List<String> fresh = svc.regenerateRecovery("Alex", "Alex", "1.1.1.1");
        check(fresh != null && fresh.size() == 10 && svc.recoveryRemaining("Alex") == 10, "recovery codes regenerated");
        String t7 = svc.beginLogin("Alex");
        check(svc.submitCode(t7, codes.get(5), "8.8.8.8").status() == TwoFactorService.Status.WRONG, "old recovery codes die with the regeneration");
        TwoFactorPolicy pol = new TwoFactorPolicy(TwoFactorPolicy.Mode.ROLES, Set.of("ADMIN"), now[0] + 86_400_000L, true);
        svc.setPolicy(pol, "Alex", "1.1.1.1");
        svc.setOwnerSecret("b3duZXItc2VjcmV0");
        TwoFactorService reread = TwoFactorService.open(dir, () -> now[0]);
        check(reread.policy().equals(pol) && "b3duZXItc2VjcmV0".equals(reread.ownerSecret()), "policy and owner secret persist (encrypted)");
        check(!Files.readString(dir.resolve("twofa.dat")).contains("b3duZXI"), "owner secret is not readable in the file");
        check(reread.standing("Carl", "ADMIN", false) == TwoFactorPolicy.Standing.GRACE && reread.standing("Alex", "ADMIN", false) == TwoFactorPolicy.Standing.SATISFIED,
                "standing combines policy and methods");
        check(reread.disableTotp("Alex", "Alex", "1.1.1.1") && !reread.hasAnyMethod("Alex") && reread.beginLogin("Alex") == null, "disable removes the factor");
        reread.beginTotp("Dora", "Dash");
        check(!reread.adminReset("Nobody", "Alex", "x"), "reset of an unknown user");
        byte[] ds = Base32.decode(reread.pendingTotp("Dora", "Dash").secretBase32());
        reread.confirmTotp("Dora", Totp.code(ds, Totp.stepAt(now[0])), "x");
        check(reread.adminReset("Dora", "Alex", "x") && !reread.hasAnyMethod("Dora"), "main admin reset");

        // an unreadable store fails closed, a console reset recovers
        Path broken = Files.createTempDirectory("dash-2fa-broken");
        TwoFactorService b = TwoFactorService.open(broken, () -> now[0]);
        byte[] bs = Base32.decode(b.beginTotp("Eve", "Dash").secretBase32());
        b.confirmTotp("Eve", Totp.code(bs, Totp.stepAt(now[0])), "x");
        Files.writeString(broken.resolve("twofa.dat"), "v1:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA\n");
        TwoFactorService bad = TwoFactorService.open(broken, () -> now[0]);
        check(!bad.usable() && bad.loadProblem() != null, "a damaged store is reported, not ignored");
        check(TwoFactorService.resetStore(broken) != null && TwoFactorService.open(broken, () -> now[0]).usable(), "console reset moves it aside");
        TwoFactorService.forget(dir);
    }

    // ------------------------------------------------------------------ WebAuthn

    /** A software authenticator for the tests (what the Chrome virtual authenticator does). */
    private static final class Authenticator {
        final boolean rsa;
        final KeyPair pair;
        final byte[] credentialId = new byte[32];
        long counter;

        Authenticator(boolean rsa) throws Exception {
            this.rsa = rsa;
            KeyPairGenerator gen = KeyPairGenerator.getInstance(rsa ? "RSA" : "EC");
            if (rsa) {
                gen.initialize(2048);
            } else {
                gen.initialize(new ECGenParameterSpec("secp256r1"));
            }
            pair = gen.generateKeyPair();
            new java.security.SecureRandom().nextBytes(credentialId);
        }

        String id() {
            return WebAuthn.b64u(credentialId);
        }

        byte[] cose() {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (rsa) {
                RSAPublicKey k = (RSAPublicKey) pair.getPublic();
                head(out, 5, 4);
                integer(out, 1);
                integer(out, 3);
                integer(out, 3);
                integer(out, -257);
                integer(out, -1);
                bytes(out, unsigned(k.getModulus(), 256));
                integer(out, -2);
                bytes(out, unsigned(k.getPublicExponent(), 3));
            } else {
                ECPublicKey k = (ECPublicKey) pair.getPublic();
                head(out, 5, 5);
                integer(out, 1);
                integer(out, 2);
                integer(out, 3);
                integer(out, -7);
                integer(out, -1);
                integer(out, 1);
                integer(out, -2);
                bytes(out, unsigned(k.getW().getAffineX(), 32));
                integer(out, -3);
                bytes(out, unsigned(k.getW().getAffineY(), 32));
            }
            return out.toByteArray();
        }

        byte[] authData(String rpId, int flags, long count, boolean attested) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.writeBytes(WebAuthn.rpIdHash(rpId));
            out.write(flags | (attested ? 0x40 : 0));
            for (int i = 3; i >= 0; i--) {
                out.write((int) (count >> (8 * i)));
            }
            if (attested) {
                out.writeBytes(new byte[16]);
                out.write(credentialId.length >> 8);
                out.write(credentialId.length);
                out.writeBytes(credentialId);
                out.writeBytes(cose());
            }
            return out.toByteArray();
        }

        byte[] attestation(String rpId, int flags) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            head(out, 5, 3);
            text(out, "fmt");
            text(out, "none");
            text(out, "attStmt");
            head(out, 5, 0);
            text(out, "authData");
            bytes(out, authData(rpId, flags, 0, true));
            return out.toByteArray();
        }

        byte[] sign(byte[] authData, byte[] clientData) throws Exception {
            Signature sig = Signature.getInstance(rsa ? "SHA256withRSA" : "SHA256withECDSA");
            sig.initSign(pair.getPrivate());
            sig.update(authData);
            sig.update(MessageDigest.getInstance("SHA-256").digest(clientData));
            return sig.sign();
        }
    }

    private static byte[] clientData(String type, String challenge, String origin) {
        return ("{\"type\":\"" + type + "\",\"challenge\":\"" + challenge + "\",\"origin\":\"" + origin + "\",\"crossOrigin\":false}")
                .getBytes(StandardCharsets.UTF_8);
    }

    private static void webauthn() throws Exception {
        for (boolean rsa : new boolean[] {false, true}) {
            String name = rsa ? "RS256" : "ES256";
            Authenticator a = new Authenticator(rsa);
            String ch = WebAuthn.newChallenge();
            WebAuthn.Registered reg = WebAuthn.verifyRegistration(clientData("webauthn.create", ch, ORIGIN), a.attestation(RP_ID, 0x05),
                    ch, ORIGINS, RP_ID, true);
            check(reg.credentialId().equals(a.id()) && reg.alg() == (rsa ? WebAuthn.ALG_RS256 : WebAuthn.ALG_ES256) && reg.userVerified(),
                    name + " registration accepted");
            check(java.util.Arrays.equals(reg.coseKey(), a.cose()), name + " stored key is the COSE key as delivered");

            fails("registration with another challenge (" + name + ")", () -> WebAuthn.verifyRegistration(clientData("webauthn.create",
                    WebAuthn.newChallenge(), ORIGIN), a.attestation(RP_ID, 0x05), ch, ORIGINS, RP_ID, true));
            fails("registration from a foreign origin", () -> WebAuthn.verifyRegistration(clientData("webauthn.create", ch,
                    "https://evil.example.org"), a.attestation(RP_ID, 0x05), ch, ORIGINS, RP_ID, true));
            fails("registration for another rpId", () -> WebAuthn.verifyRegistration(clientData("webauthn.create", ch, ORIGIN),
                    a.attestation("evil.example.org", 0x05), ch, ORIGINS, RP_ID, true));
            fails("registration with the assertion type", () -> WebAuthn.verifyRegistration(clientData("webauthn.get", ch, ORIGIN),
                    a.attestation(RP_ID, 0x05), ch, ORIGINS, RP_ID, true));
            fails("registration without user presence", () -> WebAuthn.verifyRegistration(clientData("webauthn.create", ch, ORIGIN),
                    a.attestation(RP_ID, 0x04), ch, ORIGINS, RP_ID, true));
            fails("registration without user verification when required", () -> WebAuthn.verifyRegistration(clientData("webauthn.create",
                    ch, ORIGIN), a.attestation(RP_ID, 0x01), ch, ORIGINS, RP_ID, true));
            check(WebAuthn.verifyRegistration(clientData("webauthn.create", ch, ORIGIN), a.attestation(RP_ID, 0x01), ch, ORIGINS, RP_ID, false)
                    .userVerified() == false, "user verification optional when not required");
            fails("garbage attestation", () -> WebAuthn.verifyRegistration(clientData("webauthn.create", ch, ORIGIN), new byte[] {1, 2, 3}, ch,
                    ORIGINS, RP_ID, true));

            WebAuthn.Credential cred = new WebAuthn.Credential(reg.credentialId(), reg.coseKey(), reg.alg(), 0);
            String ch2 = WebAuthn.newChallenge();
            byte[] cd = clientData("webauthn.get", ch2, ORIGIN);
            byte[] ad = a.authData(RP_ID, 0x05, 1, false);
            byte[] sig = a.sign(ad, cd);
            WebAuthn.Asserted ok = WebAuthn.verifyAssertion(cred, cd, ad, sig, ch2, ORIGINS, RP_ID, true);
            check(ok.signCount() == 1 && ok.userVerified(), name + " assertion accepted");
            fails("assertion with a wrong signature (" + name + ")", () -> {
                byte[] bad = sig.clone();
                bad[bad.length - 1] ^= 1;
                WebAuthn.verifyAssertion(cred, cd, ad, bad, ch2, ORIGINS, RP_ID, true);
            });
            fails("assertion over changed client data", () -> WebAuthn.verifyAssertion(cred, clientData("webauthn.get", ch2, ORIGIN + " "),
                    ad, sig, ch2, Set.of(ORIGIN + " "), RP_ID, true));
            fails("assertion with another challenge", () -> WebAuthn.verifyAssertion(cred, cd, ad, sig, WebAuthn.newChallenge(), ORIGINS, RP_ID, true));
            fails("assertion from a foreign origin", () -> WebAuthn.verifyAssertion(cred, clientData("webauthn.get", ch2, "http://panel.example.org"),
                    ad, a.sign(ad, clientData("webauthn.get", ch2, "http://panel.example.org")), ch2, ORIGINS, RP_ID, true));
            fails("assertion for another rpId", () -> {
                byte[] adx = a.authData("evil.example.org", 0x05, 1, false);
                WebAuthn.verifyAssertion(cred, cd, adx, a.sign(adx, cd), ch2, ORIGINS, RP_ID, true);
            });
            fails("assertion without user verification when required", () -> {
                byte[] adx = a.authData(RP_ID, 0x01, 1, false);
                WebAuthn.verifyAssertion(cred, cd, adx, a.sign(adx, cd), ch2, ORIGINS, RP_ID, true);
            });
            byte[] adUp = a.authData(RP_ID, 0x01, 1, false);
            check(WebAuthn.verifyAssertion(cred, cd, adUp, a.sign(adUp, cd), ch2, ORIGINS, RP_ID, false).signCount() == 1,
                    "user presence is enough as a second factor");
            fails("assertion with a counter that did not grow", () -> {
                WebAuthn.Credential used = new WebAuthn.Credential(reg.credentialId(), reg.coseKey(), reg.alg(), 5);
                byte[] adx = a.authData(RP_ID, 0x05, 5, false);
                WebAuthn.verifyAssertion(used, cd, adx, a.sign(adx, cd), ch2, ORIGINS, RP_ID, true);
            });
            byte[] adZero = a.authData(RP_ID, 0x05, 0, false);
            check(WebAuthn.verifyAssertion(cred, cd, adZero, a.sign(adZero, cd), ch2, ORIGINS, RP_ID, true).signCount() == 0,
                    "authenticators without a counter (0 and 0) are fine");
            Authenticator other = new Authenticator(rsa);
            fails("assertion signed by another key", () -> WebAuthn.verifyAssertion(cred, cd, ad, other.sign(ad, cd), ch2, ORIGINS, RP_ID, true));
        }
        check(Cbor.decode(new byte[] {(byte) 0xA1, 0x01, 0x20}) instanceof java.util.Map<?, ?> m && m.get(1L).equals(-1L), "CBOR map with a negative value");
        fails("truncated CBOR", () -> Cbor.decode(new byte[] {(byte) 0x58, 0x20, 1}));
        fails("CBOR with indefinite length", () -> Cbor.decode(new byte[] {(byte) 0x9F, 0x01, (byte) 0xFF}));
        fails("duplicate JSON key", () -> MiniJson.parseObject("{\"a\":1,\"a\":2}"));
        check(MiniJson.string(MiniJson.parseObject("{\"a\":\"x\\u0041\",\"b\":{\"c\":[1,true,null]}}"), "a").equals("xA"), "JSON strings and nesting");
    }

    private static void passkeyService() throws Exception {
        Path dir = Files.createTempDirectory("dash-2fa-passkeys");
        long[] now = {1_700_000_000_000L};
        TwoFactorService svc = TwoFactorService.open(dir, () -> now[0]);
        List<String> audit = new ArrayList<>();
        svc.setAudit((act, d, u, ip) -> audit.add(act + " " + d));
        Authenticator a = new Authenticator(false);
        Authenticator rsa = new Authenticator(true);

        // registration: one-time challenge
        TwoFactorService.PasskeyRequest req = svc.registrationRequest("Alex");
        check(req.userHandle().length == 32 && req.credentialIds().isEmpty(), "registration options");
        byte[] cd = clientData("webauthn.create", req.challenge(), ORIGIN);
        TwoFactorService.Registration done = svc.finishRegistration("Alex", "Laptop <b>", cd, a.attestation(RP_ID, 0x05), ORIGINS, RP_ID, "1.1.1.1");
        check(done.passkey().name().equals("Laptop b") && done.newRecoveryCodes() != null && done.newRecoveryCodes().size() == 10
                && svc.passkeyCount("Alex") == 1 && svc.hasAnyMethod("Alex") && !svc.hasTotp("Alex"), "passkey stored, name cleaned, recovery codes issued");
        failsSvc("the challenge cannot be used twice", () -> svc.finishRegistration("Alex", "again", cd, a.attestation(RP_ID, 0x05), ORIGINS, RP_ID, "1"));
        TwoFactorService.PasskeyRequest req2 = svc.registrationRequest("Bob");
        failsSvc("another user's challenge", () -> svc.finishRegistration("Alex", "x", clientData("webauthn.create", req2.challenge(), ORIGIN),
                rsa.attestation(RP_ID, 0x05), ORIGINS, RP_ID, "1"));
        TwoFactorService.PasskeyRequest req3 = svc.registrationRequest("Alex");
        failsSvc("duplicate credential", () -> svc.finishRegistration("Alex", "dup", clientData("webauthn.create", req3.challenge(), ORIGIN),
                a.attestation(RP_ID, 0x05), ORIGINS, RP_ID, "1"));
        TwoFactorService.PasskeyRequest req4 = svc.registrationRequest("Alex");
        check(req4.credentialIds().equals(List.of(a.id())), "existing passkeys are excluded from a new registration");
        TwoFactorService.Registration second = svc.finishRegistration("Alex", "Phone", clientData("webauthn.create", req4.challenge(), ORIGIN),
                rsa.attestation(RP_ID, 0x05), ORIGINS, RP_ID, "1");
        check(second.newRecoveryCodes() == null && svc.passkeyCount("Alex") == 2, "several passkeys per user (ES256 and RS256), no second code set");
        TwoFactorService.PasskeyRequest expired = svc.registrationRequest("Alex");
        now[0] += TwoFactorService.CHALLENGE_TTL_MS + 1;
        failsSvc("an expired challenge", () -> svc.finishRegistration("Alex", "late", clientData("webauthn.create", expired.challenge(), ORIGIN),
                new Authenticator(false).attestation(RP_ID, 0x05), ORIGINS, RP_ID, "1"));

        // passkey login (replaces password + TOTP): counter grows, challenge is one-time
        TwoFactorService.PasskeyRequest login = svc.loginRequest();
        byte[] lcd = clientData("webauthn.get", login.challenge(), ORIGIN);
        byte[] lad = a.authData(RP_ID, 0x05, 1, false);
        byte[] handle = svc.registrationRequest("Alex").userHandle();
        TwoFactorService.Outcome in = svc.loginWithPasskey(a.id(), lcd, lad, a.sign(lad, lcd), handle, ORIGINS, RP_ID, "2.2.2.2");
        check(in.status() == TwoFactorService.Status.OK && "Alex".equals(in.user()), "passkey login works without a password");
        check(svc.loginWithPasskey(a.id(), lcd, lad, a.sign(lad, lcd), handle, ORIGINS, RP_ID, "2.2.2.2").status() == TwoFactorService.Status.WRONG,
                "a recorded login cannot be replayed (challenge is one-time)");
        TwoFactorService.PasskeyRequest l2 = svc.loginRequest();
        byte[] lcd2 = clientData("webauthn.get", l2.challenge(), ORIGIN);
        byte[] lad2 = a.authData(RP_ID, 0x05, 1, false);
        check(svc.loginWithPasskey(a.id(), lcd2, lad2, a.sign(lad2, lcd2), handle, ORIGINS, RP_ID, "2.2.2.2").status() == TwoFactorService.Status.WRONG,
                "signature counter must grow (cloned authenticator)");
        TwoFactorService.PasskeyRequest l3 = svc.loginRequest();
        byte[] lcd3 = clientData("webauthn.get", l3.challenge(), ORIGIN);
        byte[] lad3 = a.authData(RP_ID, 0x01, 2, false);
        check(svc.loginWithPasskey(a.id(), lcd3, lad3, a.sign(lad3, lcd3), handle, ORIGINS, RP_ID, "2.2.2.2").status() == TwoFactorService.Status.WRONG,
                "passkey-only login needs user verification");
        TwoFactorService.PasskeyRequest l4 = svc.loginRequest();
        byte[] lcd4 = clientData("webauthn.get", l4.challenge(), "https://evil.example.org");
        byte[] lad4 = a.authData(RP_ID, 0x05, 3, false);
        check(svc.loginWithPasskey(a.id(), lcd4, lad4, a.sign(lad4, lcd4), handle, ORIGINS, RP_ID, "2.2.2.2").status() == TwoFactorService.Status.WRONG,
                "phishing origin refused");
        TwoFactorService.PasskeyRequest l5 = svc.loginRequest();
        byte[] lcd5 = clientData("webauthn.get", l5.challenge(), ORIGIN);
        byte[] lad5 = a.authData(RP_ID, 0x05, 4, false);
        check(svc.loginWithPasskey(WebAuthn.b64u(new byte[32]), lcd5, lad5, a.sign(lad5, lcd5), handle, ORIGINS, RP_ID, "2.2.2.2").status() == TwoFactorService.Status.WRONG,
                "unknown credential");
        check(audit.stream().anyMatch(x -> x.startsWith("PASSKEY_LOGIN_FAILED")) && audit.stream().anyMatch(x -> x.startsWith("2FA_PASSKEY_ADDED")),
                "audit trail for passkeys");

        // passkey as the second step after a password
        String ticket = svc.beginLogin("Alex");
        check(ticket != null && svc.ticketHasPasskey(ticket) && !svc.ticketHasTotp(ticket), "ticket offers the passkey");
        TwoFactorService.PasskeyRequest tr = svc.ticketPasskeyRequest(ticket);
        check(tr.credentialIds().size() == 2, "both passkeys are allowed");
        byte[] tcd = clientData("webauthn.get", tr.challenge(), ORIGIN);
        byte[] tad = a.authData(RP_ID, 0x01, 5, false);
        check(svc.submitTicketPasskey(ticket, a.id(), tcd, tad, a.sign(tad, tcd), ORIGINS, RP_ID, "3.3.3.3").status() == TwoFactorService.Status.OK,
                "passkey after password completes the login (presence is enough)");
        String ticket2 = svc.beginLogin("Alex");
        TwoFactorService.PasskeyRequest trB = svc.ticketPasskeyRequest(ticket2);
        String ticket3 = svc.beginLogin("Alex");
        byte[] bcd = clientData("webauthn.get", trB.challenge(), ORIGIN);
        byte[] bad = a.authData(RP_ID, 0x01, 6, false);
        check(svc.submitTicketPasskey(ticket3, a.id(), bcd, bad, a.sign(bad, bcd), ORIGINS, RP_ID, "3.3.3.3").status() == TwoFactorService.Status.WRONG,
                "a challenge issued for one ticket does not work for another");

        // management
        check(svc.removePasskey("Alex", second.passkey().id(), "Alex", "1") && svc.passkeyCount("Alex") == 1 && !svc.removePasskey("Alex", "nope", "Alex", "1"),
                "remove a passkey");
        check(svc.passkeys("Alex").get(0).signCount() == 5, "sign counter is stored");
        TwoFactorService reopened = TwoFactorService.open(dir, () -> now[0]);
        check(reopened.passkeyCount("Alex") == 1 && reopened.passkeys("Alex").get(0).name().equals("Laptop b"), "passkeys survive a restart");
        check(Files.readString(dir.resolve("twofa.dat")).startsWith("v1:"), "passkey store encrypted");
        int pending = svc.pendingCount();
        for (int i = 0; i < 3000; i++) {
            svc.loginRequest();
        }
        check(svc.pendingCount() - pending <= 2048, "outstanding challenges are bounded");
    }

    private static void originRules() {
        TwoFactorHttp.Origin configured = TwoFactorHttp.originFor("https://Panel.Example.org/dash/", false, "10.0.0.5:18091");
        check(configured.rpId().equals("panel.example.org") && configured.origins().equals(Set.of("https://panel.example.org")),
                "configured panel URL decides (behind a proxy the Host header is ignored)");
        TwoFactorHttp.Origin port = TwoFactorHttp.originFor("http://panel.example.org:8080", false, "x");
        check(port.origins().equals(Set.of("http://panel.example.org:8080")) && port.rpId().equals("panel.example.org"), "port stays in the origin, not in the rpId");
        check(TwoFactorHttp.originFor("https://panel.example.org:443", true, "x").origins().equals(Set.of("https://panel.example.org")), "default port dropped");
        TwoFactorHttp.Origin local = TwoFactorHttp.originFor("", false, "localhost:18091");
        check(local.rpId().equals("localhost") && local.origins().equals(Set.of("http://localhost:18091")), "no URL configured: Host header and scheme");
        check(TwoFactorHttp.originFor("", true, "panel.example.org").origins().equals(Set.of("https://panel.example.org")), "https from the listener setting");
        check(TwoFactorHttp.originFor("", false, "").rpId().isEmpty() && TwoFactorHttp.originFor("", false, "bad host").rpId().isEmpty(),
                "garbage Host header gives no origin (the endpoint then refuses)");
    }

    // ------------------------------------------------------------------ HTTP endpoints

    private static void httpEndpoints() throws Exception {
        Path dir = Files.createTempDirectory("dash-2fa-http");
        TwoFactorService svc = TwoFactorService.open(dir, System::currentTimeMillis);
        svc.setPasswordCheck((u, p) -> p.equals("pw-" + u));
        java.util.concurrent.CopyOnWriteArrayList<String> started = new java.util.concurrent.CopyOnWriteArrayList<>();
        TwoFactorHttp http = new TwoFactorHttp(svc, new TwoFactorHttp.Services() {
            @Override
            public String sessionUser(com.sun.net.httpserver.HttpExchange t) {
                return t.getRequestHeaders().getFirst("X-Test-User");
            }

            @Override
            public boolean sameOrigin(com.sun.net.httpserver.HttpExchange t) {
                return ORIGIN.equals(t.getRequestHeaders().getFirst("Origin"));
            }

            @Override
            public String clientIp(com.sun.net.httpserver.HttpExchange t) {
                return "127.0.0.1";
            }

            @Override
            public void send(com.sun.net.httpserver.HttpExchange t, int status, String body) throws java.io.IOException {
                byte[] raw = body.getBytes(StandardCharsets.UTF_8);
                t.sendResponseHeaders(status, raw.length == 0 ? -1 : raw.length);
                if (raw.length > 0) {
                    t.getResponseBody().write(raw);
                }
                t.close();
            }

            @Override
            public String publicUrl() {
                return ORIGIN;
            }

            @Override
            public boolean https() {
                return true;
            }

            @Override
            public void startSession(com.sun.net.httpserver.HttpExchange t, String user, String method) {
                started.add(user + "/" + method);
            }

            @Override
            public String landingFor(String user) {
                return "/";
            }
        });
        com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/webauthn", http);
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient();
            java.util.function.BiFunction<String[], String, java.net.http.HttpResponse<String>> post = (head, body) -> {
                try {
                    java.net.http.HttpRequest.Builder b = java.net.http.HttpRequest.newBuilder(java.net.URI.create(base + head[0]))
                            .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body));
                    for (int i = 1; i + 1 < head.length; i += 2) {
                        b.header(head[i], head[i + 1]);
                    }
                    return client.send(b.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
            };
            check(post.apply(new String[] {"/webauthn/login/options"}, "{}").statusCode() == 403, "no same-origin proof: refused");
            check(post.apply(new String[] {"/webauthn/register/options", "Origin", ORIGIN}, "{}").statusCode() == 401, "registration needs a session");
            java.net.http.HttpResponse<String> get = client.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(base + "/webauthn/login/options"))
                    .header("Origin", ORIGIN).GET().build(), java.net.http.HttpResponse.BodyHandlers.ofString());
            check(get.statusCode() == 405, "GET refused");
            check(post.apply(new String[] {"/webauthn/login/options", "Origin", ORIGIN}, "x".repeat(60_000)).statusCode() == 413, "oversized body refused");
            check(post.apply(new String[] {"/webauthn/login/options", "Origin", ORIGIN}, "not json").statusCode() == 400, "garbage refused");

            // registration over HTTP
            String[] session = {"/webauthn/register/options", "Origin", ORIGIN, "X-Test-User", "Alex"};
            check(post.apply(session, "{}").statusCode() == 403 && post.apply(session, "{\"password\":\"wrong\"}").statusCode() == 403,
                    "adding a passkey needs the password again");
            java.net.http.HttpResponse<String> ro = post.apply(session, "{\"password\":\"pw-Alex\"}");
            check(ro.statusCode() == 200, "registration options: " + ro.body());
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> pk = (java.util.Map<String, Object>) MiniJson.parseObject(ro.body()).get("publicKey");
            check(((java.util.Map<?, ?>) pk.get("rp")).get("id").equals(RP_ID) && "none".equals(pk.get("attestation"))
                    && "required".equals(((java.util.Map<?, ?>) pk.get("authenticatorSelection")).get("userVerification")), "rp id from the configured URL, attestation none, UV required");
            Authenticator a = new Authenticator(false);
            String chal = (String) pk.get("challenge");
            String regBody = "{\"name\":\"Laptop\",\"id\":\"" + a.id() + "\",\"clientDataJSON\":\""
                    + WebAuthn.b64u(clientData("webauthn.create", chal, ORIGIN)) + "\",\"attestationObject\":\"" + WebAuthn.b64u(a.attestation(RP_ID, 0x05)) + "\"}";
            java.net.http.HttpResponse<String> rf = post.apply(new String[] {"/webauthn/register/finish", "Origin", ORIGIN, "X-Test-User", "Alex"}, regBody);
            check(rf.statusCode() == 200 && rf.body().contains("\"ok\":true") && rf.body().contains("recoveryCodes") && svc.passkeyCount("Alex") == 1, "registration finished over HTTP: " + rf.body());
            check(post.apply(new String[] {"/webauthn/register/finish", "Origin", ORIGIN, "X-Test-User", "Alex"}, regBody).statusCode() == 400, "the same registration cannot be replayed");

            // passkey login over HTTP
            java.net.http.HttpResponse<String> lo = post.apply(new String[] {"/webauthn/login/options", "Origin", ORIGIN}, "{}");
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> lpk = (java.util.Map<String, Object>) MiniJson.parseObject(lo.body()).get("publicKey");
            String lchal = (String) lpk.get("challenge");
            check(lpk.get("rpId").equals(RP_ID) && "required".equals(lpk.get("userVerification")), "login options");
            byte[] lcd = clientData("webauthn.get", lchal, ORIGIN);
            byte[] lad = a.authData(RP_ID, 0x05, 7, false);
            String finishBody = "{\"id\":\"" + a.id() + "\",\"clientDataJSON\":\"" + WebAuthn.b64u(lcd) + "\",\"authenticatorData\":\"" + WebAuthn.b64u(lad)
                    + "\",\"signature\":\"" + WebAuthn.b64u(a.sign(lad, lcd)) + "\",\"userHandle\":\"\"}";
            java.net.http.HttpResponse<String> lf = post.apply(new String[] {"/webauthn/login/finish", "Origin", ORIGIN}, finishBody);
            check(lf.statusCode() == 200 && lf.body().contains("\"redirect\":\"/\"") && started.equals(List.of("Alex/passkey")), "passkey login starts a session: " + lf.body());
            check(post.apply(new String[] {"/webauthn/login/finish", "Origin", ORIGIN}, finishBody).statusCode() == 401 && started.size() == 1,
                    "a captured login request cannot be replayed");
            java.net.http.HttpResponse<String> lo2 = post.apply(new String[] {"/webauthn/login/options", "Origin", ORIGIN}, "{}");
            String lchal2 = (String) ((java.util.Map<?, ?>) MiniJson.parseObject(lo2.body()).get("publicKey")).get("challenge");
            byte[] evilCd = clientData("webauthn.get", lchal2, "https://evil.example.org");
            byte[] lad2 = a.authData(RP_ID, 0x05, 8, false);
            String evilBody = "{\"id\":\"" + a.id() + "\",\"clientDataJSON\":\"" + WebAuthn.b64u(evilCd) + "\",\"authenticatorData\":\"" + WebAuthn.b64u(lad2)
                    + "\",\"signature\":\"" + WebAuthn.b64u(a.sign(lad2, evilCd)) + "\"}";
            check(post.apply(new String[] {"/webauthn/login/finish", "Origin", ORIGIN}, evilBody).statusCode() == 401 && started.size() == 1,
                    "a phishing origin is refused over HTTP and no session starts");
            check(post.apply(new String[] {"/webauthn/ticket/options", "Origin", ORIGIN}, "{\"ticket\":\"nope\"}").statusCode() == 401, "unknown ticket");
            check(post.apply(new String[] {"/webauthn/nothing", "Origin", ORIGIN}, "{}").statusCode() == 404, "unknown endpoint");
        } finally {
            server.stop(0);
        }
    }

    // ------------------------------------------------------------------ helpers

    private interface Throwing {
        void run() throws Exception;
    }

    private static void fails(String what, Throwing action) {
        try {
            action.run();
        } catch (WebAuthn.VerifyException expected) {
            return;
        } catch (Exception other) {
            if (other instanceof IllegalArgumentException) {
                return;
            }
            throw new AssertionError(what + " threw an unexpected " + other, other);
        }
        throw new AssertionError(what + " must be refused");
    }

    private static void failsSvc(String what, Throwing action) {
        fails(what, action);
    }

    private static byte[] unsigned(BigInteger v, int length) {
        byte[] raw = v.toByteArray();
        byte[] out = new byte[Math.max(length, raw.length > 1 && raw[0] == 0 ? raw.length - 1 : raw.length)];
        int skip = raw.length > 1 && raw[0] == 0 ? 1 : 0;
        System.arraycopy(raw, skip, out, out.length - (raw.length - skip), raw.length - skip);
        return out;
    }

    private static void head(ByteArrayOutputStream out, int major, long value) {
        int m = major << 5;
        if (value < 24) {
            out.write(m | (int) value);
        } else if (value < 256) {
            out.write(m | 24);
            out.write((int) value);
        } else {
            out.write(m | 25);
            out.write((int) (value >> 8));
            out.write((int) value);
        }
    }

    private static void integer(ByteArrayOutputStream out, long v) {
        if (v >= 0) {
            head(out, 0, v);
        } else {
            head(out, 1, -1 - v);
        }
    }

    private static void bytes(ByteArrayOutputStream out, byte[] data) {
        head(out, 2, data.length);
        out.writeBytes(data);
    }

    private static void text(ByteArrayOutputStream out, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        head(out, 3, b.length);
        out.writeBytes(b);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("TwoFactorTest: " + message);
        }
    }
}
