package dash.cmd;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The lines a command wants to show; the platform sends them in order. */
public final class Out {
    private final List<Line> lines = new ArrayList<>();

    public Out add(Line line) {
        if (line != null) {
            lines.add(line);
        }
        return this;
    }

    public Out addAll(List<Line> more) {
        if (more != null) {
            lines.addAll(more);
        }
        return this;
    }

    public Out blank() {
        lines.add(Line.empty());
        return this;
    }

    public boolean isEmpty() {
        return lines.isEmpty();
    }

    public List<Line> lines() {
        return Collections.unmodifiableList(lines);
    }
}
