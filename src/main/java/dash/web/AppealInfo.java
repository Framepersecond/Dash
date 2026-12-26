package dash.web;

/**
 * What the ticket of a ban appeal shows about the appeal and the ban behind it, so staff can decide without leaving the ticket.
 * Filled by the ban appeals module; platform free. {@code state} is "open", "unbanned", "rejected" or "closed"; {@code stillBanned}
 * is the situation right now (the name can have been unbanned somewhere else after the appeal was sent).
 */
public record AppealInfo(String id, String name, String state, String whyBanned, String whyUnban, String evidence, String banReason,
        String banSource, long bannedAt, long expiresAt, boolean byAddress, boolean stillBanned, String decidedBy, String decisionNote) {
    public boolean open() {
        return "open".equals(state);
    }
}
