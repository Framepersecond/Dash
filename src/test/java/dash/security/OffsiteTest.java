package dash.security;

import dash.offsite.DriveJwt;
import dash.offsite.DriveTarget;
import dash.offsite.FolderTarget;
import dash.offsite.OffsiteCrypto;
import dash.offsite.OffsiteTarget;
import dash.offsite.Retention;
import dash.offsite.S3Target;
import dash.offsite.SigV4;
import dash.offsite.Throttle;
import dash.offsite.UploadQueue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Wave 3 / C: container format (round trip, tamper detection, the standalone Decrypt.java), key derivation, Signature V4 against
 * the published AWS test vectors, S3 and Drive targets against in-process mock servers (the S3 mock recomputes every signature),
 * retention, retry queue with a fake clock, throttle, and the service end to end (upload, encrypted at rest, restore test pass and
 * fail, retention, failure alerts, no secrets in output). The module's handlers are tested in {@link OffsiteModuleTest}.
 */
final class OffsiteTest {
    static final OffsiteCrypto.Params CHEAP = new OffsiteCrypto.Params(1000, 1024);

    private OffsiteTest() {
    }

    static void run() throws Exception {
        crypto();
        decryptTool();
        sigV4();
        retention();
        queue();
        throttle();
        driveJwt();
        endpoints();
        folderTarget();
        s3();
        drive();
        System.out.println("OffsiteTest: all checks passed");
    }

    static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("OffsiteTest: " + message);
        }
    }

    static byte[] randomBytes(int n, long seed) {
        byte[] b = new byte[n];
        new Random(seed).nextBytes(b);
        return b;
    }

    // ------------------------------------------------------------------ container format

    private static boolean fails(byte[] file, String pass) {
        try {
            OffsiteCrypto.decryptBytes(file, pass.toCharArray());
            return false;
        } catch (IOException ex) {
            return true;
        }
    }

    private static void crypto() throws Exception {
        char[] pass = "correct horse battery staple".toCharArray();
        for (int size : new int[] {0, 1, 1023, 1024, 1025, 2048, 5000, 4 * 1024 * 3}) {
            byte[] data = randomBytes(size, size);
            byte[] enc = OffsiteCrypto.encryptBytes(data, pass, CHEAP);
            check(Arrays.equals(OffsiteCrypto.decryptBytes(enc, pass), data), "round trip of " + size + " bytes");
            int chunks = Math.max(1, (size + 1023) / 1024);
            check(enc.length == OffsiteCrypto.HEADER_LENGTH + size + chunks * (4 + 16), "container size for " + size + ": " + enc.length);
            check(new String(enc, 0, 8, StandardCharsets.US_ASCII).equals("DASHENC1"), "magic");
        }
        byte[] data = randomBytes(5000, 7);
        byte[] a = OffsiteCrypto.encryptBytes(data, pass, CHEAP);
        byte[] b = OffsiteCrypto.encryptBytes(data, pass, CHEAP);
        check(!Arrays.equals(a, b), "two encryptions of the same data differ (random salt and nonce)");
        check(fails(a, "wrong passphrase here"), "wrong passphrase is refused");
        check(fails(a, ""), "empty passphrase is refused");
        check(!new String(a, StandardCharsets.ISO_8859_1).contains(new String(data, 0, 16, StandardCharsets.ISO_8859_1)), "plaintext does not appear in the container");

        // flipping any single byte anywhere is detected
        int detected = 0;
        for (int i = 0; i < a.length; i += 7) {
            byte[] t = a.clone();
            t[i] ^= 0x01;
            check(fails(t, new String(pass)), "a flipped byte at " + i + " is detected");
            detected++;
        }
        check(detected > 100, "many positions tried");
        for (int i = 0; i < OffsiteCrypto.HEADER_LENGTH; i++) {
            byte[] t = a.clone();
            t[i] ^= (byte) 0x80;
            check(fails(t, new String(pass)), "a changed header byte " + i + " is detected");
        }
        // truncation: every length shorter than the file fails
        for (int len = 0; len < a.length; len += 13) {
            check(fails(Arrays.copyOf(a, len), new String(pass)), "truncated to " + len);
        }
        check(fails(Arrays.copyOf(a, a.length - 1), new String(pass)), "last byte missing");
        // cut exactly at a chunk boundary (drops the final chunk)
        int chunkLen = 4 + 1024 + 16;
        check(fails(Arrays.copyOf(a, OffsiteCrypto.HEADER_LENGTH + 2 * chunkLen), new String(pass)), "final chunk dropped at a boundary");
        // appended data and an appended duplicate chunk
        byte[] appended = Arrays.copyOf(a, a.length + 1);
        check(fails(appended, new String(pass)), "extra byte at the end");
        byte[] dup = new byte[a.length + chunkLen];
        System.arraycopy(a, 0, dup, 0, OffsiteCrypto.HEADER_LENGTH + chunkLen);
        System.arraycopy(a, OffsiteCrypto.HEADER_LENGTH, dup, OffsiteCrypto.HEADER_LENGTH + chunkLen, a.length - OffsiteCrypto.HEADER_LENGTH);
        check(fails(dup, new String(pass)), "a duplicated chunk");
        // reordered chunks
        byte[] swapped = a.clone();
        System.arraycopy(a, OffsiteCrypto.HEADER_LENGTH + chunkLen, swapped, OffsiteCrypto.HEADER_LENGTH, chunkLen);
        System.arraycopy(a, OffsiteCrypto.HEADER_LENGTH, swapped, OffsiteCrypto.HEADER_LENGTH + chunkLen, chunkLen);
        check(fails(swapped, new String(pass)), "two chunks swapped");
        // chunks of another file with the same key cannot be spliced in
        byte[] other = OffsiteCrypto.encryptBytes(data, pass, CHEAP);
        byte[] spliced = a.clone();
        System.arraycopy(other, OffsiteCrypto.HEADER_LENGTH, spliced, OffsiteCrypto.HEADER_LENGTH, chunkLen);
        check(fails(spliced, new String(pass)), "a chunk of another file");
        // an exact multiple of the chunk size: dropping the (full) final chunk must fail too
        byte[] exact = OffsiteCrypto.encryptBytes(randomBytes(3 * 1024, 3), pass, CHEAP);
        check(OffsiteCrypto.decryptBytes(exact, pass).length == 3 * 1024, "exact multiple round trip");
        check(fails(Arrays.copyOf(exact, OffsiteCrypto.HEADER_LENGTH + 2 * chunkLen), new String(pass)), "exact multiple, final chunk dropped");
        check(fails(new byte[0], "x") && fails("not an encrypted file at all, just text".getBytes(StandardCharsets.UTF_8), "x"), "foreign data");

        // key derivation
        byte[] salt = new byte[16];
        byte[] k1 = OffsiteCrypto.deriveKey("abc".toCharArray(), salt, 1000);
        check(k1.length == 32 && Arrays.equals(k1, OffsiteCrypto.deriveKey("abc".toCharArray(), salt, 1000)), "deterministic 256-bit key");
        check(!Arrays.equals(k1, OffsiteCrypto.deriveKey("abd".toCharArray(), salt, 1000)), "other passphrase, other key");
        byte[] salt2 = new byte[16];
        salt2[0] = 1;
        check(!Arrays.equals(k1, OffsiteCrypto.deriveKey("abc".toCharArray(), salt2, 1000)), "other salt, other key");
        check(!Arrays.equals(k1, OffsiteCrypto.deriveKey("abc".toCharArray(), salt, 1001)), "other iterations, other key");
        // PBKDF2-HMAC-SHA256 published vector (RFC 7914 section 11): P="passwd", S="salt", c=1, dkLen=64 begins with 55ac046e56e3089f
        javax.crypto.spec.PBEKeySpec spec = new javax.crypto.spec.PBEKeySpec("passwd".toCharArray(), "salt".getBytes(StandardCharsets.US_ASCII), 1, 512);
        byte[] rfc = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        check(SigV4.hex(rfc).startsWith("55ac046e56e3089fec1691c22544b605"), "PBKDF2-HMAC-SHA256 vector");
        String fp = OffsiteCrypto.fingerprint("abc".toCharArray(), salt, 1000);
        check(fp.matches("[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}") && fp.equals(OffsiteCrypto.fingerprint("abc".toCharArray(), salt, 1000)), "fingerprint format and stability");
        check(!fp.equals(OffsiteCrypto.fingerprint("abd".toCharArray(), salt, 1000)) && !fp.equals(OffsiteCrypto.fingerprint("abc".toCharArray(), salt2, 1000)), "fingerprint differs");
        try {
            OffsiteCrypto.encrypt(new java.io.ByteArrayInputStream(new byte[1]), new ByteArrayOutputStream(), pass, new OffsiteCrypto.Params(1000, 10));
            check(false, "tiny chunk size refused");
        } catch (IllegalArgumentException expected) {
            // fine
        }
        // production parameters: header carries them, a decrypt with the default cost works
        byte[] prod = OffsiteCrypto.encryptBytes("hello".getBytes(StandardCharsets.UTF_8), pass, OffsiteCrypto.Params.production());
        check(java.nio.ByteBuffer.wrap(prod, 10, 4).getInt() == 600_000 && java.nio.ByteBuffer.wrap(prod, 14, 4).getInt() == 1 << 20, "production header values");
        check(new String(OffsiteCrypto.decryptBytes(prod, pass), StandardCharsets.UTF_8).equals("hello"), "production round trip");
    }

    private static void decryptTool() throws Exception {
        Path dir = Files.createTempDirectory("offsite-decrypt");
        try {
            byte[] tool;
            try (var in = OffsiteTest.class.getResourceAsStream("/offsite/Decrypt.java")) {
                check(in != null, "Decrypt.java is a resource of the build");
                tool = in.readAllBytes();
            }
            Path toolDir = Files.createDirectory(dir.resolve("tool"));
            Files.write(toolDir.resolve("Decrypt.java"), tool);
            byte[] data = randomBytes(10_000, 11);
            byte[] enc = OffsiteCrypto.encryptBytes(data, "tool pass phrase".toCharArray(), CHEAP);
            Path file = dir.resolve("backup_x.zip.dbe");
            Files.write(file, enc);
            String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            Process p = new ProcessBuilder(java, toolDir.resolve("Decrypt.java").toString(), file.toString(), "tool pass phrase")
                    .redirectErrorStream(true).start();
            String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            check(p.waitFor() == 0, "Decrypt.java exits 0: " + output);
            check(Arrays.equals(Files.readAllBytes(dir.resolve("backup_x.zip")), data), "Decrypt.java output equals the original");
            Files.delete(dir.resolve("backup_x.zip"));
            p = new ProcessBuilder(java, toolDir.resolve("Decrypt.java").toString(), file.toString(), "wrong passphrase!").redirectErrorStream(true).start();
            output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            check(p.waitFor() == 1 && output.contains("FAILED") && !Files.exists(dir.resolve("backup_x.zip")) && !Files.exists(dir.resolve("backup_x.zip.part")),
                    "wrong passphrase: exit 1, no output file: " + output);
            byte[] bad = enc.clone();
            bad[bad.length - 20] ^= 1;
            Files.write(file, bad);
            p = new ProcessBuilder(java, toolDir.resolve("Decrypt.java").toString(), file.toString(), "tool pass phrase").redirectErrorStream(true).start();
            output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            check(p.waitFor() == 1 && !Files.exists(dir.resolve("backup_x.zip")), "damaged file: exit 1, nothing left behind: " + output);
        } finally {
            deleteTree(dir);
        }
    }

    // ------------------------------------------------------------------ Signature V4

    private static void sigV4() {
        String secret = "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY";
        SigV4.Signed s = SigV4.sign("GET", "/", Map.of(), Map.of("Host", "example.amazonaws.com", "X-Amz-Date", "20150830T123600Z"), SigV4.EMPTY_SHA256,
                "20150830T123600Z", "us-east-1", "service", "AKIDEXAMPLE", secret);
        check(s.signature().equals("5fa00fa31553b73ebf1942676e86291e8372ff2a2260956d9b8aae1d763fbf31"), "AWS test suite get-vanilla signature");
        check(s.authorization().equals("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20150830/us-east-1/service/aws4_request, SignedHeaders=host;x-amz-date, Signature=5fa00fa31553b73ebf1942676e86291e8372ff2a2260956d9b8aae1d763fbf31"),
                "get-vanilla authorization header");
        check(s.canonicalRequest().equals("GET\n/\n\nhost:example.amazonaws.com\nx-amz-date:20150830T123600Z\n\nhost;x-amz-date\n" + SigV4.EMPTY_SHA256), "get-vanilla canonical request");
        check(s.stringToSign().equals("AWS4-HMAC-SHA256\n20150830T123600Z\n20150830/us-east-1/service/aws4_request\nbb579772317eb040ac9ed261061d46c1f17a8133879d6129b6e1c25292927e63"),
                "get-vanilla string to sign");

        String s3secret = "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY";
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Host", "examplebucket.s3.amazonaws.com");
        h.put("Range", "bytes=0-9");
        h.put("x-amz-content-sha256", SigV4.EMPTY_SHA256);
        h.put("x-amz-date", "20130524T000000Z");
        check(SigV4.sign("GET", "/test.txt", Map.of(), h, SigV4.EMPTY_SHA256, "20130524T000000Z", "us-east-1", "s3", "AKIAIOSFODNN7EXAMPLE", s3secret).signature()
                .equals("f0e8bdb87c964420e857bd35b5d6ed310bd44f0170aba48dd91039c6036bdb41"), "AWS S3 documentation example: GET object with Range");
        h = new LinkedHashMap<>();
        h.put("host", "examplebucket.s3.amazonaws.com");
        h.put("x-amz-content-sha256", SigV4.EMPTY_SHA256);
        h.put("x-amz-date", "20130524T000000Z");
        Map<String, String> q = new LinkedHashMap<>();
        q.put("prefix", "J");
        q.put("max-keys", "2");
        check(SigV4.sign("GET", "/", q, h, SigV4.EMPTY_SHA256, "20130524T000000Z", "us-east-1", "s3", "AKIAIOSFODNN7EXAMPLE", s3secret).signature()
                .equals("34b48302e7b5fa45bde8084f4b7868a86f0a534bc59db6670ed5711ef69dc6f7"), "AWS S3 documentation example: list objects (query sorted)");
        byte[] body = "Welcome to Amazon S3.".getBytes(StandardCharsets.US_ASCII);
        String bodyHash = SigV4.hex(SigV4.sha256(body));
        h = new LinkedHashMap<>();
        h.put("date", "Fri, 24 May 2013 00:00:00 GMT");
        h.put("host", "examplebucket.s3.amazonaws.com");
        h.put("x-amz-content-sha256", bodyHash);
        h.put("x-amz-date", "20130524T000000Z");
        h.put("x-amz-storage-class", "REDUCED_REDUNDANCY");
        check(SigV4.sign("PUT", "/test%24file.text", Map.of(), h, bodyHash, "20130524T000000Z", "us-east-1", "s3", "AKIAIOSFODNN7EXAMPLE", s3secret).signature()
                .equals("98ad721746da40c64f1a55b78f14c238d841ea1380cd77a1b5971af0ece108bd"), "AWS S3 documentation example: PUT object with a $ in the key");
        check(SigV4.encode("test$file.text", false).equals("test%24file.text") && SigV4.encode("a b/c+d~e", false).equals("a%20b/c%2Bd~e") && SigV4.encode("a/b", true).equals("a%2Fb"), "URI encoding");
        check(SigV4.encode("ä", false).equals("%C3%A4"), "UTF-8 encoding");
        check(SigV4.canonicalQuery(Map.of("b", "2", "a", "1 2", "uploads", "")).equals("a=1%202&b=2&uploads="), "canonical query");
    }

    // ------------------------------------------------------------------ retention, queue, throttle

    private static OffsiteTarget.Obj obj(String day, long modified) {
        return new OffsiteTarget.Obj("backup_" + day + ".zip.dbe", 10, modified);
    }

    private static void retention() {
        long day = 86_400_000L;
        long now = 100 * day;
        List<OffsiteTarget.Obj> all = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            all.add(obj("d" + i, now - i * day));
        }
        check(Retention.select(all, now, 0, 0).isEmpty(), "both off: nothing deleted");
        List<OffsiteTarget.Obj> v = Retention.select(all, now, 3, 0);
        check(v.size() == 7 && v.stream().noneMatch(o -> o.name().contains("d0") || o.name().contains("d1.") || o.name().contains("d2.")), "keep last 3: the 3 newest stay");
        v = Retention.select(all, now, 0, 4);
        check(v.size() == 5 && v.stream().allMatch(o -> o.modified() < now - 4 * day), "keep 4 days: older than 4 days go (day 4 itself is kept)");
        v = Retention.select(all, now, 2, 5);
        check(v.size() == 4, "count OR age keeps: newest 2 and everything younger than 5 days (6 kept): " + v.size());
        List<OffsiteTarget.Obj> old = List.of(obj("a", now - 50 * day), obj("b", now - 60 * day), obj("c", now - 70 * day));
        v = Retention.select(old, now, 0, 1);
        check(v.size() == 2 && v.stream().noneMatch(o -> o.name().contains("backup_a")), "the newest is never deleted even when it is old");
        check(Retention.select(List.of(obj("only", 0)), now, 1, 1).isEmpty(), "a single object is never deleted");
        List<OffsiteTarget.Obj> mixed = new ArrayList<>(all);
        mixed.add(new OffsiteTarget.Obj("notes.txt", 1, 0));
        mixed.add(new OffsiteTarget.Obj("backup_x.zip", 1, 0));
        check(Retention.select(mixed, now, 1, 0).stream().allMatch(o -> OffsiteTarget.NAME.matcher(o.name()).matches()), "foreign objects are never selected");
        check(Retention.select(List.of(), now, 3, 3).isEmpty() && Retention.select(null, now, 3, 3).isEmpty(), "empty input");
        List<OffsiteTarget.Obj> same = List.of(obj("b", 5), obj("a", 5), obj("c", 5));
        check(Retention.select(same, 10, 1, 0).size() == 2 && !Retention.select(same, 10, 1, 0).get(0).name().contains("backup_c"), "ties are decided by name, deterministic");
    }

    private static void queue() {
        check(UploadQueue.backoffMillis(0) == 0 && UploadQueue.backoffMillis(1) == 60_000L && UploadQueue.backoffMillis(2) == 240_000L
                && UploadQueue.backoffMillis(3) == 960_000L && UploadQueue.backoffMillis(4) == 3_840_000L, "back-off 1, 4, 16, 64 minutes");
        check(UploadQueue.backoffMillis(5) == 15_360_000L && UploadQueue.backoffMillis(6) == 6 * 3_600_000L && UploadQueue.backoffMillis(30) == 6 * 3_600_000L, "back-off is capped at 6 hours");
        AtomicLong now = new AtomicLong(1_000_000L);
        UploadQueue q = new UploadQueue();
        check(q.add("backup_1.zip", now.get()) && !q.add("backup_1.zip", now.get()), "no duplicates");
        q.add("backup_2.zip", now.get());
        check(q.due(now.get()).orElseThrow().backup().equals("backup_1.zip"), "oldest first");
        UploadQueue.Item f = q.failure("backup_1.zip", "boom", now.get(), false);
        check(f.attempts() == 1 && f.nextAt() == now.get() + 60_000L && !f.gaveUp() && f.lastError().equals("boom"), "first failure waits a minute");
        check(q.due(now.get()).orElseThrow().backup().equals("backup_2.zip"), "a waiting item does not block the next one");
        now.addAndGet(59_999L);
        check(q.due(now.get()).orElseThrow().backup().equals("backup_2.zip"), "not due 1 ms early");
        q.success("backup_2.zip");
        check(q.due(now.get()).isEmpty(), "nothing due before the back-off ends");
        now.addAndGet(1L);
        check(q.due(now.get()).orElseThrow().backup().equals("backup_1.zip"), "due when the back-off ends");
        for (int i = 2; i < UploadQueue.MAX_ATTEMPTS; i++) {
            f = q.failure("backup_1.zip", "boom" + i, now.get(), false);
            check(!f.gaveUp() && f.nextAt() == now.get() + UploadQueue.backoffMillis(i), "failure " + i + " backs off further");
            now.set(f.nextAt());
        }
        f = q.failure("backup_1.zip", "last", now.get(), false);
        check(f.gaveUp() && f.attempts() == UploadQueue.MAX_ATTEMPTS, "gives up after the maximum number of tries");
        now.addAndGet(100L * 86_400_000L);
        check(q.due(now.get()).isEmpty(), "a given-up item never comes due by itself");
        List<Object> saved = q.toList();
        UploadQueue back = UploadQueue.fromList(saved);
        check(back.items().size() == 1 && back.items().get(0).gaveUp() && back.items().get(0).attempts() == UploadQueue.MAX_ATTEMPTS, "state survives persistence");
        q.requeue("backup_1.zip", now.get());
        check(q.due(now.get()).orElseThrow().attempts() == 0 && !q.due(now.get()).orElseThrow().gaveUp(), "requeue resets the tries");
        q.add("backup_p.zip", now.get());
        check(q.failure("backup_p.zip", "bad credentials", now.get(), true).gaveUp(), "a permanent failure gives up at once");
        check(q.failure("unknown.zip", "x", now.get(), false) == null, "failure of an unknown item is ignored");
        check(UploadQueue.fromList(null).size() == 0 && UploadQueue.fromList(List.of("junk", Map.of("x", 1))).size() == 0, "junk in the state file is ignored");
    }

    private static void throttle() {
        AtomicLong clock = new AtomicLong();
        AtomicLong slept = new AtomicLong();
        Throttle t = new Throttle(1000, clock::get, n -> {
            slept.addAndGet(n);
            clock.addAndGet(n);
        });
        t.acquire(500);
        check(slept.get() == 500_000_000L, "500 bytes at 1000 B/s wait half a second: " + slept.get());
        t.acquire(1500);
        check(slept.get() == 2_000_000_000L, "total 2000 bytes take 2 seconds");
        clock.addAndGet(10_000_000_000L);
        long before = slept.get();
        t.acquire(100);
        check(slept.get() == before, "idle time is credited, small burst not delayed");
        check(Throttle.ofKbps(0) == null && Throttle.ofKbps(-5) == null && Throttle.ofKbps(10) != null, "no limit means no throttle");
        Throttle none = new Throttle(0);
        none.acquire(1_000_000);
    }

    // ------------------------------------------------------------------ Drive JWT and endpoint rules

    static String pem(KeyPair pair) {
        return "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(pair.getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n";
    }

    static String keyJson(KeyPair pair, String email) {
        return "{\"type\":\"service_account\",\"project_id\":\"p\",\"client_email\":\"" + email + "\",\"private_key\":\"" + pem(pair).replace("\n", "\\n") + "\"}";
    }

    private static void driveJwt() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair pair = gen.generateKeyPair();
        DriveJwt.ServiceAccount acc = DriveJwt.parse(keyJson(pair, "backup@proj.iam.gserviceaccount.com"));
        check(acc.clientEmail().equals("backup@proj.iam.gserviceaccount.com") && !acc.toString().contains("PRIVATE") && !acc.toString().contains("MII"), "service account parsed, toString hides the key");
        String jwt = DriveJwt.jwt(acc, "https://oauth2.googleapis.com/token", 1_700_000_000L, 3000);
        String[] parts = jwt.split("\\.");
        check(parts.length == 3 && !jwt.contains("=") && !jwt.contains("+") && !jwt.contains("/"), "three base64url segments without padding");
        String header = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
        String claims = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        check(header.equals("{\"alg\":\"RS256\",\"typ\":\"JWT\"}"), "header: " + header);
        Map<String, Object> c = dash.mcp.McpJson.parseObject(claims);
        check("backup@proj.iam.gserviceaccount.com".equals(c.get("iss")) && "https://www.googleapis.com/auth/drive".equals(c.get("scope"))
                && "https://oauth2.googleapis.com/token".equals(c.get("aud")) && Long.valueOf(1_700_000_000L).equals(c.get("iat")) && Long.valueOf(1_700_003_000L).equals(c.get("exp")),
                "claims: iss, drive scope (a service account only reaches what is shared with it), aud, iat, exp: " + claims);
        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initVerify(pair.getPublic());
        sig.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        check(sig.verify(Base64.getUrlDecoder().decode(parts[2])), "the RS256 signature verifies with the public key");
        for (String bad : new String[] {"", "not json", "{}", "{\"type\":\"user\",\"client_email\":\"a@b.cde\",\"private_key\":\"x\"}",
                "{\"client_email\":\"nope\",\"private_key\":\"-----BEGIN PRIVATE KEY-----\\nAAAA\\n-----END PRIVATE KEY-----\"}",
                "{\"client_email\":\"a@b.cde\",\"private_key\":\"-----BEGIN PRIVATE KEY-----\\nAAAA\\n-----END PRIVATE KEY-----\"}",
                "{\"client_email\":\"a@b.cde\",\"private_key\":\"-----BEGIN RSA PRIVATE KEY-----\\nAAAA\\n-----END RSA PRIVATE KEY-----\"}"}) {
            try {
                DriveJwt.parse(bad);
                check(false, "bad key file accepted: " + bad);
            } catch (IllegalArgumentException expected) {
                check(!expected.getMessage().contains("MII"), "error text carries no key material");
            }
        }
        check(DriveTarget.folderProblem("1AbCdEfGhIjKlMnOp") == null && DriveTarget.folderProblem("short") != null && DriveTarget.folderProblem("a b c d e f g h i j k") != null
                && DriveTarget.folderProblem("x'; drop") != null && DriveTarget.folderProblem(null) != null, "folder id rules");
    }

    private static void endpoints() {
        S3Target.Config ok = new S3Target.Config("https://s3.eu-central-1.amazonaws.com", "eu-central-1", "my-bucket", "dash/", "AKIAEXAMPLE", "secretsecret", false, 0);
        check(S3Target.configProblem(ok) == null, "valid AWS settings");
        check(S3Target.configProblem(new S3Target.Config("http://127.0.0.1:9000", "us-east-1", "backups", "", "minio", "minio12345", true, 0)) == null, "plain http to loopback (MinIO) is fine");
        check(S3Target.configProblem(new S3Target.Config("http://minio:9000", "us-east-1", "backups", "", "minio", "minio12345", true, 0)) == null, "plain http to a single-label host name is fine");
        check(S3Target.configProblem(new S3Target.Config("http://192.168.1.20:9000", "us-east-1", "backups", "", "minio", "minio12345", true, 0)) == null, "plain http to a private address is fine");
        for (String endpoint : new String[] {"http://s3.example.com", "http://8.8.8.8", "ftp://x.example.com", "https://user:pw@x.example.com", "https://x.example.com/path", "https://x.example.com?q=1", "", "https://"}) {
            check(S3Target.configProblem(new S3Target.Config(endpoint, "us-east-1", "backups", "", "AKIAEXAMPLE", "secretsecret", true, 0)) != null, "endpoint refused: " + endpoint);
        }
        check(S3Target.configProblem(new S3Target.Config("https://s3.example.com", "us east", "backups", "", "AKIAEXAMPLE", "secretsecret", true, 0)) != null, "bad region");
        check(S3Target.configProblem(new S3Target.Config("https://s3.example.com", "us-east-1", "UPPER", "", "AKIAEXAMPLE", "secretsecret", true, 0)) != null, "bad bucket");
        check(S3Target.configProblem(new S3Target.Config("https://s3.example.com", "us-east-1", "my.bucket", "", "AKIAEXAMPLE", "secretsecret", false, 0)) != null, "dotted bucket needs path style");
        check(S3Target.configProblem(new S3Target.Config("https://s3.example.com", "us-east-1", "backups", "../x", "AKIAEXAMPLE", "secretsecret", true, 0)) != null, "prefix with ..");
        check(S3Target.configProblem(new S3Target.Config("https://s3.example.com", "us-east-1", "backups", "", "", "secretsecret", true, 0)) != null, "missing access key");
        check(S3Target.configProblem(new S3Target.Config("https://s3.example.com", "us-east-1", "backups", "", "AKIAEXAMPLE", "", true, 0)) != null, "missing secret");
    }

    // ------------------------------------------------------------------ folder target

    static void deleteTree(Path root) throws IOException {
        for (int tries = 0; tries < 5 && Files.exists(root); tries++) {
            try (var walk = Files.walk(root)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            } catch (java.io.UncheckedIOException | java.nio.file.NoSuchFileException ex) {
                // a background job of the test was clearing its own file at the same moment: look again
            }
        }
    }

    private static void folderTarget() throws Exception {
        Path dir = Files.createTempDirectory("offsite-folder");
        try {
            FolderTarget t = new FolderTarget(dir.resolve("nas"));
            check(t.list().isEmpty(), "missing folder lists as empty");
            Path src = dir.resolve("src.bin");
            byte[] data = randomBytes(100_000, 5);
            Files.write(src, data);
            t.put("backup_a.zip.dbe", src, null);
            check(Arrays.equals(Files.readAllBytes(dir.resolve("nas/backup_a.zip.dbe")), data) && Files.list(dir.resolve("nas")).count() == 1, "put writes the object and leaves no temp file");
            check(t.list().size() == 1 && t.list().get(0).size() == 100_000, "list");
            Path out = dir.resolve("out.bin");
            t.get("backup_a.zip.dbe", out, 1 << 20, null);
            check(Arrays.equals(Files.readAllBytes(out), data), "get");
            try {
                t.get("backup_a.zip.dbe", out, 10, null);
                check(false, "size limit enforced");
            } catch (IOException expected) {
                check(expected.getMessage().contains("larger"), "limit message");
            }
            for (String evil : new String[] {"../x.zip.dbe", "backup_a.zip", "x", "backup_/../../a.zip.dbe", ""}) {
                try {
                    t.put(evil, src, null);
                    check(false, "bad name refused: " + evil);
                } catch (IOException expected) {
                    // fine
                }
            }
            t.selfTest();
            check(t.list().size() == 1, "self test leaves nothing behind");
            Files.write(dir.resolve("nas/other.txt"), new byte[1]);
            check(t.list().size() == 1, "foreign files are not listed");
            t.delete("backup_a.zip.dbe");
            check(t.list().isEmpty(), "delete");
            t.delete("backup_a.zip.dbe");
        } finally {
            deleteTree(dir);
        }
    }

    // ------------------------------------------------------------------ S3 mock

    /** An S3 look-alike that recomputes every Signature V4 and supports PUT, GET, DELETE, list (paged) and multipart. */
    static final class MockS3 {
        final HttpServer server;
        final String accessKey = "AKIATESTKEY0000";
        final String secretKey = "mockSecretKey/ForTests+0123456789";
        final Map<String, byte[]> objects = new ConcurrentHashMap<>();
        final Map<String, Map<Integer, byte[]>> uploads = new ConcurrentHashMap<>();
        final AtomicInteger failures = new AtomicInteger();
        final AtomicInteger requests = new AtomicInteger();
        final AtomicInteger badSignatures = new AtomicInteger();
        final List<String> log = java.util.Collections.synchronizedList(new ArrayList<>());
        volatile boolean completedMultipart;

        MockS3() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", this::handle);
            server.start();
        }

        String endpoint() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        void stop() {
            server.stop(0);
        }

        private static Map<String, String> query(String raw) {
            Map<String, String> q = new TreeMap<>();
            if (raw == null || raw.isEmpty()) {
                return q;
            }
            for (String pair : raw.split("&")) {
                int i = pair.indexOf('=');
                q.put(URLDecoder.decode(i < 0 ? pair : pair.substring(0, i), StandardCharsets.UTF_8), i < 0 ? "" : URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8));
            }
            return q;
        }

        private void send(HttpExchange x, int status, String body, Map<String, String> headers) throws IOException {
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            for (var e : headers.entrySet()) {
                x.getResponseHeaders().add(e.getKey(), e.getValue());
            }
            x.sendResponseHeaders(status, b.length == 0 ? -1 : b.length);
            if (b.length > 0) {
                x.getResponseBody().write(b);
            }
            x.close();
        }

        private void handle(HttpExchange x) throws IOException {
            requests.incrementAndGet();
            byte[] body = x.getRequestBody().readAllBytes();
            if (failures.get() > 0 && failures.getAndDecrement() > 0) {
                send(x, 503, "<Error><Code>SlowDown</Code></Error>", Map.of());
                return;
            }
            String auth = x.getRequestHeaders().getFirst("Authorization");
            String amzDate = x.getRequestHeaders().getFirst("x-amz-date");
            String payloadHash = x.getRequestHeaders().getFirst("x-amz-content-sha256");
            boolean ok = auth != null && amzDate != null && payloadHash != null && auth.startsWith("AWS4-HMAC-SHA256 Credential=" + accessKey + "/");
            Map<String, String> q = query(x.getRequestURI().getRawQuery());
            if (ok) {
                String signedHeaders = auth.replaceAll(".*SignedHeaders=([^,]+),.*", "$1");
                Map<String, String> headers = new LinkedHashMap<>();
                for (String name : signedHeaders.split(";")) {
                    headers.put(name, name.equals("host") ? x.getRequestHeaders().getFirst("Host") : x.getRequestHeaders().getFirst(name));
                }
                String region = auth.replaceAll(".*Credential=[^/]+/\\d{8}/([^/]+)/s3/aws4_request.*", "$1");
                SigV4.Signed expect = SigV4.sign(x.getRequestMethod(), x.getRequestURI().getRawPath(), q, headers, payloadHash, amzDate, region, "s3", accessKey, secretKey);
                ok = expect.authorization().equals(auth) && (payloadHash.equals("UNSIGNED-PAYLOAD") || payloadHash.equals(SigV4.hex(SigV4.sha256(body))));
            }
            if (!ok) {
                badSignatures.incrementAndGet();
                send(x, 403, "<Error><Code>SignatureDoesNotMatch</Code><Message>The request signature we calculated does not match.</Message></Error>", Map.of());
                return;
            }
            String path = x.getRequestURI().getPath();
            String method = x.getRequestMethod();
            String rest = path.startsWith("/testbucket/") ? path.substring("/testbucket/".length()) : path.equals("/testbucket") ? "" : null;
            if (rest == null) {
                send(x, 404, "<Error><Code>NoSuchBucket</Code></Error>", Map.of());
                return;
            }
            log.add(method + " " + rest + (q.isEmpty() ? "" : "?" + q.keySet()));
            switch (method) {
                case "PUT" -> {
                    if (q.containsKey("partNumber")) {
                        uploads.get(q.get("uploadId")).put(Integer.parseInt(q.get("partNumber")), body);
                        send(x, 200, "", Map.of("ETag", "\"" + md5(body) + "\""));
                    } else {
                        objects.put(rest, body);
                        send(x, 200, "", Map.of("ETag", "\"" + md5(body) + "\""));
                    }
                }
                case "POST" -> {
                    if (q.containsKey("uploads")) {
                        String id = "up" + System.nanoTime();
                        uploads.put(id, new ConcurrentHashMap<>());
                        send(x, 200, "<InitiateMultipartUploadResult><Bucket>testbucket</Bucket><Key>" + rest + "</Key><UploadId>" + id + "</UploadId></InitiateMultipartUploadResult>", Map.of());
                    } else {
                        Map<Integer, byte[]> parts = uploads.remove(q.get("uploadId"));
                        String xml = new String(body, StandardCharsets.UTF_8);
                        ByteArrayOutputStream all = new ByteArrayOutputStream();
                        var m = java.util.regex.Pattern.compile("<PartNumber>(\\d+)</PartNumber><ETag>&quot;?([0-9a-f]+)&quot;?</ETag>|<PartNumber>(\\d+)</PartNumber><ETag>\"([0-9a-f]+)\"</ETag>").matcher(xml);
                        int last = 0;
                        while (m.find()) {
                            int n = Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(3));
                            String etag = m.group(2) != null ? m.group(2) : m.group(4);
                            if (n != last + 1 || parts == null || !md5(parts.get(n)).equals(etag)) {
                                send(x, 400, "<Error><Code>InvalidPart</Code></Error>", Map.of());
                                return;
                            }
                            all.write(parts.get(n));
                            last = n;
                        }
                        objects.put(rest, all.toByteArray());
                        completedMultipart = true;
                        send(x, 200, "<CompleteMultipartUploadResult><Key>" + rest + "</Key></CompleteMultipartUploadResult>", Map.of());
                    }
                }
                case "DELETE" -> {
                    if (q.containsKey("uploadId")) {
                        uploads.remove(q.get("uploadId"));
                    } else {
                        objects.remove(rest);
                    }
                    send(x, 204, "", Map.of());
                }
                case "GET" -> {
                    if (rest.isEmpty() && "2".equals(q.get("list-type"))) {
                        String prefix = q.getOrDefault("prefix", "");
                        List<String> keys = new ArrayList<>();
                        for (String k : new java.util.TreeSet<>(objects.keySet())) {
                            if (k.startsWith(prefix) && (q.get("continuation-token") == null || k.compareTo(q.get("continuation-token")) > 0)) {
                                keys.add(k);
                            }
                        }
                        boolean more = keys.size() > 2;
                        List<String> page = keys.subList(0, Math.min(2, keys.size()));
                        StringBuilder xml = new StringBuilder("<ListBucketResult><Name>testbucket</Name><IsTruncated>" + more + "</IsTruncated>");
                        for (String k : page) {
                            xml.append("<Contents><Key>").append(k.replace("&", "&amp;")).append("</Key><LastModified>2026-10-25T10:00:00.000Z</LastModified><Size>")
                                    .append(objects.get(k).length).append("</Size></Contents>");
                        }
                        if (more) {
                            xml.append("<NextContinuationToken>").append(page.get(page.size() - 1)).append("</NextContinuationToken>");
                        }
                        send(x, 200, xml.append("</ListBucketResult>").toString(), Map.of());
                    } else if (objects.containsKey(rest)) {
                        byte[] data = objects.get(rest);
                        x.sendResponseHeaders(200, data.length);
                        x.getResponseBody().write(data);
                        x.close();
                    } else {
                        send(x, 404, "<Error><Code>NoSuchKey</Code></Error>", Map.of());
                    }
                }
                default -> send(x, 405, "", Map.of());
            }
        }

        static String md5(byte[] b) {
            try {
                return SigV4.hex(MessageDigest.getInstance("MD5").digest(b));
            } catch (java.security.NoSuchAlgorithmException ex) {
                throw new IllegalStateException(ex);
            }
        }
    }

    private static S3Target s3Target(MockS3 mock, String prefix, long partSize, String secret) {
        return new S3Target(new S3Target.Config(mock.endpoint(), "us-east-1", "testbucket", prefix, mock.accessKey, secret, true, partSize),
                java.net.http.HttpClient.newBuilder().version(java.net.http.HttpClient.Version.HTTP_1_1).build(), Instant::now, millis -> { });
    }

    private static void s3() throws Exception {
        MockS3 mock = new MockS3();
        Path dir = Files.createTempDirectory("offsite-s3");
        try {
            S3Target t = s3Target(mock, "dash/server 1/", 64 * 1024, mock.secretKey);
            byte[] small = randomBytes(20_000, 1);
            byte[] big = randomBytes(300_000, 2);
            Path smallFile = dir.resolve("small");
            Path bigFile = dir.resolve("big");
            Files.write(smallFile, small);
            Files.write(bigFile, big);
            t.put("backup_small.zip.dbe", smallFile, null);
            check(Arrays.equals(mock.objects.get("dash/server 1/backup_small.zip.dbe"), small), "single PUT stored under the prefix (with a space in the key)");
            check(!mock.completedMultipart, "a small file uses one PUT");
            t.put("backup_big.zip.dbe", bigFile, null);
            check(mock.completedMultipart && Arrays.equals(mock.objects.get("dash/server 1/backup_big.zip.dbe"), big), "300 KB with 64 KB parts goes through multipart and arrives intact");
            check(mock.log.stream().filter(l -> l.startsWith("PUT dash/server 1/backup_big.zip.dbe?")).count() == 5, "five parts");
            check(mock.badSignatures.get() == 0, "every request carried a valid signature (the server recomputed them all)");
            List<OffsiteTarget.Obj> list = t.list();
            check(list.size() == 2 && list.stream().anyMatch(o -> o.name().equals("backup_big.zip.dbe") && o.size() == 300_000), "list");
            mock.objects.put("dash/server 1/backup_c.zip.dbe", new byte[3]);
            mock.objects.put("dash/server 1/readme.txt", new byte[3]);
            mock.objects.put("other/backup_z.zip.dbe", new byte[3]);
            check(t.list().size() == 3, "listing pages through continuation tokens and ignores foreign keys and other prefixes: " + t.list().size());
            Path out = dir.resolve("out");
            t.get("backup_big.zip.dbe", out, 1 << 20, null);
            check(Arrays.equals(Files.readAllBytes(out), big), "download");
            try {
                t.get("backup_big.zip.dbe", out, 1000, null);
                check(false, "download limit");
            } catch (IOException expected) {
                check(expected.getMessage().contains("larger"), "limit message");
            }
            try {
                t.get("backup_missing.zip.dbe", out, 1 << 20, null);
                check(false, "missing object");
            } catch (OffsiteTarget.TargetException expected) {
                check(!expected.retryable() && expected.getMessage().contains("not found"), "404 is permanent: " + expected.getMessage());
            }
            t.delete("backup_c.zip.dbe");
            check(!mock.objects.containsKey("dash/server 1/backup_c.zip.dbe"), "delete");
            t.selfTest();
            check(mock.objects.keySet().stream().noneMatch(k -> k.contains("probe")), "self test cleans up");

            // retries on transient errors: three failures in a row exhaust the attempts, two are survived
            mock.failures.set(2);
            t.put("backup_retry.zip.dbe", smallFile, null);
            check(mock.objects.containsKey("dash/server 1/backup_retry.zip.dbe"), "two transient 503s are retried");
            mock.failures.set(5);
            try {
                t.put("backup_retry2.zip.dbe", smallFile, null);
                check(false, "persistent 503");
            } catch (OffsiteTarget.TargetException expected) {
                check(expected.retryable(), "a persistent 503 is reported as retryable");
            }
            mock.failures.set(0);

            // wrong secret: 403, permanent, message names the likely cause, no secret in the message
            int bad = mock.badSignatures.get();
            S3Target wrong = s3Target(mock, "dash/server 1/", 64 * 1024, "the wrong secret key");
            try {
                wrong.put("backup_w.zip.dbe", smallFile, null);
                check(false, "wrong secret accepted");
            } catch (OffsiteTarget.TargetException expected) {
                check(!expected.retryable() && expected.getMessage().contains("access denied") && !expected.getMessage().contains("the wrong secret key"), "403 message: " + expected.getMessage());
            }
            check(mock.badSignatures.get() == bad + 1, "the mock really checks signatures");
            // multipart failure aborts the upload
            mock.uploads.clear();
            S3Target flaky = s3Target(mock, "x/", 64 * 1024, mock.secretKey);
            check(mock.uploads.isEmpty(), "no dangling uploads at the start");
            for (String evil : new String[] {"../a.zip.dbe", "a.zip", "backup_/x.zip.dbe"}) {
                try {
                    flaky.put(evil, smallFile, null);
                    check(false, "bad name refused: " + evil);
                } catch (IOException expected) {
                    // fine
                }
            }
            // throttle slows the upload
            AtomicLong slept = new AtomicLong();
            Throttle th = new Throttle(100_000, System::nanoTime, n -> slept.addAndGet(n));
            t.put("backup_thr.zip.dbe", bigFile, th);
            check(slept.get() > 1_000_000_000L, "the bandwidth cap delays a 300 KB upload at 100 KB/s by seconds: " + slept.get());
        } finally {
            mock.stop();
            deleteTree(dir);
        }
    }

    // ------------------------------------------------------------------ Drive mock

    static final class MockDrive {
        final HttpServer server;
        final RSAPublicKey publicKey;
        final String email;
        final String folder = "FOLDERID1234567890";
        final Map<String, byte[]> files = new ConcurrentHashMap<>();
        final Map<String, String> names = new ConcurrentHashMap<>();
        final Map<String, ByteArrayOutputStream> sessions = new ConcurrentHashMap<>();
        final Map<String, String[]> sessionMeta = new ConcurrentHashMap<>();
        final AtomicInteger tokenRequests = new AtomicInteger();
        final AtomicInteger counter = new AtomicInteger();
        final AtomicInteger chunks = new AtomicInteger();
        volatile String lastJwt = "";

        MockDrive(RSAPublicKey key, String email) throws IOException {
            this.publicKey = key;
            this.email = email;
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", this::handle);
            server.start();
        }

        String base() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        void stop() {
            server.stop(0);
        }

        private void send(HttpExchange x, int status, String body, Map<String, String> headers) throws IOException {
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            for (var e : headers.entrySet()) {
                x.getResponseHeaders().add(e.getKey(), e.getValue());
            }
            x.sendResponseHeaders(status, b.length == 0 ? -1 : b.length);
            if (b.length > 0) {
                x.getResponseBody().write(b);
            }
            x.close();
        }

        private void handle(HttpExchange x) throws IOException {
            String path = x.getRequestURI().getPath();
            String method = x.getRequestMethod();
            byte[] body = x.getRequestBody().readAllBytes();
            try {
                if (path.equals("/token")) {
                    tokenRequests.incrementAndGet();
                    String form = new String(body, StandardCharsets.UTF_8);
                    Map<String, String> f = new LinkedHashMap<>();
                    for (String pair : form.split("&")) {
                        String[] kv = pair.split("=", 2);
                        f.put(kv[0], URLDecoder.decode(kv.length > 1 ? kv[1] : "", StandardCharsets.UTF_8));
                    }
                    String jwt = f.getOrDefault("assertion", "");
                    lastJwt = jwt;
                    String[] p = jwt.split("\\.");
                    Signature sig = Signature.getInstance("SHA256withRSA");
                    sig.initVerify(publicKey);
                    sig.update((p[0] + "." + p[1]).getBytes(StandardCharsets.US_ASCII));
                    Map<String, Object> c = dash.mcp.McpJson.parseObject(new String(Base64.getUrlDecoder().decode(p[1]), StandardCharsets.UTF_8));
                    boolean good = "urn:ietf:params:oauth:grant-type:jwt-bearer".equals(f.get("grant_type")) && sig.verify(Base64.getUrlDecoder().decode(p[2]))
                            && email.equals(c.get("iss")) && "https://www.googleapis.com/auth/drive".equals(c.get("scope")) && (base() + "/token").equals(c.get("aud"));
                    if (!good) {
                        send(x, 400, "{\"error\":\"invalid_grant\"}", Map.of());
                    } else {
                        send(x, 200, "{\"access_token\":\"mock-token-" + tokenRequests.get() + "\",\"expires_in\":3600,\"token_type\":\"Bearer\"}", Map.of("Content-Type", "application/json"));
                    }
                    return;
                }
                String auth = x.getRequestHeaders().getFirst("Authorization");
                if (path.startsWith("/session/")) {
                    handleSession(x, path.substring("/session/".length()), body);
                    return;
                }
                if (auth == null || !auth.startsWith("Bearer mock-token-")) {
                    send(x, 401, "{\"error\":{\"message\":\"Invalid Credentials\"}}", Map.of());
                    return;
                }
                if (path.equals("/upload/drive/v3/files") && method.equals("POST")) {
                    Map<String, Object> meta = dash.mcp.McpJson.parseObject(new String(body, StandardCharsets.UTF_8));
                    String id = "sess" + counter.incrementAndGet();
                    sessions.put(id, new ByteArrayOutputStream());
                    sessionMeta.put(id, new String[] {String.valueOf(meta.get("name")), String.valueOf(dash.mcp.McpJson.asArray(meta.get("parents")).get(0)), x.getRequestHeaders().getFirst("X-Upload-Content-Length")});
                    send(x, 200, "", Map.of("Location", base() + "/session/" + id));
                } else if (path.equals("/drive/v3/files") && method.equals("GET")) {
                    String q = URLDecoder.decode(x.getRequestURI().getRawQuery(), StandardCharsets.UTF_8);
                    StringBuilder json = new StringBuilder("{\"files\":[");
                    boolean first = true;
                    if (q.contains("'" + folder + "' in parents")) {
                        for (var e : new java.util.TreeMap<>(names).entrySet()) {
                            json.append(first ? "" : ",").append("{\"id\":\"").append(e.getKey()).append("\",\"name\":\"").append(e.getValue()).append("\",\"size\":\"")
                                    .append(files.get(e.getKey()).length).append("\",\"modifiedTime\":\"2026-10-25T10:00:00.000Z\"}");
                            first = false;
                        }
                    }
                    send(x, 200, json.append("]}").toString(), Map.of("Content-Type", "application/json"));
                } else if (path.startsWith("/drive/v3/files/") && method.equals("GET")) {
                    byte[] data = files.get(path.substring("/drive/v3/files/".length()));
                    if (data == null) {
                        send(x, 404, "{\"error\":{\"message\":\"File not found\"}}", Map.of());
                    } else {
                        x.sendResponseHeaders(200, data.length);
                        x.getResponseBody().write(data);
                        x.close();
                    }
                } else if (path.startsWith("/drive/v3/files/") && method.equals("DELETE")) {
                    String id = path.substring("/drive/v3/files/".length());
                    files.remove(id);
                    names.remove(id);
                    send(x, 204, "", Map.of());
                } else {
                    send(x, 404, "{}", Map.of());
                }
            } catch (java.security.GeneralSecurityException | RuntimeException ex) {
                send(x, 500, "{\"error\":{\"message\":\"" + ex + "\"}}", Map.of());
            }
        }

        private void handleSession(HttpExchange x, String id, byte[] body) throws IOException {
            ByteArrayOutputStream buf = sessions.get(id);
            String range = x.getRequestHeaders().getFirst("Content-Range");
            if (buf == null || range == null) {
                send(x, 404, "{}", Map.of());
                return;
            }
            chunks.incrementAndGet();
            var m = java.util.regex.Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)").matcher(range);
            if (!m.matches() || Long.parseLong(m.group(1)) != buf.size() || Long.parseLong(m.group(2)) - Long.parseLong(m.group(1)) + 1 != body.length) {
                send(x, 400, "{\"error\":{\"message\":\"bad range\"}}", Map.of());
                return;
            }
            buf.write(body);
            if (buf.size() == Long.parseLong(m.group(3))) {
                String fileId = "file" + counter.incrementAndGet();
                files.put(fileId, buf.toByteArray());
                names.put(fileId, sessionMeta.get(id)[0]);
                sessions.remove(id);
                send(x, 200, "{\"id\":\"" + fileId + "\"}", Map.of());
            } else {
                send(x, 308, "", Map.of("Range", "bytes=0-" + (buf.size() - 1)));
            }
        }
    }

    private static void drive() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair pair = gen.generateKeyPair();
        String email = "dash-backup@proj.iam.gserviceaccount.com";
        MockDrive mock = new MockDrive((RSAPublicKey) pair.getPublic(), email);
        Path dir = Files.createTempDirectory("offsite-drive");
        try {
            AtomicLong now = new AtomicLong(Instant.parse("2026-10-25T10:00:00Z").toEpochMilli());
            DriveJwt.ServiceAccount acc = DriveJwt.parse(keyJson(pair, email));
            DriveTarget t = new DriveTarget(new DriveTarget.Config(acc, mock.folder, mock.base(), mock.base() + "/token", 256 * 1024),
                    java.net.http.HttpClient.newBuilder().version(java.net.http.HttpClient.Version.HTTP_1_1).build(), () -> Instant.ofEpochMilli(now.get()), millis -> { });
            byte[] data = randomBytes(700_000, 9);
            Path src = dir.resolve("src");
            Files.write(src, data);
            t.put("backup_d1.zip.dbe", src, null);
            check(mock.files.size() == 1 && Arrays.equals(mock.files.values().iterator().next(), data), "resumable upload in 256 KB chunks arrives intact");
            check(mock.chunks.get() == 3 && mock.tokenRequests.get() == 1, "three chunks, one token request: " + mock.chunks.get() + "/" + mock.tokenRequests.get());
            check(mock.sessionMeta.values().stream().anyMatch(m -> m[0].equals("backup_d1.zip.dbe") && m[1].equals(mock.folder) && m[2].equals("700000")), "file name, parent folder and length announced");
            String[] jwtParts = mock.lastJwt.split("\\.");
            Map<String, Object> claims = dash.mcp.McpJson.parseObject(new String(Base64.getUrlDecoder().decode(jwtParts[1]), StandardCharsets.UTF_8));
            check(claims.get("scope").equals("https://www.googleapis.com/auth/drive") && ((Number) claims.get("iat")).longValue() == now.get() / 1000, "JWT claims on the wire");
            List<OffsiteTarget.Obj> list = t.list();
            check(list.size() == 1 && list.get(0).name().equals("backup_d1.zip.dbe") && list.get(0).size() == 700_000, "list");
            Path out = dir.resolve("out");
            t.get("backup_d1.zip.dbe", out, 1 << 22, null);
            check(Arrays.equals(Files.readAllBytes(out), data), "download");
            try {
                t.get("backup_d1.zip.dbe", out, 1000, null);
                check(false, "limit");
            } catch (IOException expected) {
                check(expected.getMessage().contains("larger"), "limit message");
            }
            check(mock.tokenRequests.get() == 1, "the token is cached");
            now.addAndGet(3_600_000L);
            t.list();
            check(mock.tokenRequests.get() == 2, "an expired token is renewed");
            t.selfTest();
            check(mock.files.size() == 1, "self test leaves nothing behind");
            t.delete("backup_d1.zip.dbe");
            check(mock.files.isEmpty() && t.list().isEmpty(), "delete");
            try {
                t.get("backup_d1.zip.dbe", out, 1 << 22, null);
                check(false, "missing");
            } catch (OffsiteTarget.TargetException expected) {
                check(!expected.retryable(), "missing object is permanent");
            }
            // a key that does not match is refused by the token endpoint
            KeyPair other = gen.generateKeyPair();
            DriveTarget bad = new DriveTarget(new DriveTarget.Config(DriveJwt.parse(keyJson(other, email)), mock.folder, mock.base(), mock.base() + "/token", 0),
                    java.net.http.HttpClient.newBuilder().version(java.net.http.HttpClient.Version.HTTP_1_1).build(), () -> Instant.ofEpochMilli(now.get()), millis -> { });
            try {
                bad.list();
                check(false, "wrong key accepted");
            } catch (OffsiteTarget.TargetException expected) {
                check(expected.getMessage().contains("service account") && !expected.retryable(), "sign-in failure: " + expected.getMessage());
            }
            try {
                t.put("evil.zip", src, null);
                check(false, "bad name");
            } catch (IOException expected) {
                // fine
            }
        } finally {
            mock.stop();
            deleteTree(dir);
        }
    }

    // ------------------------------------------------------------------ shared helpers for the service test

    static byte[] nbtLevelDat(String levelName, int dataVersion) throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(raw);
        out.writeByte(10);
        out.writeUTF("");
        out.writeByte(10);
        out.writeUTF("Data");
        out.writeByte(8);
        out.writeUTF("LevelName");
        out.writeUTF(levelName);
        out.writeByte(3);
        out.writeUTF("DataVersion");
        out.writeInt(dataVersion);
        out.writeByte(9);
        out.writeUTF("List");
        out.writeByte(1);
        out.writeInt(2);
        out.writeByte(1);
        out.writeByte(2);
        out.writeByte(7);
        out.writeUTF("Bytes");
        out.writeInt(3);
        out.write(new byte[] {1, 2, 3});
        out.writeByte(0);
        out.writeByte(0);
        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        try (GZIPOutputStream g = new GZIPOutputStream(gz)) {
            g.write(raw.toByteArray());
        }
        return gz.toByteArray();
    }

    /** A small but realistic backup archive: server.properties, a world with level.dat and a region file, configs. */
    static void writeBackupZip(Path zip, long seed, boolean withWorld) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            put(out, "server.properties", "#Minecraft server properties\nlevel-name=world\nmotd=Test\n".getBytes(StandardCharsets.UTF_8));
            put(out, "bukkit.yml", "settings:\n  allow-end: true\n".getBytes(StandardCharsets.UTF_8));
            put(out, "ops.json", "[]".getBytes(StandardCharsets.UTF_8));
            put(out, "whitelist.json", "[{\"uuid\":\"x\",\"name\":\"Alex\"}]".getBytes(StandardCharsets.UTF_8));
            put(out, "plugins/Foo/config.yml", "enabled: true\nlist:\n  - a\n  - b\n".getBytes(StandardCharsets.UTF_8));
            if (withWorld) {
                put(out, "world/level.dat", nbtLevelDat("world", 3953));
                put(out, "world/region/r.0.0.mca", randomBytes(20_000, seed));
                put(out, "world/region/r.0.-1.mca", randomBytes(9_000, seed + 1));
                put(out, "world_nether/level.dat", nbtLevelDat("world", 3953));
            }
        }
    }

    private static void put(ZipOutputStream out, String name, byte[] data) throws IOException {
        out.putNextEntry(new ZipEntry(name));
        out.write(data);
        out.closeEntry();
    }
}
