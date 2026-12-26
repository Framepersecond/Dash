package dash.web;

import dash.community.NameRules;
import dash.security.FilePermissions;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * One-time report links: a private link (created by {@code /dash report} in game or by staff in the panel) that opens the
 * public report form exactly once. Only a hash of the secret is stored.
 *
 * <p><b>Who is reporting.</b> A link remembers where it came from ({@link Identity}):
 * <ul>
 * <li>{@link Identity#INGAME}: made by a player in game. The reporter is that player (name and UUID are recorded when the
 * link is created). The form shows the name as locked, and the server ignores every submitted reporter value.</li>
 * <li>{@link Identity#OPERATOR}: made in game by an operator. Same, but the name field is editable (prefilled).</li>
 * <li>{@link Identity#PANEL}: made by staff in the panel, and every link stored before identities existed. There is no
 * in-game identity, so the visitor may type a name (optional); it is stored as a "Public:" label.</li>
 * </ul>
 */
public final class PublicReportLinks {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long MAX_TTL_MILLIS = 7L * 24L * 60L * 60L * 1000L;
    /** One creator (a player running /dash report, or a staff member) may hold only a few open links at once. */
    private static final int MAX_OPEN_PER_CREATOR = 3;
    private static final int MAX_OPEN_LINKS = 500;
    /** Longest report text: everything staff read (details, evidence link, contact, provenance) stays below the inbox limit. */
    public static final int MAX_DETAILS = 6_000;
    public static final int MIN_DETAILS = 8;

    private PublicReportLinks() {
    }

    /** Where a link came from, which decides who the reporter is. */
    public enum Identity {
        /** Created by staff in the panel (or stored before identities existed): the visitor may type a name. */
        PANEL("p"),
        /** Created in game by a player: the reporter is that player and the name cannot be changed. */
        INGAME("i"),
        /** Created in game by an operator: the reporter is prefilled with that player and may be changed. */
        OPERATOR("o");

        private final String code;

        Identity(String code) {
            this.code = code;
        }

        static Identity of(String code) {
            for (Identity identity : values()) {
                if (identity.code.equals(code)) return identity;
            }
            return PANEL;
        }
    }

    /** A link made by staff in the panel: the visitor may type their name. */
    public static synchronized CreatedLink create(Path dataDir, String createdBy, int lifetimeMinutes,
            String target, String category) {
        return create(dataDir, createdBy, lifetimeMinutes, target, category, Identity.PANEL, "");
    }

    /**
     * A link made in game by {@code playerName}. The player's name and UUID become the reporter of the report; an operator
     * ({@code operator} true) may change the name on the form, everybody else cannot.
     */
    public static synchronized CreatedLink createIngame(Path dataDir, String playerName, String playerUuid, boolean operator,
            int lifetimeMinutes, String target, String category) {
        return create(dataDir, playerName, lifetimeMinutes, target, category,
                operator ? Identity.OPERATOR : Identity.INGAME, playerUuid == null ? "" : playerUuid);
    }

    private static synchronized CreatedLink create(Path dataDir, String createdBy, int lifetimeMinutes,
            String target, String category, Identity identity, String uuid) {
        int minutes = Math.max(5, Math.min(10_080, lifetimeMinutes));
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        long expiresAt = Instant.now().toEpochMilli() + Math.min(MAX_TTL_MILLIS, minutes * 60_000L);
        String creator = NameRules.line(createdBy, 64);
        Link link = new Link(hash(token), expiresAt, creator, clean(target, 64),
                StaffPage.safeCategory(category), 0L, identity, uuidOrEmpty(uuid));
        List<Link> links = load(dataDir);
        links.removeIf(existing -> existing.usedAt() > 0 || existing.expiresAt() < Instant.now().toEpochMilli());
        // A link flood must neither invalidate other people's open links nor push real ones out of the file:
        // refuse the new link instead of dropping old ones.
        long openForCreator = links.stream().filter(existing -> existing.createdBy().equalsIgnoreCase(creator)).count();
        if (openForCreator >= MAX_OPEN_PER_CREATOR) {
            return new CreatedLink("", 0L, "You already have " + MAX_OPEN_PER_CREATOR
                    + " open report links. Wait until one is used or expires, or revoke one.");
        }
        if (links.size() >= MAX_OPEN_LINKS) {
            return new CreatedLink("", 0L, "Too many report links are open right now. Try again later.");
        }
        links.add(0, link);
        if (!save(dataDir, links)) return new CreatedLink("", 0L, "Report link could not be created.");
        return new CreatedLink(token, expiresAt);
    }

    /** An open link as shown to staff: the id is a prefix of the stored hash, never the secret itself. */
    public record ActiveLink(String id, String createdBy, long expiresAt, String target, String category) {
    }

    public static synchronized List<ActiveLink> listActive(Path dataDir) {
        long now = System.currentTimeMillis();
        List<ActiveLink> out = new ArrayList<>();
        for (Link link : load(dataDir)) {
            if (link.usedAt() == 0L && link.expiresAt() >= now) {
                out.add(new ActiveLink(link.tokenHash().substring(0, 8), link.createdBy(), link.expiresAt(),
                        link.target(), link.category()));
            }
        }
        return out;
    }

    /** Closes an open link by its list id. Returns true when exactly one link was revoked. */
    public static synchronized boolean revoke(Path dataDir, String id) {
        if (id == null || !id.matches("[a-f0-9]{8}")) return false;
        List<Link> links = load(dataDir);
        List<Link> matching = links.stream().filter(link -> link.tokenHash().startsWith(id) && link.usedAt() == 0L).toList();
        if (matching.size() != 1) return false;
        links.remove(matching.get(0));
        return save(dataDir, links);
    }

    public static synchronized Link inspect(Path dataDir, String token) {
        if (token == null || token.length() < 32 || token.length() > 128) return null;
        String wanted = hash(token);
        long now = System.currentTimeMillis();
        for (Link link : load(dataDir)) {
            if (constantEquals(wanted, link.tokenHash()) && link.usedAt() == 0L && link.expiresAt() >= now) return link;
        }
        return null;
    }

    /** What a submission did: the sentence for the visitor, and (on success) the ticket and who it was filed for. */
    public record Outcome(String message, String ticketId, String reporter, String target, String statusLink) {
        public Outcome(String message, String ticketId, String reporter, String target) {
            this(message, ticketId, reporter, target, "");
        }

        /** The same outcome with the private link on which the reporter reads the answers and can write back. */
        public Outcome withStatusLink(String link) {
            return new Outcome(message, ticketId, reporter, target, link == null ? "" : link);
        }

        public boolean submitted() {
            return message != null && (message.startsWith("Report submitted") || message.startsWith("Report created"));
        }

        /** The short number shown to the reporter and in the staff inbox ("#1a2b3c4d"). */
        public String ticketNumber() {
            return ticketId == null || ticketId.isBlank() ? "" : "#" + ticketId.substring(0, Math.min(8, ticketId.length()));
        }

        static Outcome refused(String message) {
            return new Outcome(message, "", "", "");
        }

        static Outcome ofMessage(String message) {
            return new Outcome(message == null ? "" : message, "", "", "");
        }
    }

    public static synchronized String submit(Path dataDir, String token, String title, String body,
            String category, String target, String reporter, String contact, String honeypot) {
        return submitOutcome(dataDir, token, title, body, category, target, reporter, contact, honeypot, "").message();
    }

    /**
     * Stores the report and closes the link. {@code reporter} is only looked at for links that allow a typed name
     * ({@link Identity#OPERATOR}, {@link Identity#PANEL}); for an in-game link it is ignored whatever it contains.
     */
    public static synchronized Outcome submitOutcome(Path dataDir, String token, String title, String body,
            String category, String target, String reporter, String contact, String honeypot, String evidence) {
        if (honeypot != null && !honeypot.isBlank()) return Outcome.refused("This report link is unavailable.");
        Link valid = inspect(dataDir, token);
        if (valid == null) return Outcome.refused("This report link is invalid, expired, or has already been used.");
        // The browser form says 8-6000 characters; the server enforces it (and leaves room for the lines added below).
        String details = NameRules.text(body, MAX_DETAILS + 1);
        if (details.length() < MIN_DETAILS || details.length() > MAX_DETAILS) {
            return Outcome.refused("Details must be " + MIN_DETAILS + "-" + MAX_DETAILS + " characters.");
        }
        String safeEvidence = NameRules.line(evidence, 300);
        if (!safeEvidence.isEmpty() && !safeEvidence.matches("https?://[^\\s<>\"']{4,280}")) {
            return Outcome.refused("The evidence link must start with http:// or https:// and contain no spaces.");
        }
        String safeContact = NameRules.line(contact, 160);
        String safeTarget = valid.target().isBlank() ? clean(target, 64) : valid.target();
        String cat = StaffPage.safeCategory(category == null || category.isBlank() ? valid.category() : category);
        String safeTitle = NameRules.line(title, 160);
        if (safeTitle.isEmpty()) {
            safeTitle = StaffPage.categoryLabel(cat) + " report" + (safeTarget.isBlank() ? "" : ": " + safeTarget);
        }
        String label = reporterLabel(valid, reporter);

        StringBuilder text = new StringBuilder(details);
        if (!safeEvidence.isEmpty()) text.append("\n\nEvidence: ").append(safeEvidence);
        if (!safeContact.isEmpty()) text.append("\n\nReply contact: ").append(safeContact);
        if (valid.identity() != Identity.PANEL && !valid.creatorUuid().isEmpty()) {
            // Provenance for staff: the link was made by this account in game (the name alone can change, the UUID cannot).
            text.append("\n\nFiled in game by ").append(valid.createdBy()).append(" (").append(valid.creatorUuid()).append(")");
        }
        String id = StaffPage.createDetailedId(dataDir, safeTitle, text.toString(), "normal", safeTarget, label, cat);
        if (id.startsWith("ERR:")) return Outcome.refused(id.substring(4));

        long now = System.currentTimeMillis();
        List<Link> links = load(dataDir);
        List<Link> updated = new ArrayList<>(links.size());
        for (Link link : links) {
            updated.add(constantEquals(valid.tokenHash(), link.tokenHash())
                    ? new Link(link.tokenHash(), link.expiresAt(), link.createdBy(), link.target(), link.category(), now,
                            link.identity(), link.creatorUuid())
                    : link);
        }
        if (!save(dataDir, updated)) {
            return new Outcome("Report created, but the one-time link could not be closed. Contact staff.", id, label, safeTarget);
        }
        return new Outcome("Report submitted. This one-time link is now closed.", id, label, safeTarget);
    }

    /**
     * The reporter as staff see it. In-game links always report as their player; an operator may type another name; a
     * panel link takes the typed text and marks it "Public:" so it can never be mistaken for a panel account.
     */
    static String reporterLabel(Link link, String typedName) {
        switch (link.identity()) {
            case INGAME:
                return "Ingame: " + link.createdBy();
            case OPERATOR: {
                String typed = NameRules.line(typedName, 32).replace("|", "/");
                return typed.isEmpty() || typed.equalsIgnoreCase(link.createdBy())
                        ? "Ingame: " + link.createdBy()
                        : "Ingame: " + typed + " (filed by operator " + link.createdBy() + ")";
            }
            default: {
                String typed = clean(typedName, 64).replace("|", "/");
                return typed.isBlank() ? "Public report link" : "Public: " + typed;
            }
        }
    }

    // ------------------------------------------------------------------ pages

    public static String render(Path dataDir, String token, String message) {
        return render(dataDir, token, message, "/report");
    }

    /** {@code action} is the path the form posts to (the public site may serve the report page under another path). */
    public static String render(Path dataDir, String token, String message, String action) {
        return render(dataDir, token, Outcome.ofMessage(message), action, Map.of());
    }

    /**
     * The report page for {@code token}. {@code outcome} is null on a plain visit, else the answer to a submission;
     * {@code form} holds what the visitor typed so a refused submission keeps it.
     */
    public static String render(Path dataDir, String token, Outcome outcome, String action, Map<String, String> form) {
        String formAction = action == null || !action.matches("/[a-z0-9][a-z0-9_-]{0,31}") ? "/report" : action;
        return ReportPage.render(inspect(dataDir, token), token, outcome, formAction, form == null ? Map.of() : form);
    }

    // ------------------------------------------------------------------ storage

    private static List<Link> load(Path dataDir) {
        List<Link> out = new ArrayList<>();
        if (dataDir == null) return out;
        Path file = dataDir.resolve("public-report-links.txt");
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(file)
                    || Files.size(file) > 2L * 1024L * 1024L) return out;
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String[] p = line.split("\\|", -1);
                // 6 fields: written before identities existed (a staff-style link); 8 fields: identity code and UUID follow.
                if (p.length >= 8) {
                    out.add(new Link(p[0], Long.parseLong(p[1]), dec(p[2]), dec(p[3]), dec(p[4]), Long.parseLong(p[5]),
                            Identity.of(p[6]), uuidOrEmpty(dec(p[7]))));
                } else if (p.length >= 6) {
                    out.add(new Link(p[0], Long.parseLong(p[1]), dec(p[2]), dec(p[3]), dec(p[4]), Long.parseLong(p[5])));
                }
                if (out.size() >= 1000) break;
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static boolean save(Path dataDir, List<Link> links) {
        if (dataDir == null) return false;
        Path temp = null;
        try {
            Files.createDirectories(dataDir);
            Path file = dataDir.resolve("public-report-links.txt");
            temp = dataDir.resolve("public-report-links.txt.tmp");
            List<String> lines = links.stream().limit(1000)
                    .map(link -> String.join("|", link.tokenHash(), Long.toString(link.expiresAt()), enc(link.createdBy()),
                            enc(link.target()), enc(link.category()), Long.toString(link.usedAt()),
                            link.identity().code, enc(link.creatorUuid())))
                    .toList();
            Files.write(temp, lines, StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException ex) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            FilePermissions.ownerReadWrite(file);
            return true;
        } catch (Exception ignored) {
            if (temp != null) try { Files.deleteIfExists(temp); } catch (Exception ignoredDelete) { }
            return false;
        }
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static boolean constantEquals(String left, String right) {
        return MessageDigest.isEqual(left.getBytes(StandardCharsets.US_ASCII), right.getBytes(StandardCharsets.US_ASCII));
    }

    private static String clean(String value, int max) {
        if (value == null) return "";
        String cleaned = value.replaceAll("[\\p{Cntrl}&&[^\\r\\n\\t]]", "").trim();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max);
    }

    /** The dashed lower-case form of a UUID, or "" when there is none (or it is not one). */
    private static String uuidOrEmpty(String raw) {
        String uuid = NameRules.normalizeUuid(raw);
        return uuid == null ? "" : uuid;
    }

    private static String enc(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(clean(value, 256).getBytes(StandardCharsets.UTF_8));
    }

    private static String dec(String value) {
        return new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
    }

    public record CreatedLink(String token, long expiresAt, String reason) {
        public CreatedLink(String token, long expiresAt) {
            this(token, expiresAt, "");
        }

        public boolean success() { return token != null && !token.isBlank(); }
    }

    /**
     * An open or used link. {@code createdBy} is the player (in-game links) or staff member who made it,
     * {@code creatorUuid} the player's UUID ("" when there is none).
     */
    public record Link(String tokenHash, long expiresAt, String createdBy, String target, String category, long usedAt,
            Identity identity, String creatorUuid) {
        /** A link as stored before identities existed: no in-game identity, the visitor may type a name. */
        public Link(String tokenHash, long expiresAt, String createdBy, String target, String category, long usedAt) {
            this(tokenHash, expiresAt, createdBy, target, category, usedAt, Identity.PANEL, "");
        }

        /** True when the name on the form belongs to the link and cannot be changed. */
        public boolean nameLocked() {
            return identity == Identity.INGAME;
        }

        /** True when the link carries an in-game identity (locked or editable for an operator). */
        public boolean ingame() {
            return identity != Identity.PANEL;
        }
    }
}
