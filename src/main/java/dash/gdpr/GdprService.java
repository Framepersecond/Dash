package dash.gdpr;

import dash.audit.AuditKeys;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The data-protection tool without the web layer: overview of what is held about a person, export as ZIP, erasure with a
 * preview that is checked against what really runs, legal holds, receipts and the request log. Everything a person's data
 * is in comes through the {@link GdprRegistry}. Platform free.
 */
public final class GdprService {
    public static final int MAX_EXPORT_ROWS = 20_000;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** What the administrator chose for a request. */
    public record Options(boolean maskIps, boolean removeServerLists) {
    }

    public record StoreCount(String id, String title, String description, Map<String, Long> tables, long rows, String error) {
    }

    public record Summary(Subject subject, String token, List<StoreCount> stores, long total, LegalHolds.Hold hold) {
    }

    public record ExportResult(String id, String fileName, long rows, long expires, long bytes, Map<String, Long> perStore) {
    }

    public record EraseResult(boolean done, String message, ErasePlan plan, String receiptId, String receiptJson, boolean matchedPreview) {
    }

    private record Stored(Path file, long expires, String fileName) {
    }

    private final GdprRegistry registry;
    private final Pseudonyms pseudonyms;
    private final AuditRedaction redaction;
    private final LegalHolds holds;
    private final RequestLog log;
    private final Supplier<AuditKeys> keys;
    private final LongSupplier clock;
    private final Path exportDir;
    private final Path receiptDir;
    private final long exportTtlMillis;
    private final Map<String, Stored> exports = new ConcurrentHashMap<>();

    public GdprService(GdprRegistry registry, Pseudonyms pseudonyms, AuditRedaction redaction, LegalHolds holds, RequestLog log,
            Supplier<AuditKeys> keys, LongSupplier clock, Path moduleDir, long exportTtlMillis) {
        this.registry = registry;
        this.pseudonyms = pseudonyms;
        this.redaction = redaction;
        this.holds = holds;
        this.log = log;
        this.keys = keys == null ? () -> null : keys;
        this.clock = clock;
        this.exportDir = moduleDir.resolve("exports");
        this.receiptDir = moduleDir.resolve("receipts");
        this.exportTtlMillis = Math.max(60_000L, exportTtlMillis);
        clearExports();
    }

    public GdprRegistry registry() {
        return registry;
    }

    public Pseudonyms pseudonyms() {
        return pseudonyms;
    }

    public LegalHolds holds() {
        return holds;
    }

    public RequestLog log() {
        return log;
    }

    public AuditRedaction redaction() {
        return redaction;
    }

    private GdprProvider.Context context(Options options) {
        return new GdprProvider.Context(pseudonyms, options.maskIps(), options.removeServerLists(), MAX_EXPORT_ROWS);
    }

    // ------------------------------------------------------------------ overview

    /** Counts only, no content. */
    public Summary summary(Subject subject) {
        List<StoreCount> stores = new ArrayList<>();
        long total = 0;
        for (GdprProvider provider : registry.providers()) {
            Map<String, Long> tables;
            String error = "";
            try {
                tables = provider.count(subject);
            } catch (RuntimeException ex) {
                tables = Map.of();
                error = "could not be read";
            }
            long rows = 0;
            for (long n : tables.values()) {
                rows += Math.max(0, n);
            }
            total += rows;
            stores.add(new StoreCount(provider.id(), provider.title(), provider.description(), new LinkedHashMap<>(tables), rows, error));
        }
        return new Summary(subject, pseudonyms.token(subject), stores, total, holds.get(subject));
    }

    // ------------------------------------------------------------------ export

    public ExportResult export(Subject subject, Options options, String actor, String reason) throws IOException {
        long now = clock.getAsLong();
        purgeExpired();
        ExportBuilder.Built built = ExportBuilder.build(subject, registry, context(options), now, actor);
        String id = randomId();
        Files.createDirectories(exportDir);
        Path file = exportDir.resolve(id + ".zip");
        Files.write(file, built.zip());
        dash.security.FilePermissions.ownerReadWrite(file);
        String token = pseudonyms.token(subject);
        String fileName = "dash-export-" + token + ".zip";
        exports.put(id, new Stored(file, now + exportTtlMillis, fileName));
        log.add(now, actor, "export", token, reason, built.totalRows() + " rows" + (options.maskIps() ? ", addresses masked" : ""));
        return new ExportResult(id, fileName, built.totalRows(), now + exportTtlMillis, built.zip().length, built.rowsPerStore());
    }

    /** The ZIP of an export that has not expired, or null. */
    public byte[] download(String id) {
        if (id == null || !id.matches("[0-9a-f]{36}")) {
            return null;
        }
        Stored stored = exports.get(id);
        if (stored == null) {
            return null;
        }
        if (stored.expires() < clock.getAsLong()) {
            delete(id, stored);
            return null;
        }
        try {
            return Files.readAllBytes(stored.file());
        } catch (IOException ex) {
            return null;
        }
    }

    public String exportFileName(String id) {
        Stored stored = id == null ? null : exports.get(id);
        return stored == null ? "dash-export.zip" : stored.fileName();
    }

    public void purgeExpired() {
        long now = clock.getAsLong();
        for (Map.Entry<String, Stored> e : exports.entrySet()) {
            if (e.getValue().expires() < now) {
                delete(e.getKey(), e.getValue());
            }
        }
    }

    /** Removes every export file (start and stop of the module). */
    public void clearExports() {
        exports.clear();
        try {
            if (Files.isDirectory(exportDir)) {
                try (var stream = Files.list(exportDir)) {
                    for (Path p : (Iterable<Path>) stream::iterator) {
                        Files.deleteIfExists(p);
                    }
                }
            }
        } catch (IOException ex) {
            // best effort
        }
    }

    public int pendingExports() {
        purgeExpired();
        return exports.size();
    }

    private void delete(String id, Stored stored) {
        exports.remove(id);
        try {
            Files.deleteIfExists(stored.file());
        } catch (IOException ex) {
            // best effort
        }
    }

    // ------------------------------------------------------------------ erasure

    /** What an erasure would do now. Changes nothing. */
    public ErasePlan preview(Subject subject, Options options) {
        List<ErasePlan.ProviderPlan> plans = new ArrayList<>();
        GdprProvider.Context ctx = context(options);
        for (GdprProvider provider : registry.providers()) {
            try {
                plans.add(new ErasePlan.ProviderPlan(provider.id(), provider.title(), provider.plan(subject, ctx), ""));
            } catch (RuntimeException ex) {
                plans.add(new ErasePlan.ProviderPlan(provider.id(), provider.title(), List.of(), "could not be checked"));
            }
        }
        return new ErasePlan(plans);
    }

    /** The phrase the administrator has to type. */
    public static String confirmPhrase(Subject subject) {
        return "ERASE " + subject.display();
    }

    /**
     * Runs the erasure. Refused (nothing changed) while a legal hold exists, when the typed phrase is wrong, or when the plan is
     * no longer the one the administrator saw ({@code expectedDigest}, empty to skip the check).
     */
    public EraseResult erase(Subject subject, Options options, String typed, String expectedDigest, String actor, String reason) {
        long now = clock.getAsLong();
        String token = pseudonyms.token(subject);
        if (reason == null || reason.isBlank()) {
            return refused("A reason is required (it goes into the request log).", null);
        }
        LegalHolds.Hold hold = holds.get(subject);
        if (hold != null) {
            log.add(now, actor, "erase-refused", token, reason, "legal hold");
            return refused("A legal hold is set for this person (" + hold.reason() + "). Clear the hold first.", null);
        }
        if (typed == null || !typed.strip().equals(confirmPhrase(subject))) {
            return refused("The confirmation text does not match. Type exactly: " + confirmPhrase(subject), null);
        }
        ErasePlan before = preview(subject, options);
        if (expectedDigest != null && !expectedDigest.isEmpty() && !expectedDigest.equals(before.digest())) {
            return refused("The data changed since the preview. Check the preview again.", before);
        }
        if (before.hasErrors()) {
            return refused("A store could not be checked, so nothing was erased. See the server log.", before);
        }
        List<ErasePlan.ProviderPlan> done = new ArrayList<>();
        GdprProvider.Context ctx = context(options);
        for (GdprProvider provider : registry.providers()) {
            try {
                done.add(new ErasePlan.ProviderPlan(provider.id(), provider.title(), provider.erase(subject, ctx), ""));
            } catch (RuntimeException ex) {
                done.add(new ErasePlan.ProviderPlan(provider.id(), provider.title(), List.of(), "failed: " + ex.getClass().getSimpleName()));
            }
        }
        ErasePlan actual = new ErasePlan(done);
        // the displayed audit log hides the identifiers from now on
        redaction.add(subject.name(), token, now);
        redaction.add(subject.uuid(), token, now);
        String id = randomId().substring(0, 16);
        String receipt = Receipt.create(id, now, token, actor, reason, actual, keys.get());
        try {
            Files.createDirectories(receiptDir);
            Files.writeString(receiptDir.resolve(id + ".json"), receipt, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            // the receipt is still returned to the administrator
        }
        boolean same = actual.digest().equals(before.digest());
        log.add(now, actor, "erase", token, reason, "deleted " + actual.deleted() + ", anonymised " + actual.anonymised() + ", kept " + actual.kept()
                + (actual.hasErrors() ? ", with errors" : "") + ", receipt " + id);
        String message = actual.hasErrors() ? "The erasure finished with errors in some stores. See the receipt." : "The data was erased. Keep the receipt.";
        return new EraseResult(true, message, actual, id, receipt, same);
    }

    private EraseResult refused(String message, ErasePlan plan) {
        return new EraseResult(false, message, plan, "", "", false);
    }

    /** A stored receipt (no personal data in it), or null. */
    public String receipt(String id) {
        if (id == null || !id.matches("[0-9a-f]{16}")) {
            return null;
        }
        try {
            Path file = receiptDir.resolve(id + ".json");
            return Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
        } catch (IOException ex) {
            return null;
        }
    }

    public List<String> receiptIds() {
        List<String> out = new ArrayList<>();
        try {
            if (Files.isDirectory(receiptDir)) {
                try (var stream = Files.list(receiptDir)) {
                    stream.map(p -> p.getFileName().toString()).filter(n -> n.matches("[0-9a-f]{16}\\.json")).sorted().forEach(n -> out.add(n.substring(0, 16)));
                }
            }
        } catch (IOException ex) {
            // none
        }
        return out;
    }

    private static String randomId() {
        byte[] bytes = new byte[18];
        RANDOM.nextBytes(bytes);
        StringBuilder hex = new StringBuilder();
        for (byte b : bytes) {
            hex.append(String.format(Locale.ROOT, "%02x", b));
        }
        return hex.toString();
    }
}
