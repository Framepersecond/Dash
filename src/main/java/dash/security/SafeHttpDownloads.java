package dash.security;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Downloads a JAR from a public HTTPS host.
 *
 * <p>The host name is resolved once, every address is checked to be public, and the TLS connection is then made to
 * exactly that address (the name is still used for SNI and certificate verification). This closes the gap between
 * "check the address" and "connect" that DNS rebinding relies on. The whole download also has a deadline, so a host
 * that trickles bytes cannot hold a worker thread forever.
 */
public final class SafeHttpDownloads {
    private static final int MAX_REDIRECTS = 5;
    private static final long MAX_JAR_BYTES = 256L * 1024L * 1024L;
    private static final long MAX_DURATION_MILLIS = 5L * 60L * 1000L;
    private static final int MAX_HEADER_BYTES = 32 * 1024;

    private SafeHttpDownloads() {
    }

    public static void downloadPublicHttpsJar(String rawUrl, Path target) throws IOException {
        if (target == null || target.getParent() == null) {
            throw new IOException("A target file inside an existing directory is required.");
        }
        URI current = parsePublicHttpsUri(rawUrl);
        Files.createDirectories(target.getParent());
        Path temporary = Files.createTempFile(target.getParent(), ".dash-download-", ".jar.tmp");
        long deadline = System.nanoTime() + MAX_DURATION_MILLIS * 1_000_000L;
        try {
            for (int redirects = 0; redirects <= MAX_REDIRECTS; redirects++) {
                try (Connection connection = open(current, deadline)) {
                    int status = connection.status;
                    if (status >= 300 && status < 400) {
                        String location = connection.headers.get("location");
                        if (location == null || location.isBlank() || redirects == MAX_REDIRECTS) {
                            throw new IOException("Download redirect was missing or exceeded the redirect limit.");
                        }
                        current = parsePublicHttpsUri(current.resolve(location.trim()).toString());
                        continue;
                    }
                    if (status < 200 || status >= 300) {
                        throw new IOException("Download returned HTTP " + status + ".");
                    }
                    String encoding = connection.headers.get("content-encoding");
                    if (encoding != null && !encoding.isBlank() && !"identity".equalsIgnoreCase(encoding.trim())) {
                        throw new IOException("Download used an unsupported content encoding.");
                    }
                    String length = connection.headers.get("content-length");
                    if (length != null && length.trim().matches("\\d{1,18}")
                            && Long.parseLong(length.trim()) > MAX_JAR_BYTES) {
                        throw new IOException("Download exceeds the 256 MiB limit.");
                    }
                    copyLimited(connection.body, temporary, MAX_JAR_BYTES, deadline);
                    validateJar(temporary);
                    moveAtomically(temporary, target);
                    return;
                }
            }
            throw new IOException("Download exceeded the redirect limit.");
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** One HTTP/1.1 exchange on a pinned TLS connection. */
    private static final class Connection implements AutoCloseable {
        int status;
        final Map<String, String> headers = new HashMap<>();
        InputStream body;
        private Socket socket;

        @Override
        public void close() {
            try {
                if (socket != null) {
                    socket.close();
                }
            } catch (IOException ignored) {
                // Closing only.
            }
        }
    }

    private static Connection open(URI uri, long deadline) throws IOException {
        URI validated = parsePublicHttpsUri(uri.toString());
        String host = validated.getHost();
        InetAddress[] addresses = InetAddress.getAllByName(host);
        if (addresses.length == 0) {
            throw new IOException("Download host did not resolve.");
        }
        for (InetAddress address : addresses) {
            if (!isPublicAddress(address)) {
                throw new IOException("Download host resolves to a local or reserved network.");
            }
        }
        InetAddress pinned = addresses[0];

        Connection connection = new Connection();
        Socket plain = new Socket();
        connection.socket = plain;
        try {
            plain.connect(new InetSocketAddress(pinned, 443), 8_000);
            plain.setSoTimeout(30_000);
            SSLSocket tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                    .createSocket(plain, host, 443, true);
            connection.socket = tls;
            SSLParameters parameters = tls.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            tls.setSSLParameters(parameters);
            tls.startHandshake();

            String path = validated.getRawPath();
            if (path == null || path.isEmpty()) {
                path = "/";
            }
            String request = "GET " + path + (validated.getRawQuery() == null ? "" : "?" + validated.getRawQuery())
                    + " HTTP/1.1\r\nHost: " + host + "\r\nUser-Agent: Dash-SecureDownloader/4.3\r\n"
                    + "Accept: application/octet-stream, */*\r\nAccept-Encoding: identity\r\nConnection: close\r\n\r\n";
            OutputStream out = tls.getOutputStream();
            out.write(request.getBytes(StandardCharsets.US_ASCII));
            out.flush();

            InputStream in = tls.getInputStream();
            String statusLine = readLine(in, deadline);
            String[] parts = statusLine.split(" ", 3);
            if (parts.length < 2 || !parts[0].startsWith("HTTP/1.") || !parts[1].matches("\\d{3}")) {
                throw new IOException("Download host sent an invalid response.");
            }
            connection.status = Integer.parseInt(parts[1]);
            int headerBytes = 0;
            while (true) {
                String line = readLine(in, deadline);
                headerBytes += line.length() + 2;
                if (headerBytes > MAX_HEADER_BYTES) {
                    throw new IOException("Download host sent oversized headers.");
                }
                if (line.isEmpty()) {
                    break;
                }
                int colon = line.indexOf(':');
                if (colon > 0) {
                    connection.headers.putIfAbsent(line.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                            line.substring(colon + 1).trim());
                }
            }
            String transfer = connection.headers.get("transfer-encoding");
            String length = connection.headers.get("content-length");
            if (transfer != null && transfer.toLowerCase(Locale.ROOT).contains("chunked")) {
                connection.body = new ChunkedInputStream(in, deadline);
            } else if (length != null && length.trim().matches("\\d{1,18}")) {
                connection.body = new BoundedInputStream(in, Long.parseLong(length.trim()));
            } else {
                connection.body = in;
            }
            return connection;
        } catch (IOException | RuntimeException ex) {
            connection.close();
            throw ex;
        }
    }

    private static String readLine(InputStream in, long deadline) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream(128);
        int previous = -1;
        while (true) {
            checkDeadline(deadline);
            int b = in.read();
            if (b < 0) {
                throw new EOFException("Download host closed the connection early.");
            }
            if (b == '\n') {
                byte[] bytes = line.toByteArray();
                int length = bytes.length > 0 && bytes[bytes.length - 1] == '\r' ? bytes.length - 1 : bytes.length;
                return new String(bytes, 0, length, StandardCharsets.ISO_8859_1);
            }
            line.write(b);
            previous = b;
            if (line.size() > MAX_HEADER_BYTES) {
                throw new IOException("Download host sent an oversized line.");
            }
        }
    }

    private static void checkDeadline(long deadline) throws IOException {
        if (System.nanoTime() - deadline > 0) {
            throw new IOException("Download took too long and was cancelled.");
        }
    }

    private static final class BoundedInputStream extends FilterInputStream {
        private long remaining;

        BoundedInputStream(InputStream in, long length) {
            super(in);
            this.remaining = length;
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0) {
                return -1;
            }
            int b = super.read();
            if (b >= 0) {
                remaining--;
            }
            return b;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (remaining <= 0) {
                return -1;
            }
            int read = super.read(buffer, offset, (int) Math.min(length, remaining));
            if (read > 0) {
                remaining -= read;
            }
            return read;
        }
    }

    private static final class ChunkedInputStream extends InputStream {
        private final InputStream in;
        private final long deadline;
        private long chunkRemaining;
        private boolean finished;

        ChunkedInputStream(InputStream in, long deadline) {
            this.in = in;
            this.deadline = deadline;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int read = read(one, 0, 1);
            return read < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (finished) {
                return -1;
            }
            if (chunkRemaining == 0) {
                String sizeLine = readLine(in, deadline);
                int semicolon = sizeLine.indexOf(';');
                String hex = (semicolon >= 0 ? sizeLine.substring(0, semicolon) : sizeLine).trim();
                if (!hex.matches("[0-9a-fA-F]{1,15}")) {
                    throw new IOException("Download host sent an invalid chunk.");
                }
                chunkRemaining = Long.parseLong(hex, 16);
                if (chunkRemaining == 0) {
                    finished = true;
                    return -1;
                }
            }
            int read = in.read(buffer, offset, (int) Math.min(length, chunkRemaining));
            if (read < 0) {
                throw new EOFException("Download host closed the connection early.");
            }
            chunkRemaining -= read;
            if (chunkRemaining == 0) {
                readLine(in, deadline); // CRLF after the chunk data
            }
            return read;
        }
    }

    private static URI parsePublicHttpsUri(String rawUrl) throws IOException {
        try {
            URI uri = URI.create(rawUrl == null ? "" : rawUrl.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)) {
                throw new IOException("Only public HTTPS URLs on port 443 are supported.");
            }
            return uri;
        } catch (IllegalArgumentException ex) {
            throw new IOException("Invalid download URL.", ex);
        }
    }

    static boolean isPublicAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int first = bytes[0] & 0xff;
            int second = bytes[1] & 0xff;
            int third = bytes[2] & 0xff;
            if (first == 0 || first == 127 || first >= 224) {
                return false;
            }
            if (first == 100 && second >= 64 && second <= 127) {
                return false;
            }
            if (first == 198 && (second == 18 || second == 19)) {
                return false;
            }
            // Documentation ranges (TEST-NET-1/2/3) are never real download hosts.
            if ((first == 192 && second == 0 && third == 2) || (first == 198 && second == 51 && third == 100)
                    || (first == 203 && second == 0 && third == 113)) {
                return false;
            }
        } else if (bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc) {
            return false;
        }
        return true;
    }

    private static void copyLimited(InputStream input, Path target, long maxBytes, long deadline) throws IOException {
        try (var output = Files.newOutputStream(target)) {
            byte[] buffer = new byte[16 * 1024];
            long total = 0L;
            int read;
            while ((read = input.read(buffer)) != -1) {
                checkDeadline(deadline);
                total += read;
                if (total > maxBytes) {
                    throw new IOException("Download exceeds the 256 MiB limit.");
                }
                output.write(buffer, 0, read);
            }
        }
    }

    private static void validateJar(Path path) throws IOException {
        try (JarFile jar = new JarFile(path.toFile(), false)) {
            Enumeration<JarEntry> entries = jar.entries();
            if (!entries.hasMoreElements()) {
                throw new IOException("Downloaded JAR is empty.");
            }
        } catch (java.util.zip.ZipException ex) {
            throw new IOException("Downloaded file is not a valid JAR archive.", ex);
        }
    }

    private static void moveAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
