package dash.offsite;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * S3-compatible object storage (AWS S3, Backblaze B2, Wasabi, MinIO ...) with Signature V4 and multipart upload for large
 * files. JDK HttpClient only. Platform free. The secret key lives in this object only while it is in use.
 */
public final class S3Target implements OffsiteTarget {
    public static final long DEFAULT_PART_SIZE = 16L << 20;
    private static final DateTimeFormatter AMZ_DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final int ATTEMPTS = 3;

    /** @param prefix folder-like key prefix ("" or "dash/server1/"); normalised */
    public record Config(String endpoint, String region, String bucket, String prefix, String accessKey, String secretKey,
            boolean pathStyle, long partSize) {
        public Config {
            String p = prefix == null ? "" : prefix.trim().replace('\\', '/');
            while (p.startsWith("/")) {
                p = p.substring(1);
            }
            if (!p.isEmpty() && !p.endsWith("/")) {
                p = p + "/";
            }
            prefix = p;
            partSize = partSize <= 0 ? DEFAULT_PART_SIZE : partSize;
        }
    }

    private final Config config;
    private final HttpClient client;
    private final Supplier<Instant> clock;
    private final HttpSupport.Sleeper sleeper;
    private final URI base;

    public S3Target(Config config) {
        this(config, HttpSupport.client(), Instant::now, HttpSupport.REAL_SLEEP);
    }

    public S3Target(Config config, HttpClient client, Supplier<Instant> clock, HttpSupport.Sleeper sleeper) {
        this.config = config;
        this.client = client;
        this.clock = clock;
        this.sleeper = sleeper;
        this.base = URI.create(config.endpoint().trim());
    }

    /** Problem with the settings, or null. */
    public static String configProblem(Config c) {
        if (c.endpoint() == null || c.endpoint().isBlank()) {
            return "Enter the endpoint of the storage service.";
        }
        String endpoint = HttpSupport.endpointProblem(c.endpoint());
        if (endpoint != null) {
            return endpoint;
        }
        if (c.region() == null || !c.region().matches("[A-Za-z0-9-]{2,40}")) {
            return "The region may only contain letters, digits and hyphens (for example eu-central-1).";
        }
        if (c.bucket() == null || !c.bucket().matches("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]")) {
            return "The bucket name must be 3 to 63 lower-case letters, digits, dots or hyphens.";
        }
        if (!c.pathStyle() && c.bucket().contains(".") && c.endpoint().toLowerCase(Locale.ROOT).startsWith("https")) {
            return "A bucket name with dots needs path-style addressing.";
        }
        if (c.prefix().length() > 200 || c.prefix().contains("//") || c.prefix().contains("..") || !c.prefix().matches("[A-Za-z0-9._/ -]*")) {
            return "The prefix may contain letters, digits, dot, hyphen, underscore, space and slashes (at most 200 characters).";
        }
        if (c.accessKey() == null || !c.accessKey().matches("[A-Za-z0-9/+=_.-]{3,128}")) {
            return "Enter the access key.";
        }
        if (c.secretKey() == null || c.secretKey().length() < 8 || c.secretKey().length() > 256 || !c.secretKey().matches("[\\x21-\\x7e]+")) {
            return "Enter the secret key.";
        }
        return null;
    }

    @Override
    public String describe() {
        return "S3 " + base.getHost() + " / " + config.bucket() + (config.prefix().isEmpty() ? "" : " / " + config.prefix());
    }

    // ------------------------------------------------------------------ requests

    private String authority() {
        int port = base.getPort();
        boolean standard = port == -1 || (port == 443 && "https".equalsIgnoreCase(base.getScheme())) || (port == 80 && "http".equalsIgnoreCase(base.getScheme()));
        return base.getHost() + (standard ? "" : ":" + port);
    }

    private HttpRequest request(String method, String key, Map<String, String> query, String payloadHash,
            HttpRequest.BodyPublisher body, Map<String, String> extra) {
        String host;
        String path;
        if (config.pathStyle()) {
            host = authority();
            path = "/" + config.bucket() + (key.isEmpty() ? "" : "/" + key);
        } else {
            host = config.bucket() + "." + authority();
            path = "/" + key;
        }
        String encodedPath = SigV4.encode(path, false);
        String amzDate = AMZ_DATE.format(clock.get());
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("host", host);
        headers.put("x-amz-content-sha256", payloadHash);
        headers.put("x-amz-date", amzDate);
        if (extra != null) {
            headers.putAll(extra);
        }
        SigV4.Signed signed = SigV4.sign(method, encodedPath, query, headers, payloadHash, amzDate, config.region(), "s3", config.accessKey(), config.secretKey());
        String q = SigV4.canonicalQuery(query);
        URI uri = URI.create(base.getScheme() + "://" + host + encodedPath + (q.isEmpty() ? "" : "?" + q));
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(10)).method(method, body == null ? HttpRequest.BodyPublishers.noBody() : body);
        for (Map.Entry<String, String> h : headers.entrySet()) {
            if (!h.getKey().equals("host")) {
                builder.header(h.getKey(), h.getValue());
            }
        }
        builder.header("Authorization", signed.authorization());
        return builder.build();
    }

    private HttpResponse<String> text(String method, String key, Map<String, String> query, byte[] body, Map<String, String> extra) throws IOException {
        byte[] payload = body == null ? new byte[0] : body;
        String hash = SigV4.hex(SigV4.sha256(payload));
        return HttpSupport.withRetry(() -> client.send(request(method, key, query, hash,
                payload.length == 0 ? null : HttpRequest.BodyPublishers.ofByteArray(payload), extra),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)), ATTEMPTS, sleeper);
    }

    private static TargetException failure(String what, HttpResponse<String> response) {
        String body = response.body() == null ? "" : response.body();
        String code = xml(body, "Code");
        String message = xml(body, "Message");
        int status = response.statusCode();
        String detail = status == 403 ? "access denied (check access key, secret key, region and the bucket policy)"
                : status == 404 ? "bucket or object not found" + (code.isEmpty() ? "" : " (" + code + ")")
                : status == 301 || status == 307 ? "the bucket lives in another region or endpoint"
                : (code.isEmpty() ? "HTTP " + status : code + (message.isEmpty() ? "" : ": " + HttpSupport.clean(message)));
        return new TargetException(what + " failed: " + detail, HttpSupport.transientStatus(status));
    }

    private static String xml(String body, String tag) {
        Matcher m = Pattern.compile("<" + tag + ">(.*?)</" + tag + ">", Pattern.DOTALL).matcher(body);
        return m.find() ? unescape(m.group(1)) : "";
    }

    private static String unescape(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
    }

    // ------------------------------------------------------------------ put

    @Override
    public void put(String name, Path file, Throttle throttle) throws IOException {
        if (!NAME.matcher(name).matches()) {
            throw new TargetException("Not a backup object name.", false);
        }
        String key = config.prefix() + name;
        long size = Files.size(file);
        long partSize = config.partSize();
        if (size <= partSize) {
            String hash = hashRegion(file, 0, size);
            HttpResponse<String> r = HttpSupport.withRetry(() -> client.send(
                    request("PUT", key, Map.of(), hash, regionBody(file, 0, size, throttle), null), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)), ATTEMPTS, sleeper);
            if (r.statusCode() / 100 != 2) {
                throw failure("Upload", r);
            }
            return;
        }
        long count = (size + partSize - 1) / partSize;
        if (count > 9000) {
            partSize = (((size + 8999) / 9000) + (1 << 20) - 1) / (1 << 20) * (1 << 20);
            count = (size + partSize - 1) / partSize;
        }
        HttpResponse<String> init = text("POST", key, Map.of("uploads", ""), null, null);
        if (init.statusCode() / 100 != 2) {
            throw failure("Starting the multipart upload", init);
        }
        String uploadId = xml(init.body(), "UploadId");
        if (uploadId.isEmpty()) {
            throw new TargetException("The storage did not return an upload id.", false);
        }
        boolean done = false;
        try {
            List<String> etags = new ArrayList<>();
            for (int part = 1; part <= count; part++) {
                long offset = (part - 1L) * partSize;
                long length = Math.min(partSize, size - offset);
                String hash = hashRegion(file, offset, length);
                Map<String, String> q = new LinkedHashMap<>();
                q.put("partNumber", String.valueOf(part));
                q.put("uploadId", uploadId);
                HttpResponse<String> r = HttpSupport.withRetry(() -> client.send(
                        request("PUT", key, q, hash, regionBody(file, offset, length, throttle), null), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)), ATTEMPTS, sleeper);
                if (r.statusCode() / 100 != 2) {
                    throw failure("Uploading part " + part, r);
                }
                String etag = r.headers().firstValue("ETag").orElse("");
                if (etag.isEmpty()) {
                    throw new TargetException("The storage returned no ETag for part " + part + ".", false);
                }
                etags.add(etag);
            }
            StringBuilder xml = new StringBuilder("<CompleteMultipartUpload>");
            for (int i = 0; i < etags.size(); i++) {
                xml.append("<Part><PartNumber>").append(i + 1).append("</PartNumber><ETag>").append(etags.get(i).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))
                        .append("</ETag></Part>");
            }
            xml.append("</CompleteMultipartUpload>");
            HttpResponse<String> complete = text("POST", key, Map.of("uploadId", uploadId), xml.toString().getBytes(StandardCharsets.UTF_8), null);
            if (complete.statusCode() / 100 != 2 || complete.body().contains("<Error>")) {
                throw failure("Completing the multipart upload", complete);
            }
            done = true;
        } finally {
            if (!done) {
                try {
                    text("DELETE", key, Map.of("uploadId", uploadId), null, null);
                } catch (IOException ignored) {
                    // the failure that got us here is the one to report
                }
            }
        }
    }

    private static HttpRequest.BodyPublisher regionBody(Path file, long offset, long length, Throttle throttle) {
        return HttpRequest.BodyPublishers.fromPublisher(HttpRequest.BodyPublishers.ofInputStream(() -> {
            try {
                FileChannel channel = FileChannel.open(file, StandardOpenOption.READ);
                channel.position(offset);
                InputStream in = new java.io.FilterInputStream(Channels.newInputStream(channel)) {
                    private long left = length;

                    @Override
                    public int read() throws IOException {
                        if (left <= 0) {
                            return -1;
                        }
                        int b = super.read();
                        if (b >= 0) {
                            left--;
                        }
                        return b;
                    }

                    @Override
                    public int read(byte[] b, int off, int len) throws IOException {
                        if (left <= 0) {
                            return -1;
                        }
                        int n = super.read(b, off, (int) Math.min(len, left));
                        if (n > 0) {
                            left -= n;
                        }
                        return n;
                    }
                };
                return Throttle.wrap(in, throttle);
            } catch (IOException ex) {
                throw new java.io.UncheckedIOException(ex);
            }
        }), length);
    }

    static String hashRegion(Path file, long offset, long length) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            channel.position(offset);
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            java.nio.ByteBuffer buffer = java.nio.ByteBuffer.allocate(64 * 1024);
            long left = length;
            while (left > 0) {
                buffer.clear();
                buffer.limit((int) Math.min(buffer.capacity(), left));
                int n = channel.read(buffer);
                if (n < 0) {
                    throw new IOException("The file is shorter than expected.");
                }
                sha.update(buffer.array(), 0, n);
                left -= n;
            }
            return SigV4.hex(sha.digest());
        } catch (java.security.GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    // ------------------------------------------------------------------ get / list / delete

    @Override
    public void get(String name, Path dest, long maxBytes, Throttle throttle) throws IOException {
        if (!NAME.matcher(name).matches()) {
            throw new TargetException("Not a backup object name.", false);
        }
        String key = config.prefix() + name;
        IOException last = null;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try {
                HttpResponse<InputStream> r = client.send(request("GET", key, Map.of(), SigV4.EMPTY_SHA256, null, null), HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream body = r.body()) {
                    if (r.statusCode() / 100 != 2) {
                        String text = new String(body.readNBytes(8192), StandardCharsets.UTF_8);
                        HttpResponse<String> shim = new SimpleResponse(r.statusCode(), text);
                        TargetException ex = failure("Download", shim);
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
                            last = new TargetException("The download ended early (" + copied + " of " + length + " bytes).", true);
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
    public List<Obj> list() throws IOException {
        List<Obj> out = new ArrayList<>();
        String token = null;
        for (int page = 0; page < 200; page++) {
            Map<String, String> q = new LinkedHashMap<>();
            q.put("list-type", "2");
            q.put("prefix", config.prefix());
            if (token != null) {
                q.put("continuation-token", token);
            }
            HttpResponse<String> r = text("GET", "", q, null, null);
            if (r.statusCode() / 100 != 2) {
                throw failure("Listing the bucket", r);
            }
            Matcher m = Pattern.compile("<Contents>(.*?)</Contents>", Pattern.DOTALL).matcher(r.body());
            while (m.find()) {
                String key = xml(m.group(1), "Key");
                if (!key.startsWith(config.prefix())) {
                    continue;
                }
                String name = key.substring(config.prefix().length());
                if (!NAME.matcher(name).matches()) {
                    continue;
                }
                long size;
                long modified;
                try {
                    size = Long.parseLong(xml(m.group(1), "Size").trim());
                } catch (NumberFormatException ex) {
                    size = -1;
                }
                try {
                    modified = Instant.parse(xml(m.group(1), "LastModified").trim()).toEpochMilli();
                } catch (RuntimeException ex) {
                    modified = 0;
                }
                out.add(new Obj(name, size, modified));
            }
            if (!"true".equalsIgnoreCase(xml(r.body(), "IsTruncated").trim())) {
                return out;
            }
            token = xml(r.body(), "NextContinuationToken");
            if (token.isEmpty()) {
                return out;
            }
        }
        return out;
    }

    @Override
    public void delete(String name) throws IOException {
        if (!NAME.matcher(name).matches()) {
            throw new TargetException("Not a backup object name.", false);
        }
        HttpResponse<String> r = text("DELETE", config.prefix() + name, Map.of(), null, null);
        if (r.statusCode() / 100 != 2 && r.statusCode() != 404) {
            throw failure("Deleting the object", r);
        }
    }

    /** Minimal response used to reuse {@link #failure} for streamed error bodies. */
    private record SimpleResponse(int statusCode, String body) implements HttpResponse<String> {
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
