package dash.gdpr;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Panel accounts that are linked to the person's Minecraft account. Export only (no password hash, salt, token or secret ever
 * leaves the store); erasure keeps them on purpose, because deleting a panel account also removes its sessions, second factor
 * and permissions and is a decision for the Users page, not a side effect of an erasure. Platform free.
 */
public final class PanelAccountsProvider implements GdprProvider {
    /** A panel account as far as the tool may see it. */
    public record Account(String username, String role, String linkedPlayer, String linkedUuid, boolean bridgeUser) {
    }

    private final Supplier<List<Account>> accounts;

    public PanelAccountsProvider(Supplier<List<Account>> accounts) {
        this.accounts = accounts;
    }

    @Override
    public String id() {
        return "panel-account";
    }

    @Override
    public String title() {
        return "Linked panel account";
    }

    @Override
    public String description() {
        return "The panel login that is linked to this player, if there is one (user name and role only, never passwords or secrets).";
    }

    @Override
    public int order() {
        return 60;
    }

    @Override
    public List<RetentionInfo> retention() {
        return List.of(RetentionInfo.fixed("Panel accounts", "Kept until an administrator deletes the account on the Users page."));
    }

    private List<Account> mine(Subject s) {
        List<Account> out = new ArrayList<>();
        for (Account a : accounts.get()) {
            boolean byName = s.hasName() && a.linkedPlayer() != null && a.linkedPlayer().equalsIgnoreCase(s.name());
            boolean byUuid = s.hasUuid() && Subject.canonicalUuid(a.linkedUuid()).equals(s.uuid());
            if (byName || byUuid) {
                out.add(a);
            }
        }
        return out;
    }

    @Override
    public Map<String, Long> count(Subject subject) {
        Map<String, Long> out = new LinkedHashMap<>();
        out.put("panel_accounts", (long) mine(subject).size());
        return out;
    }

    @Override
    public List<Map<String, Object>> export(Subject subject, Context ctx) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Account a : mine(subject)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("table", "panel_accounts");
            m.put("username", a.username());
            m.put("role", a.role());
            m.put("linkedPlayer", a.linkedPlayer());
            m.put("linkedUuid", a.linkedUuid());
            m.put("viaBridge", a.bridgeUser());
            rows.add(m);
        }
        return rows;
    }

    @Override
    public List<Step> plan(Subject subject, Context ctx) {
        long n = mine(subject).size();
        return List.of(new Step("panel_accounts", Mode.KEEP, n, n == 0 ? "" : "Kept: delete the account on the Users page if the person also had a panel login (that also ends its sessions and second factor)."));
    }

    @Override
    public List<Step> erase(Subject subject, Context ctx) {
        return plan(subject, ctx);
    }
}
