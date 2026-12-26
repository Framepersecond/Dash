package dash.cmd;

import java.util.List;

/** One sub command of {@code /dash}: a small class with its own permissions, output and tab completion. */
public interface Sub {

    /** The word after {@code /dash}. */
    String name();

    default List<String> aliases() {
        return List.of();
    }

    /** Whether the sender may use this at all; decides the hub, the help and the completion. */
    boolean visible(Ctx c);

    /** One line of what it does (translated). */
    String describe(Ctx c);

    /** The usage line shown for a wrong call, for example {@code tickets [mine|view <n>|reply <n> <text>|close <n>]}. */
    String usage();

    /** Runs the command; {@code args} are the words after the sub command name. */
    void run(Ctx c, Args args, Out out);

    /** The button of this command in the SERVER row of the hub, or null when the command has none (it has a row of its own). */
    default Line hubButton(Ctx c) {
        return null;
    }

    /** Completions for the last word of {@code args} (the word being typed, possibly empty); only values the sender may use. */
    default List<String> complete(Ctx c, Args args) {
        return List.of();
    }
}
