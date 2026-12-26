package dash.cmd;

import java.util.List;

/** Paging of a list into chat-sized pages. Pure arithmetic: page numbers are 1-based and always clamped into range. */
public final class Pager<T> {
    private final List<T> items;
    private final int pageSize;
    private final int page;

    public Pager(List<T> items, int pageSize, int requestedPage) {
        this.items = items == null ? List.of() : items;
        this.pageSize = Math.max(1, pageSize);
        int pages = Math.max(1, (this.items.size() + this.pageSize - 1) / this.pageSize);
        this.page = Math.max(1, Math.min(pages, requestedPage));
    }

    public int page() {
        return page;
    }

    public int pages() {
        return Math.max(1, (items.size() + pageSize - 1) / pageSize);
    }

    public int total() {
        return items.size();
    }

    public boolean hasPrev() {
        return page > 1;
    }

    public boolean hasNext() {
        return page < pages();
    }

    /** The items of the current page. */
    public List<T> slice() {
        int from = Math.min(items.size(), (page - 1) * pageSize);
        int to = Math.min(items.size(), from + pageSize);
        return items.subList(from, to);
    }

    /** Parses a page argument ("2"); anything that is not a positive number means page 1. */
    public static int parsePage(String raw) {
        if (raw == null) {
            return 1;
        }
        try {
            return Math.max(1, Integer.parseInt(raw.trim()));
        } catch (NumberFormatException ex) {
            return 1;
        }
    }
}
