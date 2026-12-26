package dash.neolink;

import dash.security.SsoSignature;

/**
 * The explicit link between the main admin's own account and one NeoDash user: whoever signs in through NeoDash as
 * {@code neoUser} is signed in as {@code owner}. There is at most one, and it names the main admin it was made by, so it
 * is worth nothing for anybody who becomes main admin later. Platform free.
 *
 * @param neoUser the NeoDash user name as this panel knew it (for example {@code nd_alex})
 * @param owner   the main admin who made the link
 * @param since   when, in epoch milliseconds
 */
public record OwnerLink(String neoUser, String owner, long since) {
    /** Section of {@code web-users.yml} that holds the link. */
    public static final String KEY = "main-admin-neodash-link";

    public OwnerLink {
        neoUser = neoUser == null ? "" : neoUser.trim();
        owner = owner == null ? "" : owner.trim();
    }

    /**
     * True while the link counts: the panel has an owner, that owner is still the one who made the link and their own
     * account exists. Everything else (transfer, reset, a hand-edited file) makes it void.
     */
    public boolean validFor(String mainAdmin, boolean ownAccountExists, boolean panelClaimed) {
        return panelClaimed && ownAccountExists && !neoUser.isEmpty() && !owner.isEmpty() && owner.equals(mainAdmin)
                && !sameUser(neoUser, owner);
    }

    /** Whether a verified NeoDash sign-on for {@code ssoUser} belongs to this link. */
    public boolean covers(String ssoUser) {
        return !neoUser.isEmpty() && sameUser(neoUser, ssoUser);
    }

    /** NeoDash signs the lower-case name, so names that differ only in case are one person. */
    public static boolean sameUser(String a, String b) {
        return SsoSignature.canonicalName(a).equals(SsoSignature.canonicalName(b));
    }

    /** The name people know: accounts from NeoDash are stored with the prefix {@code nd_}. */
    public static String displayName(String neoUser) {
        String name = neoUser == null ? "" : neoUser.trim();
        return name.startsWith("nd_") && name.length() > 3 ? name.substring(3) : name;
    }
}
