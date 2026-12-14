package dash.security;

import dash.api.ApiKey;
import dash.api.ApiScope;
import dash.audit.AuditChain;
import dash.audit.AuditChainStore;
import dash.audit.AuditKeys;
import dash.chatmod.ChatModerationModule;
import dash.chatmod.ChatPlatform;
import dash.feature.FeatureResponse;
import dash.gdpr.AuditRedaction;
import dash.gdpr.ErasePlan;
import dash.gdpr.GdprModule;
import dash.gdpr.GdprPlatform;
import dash.gdpr.GdprProvider;
import dash.gdpr.GdprRegistry;
import dash.gdpr.GdprService;
import dash.gdpr.PanelAccountsProvider;
import dash.gdpr.Receipt;
import dash.gdpr.ServerListsProvider;
import dash.gdpr.SqlProvider;
import dash.gdpr.StandardProviders;
import dash.gdpr.Subject;
import dash.mcp.McpJson;
import dash.mcp.McpResult;
import dash.mcp.McpToolContext;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Tests of the data-protection tool against a seeded fake server folder: provider registry, counts, export completeness and
 * format, erasure preview equals what runs, refusals (confirmation, hold, changed data), kept rows with reasons, the audit chain
 * staying intact and the anonymised audit view, receipt signature, request log without content, expiry, rate limits, the module
 * and the MCP tool.
 */
final class GdprTest {
    private static final String S = "GdprTest";
    private static final String NAME = "QaGdprTest";
    private static final UUID ID = UUID.fromString("9c1f0a53-0f2e-4a21-8b0e-1d2c3e4f5a6b");
    private static final String BYSTANDER = "Bystander";
    private static final UUID BID = UUID.fromString("0a0a0a0a-0b0b-4c0c-8d0d-0e0e0e0e0e0e");

    private GdprTest() {
    }

    public static void main(String[] args) throws Exception {
        run();
    }

    static void run() throws Exception {
        registry();
        scenario();
        optionsAndHolds();
        rollback();
        subjectParsing();
        System.out.println("GdprTest: all checks passed");
    }

    private static void check(boolean c, String m) {
        OpsTestKit.check(S, c, m);
    }

    // ------------------------------------------------------------------ fakes

    static final class FakeLists implements ServerListsProvider.Access {
        final List<ServerListsProvider.Entry> entries = new CopyOnWriteArrayList<>();

        private boolean mine(ServerListsProvider.Entry e, Subject s) {
            return (s.hasName() && e.name().equalsIgnoreCase(s.name())) || (s.hasUuid() && e.uuid().equalsIgnoreCase(s.uuid()));
        }

        @Override
        public List<ServerListsProvider.Entry> entries(Subject subject) {
            List<ServerListsProvider.Entry> out = new ArrayList<>();
            for (ServerListsProvider.Entry e : entries) {
                if (mine(e, subject)) {
                    out.add(e);
                }
            }
            return out;
        }

        @Override
        public long remove(Subject subject) {
            long before = entries.size();
            entries.removeIf(e -> mine(e, subject));
            return before - entries.size();
        }
    }

    static final class FakeServer implements GdprPlatform {
        final FakeLists lists = new FakeLists();
        final List<PanelAccountsProvider.Account> accounts = new CopyOnWriteArrayList<>();

        @Override
        public List<PanelAccountsProvider.Account> panelAccounts() {
            return accounts;
        }

        @Override
        public ServerListsProvider.Access serverLists() {
            return lists;
        }
    }

    // ------------------------------------------------------------------ seeding

    private static Connection db(Path dir, String file) throws Exception {
        Files.createDirectories(dir.resolve(file).getParent());
        return DriverManager.getConnection("jdbc:sqlite:" + dir.resolve(file).toAbsolutePath());
    }

    private static void exec(Connection c, String sql, Object... args) throws Exception {
        try (PreparedStatement st = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                st.setObject(i + 1, args[i]);
            }
            st.executeUpdate();
        }
    }

    private static long scalar(Path dir, String file, String sql, Object... args) throws Exception {
        try (Connection c = db(dir, file); PreparedStatement st = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                st.setObject(i + 1, args[i]);
            }
            try (ResultSet rs = st.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        }
    }

    private static String text(Path dir, String file, String sql, Object... args) throws Exception {
        try (Connection c = db(dir, file); PreparedStatement st = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                st.setObject(i + 1, args[i]);
            }
            try (ResultSet rs = st.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private static String enc(String v) {
        return Base64.getUrlEncoder().encodeToString(v.getBytes(StandardCharsets.UTF_8));
    }

    private static final String SECRET_NOTE = "Mentioned a secret plan to grief the shop";

    private static void seed(Path dir, String name, UUID id, int sessions) throws Exception {
        try (Connection c = db(dir, "playerdata.db")) {
            exec(c, "CREATE TABLE IF NOT EXISTS players (uuid TEXT PRIMARY KEY, name TEXT NOT NULL, first_join INTEGER NOT NULL, last_join INTEGER NOT NULL, total_playtime INTEGER DEFAULT 0)");
            exec(c, "CREATE TABLE IF NOT EXISTS sessions (id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT NOT NULL, join_time INTEGER NOT NULL, leave_time INTEGER, ip_address TEXT)");
            exec(c, "CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT NOT NULL, admin_name TEXT NOT NULL, note TEXT NOT NULL, created_at INTEGER NOT NULL)");
            exec(c, "INSERT INTO players VALUES (?,?,?,?,?)", id.toString(), name, 1000L, 2000L, 3600L);
            for (int i = 0; i < sessions; i++) {
                exec(c, "INSERT INTO sessions (uuid, join_time, leave_time, ip_address) VALUES (?,?,?,?)", id.toString(), 1000L + i, 1500L + i, "203.0.113." + (10 + i));
            }
            exec(c, "INSERT INTO notes (uuid, admin_name, note, created_at) VALUES (?,?,?,?)", id.toString(), "root", SECRET_NOTE + " (" + name + ")", 1L);
            exec(c, "INSERT INTO notes (uuid, admin_name, note, created_at) VALUES (?,?,?,?)", id.toString(), "mod", "Second note", 2L);
        }
        try (Connection c = db(dir, "guardian.db")) {
            exec(c, "CREATE TABLE IF NOT EXISTS guardian_block_log (id INTEGER PRIMARY KEY AUTOINCREMENT, source TEXT NOT NULL DEFAULT 'dash', external_id TEXT, timestamp INTEGER NOT NULL, player_uuid TEXT, player_name TEXT NOT NULL, action INTEGER NOT NULL, world TEXT NOT NULL, x INTEGER NOT NULL, y INTEGER NOT NULL, z INTEGER NOT NULL, block_type TEXT NOT NULL, old_block_type TEXT, created_at INTEGER NOT NULL DEFAULT 0)");
            exec(c, "CREATE TABLE IF NOT EXISTS guardian_container_log (id INTEGER PRIMARY KEY AUTOINCREMENT, source TEXT NOT NULL DEFAULT 'dash', external_id TEXT, timestamp INTEGER NOT NULL, player_uuid TEXT, player_name TEXT NOT NULL, action INTEGER NOT NULL, world TEXT NOT NULL, x INTEGER NOT NULL, y INTEGER NOT NULL, z INTEGER NOT NULL, item_material TEXT NOT NULL, item_amount INTEGER NOT NULL, created_at INTEGER NOT NULL DEFAULT 0)");
            exec(c, "CREATE TABLE IF NOT EXISTS guardian_case (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, status TEXT NOT NULL DEFAULT 'OPEN', priority TEXT NOT NULL DEFAULT 'NORMAL', player_name TEXT, world TEXT, x INTEGER, y INTEGER, z INTEGER, notes TEXT, created_by TEXT, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, locked INTEGER NOT NULL DEFAULT 0)");
            exec(c, "CREATE TABLE IF NOT EXISTS guardian_player_note (player_name TEXT PRIMARY KEY, severity TEXT NOT NULL DEFAULT 'WATCH', notes TEXT, created_by TEXT, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)");
            for (int i = 0; i < 4; i++) {
                exec(c, "INSERT INTO guardian_block_log (timestamp, player_uuid, player_name, action, world, x, y, z, block_type) VALUES (?,?,?,?,?,?,?,?,?)", 100L + i, id.toString(), name, 0, "world", i, 64, i, "STONE");
            }
            exec(c, "INSERT INTO guardian_block_log (timestamp, player_uuid, player_name, action, world, x, y, z, block_type) VALUES (?,?,?,?,?,?,?,?,?)", 200L, null, name.toUpperCase(), 1, "world", 9, 9, 9, "DIRT");
            exec(c, "INSERT INTO guardian_container_log (timestamp, player_uuid, player_name, action, world, x, y, z, item_material, item_amount) VALUES (?,?,?,?,?,?,?,?,?,?)", 300L, id.toString(), name, 0, "world", 1, 2, 3, "DIAMOND", 5);
            exec(c, "INSERT INTO guardian_case (title, player_name, notes, created_at, updated_at, locked) VALUES (?,?,?,?,?,?)", "Griefing by " + name, name, name + " broke the shop", 1L, 1L, 0);
            exec(c, "INSERT INTO guardian_case (title, player_name, notes, created_at, updated_at, locked) VALUES (?,?,?,?,?,?)", "Locked case " + name, name, "legal matter", 1L, 1L, 1);
            exec(c, "INSERT INTO guardian_player_note (player_name, notes, created_at, updated_at) VALUES (?,?,?,?)", name, "watch him", 1L, 1L);
        }
        try (Connection c = db(dir, "intelligence/intelligence.db")) {
            exec(c, "CREATE TABLE IF NOT EXISTS intel_support (id TEXT PRIMARY KEY, type TEXT NOT NULL, player TEXT NOT NULL, subject TEXT NOT NULL, message TEXT NOT NULL, status TEXT NOT NULL, owner TEXT NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)");
            exec(c, "CREATE TABLE IF NOT EXISTS intel_support_replies (id TEXT PRIMARY KEY, case_id TEXT NOT NULL, author TEXT NOT NULL, message TEXT NOT NULL, public_reply INTEGER NOT NULL, created_at INTEGER NOT NULL)");
            exec(c, "INSERT INTO intel_support VALUES (?,?,?,?,?,?,?,?,?)", "case-" + name, "help", name, "Lost items " + name, "My chest vanished, " + name + " here", "open", "", 1L, 1L);
            exec(c, "INSERT INTO intel_support_replies VALUES (?,?,?,?,?,?)", "rep-" + name, "case-" + name, "root", "Hi " + name + ", we are looking into it", 1, 2L);
        }
    }

    private static final List<String> OTHER_TICKET_LINES = new ArrayList<>();

    private static void seedTickets(Path dir) throws Exception {
        List<String> lines = new ArrayList<>();
        // a report filed by the player, about somebody else
        lines.add(String.join("|", "t-1", "ticket", "open", "normal", "~" + enc(NAME), enc("Griefing near spawn"), enc("Someone broke my house, " + NAME + " speaking"), enc(BYSTANDER), "1000"));
        // a report about the player by staff (target + text)
        lines.add(String.join("|", "t-2", "ticket", "open", "high", "~" + enc("root"), enc("Report: " + NAME.toLowerCase() + " griefing"), enc("Seen by " + NAME + " in the nether"), enc(NAME), "1001"));
        // a note that mentions the uuid
        lines.add(String.join("|", "t-3", "note", "open", "normal", "~" + enc("mod"), enc("Note"), enc("account " + ID + " shares a PC"), enc(""), "1002"));
        // unrelated, plus a legacy line and a damaged line that must stay byte for byte
        OTHER_TICKET_LINES.clear();
        OTHER_TICKET_LINES.add(String.join("|", "t-4", "ticket", "open", "normal", "~" + enc("Alice"), enc("Lag at the farm"), enc("The word " + NAME + "X is not the player"), enc("Bob"), "1003"));
        OTHER_TICKET_LINES.add(String.join("|", "t-5", "ticket", "open", "normal", "OldPlainName", enc("Legacy"), enc("body"), enc("target"), "1004"));
        OTHER_TICKET_LINES.add("this line is damaged |||");
        lines.addAll(OTHER_TICKET_LINES);
        Files.write(dir.resolve("staff-workflow.txt"), lines, StandardCharsets.UTF_8);
    }

    private static final class Env {
        final OpsTestKit.Host host = new OpsTestKit.Host();
        final Path dir = host.dir;
        final AtomicLong clock = new AtomicLong(1_900_000_000_000L);
        final FakeServer server = new FakeServer();
        GdprModule gdpr;
        ChatModerationModule chat;
        AuditChainStore audit;
        Connection auditConnection;
        AuditKeys keys;

        Env(boolean signing, int sessions) throws Exception {
            seed(dir, NAME, ID, sessions);
            seed(dir, BYSTANDER, BID, 2);
            seedTickets(dir);
            server.accounts.add(new PanelAccountsProvider.Account("qa_panel", "MODERATOR", NAME, ID.toString(), false));
            server.accounts.add(new PanelAccountsProvider.Account("other", "ADMIN", "SomeoneElse", "", false));
            server.lists.entries.add(new ServerListsProvider.Entry("ban", NAME, ID.toString(), "griefing", "root", 5L, 0L));
            server.lists.entries.add(new ServerListsProvider.Entry("whitelist", NAME, ID.toString(), "", "", 0, 0));
            server.lists.entries.add(new ServerListsProvider.Entry("ban", BYSTANDER, BID.toString(), "x", "root", 5L, 0L));
            if (signing) {
                keys = AuditKeys.loadOrCreate(dir.resolve(AuditKeys.FILE_NAME));
            }
            auditConnection = db(dir, "audit.db");
            audit = new AuditChainStore(auditConnection, null, m -> { }, clock::get);
            if (keys != null) {
                audit = audit.withKeys(keys);
            }
            audit.append(10L, "root", "KICK", "player=" + NAME + " reason=grief", "198.51.100.1");
            audit.append(11L, NAME, "LOGIN", "web login", "203.0.113.10");
            audit.append(12L, "root", "BAN", "player=" + BYSTANDER + " reason=spam", "198.51.100.1");
            audit.append(13L, "root", "NOTE", "uuid=" + ID + " added", "198.51.100.1");
            audit.append(14L, "root", "SETTINGS", "nothing about the player", "198.51.100.1");
            chat = new ChatModerationModule(clock::get, new ChatPlatform() {
                @Override
                public void tell(String playerName, String line) {
                }

                @Override
                public boolean kick(String playerName, String message) {
                    return false;
                }

                @Override
                public boolean ban(String playerName, String reason, String by) {
                    return false;
                }

                @Override
                public List<String> onlineNames() {
                    return List.of();
                }

                @Override
                public UUID uuidOf(String playerName) {
                    return null;
                }
            });
            chat.onEnable(host.host);
            chat.store().logHit(clock.get(), ID, NAME, "203.0.113.x", "WORD", "r1", "BLOCK", "a rude message");
            chat.store().logHit(clock.get(), ID, NAME, "203.0.113.x", "LINK", "link", "BLOCK", "http://evil.example");
            chat.store().logHit(clock.get(), BID, BYSTANDER, "198.51.100.x", "WORD", "r1", "BLOCK", "bystander text");
            chat.store().flush();
            gdpr = new GdprModule(clock::get, server);
            gdpr.onEnable(host.host);
            host.audit.clear();
        }

        void close() throws Exception {
            gdpr.onDisable();
            chat.onDisable();
            auditConnection.close();
            host.close();
        }
    }

    // ------------------------------------------------------------------ registry

    private static void registry() {
        GdprRegistry r = new GdprRegistry();
        GdprProvider a = fake("alpha", 20, Map.of("t", 2L));
        GdprProvider b = fake("beta", 10, Map.of("t", 1L));
        r.register(a);
        r.register(b);
        check(r.providers().get(0).id().equals("beta") && r.providers().get(1).id().equals("alpha"), "providers are ordered for erasure");
        r.register(fake("alpha", 20, Map.of("t", 5L)));
        check(r.providers().size() == 2 && r.find("alpha").count(new Subject("", "x")).get("t") == 5L, "a provider with the same id replaces the old one");
        r.unregister("beta");
        check(r.providers().size() == 1 && r.find("beta") == null, "unregister by id");
        boolean refused = false;
        try {
            r.register(fake("Bad Id", 1, Map.of()));
        } catch (IllegalArgumentException ex) {
            refused = true;
        }
        check(refused, "a bad provider id is refused");
        check(GdprRegistry.shared() == GdprRegistry.shared(), "one shared registry");
    }

    private static GdprProvider fake(String id, int order, Map<String, Long> counts) {
        return new GdprProvider() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public String title() {
                return "Fake " + id;
            }

            @Override
            public String description() {
                return "test store";
            }

            @Override
            public int order() {
                return order;
            }

            @Override
            public Map<String, Long> count(Subject subject) {
                return counts;
            }

            @Override
            public List<Map<String, Object>> export(Subject subject, Context ctx) {
                return List.of(Map.of("table", "t", "value", "v"));
            }

            @Override
            public List<Step> plan(Subject subject, Context ctx) {
                return List.of(new Step("t", Mode.DELETE, counts.getOrDefault("t", 0L), ""));
            }

            @Override
            public List<Step> erase(Subject subject, Context ctx) {
                return plan(subject, ctx);
            }
        };
    }

    // ------------------------------------------------------------------ the full scenario

    private static Map<String, String> form(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private static Map<String, byte[]> unzip(byte[] zip) throws Exception {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                out.put(e.getName(), in.readAllBytes());
            }
        }
        return out;
    }

    private static void scenario() throws Exception {
        Env env = new Env(true, 3);
        try {
            GdprService service = env.gdpr.service();
            Subject typed = Subject.parse(NAME);
            check(typed != null && typed.hasName() && !typed.hasUuid(), "a name is parsed");
            Subject subject = StandardProviders.resolve(env.dir.resolve("playerdata.db"), typed);
            check(subject.hasUuid() && subject.uuid().equals(ID.toString()), "the uuid is looked up from the profile table");
            Subject byUuid = StandardProviders.resolve(env.dir.resolve("playerdata.db"), Subject.parse(ID.toString().toUpperCase()));
            check(byUuid.name().equals(NAME), "the name is looked up from the uuid");
            String token = service.pseudonyms().token(subject);
            check(token.matches("p-[0-9a-f]{8}") && token.equals(service.pseudonyms().token(byUuid)) && !token.contains("qa"), "pseudonym is stable for a player and does not contain the name");
            check(!token.equals(service.pseudonyms().token(Subject.parse(BYSTANDER))), "pseudonyms differ between players");

            // ---- summary: counts match what was seeded
            GdprService.Summary summary = service.summary(subject);
            Map<String, Long> counts = new LinkedHashMap<>();
            for (GdprService.StoreCount c : summary.stores()) {
                counts.put(c.id(), c.rows());
                check(c.error().isEmpty(), "store readable: " + c.id() + " " + c.error());
            }
            check(counts.get("player-sessions") == 3 && counts.get("player-profile") == 3 && counts.get("guardian") == 4 + 1 + 1 + 2 + 1
                    && counts.get("support-cases") == 2 && counts.get("tickets") == 3 && counts.get("audit-references") == 3 && counts.get("panel-account") == 1
                    && counts.get("server-lists") == 2 && counts.get("chat-moderation") == 2, "counts per store: " + counts);
            check(summary.total() == counts.values().stream().mapToLong(Long::longValue).sum() && summary.hold() == null, "total");
            check(service.summary(Subject.parse(BYSTANDER)).total() > 0 && service.summary(Subject.parse("Nobody")).total() == 0, "other players and unknown players");

            // ---- export
            GdprService.ExportResult export = service.export(subject, new GdprService.Options(false, false), "root", "subject access request");
            byte[] zip = service.download(export.id());
            check(zip != null && zip.length == export.bytes() && export.rows() == summary.total(), "export has exactly the counted rows: " + export.rows() + " vs " + summary.total());
            Map<String, byte[]> files = unzip(zip);
            check(files.containsKey("README.txt") && files.containsKey("summary.txt") && files.containsKey("manifest.json"), "readme, summary and manifest");
            for (GdprProvider p : service.registry().providers()) {
                check(files.containsKey("data/" + p.id() + ".json"), "a data file per store: " + p.id());
            }
            Map<String, Object> manifest = McpJson.parseObject(new String(files.get("manifest.json"), StandardCharsets.UTF_8));
            check(manifest.get("format").equals("dash-gdpr-export-v1") && ((Number) manifest.get("totalRows")).longValue() == export.rows() && manifest.get("pseudonym").equals(token), "manifest");
            Map<String, Object> manifestFiles = McpJson.asObject(manifest.get("files"));
            for (Map.Entry<String, Object> e : manifestFiles.entrySet()) {
                String sha = String.valueOf(McpJson.asObject(e.getValue()).get("sha256"));
                check(sha.equals(AuditChain.sha256(files.get(e.getKey()))), "manifest hash matches " + e.getKey());
            }
            String sessions = new String(files.get("data/player-sessions.json"), StandardCharsets.UTF_8);
            check(sessions.contains("203.0.113.10") && sessions.contains("203.0.113.12") && !sessions.contains("203.0.113.x"), "unmasked addresses by default");
            String profile = new String(files.get("data/player-profile.json"), StandardCharsets.UTF_8);
            check(profile.contains(SECRET_NOTE) && profile.contains("total_playtime") && profile.contains("3600") && profile.contains(NAME), "profile, playtime and notes are in the export");
            check(!profile.contains("Second note") == false && !profile.contains(BYSTANDER), "all of the player's notes and nothing of the other player");
            String guardian = new String(files.get("data/guardian.json"), StandardCharsets.UTF_8);
            check(guardian.contains("block_log") && guardian.contains("DIAMOND") && guardian.contains("Locked case") && guardian.contains("watch him"), "guardian events, cases and notes");
            check(new String(files.get("data/tickets.json"), StandardCharsets.UTF_8).contains("Griefing near spawn") && new String(files.get("data/tickets.json"), StandardCharsets.UTF_8).contains("shares a PC"), "tickets are in the export");
            check(!new String(files.get("data/tickets.json"), StandardCharsets.UTF_8).contains("Lag at the farm"), "unrelated tickets are not");
            check(new String(files.get("data/audit-references.json"), StandardCharsets.UTF_8).contains("reason=grief"), "audit entries about the player");
            check(new String(files.get("data/chat-moderation.json"), StandardCharsets.UTF_8).contains("a rude message"), "chat moderation log");
            String panel = McpJson.write(McpJson.parseObject(new String(files.get("data/panel-account.json"), StandardCharsets.UTF_8)).get("rows"));
            check(panel.contains("qa_panel") && !panel.toLowerCase().contains("hash") && !panel.toLowerCase().contains("salt") && !panel.toLowerCase().contains("password"), "linked panel account without secrets");
            check(new String(files.get("data/server-lists.json"), StandardCharsets.UTF_8).contains("griefing"), "ban entry");
            check(new String(files.get("data/support-cases.json"), StandardCharsets.UTF_8).contains("My chest vanished"), "support case");
            String summaryTxt = new String(files.get("summary.txt"), StandardCharsets.UTF_8);
            check(summaryTxt.contains("Sessions and addresses: 3 entries") && summaryTxt.contains("Guardian logs, cases and notes"), "plain-language summary");
            check(new String(files.get("README.txt"), StandardCharsets.UTF_8).contains(token) && new String(files.get("README.txt"), StandardCharsets.UTF_8).contains("Not included"), "readme explains what is not included");
            // masked export
            GdprService.ExportResult masked = service.export(subject, new GdprService.Options(true, false), "root", "masked");
            Map<String, byte[]> maskedFiles = unzip(service.download(masked.id()));
            String maskedSessions = new String(maskedFiles.get("data/player-sessions.json"), StandardCharsets.UTF_8);
            check(maskedSessions.contains("203.0.113.x") && !maskedSessions.contains("203.0.113.10"), "masked addresses");
            check(new String(maskedFiles.get("manifest.json"), StandardCharsets.UTF_8).contains("\"addressesMasked\":true"), "manifest says masked");
            check(service.download("nonsense") == null && service.download("0".repeat(36)) == null && service.download("../../x") == null, "download ids are checked");
            // expiry
            env.clock.addAndGet(16 * 60_000L);
            check(service.download(export.id()) == null && service.download(masked.id()) == null && service.pendingExports() == 0, "exports expire after 15 minutes and the files are removed");
            try (var list = Files.list(env.dir.resolve("features/gdpr/exports"))) {
                check(list.count() == 0, "expired export files are deleted from disk");
            }

            // ---- audit chain before
            AuditChain.Result chainBefore = env.audit.verify();
            check(chainBefore.intact(), "chain intact before: " + chainBefore);
            String hashesBefore = auditHashes(env);

            // ---- tickets file before
            String ticketsBefore = Files.readString(env.dir.resolve("staff-workflow.txt"));

            // ---- preview, refusals, erase
            GdprService.Options options = new GdprService.Options(false, false);
            ErasePlan preview = service.preview(subject, options);
            check(preview.digest().equals(service.preview(subject, options).digest()), "preview is repeatable");
            check(preview.deleted() > 0 && preview.anonymised() > 0 && preview.kept() > 0 && preview.stores() >= 7, "preview: " + preview.sentence());
            check(preview.sentence().startsWith("This will delete " + preview.deleted() + " row") && preview.sentence().contains("anonymise " + preview.anonymised()) && preview.sentence().contains(" in " + preview.stores() + " store"), "sentence names rows and stores: " + preview.sentence());
            long totalBefore = service.summary(subject).total();
            GdprService.EraseResult noReason = service.erase(subject, options, GdprService.confirmPhrase(subject), preview.digest(), "root", " ");
            check(!noReason.done() && noReason.message().contains("reason"), "a reason is required");
            GdprService.EraseResult wrongText = service.erase(subject, options, "erase " + NAME, preview.digest(), "root", "request");
            check(!wrongText.done() && wrongText.message().contains("ERASE " + NAME), "the typed confirmation must match exactly");
            GdprService.EraseResult wrongDigest = service.erase(subject, options, GdprService.confirmPhrase(subject), "0".repeat(32), "root", "request");
            check(!wrongDigest.done() && wrongDigest.message().contains("changed"), "a preview that does not match the data is refused");
            check(service.summary(subject).total() == totalBefore, "refusals changed nothing");
            check(service.holds().set(subject, "Open investigation 42", "root", env.clock.get()), "legal hold set");
            GdprService.EraseResult held = service.erase(subject, options, GdprService.confirmPhrase(subject), preview.digest(), "root", "request");
            check(!held.done() && held.message().contains("legal hold") && held.message().contains("Open investigation 42") && service.summary(subject).total() == totalBefore, "legal hold blocks the erasure");
            check(service.summary(subject).hold() != null && service.holds().clear(subject) && service.summary(subject).hold() == null, "hold can be cleared");

            GdprService.EraseResult done = service.erase(subject, options, GdprService.confirmPhrase(subject), preview.digest(), "root", "erasure request of the player");
            check(done.done() && done.matchedPreview() && done.plan().digest().equals(preview.digest()), "erased; what ran equals the preview");
            check(done.plan().deleted() == preview.deleted() && done.plan().anonymised() == preview.anonymised() && done.plan().kept() == preview.kept() && done.plan().stores() == preview.stores(), "row counts equal the preview");
            check(done.plan().providers().size() == preview.providers().size(), "same stores");
            for (int i = 0; i < preview.providers().size(); i++) {
                check(done.plan().providers().get(i).steps().equals(preview.providers().get(i).steps()), "steps equal for " + preview.providers().get(i).id());
            }

            // ---- what is left
            check(scalar(env.dir, "playerdata.db", "SELECT COUNT(*) FROM players WHERE uuid=?", ID.toString()) == 0
                    && scalar(env.dir, "playerdata.db", "SELECT COUNT(*) FROM sessions WHERE uuid=?", ID.toString()) == 0
                    && scalar(env.dir, "playerdata.db", "SELECT COUNT(*) FROM notes WHERE uuid=?", ID.toString()) == 0, "profile, sessions and notes are gone");
            check(scalar(env.dir, "playerdata.db", "SELECT COUNT(*) FROM players WHERE uuid=?", BID.toString()) == 1 && scalar(env.dir, "playerdata.db", "SELECT COUNT(*) FROM sessions WHERE uuid=?", BID.toString()) == 2
                    && scalar(env.dir, "playerdata.db", "SELECT COUNT(*) FROM notes WHERE uuid=?", BID.toString()) == 2, "the other player's rows are untouched");
            check(scalar(env.dir, "guardian.db", "SELECT COUNT(*) FROM guardian_block_log WHERE lower(player_name)=lower(?) OR player_uuid=?", NAME, ID.toString()) == 0
                    && scalar(env.dir, "guardian.db", "SELECT COUNT(*) FROM guardian_container_log WHERE player_uuid=?", ID.toString()) == 0
                    && scalar(env.dir, "guardian.db", "SELECT COUNT(*) FROM guardian_player_note WHERE lower(player_name)=lower(?)", NAME) == 0, "guardian logs and watch notes are gone");
            check(text(env.dir, "guardian.db", "SELECT player_name FROM guardian_case WHERE locked=1").equals(NAME)
                    && text(env.dir, "guardian.db", "SELECT title FROM guardian_case WHERE locked=1").contains(NAME), "the locked case is kept untouched (legal-hold flag)");
            check(text(env.dir, "guardian.db", "SELECT player_name FROM guardian_case WHERE locked=0").equals(token)
                    && !text(env.dir, "guardian.db", "SELECT title FROM guardian_case WHERE locked=0").contains(NAME) && text(env.dir, "guardian.db", "SELECT title FROM guardian_case WHERE locked=0").contains(token)
                    && text(env.dir, "guardian.db", "SELECT notes FROM guardian_case WHERE locked=0").equals(token + " broke the shop"), "the other case is anonymised in name, title and notes");
            check(text(env.dir, "intelligence/intelligence.db", "SELECT player FROM intel_support").equals(token) && !text(env.dir, "intelligence/intelligence.db", "SELECT message FROM intel_support").contains(NAME)
                    && text(env.dir, "intelligence/intelligence.db", "SELECT message FROM intel_support_replies").contains(token), "support case and reply are anonymised");
            String ticketsAfter = Files.readString(env.dir.resolve("staff-workflow.txt"));
            List<String> afterLines = List.of(ticketsAfter.split("\\R"));
            for (String other : OTHER_TICKET_LINES) {
                check(afterLines.contains(other), "untouched ticket line stays byte for byte: " + other.substring(0, 8));
            }
            check(!ticketsAfter.contains(enc(NAME)) && !ticketsAfter.contains(ID.toString()), "name is not in the file as an encoded author");
            for (String line : afterLines) {
                String[] p = line.split("\\|");
                if (p.length >= 9 && (p[0].equals("t-1") || p[0].equals("t-2") || p[0].equals("t-3"))) {
                    String all = (p[4].startsWith("~") ? new String(Base64.getUrlDecoder().decode(p[4].substring(1)), StandardCharsets.UTF_8) : p[4])
                            + new String(Base64.getUrlDecoder().decode(p[5]), StandardCharsets.UTF_8) + new String(Base64.getUrlDecoder().decode(p[6]), StandardCharsets.UTF_8)
                            + (p.length > 7 && !p[7].isEmpty() ? new String(Base64.getUrlDecoder().decode(p[7]), StandardCharsets.UTF_8) : "");
                    check(!all.toLowerCase().contains(NAME.toLowerCase()) && !all.contains(ID.toString()) && all.contains(token), "ticket " + p[0] + " anonymised: " + all);
                }
            }
            check(ticketsBefore.split("\\R").length == afterLines.size(), "no ticket was deleted");
            check(env.chat.store().countPlayer(ID.toString())[0] == 0 && env.chat.store().countPlayer(BID.toString())[0] == 1, "chat log erased for the player only");
            check(env.server.lists.entries(subject).size() == 2, "ban and whitelist entry are kept");
            boolean keepStep = done.plan().providers().stream().filter(p -> p.id().equals("server-lists")).findFirst().get().steps().stream().anyMatch(s -> s.mode() == GdprProvider.Mode.KEEP && s.rows() == 1 && s.note().contains("legitimate interest"));
            check(keepStep, "the kept ban comes with its reason");
            check(env.server.accounts.size() == 2, "panel accounts are never deleted by an erasure");
            check(done.plan().providers().stream().filter(p -> p.id().equals("panel-account")).findFirst().get().steps().get(0).note().contains("Users page"), "panel account note says where to delete it");
            check(service.summary(subject).stores().stream().filter(c -> !c.id().equals("server-lists") && !c.id().equals("panel-account") && !c.id().equals("audit-references")).mapToLong(GdprService.StoreCount::rows).sum()
                    == 1 /* locked case */, "nothing else is left for the player except the kept locked case: " + service.summary(subject).stores().stream().map(c -> c.id() + "=" + c.rows()).toList());

            // ---- the audit chain
            AuditChain.Result chainAfter = env.audit.verify();
            check(chainAfter.intact() && chainAfter.entries() == chainBefore.entries(), "the audit chain still verifies after the erasure: " + chainAfter);
            check(auditHashes(env).equals(hashesBefore), "no audit row was changed (every entry hash is the same)");
            check(scalar(env.dir, "audit.db", "SELECT COUNT(*) FROM audit_log WHERE details LIKE ?", "%" + NAME + "%") >= 1, "the stored rows still hold the original text (the chain is never rewritten)");
            AuditRedaction redaction = AuditRedaction.Holder.current();
            check(redaction != null && AuditRedaction.Holder.show("player=" + NAME + " reason=grief").equals("player=" + token + " reason=grief"), "the displayed log shows the pseudonym");
            check(AuditRedaction.Holder.show("uuid=" + ID + " added").equals("uuid=" + token + " added") && AuditRedaction.Holder.show("player=" + NAME.toLowerCase() + ".").contains(token), "uuid, other case and trailing dot are covered");
            check(AuditRedaction.Holder.show("player=" + BYSTANDER + " reason=spam").contains(BYSTANDER) && AuditRedaction.Holder.show("nothing about the player").equals("nothing about the player"), "other people are shown as before");
            check(AuditRedaction.Holder.show(NAME).equals(token) && !AuditRedaction.Holder.show(NAME + "X").equals(token + "X"), "whole words only");
            check(AuditRedaction.Holder.isErasedTerm(NAME) && AuditRedaction.Holder.isErasedTerm(ID.toString()) && !AuditRedaction.Holder.isErasedTerm(BYSTANDER), "a search for an erased name finds nothing");
            String redactionFile = Files.readString(env.dir.resolve("features/gdpr/redactions.txt"));
            check(!redactionFile.contains(NAME) && !redactionFile.toLowerCase().contains(NAME.toLowerCase()) && !redactionFile.contains(ID.toString()), "the redaction table holds only hashes, not the identifiers");
            check(service.preview(subject, options).providers().stream().filter(p -> p.id().equals("audit-references")).findFirst().get().steps().get(0).rows() == 0, "audit references count zero once anonymised");

            // ---- second erase is a no-op
            ErasePlan again = service.preview(subject, options);
            check(again.deleted() == 0 && again.anonymised() == 0, "nothing left to delete or anonymise: " + again.sentence());

            // ---- receipt
            String receipt = done.receiptJson();
            check(!receipt.contains(NAME) && !receipt.contains(ID.toString()) && !receipt.contains("rude message") && receipt.contains(token), "receipt: pseudonym only, no name, no content");
            check(receipt.contains("\"signed\":true") && receipt.contains(env.keys.keyId()), "signed with the audit key");
            check(Receipt.verify(receipt, env.keys.publicKey()) == Receipt.Verdict.VALID && Receipt.verify(receipt, null) == Receipt.Verdict.VALID, "signature verifies with the audit public key");
            check(Receipt.verify(receipt.replace("\\\"deleted\\\":", "\\\"deleted\\\":9"), env.keys.publicKey()) == Receipt.Verdict.INVALID, "a changed receipt is invalid");
            check(Receipt.verify(receipt, AuditKeys.generate().publicKey()) == Receipt.Verdict.INVALID, "another key does not verify it");
            check(Receipt.verify("garbage", null) == Receipt.Verdict.INVALID, "garbage is invalid");
            check(service.receipt(done.receiptId()).equals(receipt) && service.receipt("nope") == null && service.receipt("../../etc") == null, "receipt is stored and ids are checked");
            check(done.message().contains("Keep the receipt"), "message");

            // ---- request log: who, what, when, why - no content, no names
            var log = service.log().recent(50);
            check(log.stream().anyMatch(e -> e.kind().equals("export") && e.reason().equals("subject access request"))
                    && log.stream().anyMatch(e -> e.kind().equals("erase") && e.reason().equals("erasure request of the player") && e.actor().equals("root") && e.subject().equals(token))
                    && log.stream().anyMatch(e -> e.kind().equals("erase-refused")), "request log has export, erase and the refusal");
            String logFile = Files.readString(env.dir.resolve("features/gdpr/requests.jsonl"));
            check(!logFile.contains(NAME) && !logFile.contains(ID.toString()) && !logFile.contains("rude") && !logFile.contains(SECRET_NOTE), "request log holds no names and no content");
            check(log.stream().allMatch(e -> e.time() > 0), "every entry has a time");
            check(Files.readAllLines(env.dir.resolve("features/gdpr/requests.jsonl")).size() >= 4, "append only file");
            System.out.println("GdprTest: " + preview.sentence());
        } finally {
            env.close();
        }
    }

    private static String auditHashes(Env env) throws Exception {
        StringBuilder out = new StringBuilder();
        try (Connection c = db(env.dir, "audit.db"); Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT id, username, details, entry_hash FROM audit_log ORDER BY id")) {
            while (rs.next()) {
                out.append(rs.getLong(1)).append('|').append(rs.getString(2)).append('|').append(rs.getString(3)).append('|').append(rs.getString(4)).append('\n');
            }
        }
        return out.toString();
    }

    // ------------------------------------------------------------------ options, holds, module, tool

    private static void optionsAndHolds() throws Exception {
        Env env = new Env(false, 2);
        try {
            GdprService service = env.gdpr.service();
            Subject subject = StandardProviders.resolve(env.dir.resolve("playerdata.db"), Subject.parse(NAME));
            // module: every route is main-admin only
            check(env.gdpr.routes().stream().allMatch(r -> r.mainAdminOnly()) && env.gdpr.routes().stream().allMatch(r -> r.permission().startsWith("dash.web.gdpr.")), "all routes are main-admin-only with gdpr permissions");
            check(env.gdpr.routes().stream().filter(r -> r.methods().contains("POST")).count() >= 6 && env.gdpr.navItems().get(0).permission().equals(GdprModule.READ), "mutations are POST");
            check(env.gdpr.apiEndpoints().isEmpty(), "no HTTP API: personal data never leaves through a bearer token");
            FeatureResponse overview = OpsTestKit.call(env.gdpr, "GET", "/gdpr", Map.of(), Map.of());
            check(overview.body().contains("Look up a player") && overview.body().contains("Retention") && overview.body().contains("Not covered") && overview.body().contains("tamper-evident"), "overview page");
            check(overview.body().contains("audit.retention-days") && overview.body().contains("chat-moderation.log-days"), "retention overview with editable settings");
            // lookup shows counts only
            FeatureResponse lookup = OpsTestKit.call(env.gdpr, "POST", "/gdpr/lookup", Map.of(), form("player", NAME));
            check(lookup.body().contains("What is held about this player") && lookup.body().contains("Sessions and addresses") && !lookup.body().contains(SECRET_NOTE) && !lookup.body().contains("203.0.113.10")
                    && !lookup.body().contains("a rude message"), "lookup shows counts, never content");
            check(env.host.audited("GDPR_SUMMARY") && env.host.audit.stream().noneMatch(a -> a.contains(NAME)), "audit line without the name");
            check(OpsTestKit.call(env.gdpr, "POST", "/gdpr/lookup", Map.of(), form("player", "bad name!!")).body().contains("Enter a Minecraft name"), "bad input");
            check(OpsTestKit.call(env.gdpr, "POST", "/gdpr/lookup", Map.of(), form("player", "<script>alert(1)</script>")).body().contains("Enter a Minecraft name") && !OpsTestKit.call(env.gdpr, "POST", "/gdpr/lookup", Map.of(), form("player", "<script>")).body().contains("<script>"), "markup is not accepted as a player");
            // export + download
            check(OpsTestKit.call(env.gdpr, "POST", "/gdpr/export", Map.of(), form("player", NAME, "reason", "")).body().contains("A reason is required"), "export needs a reason");
            FeatureResponse exported = OpsTestKit.call(env.gdpr, "POST", "/gdpr/export", Map.of(), form("player", NAME, "reason", "<b>sar</b> #1", "mask", "1"));
            java.util.regex.Matcher link = java.util.regex.Pattern.compile("/gdpr/download\\?id=([0-9a-f]{36})").matcher(exported.body());
            check(link.find() && exported.body().contains("expires") && env.host.audited("GDPR_EXPORT_CREATED"), "export page with download link");
            FeatureResponse download = OpsTestKit.call(env.gdpr, "GET", "/gdpr/download", form("id", link.group(1)), Map.of());
            check(download.kind() == FeatureResponse.Kind.BINARY && download.body().equals("application/zip") && download.bytes().length > 200 && download.headers().get("content-disposition").contains("attachment")
                    && download.headers().get("content-disposition").contains("dash-export-p-") && !download.headers().get("content-disposition").contains(NAME), "binary zip download with an attachment header and no name in the file name");
            check(unzip(download.bytes()).containsKey("manifest.json") && env.host.audited("GDPR_EXPORT_DOWNLOADED"), "the download is a zip and is audited");
            check(OpsTestKit.call(env.gdpr, "GET", "/gdpr/download", form("id", "0".repeat(36)), Map.of()).status() == 404, "unknown export");
            String overview2 = OpsTestKit.call(env.gdpr, "GET", "/gdpr", Map.of(), Map.of()).body();
            check(overview2.contains("&lt;b&gt;sar&lt;/b&gt;") && !overview2.contains("<b>sar</b>"), "reasons are escaped in the request log");
            // preview page
            FeatureResponse preview = OpsTestKit.call(env.gdpr, "POST", "/gdpr/erase-preview", Map.of(), form("player", NAME, "reason", "gone"));
            check(preview.body().contains("This will delete") && preview.body().contains("ERASE " + NAME) && preview.body().contains("name=\"digest\"") && preview.body().contains("Nothing was changed")
                    && preview.body().contains("legitimate interest"), "preview page with the sentence, the typed phrase and the kept rows with reasons");
            String digest = java.util.regex.Pattern.compile("name=\"digest\" value=\"([0-9a-f]{32})\"").matcher(preview.body()).results().findFirst().get().group(1);
            check(service.summary(subject).total() > 0 && env.host.audited("GDPR_ERASE_PREVIEW"), "preview changed nothing");
            // wrong phrase -> page with the refusal and the plan again
            FeatureResponse wrong = OpsTestKit.call(env.gdpr, "POST", "/gdpr/erase", Map.of(), form("player", NAME, "reason", "gone", "typed", "yes", "digest", digest));
            check(wrong.body().contains("does not match") && service.summary(subject).total() > 0 && env.host.audited("GDPR_ERASE_REFUSED"), "wrong phrase refused and audited");
            // hold through the page
            check(OpsTestKit.call(env.gdpr, "POST", "/gdpr/hold", Map.of(), form("player", NAME, "do", "set", "reason", "")).body().contains("reason is required"), "hold needs a reason");
            check(OpsTestKit.call(env.gdpr, "POST", "/gdpr/hold", Map.of(), form("player", NAME, "do", "set", "reason", "court order")).body().contains("legal hold was set") && env.host.audited("GDPR_HOLD_SET"), "hold set");
            check(OpsTestKit.call(env.gdpr, "GET", "/gdpr", Map.of(), Map.of()).body().contains("court order"), "holds are listed");
            check(OpsTestKit.call(env.gdpr, "POST", "/gdpr/erase", Map.of(), form("player", NAME, "reason", "gone", "typed", "ERASE " + NAME, "digest", digest)).body().contains("legal hold"), "erase refused while the hold exists");
            check(OpsTestKit.call(env.gdpr, "POST", "/gdpr/hold", Map.of(), form("player", NAME, "do", "clear", "reason", "released")).body().contains("cleared") && env.host.audited("GDPR_HOLD_CLEARED"), "hold cleared");
            // also remove server lists: preview digest changes, ban and whitelist go
            FeatureResponse preview2 = OpsTestKit.call(env.gdpr, "POST", "/gdpr/erase-preview", Map.of(), form("player", NAME, "reason", "gone", "serverlists", "1"));
            String digest2 = java.util.regex.Pattern.compile("name=\"digest\" value=\"([0-9a-f]{32})\"").matcher(preview2.body()).results().findFirst().get().group(1);
            check(!digest2.equals(digest) && preview2.body().contains("The ban is lifted"), "removing the server lists changes the plan");
            FeatureResponse erased = OpsTestKit.call(env.gdpr, "POST", "/gdpr/erase", Map.of(), form("player", NAME, "reason", "erasure request", "typed", "ERASE " + NAME, "digest", digest2, "serverlists", "1"));
            check(erased.body().contains("The data was erased") && erased.body().contains("Not signed") && erased.body().contains("matched what was done") && env.host.audited("GDPR_ERASE")
                    && !env.host.notes.isEmpty(), "erased through the page, receipt unsigned without an audit key, staff told");
            check(env.server.lists.entries(subject).isEmpty() && env.server.lists.entries(Subject.parse(BYSTANDER)).size() == 1, "ban and whitelist removed on request, the other player's ban stays");
            java.util.regex.Matcher receiptLink = java.util.regex.Pattern.compile("/gdpr/receipt\\?id=([0-9a-f]{16})").matcher(erased.body());
            check(receiptLink.find(), "receipt link");
            FeatureResponse receipt = OpsTestKit.call(env.gdpr, "GET", "/gdpr/receipt", form("id", receiptLink.group(1)), Map.of());
            check(receipt.kind() == FeatureResponse.Kind.BINARY && receipt.body().equals("application/json") && new String(receipt.bytes(), StandardCharsets.UTF_8).contains("\"signed\":false")
                    && Receipt.verify(new String(receipt.bytes(), StandardCharsets.UTF_8), null) == Receipt.Verdict.UNSIGNED, "unsigned receipt says so");
            check(OpsTestKit.call(env.gdpr, "GET", "/gdpr/receipt", form("id", "0".repeat(16)), Map.of()).status() == 404, "unknown receipt");
            check(env.host.audit.stream().noneMatch(a -> a.contains(NAME) && a.startsWith("GDPR")), "no GDPR audit line contains the name");
            // rate limit: 3 erasures per 10 minutes
            boolean limited = false;
            for (int i = 0; i < 9 && !limited; i++) {
                limited = OpsTestKit.call(env.gdpr, "POST", "/gdpr/erase", Map.of(), form("player", "Nobody" + i, "reason", "r", "typed", "x")).body().contains("Too many erasures");
            }
            check(limited, "erasures are rate limited");
            // retention
            check(OpsTestKit.call(env.gdpr, "POST", "/gdpr/retention", Map.of(), form("key", "audit.retention-days", "value", "90")).body().contains("Saved") && env.host.config.get("audit.retention-days").equals(90L) && env.host.audited("GDPR_RETENTION_CHANGED"), "audit retention can be changed");
            check(OpsTestKit.call(env.gdpr, "POST", "/gdpr/retention", Map.of(), form("key", "features.chat-moderation.log-days", "value", "21")).body().contains("Saved"), "chat log retention can be changed");
            check(OpsTestKit.call(env.gdpr, "POST", "/gdpr/retention", Map.of(), form("key", "audit.retention-days", "value", "99999")).body().contains("Enter 0 to 3650") && env.host.config.get("audit.retention-days").equals(90L), "out of range refused");
            check(OpsTestKit.call(env.gdpr, "POST", "/gdpr/retention", Map.of(), form("key", "web.password", "value", "1")).body().contains("cannot be changed") && !env.host.config.containsKey("web.password"), "only registered retention keys can be written");
            // MCP tool
            ApiKey rootKey = new ApiKey("k1", "h", "t", Set.of(ApiScope.READ_PLAYERS), 0, 0, false, 0, "root", "", List.of(), 0, "", 0);
            ApiKey modKey = new ApiKey("k2", "h", "t", Set.of(ApiScope.READ_PLAYERS), 0, 0, false, 0, "mod", "", List.of(), 0, "", 0);
            McpResult ok = GdprModule.mcpSummary(new McpToolContext(rootKey, "127.0.0.1", null), Map.of("player", BYSTANDER));
            check(!ok.error() && ok.text().contains("totalRows") && ok.text().contains("player-sessions") && !ok.text().contains(BYSTANDER) && !ok.text().contains("198.51.100") && !ok.text().contains("bystander text"), "tool: counts only, no name, no content");
            check(GdprModule.mcpSummary(new McpToolContext(modKey, "127.0.0.1", null), Map.of("player", BYSTANDER)).error(), "tool: tokens of other users are refused");
            check(GdprModule.mcpSummary(new McpToolContext(rootKey, "127.0.0.1", null), Map.of("player", "bad!!")).error() && GdprModule.mcpSummary(new McpToolContext(rootKey, "127.0.0.1", null), Map.of()).error(), "tool: bad input");
            check(env.host.audit.stream().anyMatch(a -> a.contains("via=mcp")), "tool call is audited");
            boolean toolLimited = false;
            for (int i = 0; i < 40 && !toolLimited; i++) {
                toolLimited = GdprModule.mcpSummary(new McpToolContext(rootKey, "127.0.0.1", null), Map.of("player", BYSTANDER)).text().contains("Too many");
            }
            check(toolLimited, "tool is rate limited");
        } finally {
            Env stopped = env;
            stopped.close();
            check(GdprModule.current() == null && GdprRegistry.shared().find("player-profile") == null && AuditRedaction.Holder.current() == null, "providers, redaction and module are removed on disable");
        }
    }

    // ------------------------------------------------------------------ failure inside a store

    private static void rollback() throws Exception {
        Path dir = Files.createTempDirectory("dash-gdpr-rollback");
        try {
            try (Connection c = db(dir, "x.db")) {
                exec(c, "CREATE TABLE a (uuid TEXT, v TEXT)");
                exec(c, "CREATE TABLE b (uuid TEXT, v TEXT)");
                exec(c, "INSERT INTO a VALUES ('" + ID + "', '1')");
                exec(c, "INSERT INTO b VALUES ('" + ID + "', '2')");
            }
            SqlProvider provider = new SqlProvider("rollback-test", "Rollback test", "x", 10, StandardProviders.sqlite(dir.resolve("x.db")),
                    List.of(SqlProvider.Table.delete("a", "a", "v", "uuid = :uuid"), SqlProvider.Table.anonymise("b", "b", "v", "uuid = :uuid", "no_such_column = :token")), List.of());
            GdprRegistry registry = new GdprRegistry();
            registry.register(provider);
            check(provider.count(new Subject(ID.toString(), "")).get("a") == 1, "count");
            Pseudonymless.erase(registry, dir, provider);
            check(scalar(dir, "x.db", "SELECT COUNT(*) FROM a") == 1, "a failed table rolls the whole store back: the delete of table a was undone");
            // a database file that does not exist is not created and counts as empty
            SqlProvider missing = new SqlProvider("missing-test", "Missing", "x", 10, StandardProviders.sqlite(dir.resolve("absent.db")),
                    List.of(SqlProvider.Table.delete("t", "t", "v", "uuid = :uuid")), List.of());
            check(missing.count(new Subject(ID.toString(), "")).get("t") == 0, "a missing table counts as zero");
        } finally {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    /** Runs the erase of one provider the way the service does, through a fresh service in a temp folder. */
    private static final class Pseudonymless {
        static void erase(GdprRegistry registry, Path dir, GdprProvider provider) throws Exception {
            dash.gdpr.Pseudonyms ps = new dash.gdpr.Pseudonyms(new byte[32]);
            GdprService service = new GdprService(registry, ps, new AuditRedaction(dir.resolve("r.txt"), ps), new dash.gdpr.LegalHolds(dir.resolve("h.txt")),
                    new dash.gdpr.RequestLog(dir.resolve("l.jsonl")), () -> null, System::currentTimeMillis, dir.resolve("mod"), 60_000L);
            Subject s = new Subject(ID.toString(), "");
            GdprService.EraseResult result = service.erase(s, new GdprService.Options(false, false), "ERASE " + ID, "", "root", "test");
            check(result.done() && result.plan().hasErrors() && result.message().contains("errors"), "the failure is reported in the receipt, not hidden: " + result.message());
        }
    }

    private static void subjectParsing() {
        check(Subject.parse("Steve") != null && Subject.parse(".BedrockSteve") != null && Subject.parse("Steve_123") != null, "names");
        check(Subject.parse("") == null && Subject.parse("a b") == null && Subject.parse("x".repeat(17)) == null && Subject.parse("<x>") == null && Subject.parse(null) == null && Subject.parse("na;me") == null, "bad names");
        check(Subject.parse("9C1F0A53-0F2E-4A21-8B0E-1D2C3E4F5A6B").uuid().equals("9c1f0a53-0f2e-4a21-8b0e-1d2c3e4f5a6b") && Subject.parse("9c1f0a530f2e4a218b0e1d2c3e4f5a6b").uuid().equals("9c1f0a53-0f2e-4a21-8b0e-1d2c3e4f5a6b"), "uuid with and without hyphens");
        check(new Subject("not-a-uuid", "x").uuid().isEmpty() && new Subject(null, null).name().isEmpty(), "invalid parts become empty");
        dash.gdpr.Pseudonyms ps = new dash.gdpr.Pseudonyms(new byte[32]);
        check(ps.hash("Alex").equals(ps.hash(" alex ")) && !ps.hash("Alex").equals(new dash.gdpr.Pseudonyms("0123456789abcdef0123".getBytes()).hash("Alex")), "identifier hash is case-insensitive and keyed");
        boolean refused = false;
        try {
            new dash.gdpr.Pseudonyms(new byte[4]);
        } catch (IllegalArgumentException ex) {
            refused = true;
        }
        check(refused, "a short key is refused");
    }
}
