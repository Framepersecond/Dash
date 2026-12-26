package dash.guide;

import java.util.List;

/** The data of the setup guide: goals, their steps, what players will see and what to check when it does not work. Platform free. */
public final class GuideModel {
    private GuideModel() {
    }

    /** What the automatic check of a step found. */
    public enum State {
        /** The step is really done. */
        DONE,
        /** Not done yet. */
        OPEN,
        /** Nothing to check: the step is reading or something Dash cannot see (a Discord channel, a proxy on another machine). */
        INFO
    }

    /** The automatic check of one step. */
    @FunctionalInterface
    public interface Check {
        State run(GuideContext context);
    }

    /**
     * One step of a goal. {@code href} is the page and field to open ({@code /path?hl=field}, the guide script opens the right tab
     * and highlights the field); empty when the step happens outside the panel. {@code permission} is the right the page needs
     * (null: any signed-in user), {@code mainAdmin} marks steps only the main admin can finish.
     */
    public record Step(String id, String title, String detail, String href, String linkLabel, String permission, boolean mainAdmin,
            boolean optional, Check check) {
    }

    /** What the player sees: a label and the path of the public page (resolved to the public address when the page is on). */
    public record Preview(String label, String key, String defaultPath) {
    }

    /** One usual cause of "it does not work" and how to check it. */
    public record Cause(String title, String check) {
    }

    /** One goal in the words of a beginner. {@code helpPaths} are the pages that get the "How does this work?" button. */
    public record Goal(String id, String icon, int shape, String group, boolean recommended, String title, String lead, String why,
            List<Step> steps, List<Preview> previews, List<Cause> causes, List<String> helpPaths, String docsPage) {
    }

    /** A goal together with what was found for one viewer. */
    public record Rated(Goal goal, List<Rating> steps, int done, int required) {
        public boolean finished() {
            return required > 0 && done >= required;
        }

        public int percent() {
            return required == 0 ? 100 : Math.round(100f * done / required);
        }
    }

    /** One step with its state and whether this viewer may do it. */
    public record Rating(Step step, State state, boolean allowed, String who) {
    }
}
