package dash;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;

/** The parts of {@link Compat} that replace Paper on Spigot and need no running server. */
public final class CompatTest {
    private static final long SECOND = 1_000_000_000L;

    private CompatTest() {
    }

    public static void main(String[] args) {
        check(StartupBanner.shorten("5.1.0").equals("5.1") && StartupBanner.shorten("5.1.2").equals("5.1.2") && StartupBanner.shorten("dev").isEmpty(), "banner version");
        check(StartupBanner.lines("5.1.0").size() == 7 && StartupBanner.lines("5.1.0").get(1).equals("  55555       1    "), "banner digits: " + StartupBanner.lines("5.1.0"));
        long[] ring = new long[901];
        check(Compat.measured(ring, 0, 5 * SECOND, 60) == 20.0, "no stamps yet means 20 TPS");
        int count = fill(ring, 2_000, SECOND);
        long now = ring[(count - 1) % ring.length] + SECOND / 2;
        near(Compat.measured(ring, count, now, 60), 20.0, "a healthy server");
        near(Compat.measured(ring, count, now, 900), 20.0, "a healthy server over 15 minutes, ring wrapped");
        count = fill(ring, 2_000, 2 * SECOND);
        now = ring[(count - 1) % ring.length] + SECOND;
        near(Compat.measured(ring, count, now, 60), 10.0, "20 ticks in two seconds");
        count = fill(ring, 100, SECOND);
        now = ring[count - 1] + 31 * SECOND;
        check(Compat.measured(ring, count, now, 60) < 14, "a server that hangs for 30 seconds loses TPS while it hangs");

        check("play.example.org".equals(Compat.parseHost("play.example.org:25570").getHostString()), "host");
        check(Compat.parseHost("play.example.org:25570").getPort() == 25570, "port");
        check(Compat.parseHost("") == null && Compat.parseHost(null) == null && Compat.parseHost("a:b") == null, "malformed hosts");

        Component colored = Component.text("Hi", TextColor.color(0x12ab34));
        check(colored.equals(Compat.fromLegacy(Compat.legacy(colored)).compact()), "a hex color survives the legacy text: " + Compat.legacy(colored));
        String json = Compat.json(Component.text("a\"b\\\n").append(colored.clickEvent(net.kyori.adventure.text.event.ClickEvent.openUrl("https://example.org/?a=\"}"))));
        com.google.gson.JsonObject read = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
        check("a\"b\\\n".equals(read.get("text").getAsString()), "quotes, backslashes and line breaks are escaped: " + json);
        check("https://example.org/?a=\"}".equals(read.getAsJsonArray("extra").get(0).getAsJsonObject().getAsJsonObject("click_event").get("url").getAsString()), "a click cannot break out of its text");
        System.out.println("CompatTest: all checks passed");
    }

    private static int fill(long[] ring, int count, long step) {
        for (int i = 0; i < count; i++) {
            ring[i % ring.length] = (i + 1) * step;
        }
        return count;
    }

    private static void near(double got, double want, String what) {
        check(Math.abs(got - want) < 0.5, what + ": " + got);
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("CompatTest: " + what);
        }
    }
}
