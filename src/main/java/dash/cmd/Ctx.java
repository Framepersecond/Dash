package dash.cmd;

import dash.community.Cooldowns;
import dash.community.KeyedLimiter;

import java.util.function.LongSupplier;

/** Everything one command run needs: who runs it, what they may do, the server, the language and the layout helpers. */
public final class Ctx {
    private static final KeyedLimiter READS = new KeyedLimiter(90, 60_000L, 5_000, System::currentTimeMillis);
    private static final KeyedLimiter CHANGES = new KeyedLimiter(20, 60_000L, 5_000, System::currentTimeMillis);

    public final Actor actor;
    public final Access access;
    public final CmdPlatform platform;
    public final Tr tr;
    public final Ui ui;
    private final LongSupplier clock;

    public Ctx(Actor actor, Access access, CmdPlatform platform, LongSupplier clock) {
        this.actor = actor;
        this.access = access;
        this.platform = platform;
        this.tr = actor.console() ? Tr.EN : Tr.of(actor.locale());
        this.ui = new Ui(tr);
        this.clock = clock;
    }

    public long now() {
        return clock.getAsLong();
    }

    /** The address of the web panel for this sender, or an empty string. */
    public String panelUrl() {
        return platform.panelUrl(actor.isPlayer() ? actor.name() : "");
    }

    public String t(String english, Object... args) {
        return tr.t(english, args);
    }

    /** "just now", "5m ago"... in the language of the sender. */
    public String ago(long thenMillis) {
        return Fmt.ago(thenMillis, now(), tr);
    }

    /** True while the sender is within the limit for looking things up (the console is never limited). */
    public boolean allowRead() {
        return actor.console() || READS.allow("r|" + key());
    }

    /**
     * True while the sender is within the limit for changes (approve, reply, kick, backup...). The limit is the "In game staff
     * actions" entry of the Cooldowns and limits tab, so it is adjustable like the limits of the web forms.
     */
    public boolean allowChange() {
        if (actor.console()) {
            return true;
        }
        return Cooldowns.tune(CHANGES, Cooldowns.INGAME_STAFF).allow("c|" + key());
    }

    private String key() {
        return actor.uuid().isEmpty() ? actor.name() : actor.uuid();
    }
}
