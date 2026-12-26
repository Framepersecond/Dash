package dash.cmd;

import java.util.Arrays;

/** The words after the sub command. Missing words read as empty text, never as an exception. */
public final class Args {
    private final String[] words;

    public Args(String[] words) {
        this.words = words == null ? new String[0] : words;
    }

    public static Args of(String... words) {
        return new Args(words);
    }

    public int size() {
        return words.length;
    }

    public String at(int index) {
        return index >= 0 && index < words.length ? words[index] : "";
    }

    public boolean has(int index) {
        return index >= 0 && index < words.length && !words[index].isEmpty();
    }

    /** The words from {@code index} on, joined by single spaces. */
    public String from(int index) {
        if (index >= words.length) {
            return "";
        }
        return String.join(" ", Arrays.copyOfRange(words, Math.max(0, index), words.length)).trim();
    }

    public int intAt(int index, int fallback) {
        try {
            return Integer.parseInt(at(index).trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    /** The word currently being typed (tab completion): the last one, possibly empty. */
    public String last() {
        return words.length == 0 ? "" : words[words.length - 1];
    }

    /** The arguments without the first {@code n} words. */
    public Args drop(int n) {
        return new Args(n >= words.length ? new String[0] : Arrays.copyOfRange(words, n, words.length));
    }

    public String[] toArray() {
        return words.clone();
    }
}
