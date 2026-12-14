package dash.chatmod;

import dash.gdpr.GdprProvider;
import dash.gdpr.Subject;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The data-protection provider of the chat moderation log: offending messages with the rule and the address code, active mutes
 * and the mute history of one player. Everything is deleted on erasure. Platform free.
 */
final class ChatGdprProvider implements GdprProvider {
    private final ChatStore store;
    private final Supplier<Long> retentionDays;
    private final java.util.function.Consumer<java.util.UUID> forgetState;

    ChatGdprProvider(ChatStore store, Supplier<Long> retentionDays, java.util.function.Consumer<java.util.UUID> forgetState) {
        this.store = store;
        this.retentionDays = retentionDays;
        this.forgetState = forgetState;
    }

    @Override
    public String id() {
        return "chat-moderation";
    }

    @Override
    public String title() {
        return "Chat moderation log";
    }

    @Override
    public String description() {
        return "Messages that the chat filter blocked or flagged (with the rule), mutes and the mute history.";
    }

    @Override
    public int order() {
        return 25;
    }

    @Override
    public List<RetentionInfo> retention() {
        return List.of(new RetentionInfo("Chat moderation log", "Offending messages are removed after this many days, and the oldest entries when the size cap is reached.",
                ChatConfig.PREFIX + "log-days", 1, 365, retentionDays.get(), "days"));
    }

    @Override
    public Map<String, Long> count(Subject subject) {
        Map<String, Long> out = new LinkedHashMap<>();
        long[] n = subject.hasUuid() ? store.countPlayer(subject.uuid()) : new long[3];
        out.put("messages", n[0]);
        out.put("mutes", n[1]);
        out.put("mute_history", n[2]);
        return out;
    }

    @Override
    public List<Map<String, Object>> export(Subject subject, Context ctx) {
        return subject.hasUuid() ? store.exportPlayer(subject.uuid(), ctx.maskIps()) : List.of();
    }

    @Override
    public List<Step> plan(Subject subject, Context ctx) {
        long[] n = subject.hasUuid() ? store.countPlayer(subject.uuid()) : new long[3];
        return List.of(new Step("messages", Mode.DELETE, n[0], ""), new Step("mutes", Mode.DELETE, n[1], ""), new Step("mute_history", Mode.DELETE, n[2], ""));
    }

    @Override
    public List<Step> erase(Subject subject, Context ctx) {
        long[] n = subject.hasUuid() ? store.erasePlayer(subject.uuid()) : new long[3];
        if (subject.hasUuid()) {
            forgetState.accept(java.util.UUID.fromString(subject.uuid()));
        }
        return List.of(new Step("messages", Mode.DELETE, n[0], ""), new Step("mutes", Mode.DELETE, n[1], ""), new Step("mute_history", Mode.DELETE, n[2], ""));
    }
}
