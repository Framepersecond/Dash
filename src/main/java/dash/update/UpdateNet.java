package dash.update;

import dash.security.SafeHttpDownloads;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Network access of the update manager: JSON lookups and verified-by-the-caller jar downloads. Platform free. */
public final class UpdateNet {
    static final int MAX_JSON_BYTES = 8 * 1024 * 1024;
    static final String AGENT = "Dash-UpdateManager/1.0";

    private UpdateNet() {
    }

    /** Fetches a jar into {@code target}; the caller verifies the hash afterwards. */
    public interface Downloader {
        void download(String url, Path target, long maxBytes) throws IOException;
    }

    /** JSON over HTTP(S), read-only API traffic: GET and POST of a JSON body, no cookies, no redirects to other hosts. */
    public static final class JsonHttp implements ModrinthApi.Http {
        @Override
        public String get(String url) throws IOException {
            return call(url, null);
        }

        @Override
        public String post(String url, String json) throws IOException {
            return call(url, json);
        }

        private static String call(String url, String body) throws IOException {
            URI uri = URI.create(url);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
            if (!scheme.equals("https") && !(scheme.equals("http") && DownloadPolicy.testOrigin(url) != null)) {
                throw new IOException("Only HTTPS API addresses are allowed.");
            }
            HttpURLConnection c = (HttpURLConnection) uri.toURL().openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(8000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", AGENT);
            c.setRequestProperty("Accept", "application/json");
            if (body != null) {
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = c.getOutputStream()) {
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            int status = c.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new IOException("The update source answered HTTP " + status + ".");
            }
            try (InputStream in = c.getInputStream()) {
                byte[] data = in.readNBytes(MAX_JSON_BYTES + 1);
                if (data.length > MAX_JSON_BYTES) {
                    throw new IOException("The update source answer is too large.");
                }
                return new String(data, StandardCharsets.UTF_8);
            }
        }
    }

    /**
     * Production downloader: the {@link DownloadPolicy} decides the address first, then the hardened public-HTTPS
     * downloader of the panel does the transfer (public addresses only, redirects checked, jar validated). The loopback
     * test origin uses a plain size-capped transfer.
     */
    public static final class PolicyDownloader implements Downloader {
        private final DownloadPolicy policy;

        public PolicyDownloader(DownloadPolicy policy) {
            this.policy = policy;
        }

        @Override
        public void download(String url, Path target, long maxBytes) throws IOException {
            String problem = policy.problem(url);
            if (problem != null) {
                throw new IOException(problem);
            }
            if (policy.isTestOrigin(url)) {
                plain(url, target, maxBytes);
                return;
            }
            SafeHttpDownloads.downloadPublicHttpsJar(url, target);
            if (Files.size(target) > maxBytes) {
                Files.deleteIfExists(target);
                throw new IOException("The download is larger than the allowed size.");
            }
        }

        private static void plain(String url, Path target, long maxBytes) throws IOException {
            HttpURLConnection c = (HttpURLConnection) URI.create(url).toURL().openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(8000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", AGENT);
            if (c.getResponseCode() != 200) {
                throw new IOException("The download answered HTTP " + c.getResponseCode() + ".");
            }
            try (InputStream in = c.getInputStream(); OutputStream out = Files.newOutputStream(target)) {
                byte[] buffer = new byte[64 * 1024];
                long total = 0;
                int read;
                while ((read = in.read(buffer)) != -1) {
                    total += read;
                    if (total > maxBytes) {
                        throw new IOException("The download is larger than the allowed size.");
                    }
                    out.write(buffer, 0, read);
                }
            } catch (IOException ex) {
                Files.deleteIfExists(target);
                throw ex;
            }
        }
    }
}
