package dash.security;

import dash.community.Cooldowns;
import dash.community.CooldownsModule;
import dash.community.JoinHints;
import dash.community.KeyedLimiter;
import dash.community.NameRules;
import dash.community.PublicUi;
import dash.feature.FeatureHost;
import dash.update.UpdateJob;
import dash.update.UpdateJob.State;
import dash.update.UpdateService;
import dash.update.UpdateSettings;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Issue #8 fixes: versioned Discord webhook URLs, multi-line community texts, configurable cooldowns, plugin updates of
 * trusted sources without the test boot (rollback intact), clearing update logs and downloads, the polled page state.
 */
final class W8FixesTest {
    private W8FixesTest() {
    }

    static void run() throws Exception {
        webhookPolicy();
        multiline();
        cooldowns();
        directInstallAndClear();
        System.out.println("W8FixesTest: all checks passed");
    }

    private static void check(boolean ok, String message) {
        if (!ok) {
            throw new IllegalStateException("W8FixesTest: " + message);
        }
    }

    private static void webhookPolicy() {
        check(DiscordWebhookPolicy.isAllowed("https://discord.com/api/webhooks/123/token"), "plain webhook");
        check(DiscordWebhookPolicy.isAllowed("https://discord.com/api/v10/webhooks/123/token"), "versioned webhook");
        check(DiscordWebhookPolicy.isAllowed("https://ptb.discord.com/api/v9/webhooks/1/t?wait=true"), "versioned webhook with query");
        check(!DiscordWebhookPolicy.isAllowed("https://discord.com/api/v10/channels/123/messages"), "other API path");
        check(!DiscordWebhookPolicy.isAllowed("https://discord.com/api/vx/webhooks/1/t"), "bad version");
        check(!DiscordWebhookPolicy.isAllowed("https://discord.com/api/v10/webhooks/"), "no id");
        check(!DiscordWebhookPolicy.isAllowed("http://discord.com/api/v10/webhooks/1/t"), "http");
        check(!DiscordWebhookPolicy.isAllowed("https://discord.com:8443/api/webhooks/1/t"), "port");
        check(!DiscordWebhookPolicy.isAllowed("https://evil.test/api/v10/webhooks/1/t"), "host");
        check(!DiscordWebhookPolicy.isAllowed("https://discord.com/api/v10/webhooks/../../x"), "traversal");
    }

    private static void multiline() {
        check("a\n\nb\nc".equals(NameRules.lines("a\r\n\n\n b \n\tc ", 100, 6)), "lines kept, blank runs collapsed: " + NameRules.lines("a\r\n\n\n b \n\tc ", 100, 6));
        check("1\n2".equals(NameRules.lines("1\n2\n3\n4", 100, 2)), "line limit");
        check(NameRules.lines("x".repeat(500), 50, 3).length() == 50 && NameRules.lines(null, 10, 2).isEmpty(), "length limit");
        check(NameRules.lines("a\u202Eb\u0007c", 20, 2).equals("abc"), "control characters removed");
        String hint = JoinHints.line(true, "Griefing:\n- spawn\nApply at {url}", JoinHints.DEFAULT_WHITELIST, "https://a.example/apply");
        check("Griefing:\n- spawn\nApply at https://a.example/apply".equals(hint), "join hint keeps lines: " + hint);
        String card = PublicUi.card("info", "x", "Title", "Line 1\nLine 2", "", 400);
        check(card.contains("white-space:pre-line") && card.contains("Line 1\nLine 2"), "card lead keeps line breaks");
    }

    private static void cooldowns() throws Exception {
        Path dir = Files.createTempDirectory("w8-cooldowns");
        Map<String, Object> config = new LinkedHashMap<>();
        List<String> audit = new ArrayList<>();
        FeatureHost host = PluginUpdatesFlowTest.host(dir, config, audit, new ArrayList<>());
        try {
            check(Cooldowns.max(Cooldowns.APPLY_IP) == 3 && Cooldowns.windowMinutes(Cooldowns.APPLY_IP) == 60
                    && Cooldowns.windowMillis(Cooldowns.INGAME_REPORT) == 5 * 60_000L, "defaults are the old built-in values");
            config.put(Cooldowns.PREFIX + Cooldowns.APPLY_IP + ".max", 0L);
            config.put(Cooldowns.PREFIX + Cooldowns.APPLY_IP + ".window-minutes", 999_999L);
            config.put(Cooldowns.PREFIX + Cooldowns.SUPPORT_TICKET + ".window-minutes", 0L);
            config.put(Cooldowns.PREFIX + Cooldowns.INGAME_REPORT + ".window-minutes", 0L);
            config.put(Cooldowns.PREFIX + Cooldowns.INGAME_REPORT + ".max", 9L);
            Cooldowns.load(host);
            check(Cooldowns.max(Cooldowns.APPLY_IP) == 1 && Cooldowns.windowMinutes(Cooldowns.APPLY_IP) == 10080, "clamped, never 0");
            check(Cooldowns.windowMinutes(Cooldowns.SUPPORT_TICKET) == 1, "public forms keep at least one minute");
            check(Cooldowns.windowMillis(Cooldowns.INGAME_REPORT) == 0 && Cooldowns.max(Cooldowns.INGAME_REPORT) == 1, "in-game cooldown may be off; count fixed");
            AtomicLong now = new AtomicLong(1_000_000L);
            KeyedLimiter limiter = new KeyedLimiter(3, 3_600_000L, 100, now::get);
            check(Cooldowns.tune(limiter, Cooldowns.APPLY_IP).allow("ip|a") && !limiter.allow("ip|a"), "a changed limit applies at once");
            config.put(Cooldowns.PREFIX + Cooldowns.APPLY_IP + ".max", 2L);
            Cooldowns.load(host);
            check(Cooldowns.tune(limiter, Cooldowns.APPLY_IP).allow("ip|a") && !limiter.allow("ip|a"), "raised limit applies live, counted hits kept");

            List<String> warnings = new ArrayList<>();
            Map<String, String> form = new LinkedHashMap<>();
            form.put(Cooldowns.SUPPORT_TICKET + ".max", "0");
            form.put(Cooldowns.SUPPORT_TICKET + ".window", "30");
            form.put(Cooldowns.INGAME_REPORT + ".window", "0");
            Map<String, long[]> parsed = Cooldowns.parse(form, warnings);
            check(parsed.get(Cooldowns.SUPPORT_TICKET)[0] == 1 && parsed.get(Cooldowns.SUPPORT_TICKET)[1] == 30, "form values clamped");
            check(parsed.get(Cooldowns.APPEAL_NAME)[0] == 3 && parsed.get(Cooldowns.APPEAL_NAME)[1] == 1440, "missing values fall back to defaults");
            check(warnings.stream().anyMatch(w -> w.contains("kept within")) && warnings.stream().anyMatch(w -> w.contains("cooldown is off")), "warnings: " + warnings);

            CooldownsModule module = new CooldownsModule();
            module.onEnable(host);
            check(module.settingsSections().size() == 1 && module.routes().size() == 1 && module.routes().get(0).permission().equals(CooldownsModule.PERMISSION),
                    "one settings tab, one permission-checked save route");
            String html = module.settingsSections().get(0).html().get();
            check(html.contains("name=\"" + Cooldowns.APPLY_IP + ".max\"") && html.contains("The cooldown is off"), "form lists the limits and warns about an off cooldown");
            module.onDisable();
            check(Cooldowns.max(Cooldowns.APPLY_IP) == 3, "module off: built-in values again");
        } finally {
            Cooldowns.reset();
            PluginUpdatesTest.deleteTree(dir);
        }
    }

    private static void directInstallAndClear() throws Exception {
        try (PluginUpdatesFlowTest.Env e = new PluginUpdatesFlowTest.Env()) {
            e.service.discover("root", null, true);
            String sig0 = e.service.stateSignature();
            UpdateService.StartResult refused = e.service.installDirect(List.of("Alpha"), "root", "198.51.100.1", false);
            check(!refused.ok() && refused.message().contains("not marked as trusted") && e.audited("PLUGIN_UPDATE_DIRECT_REFUSED|plugin=Alpha"),
                    "untrusted plugins never skip the test: " + refused.message());
            check(e.service.store().list().isEmpty() && e.backend.labs.isEmpty(), "nothing started");

            // a normal failed trial leaves a log and a staged jar behind
            UpdateJob beta = e.trial("Beta");
            check(beta.state() == State.TRIAL_FAILED && !e.service.trialLog(beta.batchId(), 1000).isEmpty(), "Beta trial log kept");
            check(!e.service.stateSignature().equals(sig0), "the polled state changes with the work");

            e.config.put(UpdateSettings.KEY_TRUSTED, "Alpha");
            e.clock.addAndGet(11 * 60_000L);
            int labsBefore = e.backend.labs.size();
            UpdateService.StartResult direct = e.service.installDirect(List.of("Alpha"), "root", "198.51.100.1", false);
            check(direct.ok(), "trusted plugin installs directly: " + direct.message());
            check(e.service.awaitTrial(20_000), "direct install finishes");
            UpdateJob alpha = e.service.store().get(direct.jobIds().get(0));
            check(alpha.state() == State.APPLY_ARMED && alpha.trialSkipped() && !alpha.archiveId().isEmpty(), "armed with a backup point, test skipped: " + alpha.state());
            check(e.backend.labs.size() == labsBefore && e.backend.restarts.isEmpty(), "no test boot, no restart");
            check(e.audited("PLUGIN_UPDATE_DIRECT_STARTED|batch=") && e.audited("PLUGIN_UPDATE_TRIAL_SKIPPED|plugin=Alpha") && e.audited("PLUGIN_UPDATE_ARMED|plugin=Alpha"),
                    "direct install audited");
            check(UpdateJob.fromMap(alpha.toMap()).trialSkipped(), "the skipped test is persisted");

            // housekeeping: logs go, the armed download stays, the failed one goes
            check(e.service.clearTrialLogs("root", null) >= 1 && e.service.trialLog(beta.batchId(), 1000).isEmpty() && e.audited("PLUGIN_UPDATE_LOGS_CLEARED"), "trial logs cleared");
            check(e.service.clearStaging("root", null) >= 1 && e.audited("PLUGIN_UPDATE_DOWNLOADS_CLEARED"), "leftover downloads cleared");
            check(e.service.usage("staging")[0] >= 1, "the armed rollout keeps its download");

            // the rollout and the rollback work as for a tested update
            UpdateService restarted = e.restart("Alpha", "1.0.1");
            UpdateJob watched = e.reload(alpha);
            check(watched.state() == State.WATCHING && restarted.rollbackAvailable(watched), "watched after the swap, rollback available: " + watched.state());
            UpdateService.Outcome back = restarted.rollback(watched.id(), "root", null, false);
            check(back.ok(), "rollback still works: " + back.message());

            e.config.put(UpdateSettings.KEY_TRUST_ALL, true);
            check(UpdateSettings.isTrusted(e.host, "Beta") && UpdateSettings.isTrusted(e.host, "Anything"), "trust all covers every plugin");
        }
    }
}
