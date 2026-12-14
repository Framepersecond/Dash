package dash.web;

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

public final class PublicReportLinks {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long MAX_TTL_MILLIS = 7L * 24L * 60L * 60L * 1000L;
    /** One creator (a player running /dash report, or a staff member) may hold only a few open links at once. */
    private static final int MAX_OPEN_PER_CREATOR = 3;
    private static final int MAX_OPEN_LINKS = 500;

    private PublicReportLinks() {
    }

    public static synchronized CreatedLink create(Path dataDir, String createdBy, int lifetimeMinutes,
            String target, String category) {
        int minutes = Math.max(5, Math.min(10_080, lifetimeMinutes));
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        long expiresAt = Instant.now().toEpochMilli() + Math.min(MAX_TTL_MILLIS, minutes * 60_000L);
        Link link = new Link(hash(token), expiresAt, clean(createdBy, 64), clean(target, 64),
                StaffPage.safeCategory(category), 0L);
        List<Link> links = load(dataDir);
        links.removeIf(existing -> existing.usedAt() > 0 || existing.expiresAt() < Instant.now().toEpochMilli());
        // A link flood must neither invalidate other people's open links nor push real ones out of the file:
        // refuse the new link instead of dropping old ones.
        String creator = clean(createdBy, 64);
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

    public static synchronized String submit(Path dataDir, String token, String title, String body,
            String category, String target, String reporter, String contact, String honeypot) {
        if (honeypot != null && !honeypot.isBlank()) return "This report link is unavailable.";
        Link valid = inspect(dataDir, token);
        if (valid == null) return "This report link is invalid, expired, or has already been used.";
        String safeReporter = clean(reporter, 64).replace("|", "/");
        String safeContact = clean(contact, 160);
        String details = body == null ? "" : body.trim();
        // The browser form says 8-8000 characters; the server enforces it (and leaves room for the added contact line).
        if (details.length() < 8 || details.length() > 7_700) return "Details must be 8-7700 characters.";
        if (!safeContact.isBlank()) details += "\n\nReply contact: " + safeContact;
        // The reporter name is free text from an anonymous visitor: it is stored as a label ("Public: Name") and
        // can never match the author of a real panel account.
        String result = StaffPage.createDetailed(dataDir, title, details, "normal",
                valid.target().isBlank() ? target : valid.target(),
                safeReporter.isBlank() ? "Public report link" : "Public: " + safeReporter,
                category == null || category.isBlank() ? valid.category() : category);
        if (!result.toLowerCase().contains("created")) return result;

        long now = System.currentTimeMillis();
        List<Link> links = load(dataDir);
        List<Link> updated = new ArrayList<>(links.size());
        for (Link link : links) {
            updated.add(constantEquals(valid.tokenHash(), link.tokenHash())
                    ? new Link(link.tokenHash(), link.expiresAt(), link.createdBy(), link.target(), link.category(), now)
                    : link);
        }
        if (!save(dataDir, updated)) return "Report created, but the one-time link could not be closed. Contact staff.";
        return "Report submitted. This one-time link is now closed.";
    }

    public static String render(Path dataDir, String token, String message) {
        return render(dataDir, token, message, "/report");
    }

    /** {@code action} is the path the form posts to (the public site may serve the report page under another path). */
    public static String render(Path dataDir, String token, String message, String action) {
        String formAction = action == null || !action.matches("/[a-z0-9][a-z0-9_-]{0,31}") ? "/report" : action;
        Link link = inspect(dataDir, token);
        boolean available = link != null;
        boolean submitted = message != null && message.startsWith("Report submitted");
        String content;
        if (submitted) {
            content = state("task_alt", "var(--okc)", "var(--onokc)", "Report received", "Thank you",
                    "Your report is now in the private staff inbox. This one-time link has been closed.", "No dashboard account was created or required.");
        } else if (!available) {
            content = state("link_off", "var(--ec)", "var(--oec)", "Secure report", "Link unavailable",
                    "This one-time link is invalid, expired, or has already been used.", "Request a new link from the server team or use /dash report in-game.");
        } else {
            String notice = message == null || message.isBlank() ? "" : AuthUi.notice("error", message, true);
            String target = link.target().isBlank()
                    ? AuthUi.field("Player involved (optional)", "<input name='target_player' maxlength='64' placeholder='Player name' autocomplete='off'>")
                    : "<input type='hidden' name='target_player' value='" + esc(link.target()) + "'><div style=\"display:flex;align-items:center;gap:12px;height:56px;padding:0 16px;border-radius:12px;background:var(--sc2);color:var(--osc2)\"><span class=\"material-symbols-rounded\">person</span><span style=\"font-size:12px;font-weight:600\">Linked player</span><b style=\"margin-left:auto\">" + esc(link.target()) + "</b></div>";
            content = "<div style=\"margin:auto;width:100%;max-width:640px;background:var(--bg);border-radius:48px;padding:40px;display:flex;flex-direction:column;gap:24px;position:relative;overflow:hidden;box-sizing:border-box;animation:m3pop .5s var(--exp)\">"
                    + M3.shapeSvg(2, 280, "var(--pc)", "position:absolute;right:-110px;top:-110px;pointer-events:none")
                    + "<div style=\"position:relative;display:flex;align-items:center;gap:16px\"><div style=\"position:relative;width:64px;height:64px;flex:none\">" + M3.shapeSvg(0, 64, "var(--p)", "position:absolute;inset:0")
                    + "<span class=\"material-symbols-rounded\" style=\"position:absolute;inset:0;display:grid;place-items:center;color:var(--op);font-size:30px;font-variation-settings:'FILL' 1\">flag</span></div>"
                    + "<span style=\"height:32px;padding:0 14px;border-radius:16px;background:var(--okc);color:var(--onokc);display:flex;align-items:center;gap:6px;font-size:13px;font-weight:600\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">lock</span>One-time link</span></div>"
                    + "<div style=\"position:relative\"><h1 style=\"margin:0;font-size:36px;line-height:44px;font-weight:650;font-variation-settings:'wdth' 118;letter-spacing:-.5px\">Submit a report</h1>"
                    + "<p style=\"margin:8px 0 0;font-size:16px;line-height:24px;color:var(--onv)\">Send details directly to the private staff inbox. No account or dashboard access is required.</p></div>"
                    + notice
                    + "<form method='post' action='" + esc(formAction) + "' id='report-form' style=\"position:relative;display:flex;flex-direction:column;gap:20px;margin:0\"><input type='hidden' name='token' value='" + esc(token) + "'>"
                    + "<div style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(min(220px,100%),1fr));gap:20px 12px\">"
                    + AuthUi.field("Your Minecraft name", "<input name='reporter' maxlength='64' autocomplete='nickname' placeholder='Player name'>")
                    + AuthUi.field("Category", "<select name='category'>" + StaffPage.categoryOptions(link.category()) + "</select>") + "</div>"
                    + AuthUi.field("Short title", "<input name='title' required maxlength='160' placeholder='Briefly describe what happened' autocomplete='off'>")
                    + "<div style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(min(220px,100%),1fr));gap:20px 12px\">" + target
                    + AuthUi.field("Reply contact (optional)", "<input name='contact' maxlength='160' placeholder='Discord or email' autocomplete='off'>") + "</div>"
                    + "<div>" + M3.field("Details", "<textarea name='body' required minlength='8' maxlength='7700' rows='7' placeholder='Include the time, place, people involved, and anything staff should verify.'></textarea>", "var(--bg)")
                    + "<div style=\"font-size:12px;color:var(--onv);padding:4px 16px 0\">Minimum 8 characters. Never include passwords, access tokens or private addresses.</div></div>"
                    + "<label aria-hidden='true' style=\"position:absolute;left:-10000px\">Website <input name='website' tabindex='-1' autocomplete='off'></label>"
                    + "<button id='submit-report' type='submit' style=\"height:56px;border:0;border-radius:28px;background:var(--p);color:var(--op);font-size:16px;font-weight:600;display:flex;align-items:center;justify-content:center;gap:10px;cursor:pointer\" style-hover=\"border-radius:18px\" style-active=\"border-radius:12px\"><span class=\"material-symbols-rounded\">send</span><span class='button-label'>Submit report</span></button>"
                    + "</form></div>"
                    + "<script>(function(){var form=document.getElementById('report-form');if(!form)return;form.addEventListener('submit',function(){var b=document.getElementById('submit-report');if(!b)return;b.disabled=true;b.style.opacity='.7';b.querySelector('.button-label').textContent='Submitting…';});})();</script>";
        }
        return HtmlTemplate.authPage("Secure report", content);
    }

    private static String state(String icon, String bg, String fg, String eyebrow, String title, String body, String meta) {
        return "<div style=\"margin:auto;width:100%;max-width:520px;background:var(--bg);border-radius:48px;padding:40px;display:flex;flex-direction:column;align-items:center;text-align:center;gap:16px;position:relative;overflow:hidden;box-sizing:border-box;animation:m3pop .5s var(--exp)\">"
                + "<div style=\"position:relative;width:88px;height:88px\">" + M3.shapeSvg(5, 88, bg, "position:absolute;inset:0;animation:m3spin 20s linear infinite")
                + "<span class=\"material-symbols-rounded\" style=\"position:absolute;inset:0;display:grid;place-items:center;color:" + fg + ";font-size:40px\">" + icon + "</span></div>"
                + "<div style=\"font-size:12px;font-weight:700;letter-spacing:.6px;color:var(--p);text-transform:uppercase\">" + esc(eyebrow) + "</div>"
                + "<h1 style=\"margin:-8px 0 0;font-size:36px;line-height:44px;font-weight:650;font-variation-settings:'wdth' 118\">" + esc(title) + "</h1>"
                + "<p style=\"margin:0;font-size:16px;line-height:24px;color:var(--onv)\">" + esc(body) + "</p>"
                + "<div style=\"font-size:13px;color:var(--onv);padding-top:12px;border-top:1px solid var(--olv);align-self:stretch\">" + esc(meta) + "</div></div>";
    }

    private static List<Link> load(Path dataDir) {
        List<Link> out = new ArrayList<>();
        if (dataDir == null) return out;
        Path file = dataDir.resolve("public-report-links.txt");
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(file)
                    || Files.size(file) > 2L * 1024L * 1024L) return out;
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String[] p = line.split("\\|", -1);
                if (p.length >= 6) out.add(new Link(p[0], Long.parseLong(p[1]), dec(p[2]), dec(p[3]), dec(p[4]), Long.parseLong(p[5])));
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
                            enc(link.target()), enc(link.category()), Long.toString(link.usedAt())))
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

    private static String enc(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(clean(value, 256).getBytes(StandardCharsets.UTF_8));
    }

    private static String dec(String value) {
        return new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
    }

    private static String esc(String value) {
        return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    public record CreatedLink(String token, long expiresAt, String reason) {
        public CreatedLink(String token, long expiresAt) {
            this(token, expiresAt, "");
        }

        public boolean success() { return token != null && !token.isBlank(); }
    }

    public record Link(String tokenHash, long expiresAt, String createdBy, String target, String category, long usedAt) {
    }
}
