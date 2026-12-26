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
 * Google Drive with resumable upload, JDK HttpClient only, platform free. Two ways: the Google account of the owner
 * ({@link DriveAccount}, scope drive.file; Dash makes its own folder "Dash backups" and sees nothing else), or a service account
 * (JWT bearer grant) with the id of a folder that was shared with it.
 *
 * <p>Note on the second way: a service account has no storage quota and cannot own files, so only a folder inside a shared drive (Google
 * Workspace) works; every folder of a "My Drive", also a shared one, refuses uploads. Deleting old copies for good needs the
 * role Manager in the shared drive.
 */
public final class DriveTarget implements OffsiteTarget {
    public static final String DEFAULT_API = "https://www.googleapis.com";
    public static final long DEFAULT_CHUNK = 8L << 20;
    private static final int ATTEMPTS = 3;
    static final String FOLDER_NAME = "Dash backups";
    private static final String FOLDER_TYPE = "application/vnd.google-apps.folder";

    /** @param apiBase and {@code tokenUrl} are the real Google endpoints; only the tests and the acceptance mock override them */
    public record Config(DriveJwt.ServiceAccount account, String folderId, String apiBase, String tokenUrl, long chunkSize) {
        public Config {
            chunkSize = chunkSize <= 0 ? DEFAULT_CHUNK : Math.max(256L << 10, chunkSize / (256L << 10) * (256L << 10));
        }
    }

    /** Where the access token comes from. */
    private interface Tokens {
        String get() throws IOException;

        void reject(String token);
    }

    private final String apiBase;
    private final long chunkSize;
    private final String tokenUrl;
    private final DriveJwt.ServiceAccount service;
    private final DriveAccount owner;
    private final Tokens tokens;
    private String folder;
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
        this.apiBase = config.apiBase();
        this.chunkSize = config.chunkSize();
        this.tokenUrl = config.tokenUrl();
        this.service = config.account();
        this.owner = null;
        this.folder = config.folderId();
        this.client = client;
        this.clock = clock;
        this.sleeper = sleeper;
        this.api = URI.create(apiBase);
        this.tokens = new Tokens() {
            @Override
            public String get() throws IOException {
                return serviceToken();
            }

            @Override
            public void reject(String refused) {
                forget(refused);
            }
        };
    }

    /** The Drive of the owner's own Google account; the folder is found or created at the first use. */
    DriveTarget(DriveAccount owner, long chunkSize, HttpClient client, HttpSupport.Sleeper sleeper) {
        this.apiBase = owner.google().hosts().api();
        this.chunkSize = new Config(null, "", apiBase, "", chunkSize).chunkSize();
        this.tokenUrl = "";
        this.service = null;
        this.owner = owner;
        this.client = client;
        this.clock = Instant::now;
        this.sleeper = sleeper;
        this.api = URI.create(apiBase);
        this.tokens = new Tokens() {
            @Override
            public String get() throws IOException {
                return owner.token();
            }

            @Override
            public void reject(String refused) {
                owner.reject(refused);
            }
        };
    }

    private static final java.util.regex.Pattern FOLDER_URL = java.util.regex.Pattern.compile("(?:/folders/|[?&]id=)([A-Za-z0-9_-]{10,100})(?=[/?&#]|$)");

    /** The folder id in {@code value}: an address of drive.google.com is cut down to its id, everything else is only trimmed. */
    public static String folderId(String value) {
        String v = value == null ? "" : value.trim();
        if (!v.startsWith("https://drive.google.com/") && !v.startsWith("drive.google.com/")) {
            return v;
        }
        java.util.regex.Matcher m = FOLDER_URL.matcher(v);
        return m.find() ? m.group(1) : v;
    }

    public static String folderProblem(String folderId) {
        return folderId != null && folderId.matches("[A-Za-z0-9_-]{10,100}") ? null : "Enter the id of the Drive folder (the last part of its URL).";
    }

    @Override
    public String describe() {
        return owner != null ? "Google Drive folder \"" + FOLDER_NAME + "\"" : "Google Drive folder " + folder + " (" + service.clientEmail() + ")";
    }

    // ------------------------------------------------------------------ token

    private synchronized void forget(String refused) {
        if (refused != null && refused.equals(token)) {
            token = null;
        }
    }

    private synchronized String serviceToken() throws IOException {
        Instant now = clock.get();
        if (token != null && now.isBefore(tokenExpires.minusSeconds(60))) {
            return token;
        }
        String jwt = DriveJwt.jwt(service, tokenUrl, now.getEpochSecond(), 3000);
        String form = "grant_type=" + URLEncoder.encode("urn:ietf:params:oauth:grant-type:jwt-bearer", StandardCharsets.UTF_8)
                + "&assertion=" + URLEncoder.encode(jwt, StandardCharsets.UTF_8);
        HttpResponse<String> r = HttpSupport.withRetry(() -> client.send(HttpRequest.newBuilder(URI.create(tokenUrl)).timeout(Duration.ofSeconds(30))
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

    /** Adds method, body and headers to a request that already has its address and token. */
    private interface Shape {
        HttpRequest.Builder apply(HttpRequest.Builder b);
    }

    /** One authorised request with retries; a refused token is replaced once. */
    private HttpResponse<String> call(String url, Shape shape) throws IOException {
        for (int turn = 0; ; turn++) {
            String[] used = new String[1];
            HttpResponse<String> r = HttpSupport.withRetry(() -> {
                used[0] = tokens.get();
                return client.send(shape.apply(authed(url, used[0])).build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            }, ATTEMPTS, sleeper);
            if (r.statusCode() != 401 || turn > 0) {
                return r;
            }
            tokens.reject(used[0]);
        }
    }

    private static HttpRequest.Builder authed(String url, String token) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(10)).header("Authorization", "Bearer " + token);
    }

    // ------------------------------------------------------------------ the folder of the owner's account

    /** The folder id. In the owner's Drive the remembered folder is used while it exists; else Dash finds its folder or makes it. */
    private synchronized String folder() throws IOException {
        if (folder != null) {
            return folder;
        }
        String known = owner.folder();
        if (known.matches("[A-Za-z0-9_-]{5,200}")) {
            HttpResponse<String> r = call(apiBase + "/drive/v3/files/" + known + "?fields=" + URLEncoder.encode("id,trashed", StandardCharsets.UTF_8), HttpRequest.Builder::GET);
            if (r.statusCode() == 200 && !Boolean.TRUE.equals(object(r).get("trashed"))) {
                folder = known;
                return known;
            }
            if (r.statusCode() != 200 && r.statusCode() != 404) {
                throw failure("Opening the folder", r);
            }
        }
        String mark = owner.installation();
        String q = "mimeType='" + FOLDER_TYPE + "' and trashed=false and appProperties has { key='dash' and value='" + mark + "' }";
        HttpResponse<String> found = call(apiBase + "/drive/v3/files?q=" + URLEncoder.encode(q, StandardCharsets.UTF_8) + "&fields=" + URLEncoder.encode("files(id)", StandardCharsets.UTF_8), HttpRequest.Builder::GET);
        if (found.statusCode() != 200) {
            throw failure("Opening the folder", found);
        }
        List<Object> files = McpJson.asArray(object(found).get("files"));
        Map<String, Object> first = files == null || files.isEmpty() ? null : McpJson.asObject(files.get(0));
        if (first == null) {
            String body = "{\"name\":" + McpJson.quote(FOLDER_NAME) + ",\"mimeType\":" + McpJson.quote(FOLDER_TYPE) + ",\"appProperties\":{\"dash\":" + McpJson.quote(mark) + "}}";
            HttpResponse<String> made = call(apiBase + "/drive/v3/files?fields=id", b -> b.header("Content-Type", "application/json; charset=UTF-8").POST(HttpRequest.BodyPublishers.ofString(body)));
            if (made.statusCode() / 100 != 2) {
                throw failure("Creating the folder", made);
            }
            first = object(made);
        }
        String id = String.valueOf(first.get("id"));
        if (!id.matches("[A-Za-z0-9_-]{5,200}")) {
            throw new TargetException("Google returned an unreadable answer.", true);
        }
        owner.folder(id);
        folder = id;
        return id;
    }

    private static Map<String, Object> object(HttpResponse<String> r) throws TargetException {
        try {
            return McpJson.parseObject(r.body());
        } catch (McpJson.ParseException ex) {
            throw new TargetException("Google returned an unreadable answer.", true);
        }
    }

    private TargetException failure(String what, HttpResponse<String> r) {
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
                : status == 404 ? owner != null ? "file not found" : "folder or file not found (is the folder shared with the service account?)" : (message.isEmpty() ? "HTTP " + status : message);
        return new TargetException(what + " failed: " + detail, HttpSupport.transientStatus(status));
    }

    // ------------------------------------------------------------------ list

    @Override
    public List<Obj> list() throws IOException {
        List<Obj> out = new ArrayList<>();
        Map<String, List<String>> found = new LinkedHashMap<>();
        String page = null;
        for (int i = 0; i < 200; i++) {
            String q = "'" + folder() + "' in parents and trashed=false and name contains 'backup_'";
            String url = apiBase + "/drive/v3/files?q=" + URLEncoder.encode(q, StandardCharsets.UTF_8)
                    + "&fields=" + URLEncoder.encode("nextPageToken,files(id,name,size,modifiedTime)", StandardCharsets.UTF_8)
                    + "&pageSize=1000&supportsAllDrives=true&includeItemsFromAllDrives=true"
                    + (page == null ? "" : "&pageToken=" + URLEncoder.encode(page, StandardCharsets.UTF_8));
            HttpResponse<String> r = call(url, HttpRequest.Builder::GET);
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
        String meta = "{\"name\":" + McpJson.quote(name) + ",\"parents\":[" + McpJson.quote(folder()) + "]}";
        HttpResponse<String> init = call(apiBase + "/upload/drive/v3/files?uploadType=resumable&supportsAllDrives=true", b -> b
                .header("Content-Type", "application/json; charset=UTF-8").header("X-Upload-Content-Type", "application/octet-stream")
                .header("X-Upload-Content-Length", String.valueOf(size)).POST(HttpRequest.BodyPublishers.ofString(meta)));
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
                long length = Math.min(chunkSize, size - offset);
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
        String url = apiBase + "/drive/v3/files/" + found.get(0) + "?alt=media&supportsAllDrives=true";
        IOException last = null;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try {
                String used = tokens.get();
                HttpResponse<InputStream> r = client.send(authed(url, used).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream body = r.body()) {
                    if (r.statusCode() / 100 != 2) {
                        String text = new String(body.readNBytes(8192), StandardCharsets.UTF_8);
                        TargetException ex = failure("Download", new S3Shim(r.statusCode(), text));
                        if (r.statusCode() == 401 && attempt == 1) {
                            tokens.reject(used);
                        } else if (!ex.retryable()) {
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
            HttpResponse<String> r = call(apiBase + "/drive/v3/files/" + id + "?supportsAllDrives=true", HttpRequest.Builder::DELETE);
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
