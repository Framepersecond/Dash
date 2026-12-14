package dash.api;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Who may create which token. Pure rules, no platform types, so the panel page, the tests and the other
 * platforms apply exactly the same ones.
 *
 * <ul>
 *   <li>A name is 1-64 letters, digits, spaces and {@code . _ - @ : + ( )}, unique among the owner's usable tokens.</li>
 *   <li>Scopes come from the selectable token scopes; {@code admin:tokens} only for the main admin.</li>
 *   <li>The creator must hold every permission the chosen scopes imply (a token can never be a way to get
 *       rights the creator lacks). Write and admin scopes additionally need the main admin or the
 *       {@code dash.web.api.tokens.write} right.</li>
 *   <li>Expiry: default 90 days, 1 to 365; "never" only for the main admin.</li>
 *   <li>Optional source address list ({@link ApiIpRules}) and per-token rate limit (1 to 3000 per minute).</li>
 * </ul>
 */
public final class ApiTokenPolicy {

    public static final String PERMISSION_READ = "dash.web.api.tokens.read";
    public static final String PERMISSION_WRITE = "dash.web.api.tokens.write";
    public static final int MAX_NAME_LENGTH = 64;
    public static final int MAX_RATE_LIMIT = 3000;

    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N} ._@:+()\\-]{0,63}");

    private ApiTokenPolicy() {
    }

    /** The rights of the creator, supplied by the platform (panel roles, wildcards, temporary grants). */
    public interface Rights {
        boolean isMainAdmin(String user);

        boolean has(String user, String permission);
    }

    /** Either a request the store can issue, or the sentence to show the creator. */
    public record Decision(ApiKeyStore.TokenRequest request, String problem) {
        public boolean ok() {
            return problem == null;
        }

        static Decision refuse(String problem) {
            return new Decision(null, problem);
        }
    }

    /** Panel permissions implied by the scopes (union, sorted). */
    public static List<String> impliedPermissions(Set<ApiScope> scopes) {
        Set<String> all = new LinkedHashSet<>();
        for (ApiScope scope : scopes) {
            all.addAll(scope.permissions());
        }
        List<String> sorted = new ArrayList<>(all);
        java.util.Collections.sort(sorted);
        return sorted;
    }

    /** True when the user may create any token at all (they see the creation form). */
    public static boolean maySeeSection(String user, Rights rights) {
        return rights.isMainAdmin(user) || rights.has(user, PERMISSION_READ) || rights.has(user, PERMISSION_WRITE);
    }

    /** True when the user may create tokens with write or admin scopes. */
    public static boolean mayCreateDangerous(String user, Rights rights) {
        return rights.isMainAdmin(user) || rights.has(user, PERMISSION_WRITE);
    }

    /** True when the user may use the scope in a new token: the creation rules for a single scope. */
    public static boolean mayPick(String user, ApiScope scope, Rights rights) {
        if (scope.mainAdminOnly() && !rights.isMainAdmin(user)) {
            return false;
        }
        if (scope.dangerous() && !mayCreateDangerous(user, rights)) {
            return false;
        }
        if (rights.isMainAdmin(user)) {
            return true;
        }
        for (String permission : scope.permissions()) {
            if (!rights.has(user, permission)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Validates a creation request coming from the panel form.
     *
     * @param scopeIds raw scope ids from the form
     * @param ttlRaw   days, blank for the default, {@code never} or {@code 0} for no expiry
     */
    public static Decision validate(String creator, String name, List<String> scopeIds, String ttlRaw,
            String sourcesRaw, String rateRaw, Rights rights, ApiKeyStore store) {
        if (creator == null || creator.isBlank()) {
            return Decision.refuse("Sign in to create a token.");
        }
        if (!maySeeSection(creator, rights)) {
            return Decision.refuse("You do not have permission to create API tokens.");
        }
        String cleanName = name == null ? "" : name.trim();
        if (!NAME.matcher(cleanName).matches()) {
            return Decision.refuse("Give the token a name of 1 to " + MAX_NAME_LENGTH
                    + " letters, digits, spaces or . _ - @ : + ( ).");
        }
        for (ApiKey existing : store.listFor(creator)) {
            if (existing.isUsable(System.currentTimeMillis()) && existing.label().equalsIgnoreCase(cleanName)) {
                return Decision.refuse("You already have an active token with this name.");
            }
        }

        Set<ApiScope> scopes = new LinkedHashSet<>();
        for (String raw : scopeIds == null ? List.<String>of() : scopeIds) {
            ApiScope scope = ApiScope.fromId(raw);
            if (scope == null || scope.legacy() || !scope.selectable()) {
                return Decision.refuse("Unknown scope.");
            }
            scopes.add(scope);
        }
        if (scopes.isEmpty()) {
            return Decision.refuse("Choose at least one scope.");
        }
        boolean main = rights.isMainAdmin(creator);
        for (ApiScope scope : scopes) {
            if (scope.mainAdminOnly() && !main) {
                return Decision.refuse("Only the main admin can create a token with the scope " + scope.id() + ".");
            }
            if (scope.dangerous() && !mayCreateDangerous(creator, rights)) {
                return Decision.refuse("Tokens with write or admin scopes need the right " + PERMISSION_WRITE
                        + " or the main admin.");
            }
        }
        if (!main) {
            for (String permission : impliedPermissions(scopes)) {
                if (!rights.has(creator, permission)) {
                    return Decision.refuse("You cannot give a token a right you do not have yourself ("
                            + permission + ").");
                }
            }
        }

        Integer ttl = parseTtl(ttlRaw);
        if (ttl == null) {
            return Decision.refuse("The expiry must be between 1 and " + ApiKeyStore.MAX_TTL_DAYS
                    + " days" + (main ? " or never." : "."));
        }
        if (ttl == 0 && !main) {
            return Decision.refuse("Only the main admin can create a token that never expires.");
        }

        ApiIpRules.Parsed sources = ApiIpRules.parse(sourcesRaw);
        if (!sources.ok()) {
            return Decision.refuse(sources.problem());
        }

        int rate = 0;
        if (rateRaw != null && !rateRaw.isBlank()) {
            try {
                rate = Integer.parseInt(rateRaw.trim());
            } catch (NumberFormatException ex) {
                return Decision.refuse("The rate limit must be a number of requests per minute.");
            }
            if (rate < 1 || rate > MAX_RATE_LIMIT) {
                return Decision.refuse("The rate limit must be between 1 and " + MAX_RATE_LIMIT + " requests per minute.");
            }
        }

        return new Decision(new ApiKeyStore.TokenRequest(creator, cleanName, scopes, ttl, sources.entries(), rate), null);
    }

    /** Days (0 = never) or null when invalid. */
    static Integer parseTtl(String raw) {
        if (raw == null || raw.isBlank()) {
            return ApiKeyStore.DEFAULT_TTL_DAYS;
        }
        String text = raw.trim().toLowerCase(Locale.ROOT);
        if ("never".equals(text) || "0".equals(text)) {
            return 0;
        }
        try {
            int days = Integer.parseInt(text);
            return days >= 1 && days <= ApiKeyStore.MAX_TTL_DAYS ? days : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
