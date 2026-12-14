package dash.offsite;

import dash.mcp.McpJson;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Google Drive through a service account (JWT bearer grant, scope drive.file) with resumable upload. JDK HttpClient only.
 * Platform free. {@code drive.file} only sees files this application created, which is exactly what is wanted.
 *
 * <p>Note: a service account has no storage quota of its own. Use a folder of a shared drive (or a folder that is shared
 * with the service account on a workspace with quota); a plain "My Drive" folder of a personal account refuses uploads.
 */
public final class DriveTarget implements OffsiteTarget {
    public static final String DEFAULT_API = "https://www.googleapis.com";
    public static final long DEFAULT_CHUNK = 8L << 20;
    private static final int ATTEMPTS = 3;

    /** @param apiBase and {@code tokenUrl} are the real Google endpoints; only the tests and the acceptance mock override them */
    public record Config(DriveJwt.ServiceAccount account, String folderId, String apiBase, String tokenUrl, long chunkSize) {
        public Config {
            chunkSize = chunkSize <= 0 ? DEFAULT_CHUNK : Math.max(256L << 10, chunkSize / (256L << 10) * (256L << 10));
        }
    }

    private final Config config;
    private final HttpClient client;
    private final Supplier<Instant> clock;
    private final HttpSupport.Sleeper sleeper;
    private final URI api;
    private final Map<String, List<String>> ids = new ConcurrentHashMap<>();
    private String token;
    private Instant tokenExpires = Instant.EPOCH;

    public DriveTarget(Config config) {
        this(config, HttpSupport.client(), Instant::now, HttpSupport.REAL_SLEEP);
    }

    public DriveTarget(Config config, HttpClient client, Supplier<Instant> clock, HttpSupport.Sleeper sleeper) {
        this.config = config;
        this.client = client;
        this.clock = clock;
        this.sleeper = sleeper;
        this.api = URI.create(config.apiBase());
    }

    public static String folderProblem(String folderId) {
        return folderId != null && folderId.matches("[A-Za-z0-9_-]{10,100}") ? null : "Enter the id of the Drive folder (the last part of its URL).";
    }

    @Override
    public String describe() {
        return "Google Drive folder " + config.folderId() + " (" + config.account().clientEmail() + ")";
    }

    // ------------------------------------------------------------------ token

    private synchronized String accessToken() throws IOException {
        Instant now = clock.get();
        if (token != null && now.isBefore(tokenExpires.minusSeconds(60))) {
            return token;
        }
        String jwt = DriveJwt.jwt(config.account(), config.tokenUrl(), now.getEpochSecond(), 3000);
        String form = "grant_type=" + URLEncoder.encode("urn:ietf:params:oauth:grant-type:jwt-bearer", StandardCharsets.UTF_8)
                + "&assertion=" + URLEncoder.encode(jwt, StandardCharsets.UTF_8);
        HttpResponse<String> r = HttpSupport.withRetry(() -> client.send(HttpRequest.newBuilder(URI.create(config.tokenUrl())).timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)), ATTEMPTS, sleeper);
        if (r.statusCode() / 100 != 2) {
            String error = "";
            try {
                Object e = McpJson.parseObject(r.body()).get("error");
                error = e == null ? "" : " (" + HttpSupport.clean(String.valueOf(e)) + ")";
            } catch (RuntimeException ignored) {
                // not JSON
            }
            throw new TargetException("Google refused the service account sign-in" + error + ". Check the key file and that the Drive API is enabled.", HttpSupport.transientStatus(r.statusCode()));
        }
        try {
            Map<String, Object> body = McpJson.parseObject(r.body());
            String t = String.valueOf(body.get("access_token"));
            long seconds = body.get("expires_in") instanceof Number n ? n.longValue() : 3000;
            if (t.isBlank() || t.equals("null")) {
                throw new TargetException("Google returned no access token.", false);
            }
            token = t;
            tokenExpires = now.plusSeconds(seconds);
            return t;
        } catch (McpJson.ParseException ex) {
            throw new TargetException("Google returned an unreadable answer.", true);
        }
    }

    private HttpRequest.Builder authed(String url) throws IOException {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(10)).header("Authorization", "Bearer " + accessToken());
    }

    private static TargetException failure(String what, HttpResponse<String> r) {
        String message = "";
        try {
            Object error = McpJson.parseObject(r.body()).get("error");
            if (error instanceof Map<?, ?> m && m.get("message") != null) {
                message = HttpSupport.clean(String.valueOf(m.get("message")));
            }
        } catch (RuntimeException ignored) {
            // not JSON
        }
        int status = r.statusCode();
        String detail = status == 401 ? "not authorised (token refused)" : status == 403 ? "access denied" + (message.isEmpty() ? "" : ": " + message)
                : status == 404 ? "folder or file not found (is the folder shared with the service account?)" : (message.isEmpty() ? "HTTP " + status : message);
        return new TargetException(what + " failed: " + detail, HttpSupport.transientStatus(status));
    }

    // ------------------------------------------------------------------ list

    @Override
    public List<Obj> list() throws IOException {
        List<Obj> out = new ArrayList<>();
        Map<String, List<String>> found = new LinkedHashMap<>();
        String page = null;
        for (int i = 0; i < 200; i++) {
            String q = "'" + config.folderId() + "' in parents and trashed=false and name contains 'backup_'";
            String url = config.apiBase() + "/drive/v3/files?q=" + URLEncoder.encode(q, StandardCharsets.UTF_8)
                    + "&fields=" + URLEncoder.encode("nextPageToken,files(id,name,size,modifiedTime)", StandardCharsets.UTF_8)
                    + "&pageSize=1000&supportsAllDrives=true&includeItemsFromAllDrives=true"
                    + (page == null ? "" : "&pageToken=" + URLEncoder.encode(page, StandardCharsets.UTF_8));
            HttpResponse<String> r = HttpSupport.withRetry(() -> client.send(authed(url).GET().build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)), ATTEMPTS, sleeper);
            if (r.statusCode() / 100 != 2) {
                throw failure("Listing the folder", r);
            }
            Map<String, Object> body;
            try {
                body = McpJson.parseObject(r.body());
            } catch (McpJson.ParseException ex) {
                throw new TargetException("Google returned an unreadable list.", true);
            }
            List<Object> files = McpJson.asArray(body.get("files"));
            for (Object o : files == null ? List.of() : files) {
                Map<String, Object> f = McpJson.asObject(o);
                if (f == null) {
                    continue;
                }
                String name = String.valueOf(f.get("name"));
                String id = String.valueOf(f.get("id"));
                if (!NAME.matcher(name).matches() || !id.matches("[A-Za-z0-9_-]{5,200}")) {
                    continue;
                }
                long size = -1;
                try {
                    size = Long.parseLong(String.valueOf(f.get("size")));
                } catch (NumberFormatException ignored) {
                    // folders and native documents have no size
                }
                long modified = 0;
                try {
                    modified = Instant.parse(String.valueOf(f.get("modifiedTime"))).toEpochMilli();
                } catch (RuntimeException ignored) {
                    // keep 0
                }
                List<String> same = found.computeIfAbsent(name, k -> new ArrayList<>());
                if (same.isEmpty()) {
                    out.add(new Obj(name, size, modified));
                }
                same.add(id);
            }
            Object next = body.get("nextPageToken");
            if (next == null || String.valueOf(next).isBlank()) {
                break;
            }
            page = String.valueOf(next);
        }
        ids.clear();
        ids.putAll(found);
        return out;
    }

    private List<String> idsOf(String name) throws IOException {
        List<String> known = ids.get(name);
        if (known == null) {
            list();
            known = ids.get(name);
        }
        return known == null ? List.of() : known;
    }

    // ------------------------------------------------------------------ put

    @Override
    public void put(String name, Path file, Throttle throttle) throws IOException {
        if (!NAME.matcher(name).matches()) {
            throw new TargetException("Not a backup object name.", false);
        }
        long size = Files.size(file);
        String meta = "{\"name\":" + McpJson.quote(name) + ",\"parents\":[" + McpJson.quote(config.folderId()) + "]}";
        HttpResponse<String> init = HttpSupport.withRetry(() -> client.send(authed(config.apiBase() + "/upload/drive/v3/files?uploadType=resumable&supportsAllDrives=true")
                .header("Content-Type", "application/json; charset=UTF-8").header("X-Upload-Content-Type", "application/octet-stream")
                .header("X-Upload-Content-Length", String.valueOf(size)).POST(HttpRequest.BodyPublishers.ofString(meta)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)), ATTEMPTS, sleeper);
        if (init.statusCode() / 100 != 2) {
            throw failure("Starting the upload", init);
        }
        String location = init.headers().firstValue("Location").orElse("");
        URI session;
        try {
            session = URI.create(location);
        } catch (IllegalArgumentException ex) {
            throw new TargetException("Google returned no upload address.", false);
        }
        if (session.getHost() == null || !session.getHost().equalsIgnoreCase(api.getHost()) || session.getPort() != api.getPort()) {
            throw new TargetException("The upload address points to another server and is refused.", false);
        }
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            long offset = 0;
            while (offset < size) {
                long length = Math.min(config.chunkSize(), size - offset);
                ByteBuffer buffer = ByteBuffer.allocate((int) length);
                while (buffer.hasRemaining()) {
                    if (channel.read(buffer, offset + buffer.position()) < 0) {
                        throw new IOException("The file is shorter than expected.");
                    }
                }
                byte[] chunk = buffer.array();
                if (throttle != null) {
                    throttle.acquire(length);
                }
                String range = "bytes " + offset + "-" + (offset + length - 1) + "/" + size;
                HttpResponse<String> r = HttpSupport.withRetry(() -> client.send(HttpRequest.newBuilder(session).timeout(Duration.ofMinutes(10))
                        .header("Content-Range", range).PUT(HttpRequest.BodyPublishers.ofByteArray(chunk)).build(),
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)), ATTEMPTS, sleeper);
                long end = offset + length;
                if (end == size) {
                    if (r.statusCode() != 200 && r.statusCode() != 201) {
                        throw failure("Uploading the last part", r);
                    }
                    return;
                }
                if (r.statusCode() != 308) {
                    throw failure("Uploading a part", r);
                }
                offset = end;
            }
        }
    }

    // ------------------------------------------------------------------ get / delete

    @Override
    public void get(String name, Path dest, long maxBytes, Throttle throttle) throws IOException {
        List<String> found = idsOf(name);
        if (found.isEmpty()) {
            throw new TargetException("The object does not exist.", false);
        }
        String url = config.apiBase() + "/drive/v3/files/" + found.get(0) + "?alt=media&supportsAllDrives=true";
        IOException last = null;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try {
                HttpResponse<InputStream> r = client.send(authed(url).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream body = r.body()) {
                    if (r.statusCode() / 100 != 2) {
                        String text = new String(body.readNBytes(8192), StandardCharsets.UTF_8);
                        TargetException ex = failure("Download", new S3Shim(r.statusCode(), text));
                        if (!ex.retryable()) {
                            throw ex;
                        }
                        last = ex;
                    } else {
                        long length = r.headers().firstValueAsLong("Content-Length").orElse(-1);
                        if (length > maxBytes) {
                            throw new TargetException("The object is larger than the allowed " + maxBytes + " bytes.", false);
                        }
                        long copied = 0;
                        try (OutputStream out = Throttle.wrap(Files.newOutputStream(dest, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE), throttle)) {
                            byte[] buffer = new byte[64 * 1024];
                            int n;
                            while ((n = body.read(buffer)) > 0) {
                                copied += n;
                                if (copied > maxBytes) {
                                    throw new TargetException("The object is larger than the allowed " + maxBytes + " bytes.", false);
                                }
                                out.write(buffer, 0, n);
                            }
                        }
                        if (length >= 0 && copied != length) {
                            last = new TargetException("The download ended early.", true);
                        } else {
                            return;
                        }
                    }
                }
            } catch (TargetException ex) {
                if (!ex.retryable()) {
                    throw ex;
                }
                last = ex;
            } catch (IOException ex) {
                last = new TargetException("Network error: " + HttpSupport.clean(ex.getMessage()), true, ex);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new TargetException("Interrupted.", true, ex);
            }
            sleeper.sleep(500L * attempt * attempt);
        }
        throw last;
    }

    @Override
    public void delete(String name) throws IOException {
        for (String id : idsOf(name)) {
            HttpResponse<String> r = HttpSupport.withRetry(() -> client.send(authed(config.apiBase() + "/drive/v3/files/" + id + "?supportsAllDrives=true").DELETE().build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)), ATTEMPTS, sleeper);
            if (r.statusCode() / 100 != 2 && r.statusCode() != 404) {
                throw failure("Deleting the file", r);
            }
        }
        ids.remove(name);
    }

    /** Streamed error bodies are read into a string; this wraps status and text for {@link #failure}. */
    private static final class S3Shim implements HttpResponse<String> {
        private final int status;
        private final String body;

        S3Shim(int status, String body) {
            this.status = status;
            this.body = body;
        }

        @Override
        public int statusCode() {
            return status;
        }

        @Override
        public HttpRequest request() {
            return null;
        }

        @Override
        public java.util.Optional<HttpResponse<String>> previousResponse() {
            return java.util.Optional.empty();
        }

        @Override
        public java.net.http.HttpHeaders headers() {
            return java.net.http.HttpHeaders.of(Map.of(), (a, b) -> true);
        }

        @Override
        public String body() {
            return body;
        }

        @Override
        public java.util.Optional<javax.net.ssl.SSLSession> sslSession() {
            return java.util.Optional.empty();
        }

        @Override
        public URI uri() {
            return null;
        }

        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }
    }
}
