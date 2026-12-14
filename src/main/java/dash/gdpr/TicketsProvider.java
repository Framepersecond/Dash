package dash.gdpr;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tickets, reports and staff notes (the panel's {@code staff-workflow.txt}: one line per item, fields URL-safe Base64). A ticket
 * is about a person when the person is its author or target or when the name or uuid appears in its title or text. Erasure
 * anonymises: author and target become the pseudonym token and the name and uuid in the texts are replaced; tickets are never
 * deleted (staff work history stays). Lines that are not touched are written back unchanged. {@code lock} must be the object the
 * ticket page synchronises on, so that no edit is lost. Platform free.
 */
public final class TicketsProvider implements GdprProvider {
    private final Path file;
    private final Object lock;

    private record Item(String raw, String id, String type, String status, String priority, boolean authorEncoded, String author, String title,
            String body, String target, long created) {
    }

    public TicketsProvider(Path file, Object lock) {
        this.file = file;
        this.lock = lock == null ? new Object() : lock;
    }

    @Override
    public String id() {
        return "tickets";
    }

    @Override
    public String title() {
        return "Tickets, reports and notes";
    }

    @Override
    public String description() {
        return "Staff tickets, player reports and notes that name this person as author, target or in the text.";
    }

    @Override
    public int order() {
        return 40;
    }

    @Override
    public List<RetentionInfo> retention() {
        return List.of(RetentionInfo.fixed("Tickets", "Kept until a staff member deletes them on the Staff page."));
    }

    private static String dec(String v) {
        return new String(Base64.getUrlDecoder().decode(v), StandardCharsets.UTF_8);
    }

    private static String enc(String v) {
        return Base64.getUrlEncoder().encodeToString((v == null ? "" : v).getBytes(StandardCharsets.UTF_8));
    }

    private List<Item> read() {
        List<Item> out = new ArrayList<>();
        try {
            if (!Files.isRegularFile(file) || Files.isSymbolicLink(file) || Files.size(file) > 8L * 1024L * 1024L) {
                return out;
            }
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String[] p = line.split("\\|", -1);
                if (p.length >= 9) {
                    try {
                        boolean encoded = p[4].startsWith("~");
                        out.add(new Item(line, p[0], p[1], p[2], p[3], encoded, encoded ? dec(p[4].substring(1)) : p[4], dec(p[5]), dec(p[6]), dec(p[7]),
                                Long.parseLong(p[8])));
                    } catch (RuntimeException ex) {
                        out.add(new Item(line, null, null, null, null, false, null, null, null, null, 0));
                    }
                } else {
                    out.add(new Item(line, null, null, null, null, false, null, null, null, null, 0));
                }
            }
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
        return out;
    }

    private static Pattern mention(Subject s) {
        List<String> parts = new ArrayList<>();
        if (s.hasName()) {
            parts.add(Pattern.quote(s.name()));
        }
        if (s.hasUuid()) {
            parts.add(Pattern.quote(s.uuid()));
            parts.add(Pattern.quote(s.uuid().replace("-", "")));
        }
        if (parts.isEmpty()) {
            return null;
        }
        return Pattern.compile("(?<![A-Za-z0-9_])(?:" + String.join("|", parts) + ")(?![A-Za-z0-9_])", Pattern.CASE_INSENSITIVE);
    }

    private static boolean same(String value, Subject s) {
        return value != null && ((s.hasName() && value.equalsIgnoreCase(s.name())) || (s.hasUuid() && Subject.canonicalUuid(value).equals(s.uuid())));
    }

    private static boolean matches(Item item, Subject s, Pattern mention) {
        if (item.id() == null || mention == null) {
            return false;
        }
        return same(item.author(), s) || same(item.target(), s) || mention.matcher(item.title()).find() || mention.matcher(item.body()).find()
                || mention.matcher(item.target()).find();
    }

    @Override
    public Map<String, Long> count(Subject subject) {
        long n = 0;
        synchronized (lock) {
            Pattern m = mention(subject);
            for (Item item : read()) {
                if (matches(item, subject, m)) {
                    n++;
                }
            }
        }
        Map<String, Long> out = new LinkedHashMap<>();
        out.put("tickets", n);
        return out;
    }

    @Override
    public List<Map<String, Object>> export(Subject subject, Context ctx) {
        List<Map<String, Object>> rows = new ArrayList<>();
        synchronized (lock) {
            Pattern m = mention(subject);
            for (Item item : read()) {
                if (rows.size() >= ctx.maxRows()) {
                    break;
                }
                if (matches(item, subject, m)) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("table", "tickets");
                    row.put("id", item.id());
                    row.put("type", item.type());
                    row.put("status", item.status());
                    row.put("priority", item.priority());
                    row.put("author", item.author());
                    row.put("target", item.target());
                    row.put("title", item.title());
                    row.put("text", item.body());
                    row.put("created", item.created());
                    rows.add(row);
                }
            }
        }
        return rows;
    }

    @Override
    public List<Step> plan(Subject subject, Context ctx) {
        return List.of(new Step("tickets", Mode.ANONYMISE, count(subject).get("tickets"), ""));
    }

    @Override
    public List<Step> erase(Subject subject, Context ctx) {
        String token = ctx.token(subject);
        long changed = 0;
        synchronized (lock) {
            Pattern m = mention(subject);
            List<Item> items = read();
            List<String> lines = new ArrayList<>(items.size());
            for (Item item : items) {
                if (!matches(item, subject, m)) {
                    lines.add(item.raw());
                    continue;
                }
                changed++;
                String author = same(item.author(), subject) ? token : item.author();
                String target = same(item.target(), subject) ? token : m.matcher(item.target()).replaceAll(Matcher.quoteReplacement(token));
                String title = m.matcher(item.title()).replaceAll(Matcher.quoteReplacement(token));
                String body = m.matcher(item.body()).replaceAll(Matcher.quoteReplacement(token));
                lines.add(String.join("|", item.id(), item.type(), item.status(), item.priority(), (item.authorEncoded() ? "~" : "") + (item.authorEncoded() ? enc(author) : author),
                        enc(title), enc(body), enc(target), String.valueOf(item.created())));
            }
            if (changed > 0) {
                Path temp = file.resolveSibling(file.getFileName() + ".gdpr.tmp");
                try {
                    Files.write(temp, lines, StandardCharsets.UTF_8);
                    try {
                        Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    } catch (AtomicMoveNotSupportedException ex) {
                        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
                    }
                } catch (IOException ex) {
                    try {
                        Files.deleteIfExists(temp);
                    } catch (IOException ignored) {
                        // best effort
                    }
                    throw new IllegalStateException(ex);
                }
            }
        }
        return List.of(new Step("tickets", Mode.ANONYMISE, changed, ""));
    }
}
