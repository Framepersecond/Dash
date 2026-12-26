package dash.web;

/**
 * Wording for shared files that serve both Paper (plugins) and the mod loaders (mods): the same source in Dash, ForgeDash
 * and FabricDash picks the sentence by {@link HtmlTemplate#PLUGIN_WORD}, which each project sets for itself.
 */
public final class Words {
    /** True in ForgeDash and FabricDash. */
    public static final boolean MODS = "Mod".equals(HtmlTemplate.PLUGIN_WORD);

    private Words() {
    }

    public static String pick(String paper, String mods) {
        return MODS ? mods : paper;
    }
}
