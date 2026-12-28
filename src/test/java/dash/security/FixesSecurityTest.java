package dash.security;

import dash.WebActionLogger;
import dash.WebAuth;
import dash.ai.AiRedactor;
import dash.web.PublicReportLinks;
import dash.web.StaffPage;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/** Checks for the QA-report security fixes that can run without a server. */
public final class FixesSecurityTest {
    private FixesSecurityTest() {
    }

    public static void run() throws Exception {
        inputRules();
        consoleCommandPolicy();
        passwordPolicy();
        fileUploadPolicy();
        permissionStrings();
        aiRedactorSecrets();
        auditLogSanitizing();
        hitRateLimiter();
        publicAddresses();
        reportLinksAndStaffRecords();
        webhookMasking();
    }

    private static void inputRules() {
        check(InputRules.isPlayerName("Steve_1") && InputRules.isPlayerName(".Bedrock_Name"), "valid player names");
        check(!InputRules.isPlayerName("") && !InputRules.isPlayerName(null) && !InputRules.isPlayerName("a".repeat(17))
                && !InputRules.isPlayerName("<script>") && !InputRules.isPlayerName("two words"), "invalid player names");
        check(InputRules.httpUrlProblem("https://panel.example.com/x", true) == null, "https URL accepted");
        check(InputRules.httpUrlProblem("javascript:alert(1)", false) != null, "javascript URL rejected");
        check(InputRules.httpUrlProblem("file:///etc/passwd", false) != null, "file URL rejected");
        check(InputRules.httpUrlProblem("", false) == null && InputRules.httpUrlProblem("", true) != null, "blank URL rules");
        check(InputRules.httpUrlProblem("https://a.example/\nb", false) != null, "control characters rejected");
        check(Integer.valueOf(8080).equals(InputRules.parseIntInRange("8080", 1, 65535)), "port parses");
        check(InputRules.parseIntInRange("abc", 1, 65535) == null && InputRules.parseIntInRange("0", 1, 65535) == null
                && InputRules.parseIntInRange("70000", 1, 65535) == null && InputRules.parseIntInRange("+5", 1, 9) == null,
                "bad numbers rejected");
        check(InputRules.isHostLike("play.example.com") && InputRules.isHostLike("[::1]") && !InputRules.isHostLike("a b\n"),
                "host-like values");
    }

    private static void consoleCommandPolicy() {
        for (String own : new String[] {"dash 2fa reset Owner", "/DASH allowlist off", "dash:dash api create x *", "execute as @a run dash 2fa reset-all"}) {
            check(ConsoleCommandPolicy.needsMainAdmin(own), "only the main admin sends: " + own);
        }
        check(!ConsoleCommandPolicy.needsMainAdmin("say dash") && !ConsoleCommandPolicy.needsMainAdmin("dashboard") && !ConsoleCommandPolicy.needsMainAdmin(null),
                "other commands are not touched");
        check("stop".equals(ConsoleCommandPolicy.rootOf("/minecraft:STOP now")), "root of namespaced command");
        check(ConsoleCommandPolicy.SERVER_CONTROL.equals(ConsoleCommandPolicy.requiredExtraPermission("stop")), "stop needs control");
        check(ConsoleCommandPolicy.SERVER_CONTROL.equals(ConsoleCommandPolicy.requiredExtraPermission("/op Steve")), "op needs control");
        check(ConsoleCommandPolicy.PLAYER_BAN.equals(ConsoleCommandPolicy.requiredExtraPermission("ban-ip 1.2.3.4")), "ban-ip needs ban right");
        check(ConsoleCommandPolicy.WHITELIST.equals(ConsoleCommandPolicy.requiredExtraPermission("whitelist off")), "whitelist right");
        check(ConsoleCommandPolicy.SERVER_CONTROL.equals(
                ConsoleCommandPolicy.requiredExtraPermission("execute as @a run execute at @s run stop")),
                "execute wrapper is unwrapped");
        check(ConsoleCommandPolicy.requiredExtraPermission("say hello") == null
                && ConsoleCommandPolicy.requiredExtraPermission("execute as @a run say hi") == null, "plain commands need nothing extra");
        check(ConsoleCommandPolicy.SERVER_CONTROL.equals(ConsoleCommandPolicy.requiredExtraPermission("execute unless entity @e[name=\" run \"] run op x")), "quoted run cannot hide op");
        check(ConsoleCommandPolicy.SERVER_CONTROL.equals(ConsoleCommandPolicy.requiredExtraPermission("return run stop")), "return run is unwrapped");
        check(ConsoleCommandPolicy.problem("") != null && ConsoleCommandPolicy.problem("a\nb") != null
                && ConsoleCommandPolicy.problem("x".repeat(2001)) != null && ConsoleCommandPolicy.problem("list") == null,
                "command validation");
        check("login ***".equals(ConsoleCommandPolicy.maskForLog("login hunter2")), "login arguments are masked");
        check("/register ***".equals(ConsoleCommandPolicy.maskForLog("/register pw pw")), "register arguments are masked");
        check("say hi".equals(ConsoleCommandPolicy.maskForLog("say hi")), "other commands stay readable");
    }

    private static void passwordPolicy() {
        check(PasswordPolicy.problem("alex", "aaaaaaaaaaaa") != null, "repetitive password rejected");
        check(PasswordPolicy.problem("SomeAdminName", "someadminname12") != null, "password built from the user name rejected");
        check(PasswordPolicy.problem("alex", "password1234") != null, "common password rejected");
        check(PasswordPolicy.problem("alex", "short") != null, "short password rejected");
        check(PasswordPolicy.problem("alex", "correct-horse-battery") == null, "good password accepted");
    }

    private static void fileUploadPolicy() throws Exception {
        Path root = Files.createTempDirectory("dash-upload-policy").toRealPath();
        try {
            List<String> jarFree = List.of("plugins", "plugins/update");
            check(FileUploadPolicy.blockedReason(root, root.resolve("start.sh"), "start.sh", jarFree) != null, "scripts blocked");
            check(FileUploadPolicy.blockedReason(root, root.resolve("x.lock."), "x.lock.", jarFree) != null, "trailing dot blocked");
            check(FileUploadPolicy.blockedReason(root, root.resolve("plugins").resolve("x.jar"), "x.jar", jarFree) != null,
                    "jars cannot be dropped into plugins");
            check(FileUploadPolicy.blockedReason(root, root.resolve("libs").resolve("x.jar"), "x.jar", jarFree) == null,
                    "jars elsewhere are fine");
            check(FileUploadPolicy.blockedReason(root, root.resolve("notes.txt"), "notes.txt", jarFree) == null, "text files are fine");
            check("x.lock".equals(FileUploadPolicy.bareName("X.LOCK. .")), "lock names are normalised");
        } finally {
            Files.deleteIfExists(root);
        }
    }

    private static void permissionStrings() {
        check(WebAuth.isValidPermissionString("dash.web.players.kick") && WebAuth.isValidPermissionString("dash.web.*")
                && WebAuth.isValidPermissionString("*") && WebAuth.isValidPermissionString("dash.web.players.*"), "valid permissions");
        check(!WebAuth.isValidPermissionString("bogus.perm") && !WebAuth.isValidPermissionString("<b>x</b>")
                && !WebAuth.isValidPermissionString("dash.web." + "a".repeat(100)) && !WebAuth.isValidPermissionString(null),
                "invalid permissions");
    }

    private static void aiRedactorSecrets() {
        String source = "{\"password\": \"hunter2\"} cookie: a=1; dash_auth=SECRETVALUE\n"
                + "Authorization: Basic dXNlcjpwYXNz\n"
                + "hook https://discord.com/api/webhooks/123456789/abcDEF_ghiJKL-mnoPQR\n"
                + "ghp_abcdefghijklmnopqrstuvwxyz0123456789 sk-ant-api03-abcdefghijklmnop\n"
                + "jdbc:mysql://root:pw123@db.local/x";
        String clean = AiRedactor.redact(source, 10_000);
        for (String leaked : List.of("hunter2", "SECRETVALUE", "dXNlcjpwYXNz", "abcDEF_ghiJKL", "ghp_abcdefghij",
                "sk-ant-api03", "pw123")) {
            check(!clean.contains(leaked), "redactor must remove " + leaked);
        }
    }

    private static void auditLogSanitizing() {
        String clean = WebActionLogger.sanitize("a\nLOGIN: User 'Alex'\r\u001b[31m", 100);
        check(!clean.contains("\n") && !clean.contains("\r") && !clean.contains("\u001b"), "control characters removed");
        check(WebActionLogger.sanitize("x".repeat(50), 10).length() <= 13, "length is bounded");
        WebActionLogger.setActor("Alex");
        check("Alex".equals(WebActionLogger.currentActor()), "actor can be set");
        WebActionLogger.clearActor();
        check(WebActionLogger.currentActor() == null, "actor is cleared");
    }

    private static void hitRateLimiter() {
        HitRateLimiter limiter = new HitRateLimiter(3, Duration.ofMinutes(1));
        check(limiter.allow("a") && limiter.allow("a") && limiter.allow("a") && !limiter.allow("a"), "fourth hit is refused");
        check(limiter.allow("b"), "other keys are independent");
    }

    private static void publicAddresses() throws Exception {
        check(!SafeHttpDownloads.isPublicAddress(InetAddress.getByName("127.0.0.1")), "loopback is not public");
        check(!SafeHttpDownloads.isPublicAddress(InetAddress.getByName("10.1.2.3")), "private range is not public");
        check(!SafeHttpDownloads.isPublicAddress(InetAddress.getByName("203.0.113.9")), "documentation range is not public");
        check(SafeHttpDownloads.isPublicAddress(InetAddress.getByName("93.184.216.34")), "a public address passes");
    }

    private static void reportLinksAndStaffRecords() throws Exception {
        Path dir = Files.createTempDirectory("dash-fixes-test");
        try {
            PublicReportLinks.CreatedLink a = PublicReportLinks.create(dir, "spammer", 30, "", "other");
            PublicReportLinks.CreatedLink b = PublicReportLinks.create(dir, "spammer", 30, "", "other");
            PublicReportLinks.CreatedLink c = PublicReportLinks.create(dir, "spammer", 30, "", "other");
            PublicReportLinks.CreatedLink d = PublicReportLinks.create(dir, "spammer", 30, "", "other");
            check(a.success() && b.success() && c.success() && !d.success() && !d.reason().isBlank(),
                    "a creator is limited to three open links");
            check(PublicReportLinks.inspect(dir, a.token()) != null, "earlier links stay valid when the limit is hit");
            List<PublicReportLinks.ActiveLink> open = PublicReportLinks.listActive(dir);
            check(open.size() == 3, "open links are listed");
            check(PublicReportLinks.revoke(dir, open.get(0).id()), "a link can be revoked by its id");
            check(PublicReportLinks.listActive(dir).size() == 2, "revoked link is gone");
            check(!PublicReportLinks.revoke(dir, "zzzzzzzz") && !PublicReportLinks.revoke(dir, "../etc"), "bad ids revoke nothing");

            String shortBody = PublicReportLinks.submit(dir, b.token(), "Title", "short", "other", "", "Reporter", "", "");
            check(!shortBody.startsWith("Report submitted"), "too short details are rejected server-side");
            check(PublicReportLinks.inspect(dir, b.token()) != null, "a rejected submission does not burn the link");
            String done = PublicReportLinks.submit(dir, b.token(), "Title", "These are enough details", "other", "", "Alex|x", "", "");
            check(done.startsWith("Report submitted"), "valid submission works");

            Path staff = Files.createTempDirectory("dash-fixes-staff");
            try {
                StaffPage.create(staff, "ticket", "T", "Body", "normal", "", "we|ird|author");
                check(Files.readAllLines(staff.resolve("staff-workflow.txt"), StandardCharsets.UTF_8).get(0).split("\\|", -1).length == 9,
                        "a pipe in the author name must not split the record");
                check("Title and details are required.".equals(StaffPage.createDetailed(staff, "T", "  ", "normal", "", "a", "other")),
                        "blank report details are rejected even though a category line is prepended");
            } finally {
                deleteTree(staff);
            }
            String stored = Files.readString(dir.resolve("staff-workflow.txt"), StandardCharsets.UTF_8);
            check(!stored.isBlank(), "the public report was stored");
        } finally {
            deleteTree(dir);
        }
    }

    private static void webhookMasking() {
        String url = "https://discord.com/api/webhooks/1234567890/abcdefghijklmnopqrstuvwxyz";
        String masked = dash.DiscordWebhookManager.maskUrl(url);
        check(masked.endsWith("••••wxyz") && !masked.contains("abcdefghij"), "webhook token is masked");
        check(masked.contains("/webhooks/1234567890/"), "webhook id stays visible");
    }

    private static void deleteTree(Path root) throws Exception {
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
