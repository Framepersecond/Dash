package dash.gdpr;

import dash.mcp.McpJson;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Builds the export ZIP for one person: {@code README.txt} and {@code summary.txt} (plain language), {@code manifest.json}
 * (what is inside, with a SHA-256 per file) and one {@code data/<store>.json} per provider. Deterministic for a given time.
 * Platform free.
 */
public final class ExportBuilder {
    private ExportBuilder() {
    }

    public record Built(byte[] zip, Map<String, Long> rowsPerStore, long totalRows) {
    }

    public static Built build(Subject subject, GdprRegistry registry, GdprProvider.Context ctx, long now, String requestedBy) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Map<String, Long> rowsPerStore = new LinkedHashMap<>();
        Map<String, Object> manifestFiles = new LinkedHashMap<>();
        StringBuilder summary = new StringBuilder();
        long total = 0;
        String token = ctx.token(subject);
        summary.append("Data held about ").append(subject.display()).append(subject.hasUuid() && subject.hasName() ? " (" + subject.uuid() + ")" : "")
                .append("\nExported ").append(Instant.ofEpochMilli(now)).append(" UTC by ").append(requestedBy).append("\n\n");
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            for (GdprProvider provider : registry.providers()) {
                List<Map<String, Object>> rows;
                String problem = "";
                try {
                    rows = provider.export(subject, ctx);
                } catch (RuntimeException ex) {
                    rows = List.of();
                    problem = "This store could not be read (" + ex.getClass().getSimpleName() + ").";
                }
                Map<String, Object> doc = new LinkedHashMap<>();
                doc.put("store", provider.id());
                doc.put("title", provider.title());
                doc.put("description", provider.description());
                doc.put("subject", subject.display());
                doc.put("rowCount", (long) rows.size());
                if (!problem.isEmpty()) {
                    doc.put("error", problem);
                }
                doc.put("rows", rows);
                byte[] json = McpJson.write(doc).getBytes(StandardCharsets.UTF_8);
                String path = "data/" + provider.id() + ".json";
                put(zip, path, json, now);
                Map<String, Object> file = new LinkedHashMap<>();
                file.put("rows", (long) rows.size());
                file.put("sha256", sha256(json));
                manifestFiles.put(path, file);
                rowsPerStore.put(provider.id(), (long) rows.size());
                total += rows.size();
                summary.append(provider.title()).append(": ").append(rows.size()).append(rows.size() == 1 ? " entry" : " entries").append('\n')
                        .append("  ").append(provider.description()).append('\n');
                if (!problem.isEmpty()) {
                    summary.append("  ").append(problem).append('\n');
                }
                int shown = 0;
                for (Map<String, Object> row : rows) {
                    if (shown++ >= 5) {
                        summary.append("  ... and ").append(rows.size() - 5).append(" more in ").append(path).append('\n');
                        break;
                    }
                    summary.append("  - ").append(line(row)).append('\n');
                }
                summary.append('\n');
            }
            byte[] summaryBytes = summary.toString().getBytes(StandardCharsets.UTF_8);
            put(zip, "summary.txt", summaryBytes, now);
            Map<String, Object> manifestSummary = new LinkedHashMap<>();
            manifestSummary.put("sha256", sha256(summaryBytes));
            manifestFiles.put("summary.txt", manifestSummary);
            byte[] readme = readme(subject, token, now, requestedBy, total, ctx.maskIps()).getBytes(StandardCharsets.UTF_8);
            put(zip, "README.txt", readme, now);
            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("format", "dash-gdpr-export-v1");
            manifest.put("generated", now);
            manifest.put("subject", subject.display());
            manifest.put("pseudonym", token);
            manifest.put("addressesMasked", ctx.maskIps());
            manifest.put("totalRows", total);
            manifest.put("files", manifestFiles);
            put(zip, "manifest.json", McpJson.write(manifest).getBytes(StandardCharsets.UTF_8), now);
        }
        return new Built(bytes.toByteArray(), rowsPerStore, total);
    }

    private static String readme(Subject subject, String token, long now, String by, long total, boolean masked) {
        return "Personal data export\n====================\n\n"
                + "Person: " + subject.display() + "\n"
                + "Created: " + Instant.ofEpochMilli(now) + " UTC by " + by + "\n"
                + "Entries: " + total + "\n"
                + "IP addresses: " + (masked ? "masked (last part hidden)" : "complete") + "\n\n"
                + "What is inside\n--------------\n"
                + "summary.txt   plain-language list of every store and the first entries\n"
                + "data/*.json   every entry of one store, as JSON (one file per store)\n"
                + "manifest.json what the archive contains, with a SHA-256 per file\n\n"
                + "Not included\n------------\n"
                + dash.web.Words.pick("Files that Minecraft itself keeps (world/playerdata, stats, advancements, usercache.json), other plugins' data, and copies that were\n", "Files that Minecraft itself keeps (world/playerdata, stats, advancements, usercache.json), other mods' data, and copies that were\n")
                + "sent to services outside this server (for example Discord notifications). Panel accounts are listed without passwords or secrets.\n\n"
                + "If this person's data is erased later, the audit log keeps its entries (it is a tamper-evident chain) and shows the pseudonym "
                + token + " instead of the name.\n";
    }

    private static String line(Map<String, Object> row) {
        StringBuilder out = new StringBuilder();
        int n = 0;
        for (Map.Entry<String, Object> e : row.entrySet()) {
            if (n++ >= 8) {
                out.append(" ...");
                break;
            }
            if (out.length() > 0) {
                out.append(", ");
            }
            String value = String.valueOf(e.getValue());
            out.append(e.getKey()).append('=').append(value.length() > 80 ? value.substring(0, 80) + "..." : value.replace('\n', ' '));
        }
        return out.toString();
    }

    private static void put(ZipOutputStream zip, String name, byte[] data, long now) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(now);
        zip.putNextEntry(entry);
        zip.write(data);
        zip.closeEntry();
    }

    static String sha256(byte[] data) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder hex = new StringBuilder(64);
            for (byte b : hash) {
                hex.append(String.format(Locale.ROOT, "%02x", b));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
