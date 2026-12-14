package dash.api;

import java.util.List;
import java.util.Set;

/**
 * A stored API key or API token.
 *
 * <p>Only the <em>hash</em> of the secret is kept. The plaintext is returned once, at creation, and is
 * unrecoverable afterwards -- so a leaked copy of the key file does not hand an attacker working credentials.
 *
 * <p>Legacy read-only keys ({@code dash_ak_}) have no owner. Tokens ({@code dash_pat_}) always have one, and their
 * effective rights are the scopes intersected with the owner's current permissions.
 *
 * @param id             public identifier, also the management handle; not secret
 * @param secretHashHex  SHA-256 of the secret (legacy: of the secret half), lowercase hex
 * @param label          the token name, for the audit trail
 * @param scopes         what this key may do
 * @param createdAtEpochMillis when the key was issued
 * @param expiresAtEpochMillis when it stops working; {@code 0} means never
 * @param revoked        whether it was withdrawn
 * @param lastUsedAtEpochMillis last successful authentication; {@code 0} if unused
 * @param owner          panel user the token acts for; empty for legacy keys
 * @param displayPrefix  first characters of the token, safe to show so a token can be recognised in a list
 * @param allowedSources optional source address allow-list (IPs or CIDR blocks); empty means any address
 * @param rateLimitPerMinute per-token rate limit; {@code 0} means the server default
 * @param lastUsedIp     address of the last successful authentication; empty if unused
 * @param revokedAtEpochMillis when it was revoked; {@code 0} if it is not
 */
public record ApiKey(
        String id,
        String secretHashHex,
        String label,
        Set<ApiScope> scopes,
        long createdAtEpochMillis,
        long expiresAtEpochMillis,
        boolean revoked,
        long lastUsedAtEpochMillis,
        String owner,
        String displayPrefix,
        List<String> allowedSources,
        int rateLimitPerMinute,
        String lastUsedIp,
        long revokedAtEpochMillis) {

    public ApiKey {
        scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
        owner = owner == null ? "" : owner;
        displayPrefix = displayPrefix == null ? "" : displayPrefix;
        allowedSources = allowedSources == null ? List.of() : List.copyOf(allowedSources);
        rateLimitPerMinute = Math.max(0, rateLimitPerMinute);
        lastUsedIp = lastUsedIp == null ? "" : lastUsedIp;
    }

    /** A legacy read-only key (no owner, no extra settings). */
    public ApiKey(String id, String secretHashHex, String label, Set<ApiScope> scopes, long createdAtEpochMillis,
            long expiresAtEpochMillis, boolean revoked, long lastUsedAtEpochMillis) {
        this(id, secretHashHex, label, scopes, createdAtEpochMillis, expiresAtEpochMillis, revoked,
                lastUsedAtEpochMillis, "", "", List.of(), 0, "", 0L);
    }

    /** True for a {@code dash_pat_} token: it has an owner whose rights apply. */
    public boolean isToken() {
        return !owner.isEmpty();
    }

    /** @return true when this key is past its expiry. {@code 0} never expires. */
    public boolean isExpired(long nowEpochMillis) {
        return expiresAtEpochMillis > 0 && nowEpochMillis >= expiresAtEpochMillis;
    }

    /** @return true when the key may currently authenticate at all. */
    public boolean isUsable(long nowEpochMillis) {
        return !revoked && !isExpired(nowEpochMillis);
    }

    /** True when the key carries the scope itself or a token scope that covers it. */
    public boolean hasScope(ApiScope scope) {
        if (scopes.contains(scope)) {
            return true;
        }
        if (!isToken()) {
            return false;
        }
        for (ApiScope granting : scope.grantedBy()) {
            if (scopes.contains(granting)) {
                return true;
            }
        }
        return false;
    }

    public ApiKey withLastUsed(long nowEpochMillis, String ip) {
        return new ApiKey(id, secretHashHex, label, scopes, createdAtEpochMillis, expiresAtEpochMillis, revoked,
                nowEpochMillis, owner, displayPrefix, allowedSources, rateLimitPerMinute,
                ip == null || ip.isBlank() ? lastUsedIp : ip, revokedAtEpochMillis);
    }

    public ApiKey withLastUsed(long nowEpochMillis) {
        return withLastUsed(nowEpochMillis, null);
    }

    public ApiKey revokedCopy() {
        return revokedCopy(System.currentTimeMillis());
    }

    public ApiKey revokedCopy(long nowEpochMillis) {
        return new ApiKey(id, secretHashHex, label, scopes, createdAtEpochMillis, expiresAtEpochMillis, true,
                lastUsedAtEpochMillis, owner, displayPrefix, allowedSources, rateLimitPerMinute, lastUsedIp,
                nowEpochMillis);
    }

    /** The same token with a new secret (rotation): same id, name, scopes and owner; usable again. */
    public ApiKey rotatedCopy(String newHashHex, String newPrefix, long newExpiresAt, long nowEpochMillis) {
        return new ApiKey(id, newHashHex, label, scopes, nowEpochMillis, newExpiresAt, false, 0L, owner, newPrefix,
                allowedSources, rateLimitPerMinute, "", 0L);
    }
}
