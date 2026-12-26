package dash.adm;

import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;

import java.util.List;

/**
 * Carries the shared styles, scripts and texts of the security pages (see {@link SecAssets}). It has no page of its own: the
 * pages stay in their own modules and core classes, this module only serves the two files they link and lists the new
 * English texts for the translation run. Platform free, identical in Dash, ForgeDash and FabricDash.
 */
public final class SecModule implements FeatureModule {
    public static final String ID = "adm-sec";
    /** Every signed-in account holds this right; the files carry no data. */
    public static final String PERMISSION = "dash.web.account.security";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Security pages";
    }

    @Override
    public List<ApiEndpoint> apiEndpoints() {
        return List.of(ApiEndpoint.get("asset", PERMISSION, this::asset));
    }

    @Override
    public List<String> translations() {
        return SecTexts.all();
    }

    /** The page's own script and style, from the jar: {@code asset?f=<name>&v=<hash>} (the hash only busts caches). */
    private FeatureResponse asset(FeatureRequest r) {
        SecAssets.Asset a = SecAssets.get(r.param("f", ""));
        if (a == null) {
            return FeatureResponse.error(404, "Unknown file.");
        }
        return FeatureResponse.binary(a.bytes(), a.contentType()).withHeader("cache-control", "private, max-age=31536000, immutable");
    }
}
