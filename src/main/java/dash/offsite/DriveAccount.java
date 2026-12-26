package dash.offsite;

import dash.mcp.McpJson;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * The connection to the Google account of the owner: one sign-in attempt at a time (kept in memory and asked for by an own
 * thread), the stored permission, and access tokens made from it. The client secret and the refresh token are stored encrypted
 * in {@link OffsiteStore}; together with the client they belong to, so that a failed new attempt never breaks a working
 * connection. Nothing in here returns a credential to a page. Thread-safe, platform free.
 */
public final class DriveAccount {
    /** What a page may know about the sign-in. {@code code} and {@code url} only while waiting. */
    record View(boolean connected, boolean lost, String email, boolean client, boolean waiting, String code, String url, long expiresAt, String error) {
    }

    private final OffsiteStore store;
    private final GoogleSignIn google;
    private final LongSupplier clock;
    private final boolean background;
    private final java.util.function.BiConsumer<String, String> audit;
    private final Object lock = new Object();
    /** Held while a token is renewed, so that a page never waits for Google. */
    private final Object renewing = new Object();

    private Attempt attempt;
    private String error = "";
    private String access;
    private long accessUntil;
    private long generation;

    private static final class Attempt {
        GoogleSignIn.Client client;
        GoogleSignIn.Code code;
        String actor;
        long expiresAt;
        long intervalMillis;
        long nextPoll;
    }

    /** @param background ask Google in an own thread; the tests call {@link #poll()} themselves. {@code audit}: event and actor */
    DriveAccount(OffsiteStore store, GoogleSignIn google, LongSupplier clock, boolean background, java.util.function.BiConsumer<String, String> audit) {
        this.store = store;
        this.google = google;
        this.clock = clock;
        this.background = background;
        this.audit = audit;
    }

    GoogleSignIn google() {
        return google;
    }

    // ------------------------------------------------------------------ stored parts

    private Map<String, Object> stored(String name) {
        String json = store.secret(name);
        if (json == null) {
            return Map.of();
        }
        try {
            return McpJson.parseObject(json);
        } catch (RuntimeException ex) {
            return Map.of();
        }
    }

    private static GoogleSignIn.Client client(Map<String, Object> m) {
        return m.get("id") instanceof String id && m.get("secret") instanceof String secret ? new GoogleSignIn.Client(id, secret) : null;
    }

    private static Map<String, Object> map(GoogleSignIn.Client c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.id());
        m.put("secret", c.secret());
        return m;
    }

    boolean connected() {
        return stored(OffsiteStore.DRIVE_GRANT).get("refresh") instanceof String;
    }

    boolean lost() {
        return "1".equals(store.meta("drive-lost"));
    }

    View view() {
        Map<String, Object> grant = stored(OffsiteStore.DRIVE_GRANT);
        boolean connected = grant.get("refresh") instanceof String;
        boolean client = client(stored(OffsiteStore.DRIVE_CLIENT)) != null;
        synchronized (lock) {
            expire();
            boolean waiting = attempt != null;
            return new View(connected, connected && lost(), connected && grant.get("email") instanceof String s ? s : "", client, waiting,
                    waiting ? attempt.code.userCode() : "", waiting ? attempt.code.url() : "", waiting ? attempt.expiresAt : 0L, error);
        }
    }

    // ------------------------------------------------------------------ the sign-in

    /** Asks Google for a code. Empty fields use the stored client. */
    OffsiteService.Result begin(String id, String secret, String actor) {
        GoogleSignIn.Client old = client(stored(OffsiteStore.DRIVE_CLIENT));
        String useId = id == null || id.isBlank() ? old == null ? "" : old.id() : id.trim();
        String useSecret = secret == null || secret.isBlank() ? old != null && old.id().equals(useId) ? old.secret() : "" : secret.trim();
        String problem = GoogleSignIn.clientProblem(useId, useSecret);
        if (problem != null) {
            return OffsiteService.Result.fail(problem);
        }
        Attempt a = new Attempt();
        a.client = new GoogleSignIn.Client(useId, useSecret);
        a.actor = actor;
        long mine;
        synchronized (lock) {
            expire();
            if (attempt != null) {
                return OffsiteService.Result.fail("A sign-in is already waiting. Finish it or cancel it first.");
            }
            error = "";
            mine = ++generation;
        }
        try {
            a.code = google.start(a.client);
            store.putSecret(OffsiteStore.DRIVE_CLIENT, McpJson.write(map(a.client)));
        } catch (IOException ex) {
            return OffsiteService.Result.fail(HttpSupport.clean(ex.getMessage()));
        }
        synchronized (lock) {
            if (attempt != null || mine != generation) {
                return OffsiteService.Result.fail("A sign-in is already waiting. Finish it or cancel it first.");
            }
            long now = clock.getAsLong();
            a.expiresAt = now + a.code.lifetimeSeconds() * 1000L;
            a.intervalMillis = a.code.intervalSeconds() * 1000L;
            a.nextPoll = now + a.intervalMillis;
            attempt = a;
        }
        audit.accept("OFFSITE_GOOGLE_SIGN_IN_STARTED", actor);
        if (background) {
            Thread t = new Thread(() -> watch(a), "Dash-Offsite-Google");
            t.setDaemon(true);
            t.start();
        }
        return OffsiteService.Result.ok("Google gave a code. Enter it on the page of Google.");
    }

    private void watch(Attempt a) {
        while (true) {
            long wait;
            synchronized (lock) {
                if (attempt != a) {
                    return;
                }
                wait = a.nextPoll - clock.getAsLong();
            }
            if (wait > 0) {
                try {
                    Thread.sleep(Math.min(wait, 1000L));
                } catch (InterruptedException ex) {
                    return;
                }
                continue;
            }
            try {
                poll();
            } catch (RuntimeException ex) {
                fail(a, "The connection could not be saved.");
                return;
            }
        }
    }

    private void expire() {
        if (attempt != null && clock.getAsLong() >= attempt.expiresAt) {
            attempt = null;
            error = "The code is no longer valid. Get a new one.";
        }
    }

    private void fail(Attempt a, String message) {
        synchronized (lock) {
            if (attempt == a) {
                attempt = null;
                error = message;
            }
        }
        audit.accept("OFFSITE_GOOGLE_SIGN_IN_FAILED", a.actor);
    }

    /** Asks Google once when the waiting time is over; does nothing otherwise. */
    void poll() {
        Attempt a;
        synchronized (lock) {
            expire();
            a = attempt;
            if (a == null || clock.getAsLong() < a.nextPoll) {
                return;
            }
            // nobody else asks while this question is on its way
            a.nextPoll = Long.MAX_VALUE;
        }
        GoogleSignIn.Answer r = google.poll(a.client, a.code.deviceCode());
        switch (r.state()) {
            case PENDING, SLOW_DOWN -> {
                synchronized (lock) {
                    if (r.state() == GoogleSignIn.State.SLOW_DOWN) {
                        a.intervalMillis += 5000L;
                    }
                    a.nextPoll = clock.getAsLong() + a.intervalMillis;
                }
            }
            case GRANTED -> granted(a, r);
            default -> fail(a, r.message());
        }
    }

    private void granted(Attempt a, GoogleSignIn.Answer r) {
        Map<String, Object> grant = map(a.client);
        grant.put("refresh", r.refreshToken());
        grant.put("email", google.account(r.accessToken()));
        boolean stale;
        synchronized (lock) {
            stale = attempt != a;
            if (!stale) {
                try {
                    store.putSecret(OffsiteStore.DRIVE_GRANT, McpJson.write(grant));
                    store.putMeta("drive-lost", "");
                    store.putMeta("drive-folder", "");
                } catch (IOException ex) {
                    attempt = null;
                    error = "The connection could not be saved.";
                    return;
                }
                attempt = null;
                error = "";
                access = r.accessToken();
                accessUntil = clock.getAsLong() + r.accessSeconds() * 1000L;
            }
        }
        if (stale) {
            // cancelled while the answer was on its way; without a working connection the new permission is not needed
            if (!connected()) {
                google.revoke(r.refreshToken());
            }
            return;
        }
        audit.accept("OFFSITE_GOOGLE_CONNECTED", a.actor);
    }

    OffsiteService.Result cancel(String actor) {
        synchronized (lock) {
            generation++;
            error = "";
            if (attempt == null) {
                return OffsiteService.Result.ok("No sign-in is waiting.");
            }
            attempt = null;
        }
        audit.accept("OFFSITE_GOOGLE_SIGN_IN_CANCELLED", actor);
        return OffsiteService.Result.ok("The sign-in was cancelled.");
    }

    /** Forgets the connection and the client, and takes the permission back at Google when it can be reached. */
    OffsiteService.Result disconnect(String actor) {
        Object refresh = stored(OffsiteStore.DRIVE_GRANT).get("refresh");
        synchronized (lock) {
            generation++;
            attempt = null;
            error = "";
            access = null;
            try {
                store.removeSecret(OffsiteStore.DRIVE_GRANT);
                store.removeSecret(OffsiteStore.DRIVE_CLIENT);
                store.putMeta("drive-lost", "");
                store.putMeta("drive-folder", "");
            } catch (IOException ex) {
                return OffsiteService.Result.fail("The connection could not be removed: " + HttpSupport.clean(ex.getMessage()));
            }
        }
        boolean told = !(refresh instanceof String s) || google.revoke(s);
        audit.accept("OFFSITE_GOOGLE_DISCONNECTED", actor);
        return OffsiteService.Result.ok(told ? "Google Drive is disconnected. The copies stay in your Drive."
                : "Google Drive is disconnected here, but Google did not confirm it. Remove the access in your Google account under \"Third-party apps and services\".");
    }

    void stop() {
        synchronized (lock) {
            generation++;
            attempt = null;
        }
    }

    // ------------------------------------------------------------------ for the target

    /** A valid access token; renews it when needed and remembers when Google ended the permission. */
    String token() throws IOException {
        synchronized (renewing) {
            Map<String, Object> grant;
            synchronized (lock) {
                if (access != null && clock.getAsLong() < accessUntil - 60_000L) {
                    return access;
                }
                grant = stored(OffsiteStore.DRIVE_GRANT);
                if (lost()) {
                    throw new OffsiteTarget.TargetException(new GoogleSignIn.GrantLost().getMessage(), true);
                }
            }
            GoogleSignIn.Client c = client(grant);
            if (c == null || !(grant.get("refresh") instanceof String refresh)) {
                throw new OffsiteTarget.TargetException("Google Drive is not connected.", false);
            }
            try {
                GoogleSignIn.Access fresh = google.refresh(c, refresh);
                synchronized (lock) {
                    if (refresh.equals(stored(OffsiteStore.DRIVE_GRANT).get("refresh"))) {
                        access = fresh.token();
                        accessUntil = clock.getAsLong() + fresh.seconds() * 1000L;
                    }
                }
                return fresh.token();
            } catch (GoogleSignIn.GrantLost ex) {
                synchronized (lock) {
                    if (refresh.equals(stored(OffsiteStore.DRIVE_GRANT).get("refresh"))) {
                        access = null;
                        store.putMeta("drive-lost", "1");
                    }
                }
                // "try again later": the backup stays in the queue and is sent after the new sign-in
                throw new OffsiteTarget.TargetException(ex.getMessage(), true);
            }
        }
    }

    /** Google refused {@code token}: the next call asks for a new one. */
    void reject(String token) {
        synchronized (lock) {
            if (token != null && token.equals(access)) {
                access = null;
            }
        }
    }

    String folder() {
        return store.meta("drive-folder");
    }

    void folder(String id) throws IOException {
        store.putMeta("drive-folder", id);
    }

    /** Marks the folder of this installation, so that two servers with the same Google account never share (and tidy up) one folder. */
    String installation() throws IOException {
        java.security.MessageDigest sha;
        try {
            sha = java.security.MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IOException(ex);
        }
        sha.update("offsite-drive-folder".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return SigV4.hex(sha.digest(store.installSalt())).substring(0, 24);
    }
}
