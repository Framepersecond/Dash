package dash.gdpr;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;

/**
 * What an erasure does (preview) or did (receipt): per store the steps with row counts. Two plans are equal in effect when
 * their {@link #digest()} is equal; the erasure refuses to run when the digest of the preview the administrator confirmed is not
 * the digest of the plan computed again just before running. Platform free.
 */
public record ErasePlan(List<ProviderPlan> providers) {

    public record ProviderPlan(String id, String title, List<GdprProvider.Step> steps, String error) {
        public ProviderPlan {
            steps = List.copyOf(steps);
            error = error == null ? "" : error;
        }
    }

    public long deleted() {
        return total(GdprProvider.Mode.DELETE);
    }

    public long anonymised() {
        return total(GdprProvider.Mode.ANONYMISE);
    }

    public long kept() {
        return total(GdprProvider.Mode.KEEP);
    }

    private long total(GdprProvider.Mode mode) {
        long sum = 0;
        for (ProviderPlan p : providers) {
            for (GdprProvider.Step s : p.steps()) {
                if (s.mode() == mode && s.rows() > 0) {
                    sum += s.rows();
                }
            }
        }
        return sum;
    }

    /** Number of stores in which rows are deleted or anonymised. */
    public int stores() {
        int n = 0;
        for (ProviderPlan p : providers) {
            for (GdprProvider.Step s : p.steps()) {
                if (s.mode() != GdprProvider.Mode.KEEP && s.rows() > 0) {
                    n++;
                    break;
                }
            }
        }
        return n;
    }

    public boolean hasErrors() {
        return providers.stream().anyMatch(p -> !p.error().isEmpty());
    }

    /** The same counts for the page, worded so that every language can translate them as one text. */
    public String counts(boolean done) {
        return (done ? "Rows deleted: " : "Rows to delete: ") + deleted() + (done ? ". Rows anonymised: " : ". Rows to anonymise: ") + anonymised()
                + ". Stores: " + stores() + "." + (kept() > 0 ? " Rows kept on purpose (reasons below): " + kept() + "." : "");
    }

    public String sentence() {
        return "This will delete " + deleted() + " row" + (deleted() == 1 ? "" : "s") + " and anonymise " + anonymised() + " row"
                + (anonymised() == 1 ? "" : "s") + " in " + stores() + " store" + (stores() == 1 ? "" : "s")
                + (kept() > 0 ? "; " + kept() + " row" + (kept() == 1 ? " is" : "s are") + " kept on purpose (reasons below)" : "") + ".";
    }

    /** Hash over store, table, mode and row count of every step (notes and titles do not matter). */
    public String digest() {
        StringBuilder text = new StringBuilder();
        for (ProviderPlan p : providers) {
            for (GdprProvider.Step s : p.steps()) {
                text.append(p.id()).append('|').append(s.table()).append('|').append(s.mode()).append('|').append(s.rows()).append('\n');
            }
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 16; i++) {
                hex.append(String.format(Locale.ROOT, "%02x", hash[i]));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
