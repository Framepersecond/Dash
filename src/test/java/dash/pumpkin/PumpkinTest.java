package dash.pumpkin;

import dash.mcp.McpJson;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** The Pumpkin support without a Pumpkin server: configuration, protocol, command rules and the page. */
public final class PumpkinTest {
    private PumpkinTest() {
    }

    public static void run() throws Exception {
        toml();
        management();
        commands();
        stop();
        answers();
        protocol();
        page();
        pluginCheck();
        pluginIndex();
        pluginWatch();
        check(!Pumpkin.active(), "a normal server is not taken for Pumpkin");
        System.out.println("Pumpkin tests passed");
    }

    private static void toml() throws IOException {
        String text = "white_list = false # who may join\r\n\r\n[networking.java]\r\nmotd = \"a \\\"b\\\" # c\" # shown\r\nmax_players = 1_000\r\nonline_mode=true\r\n[networking.bedrock]\r\nmotd = 'x'\r\n";
        PumpkinToml t = PumpkinToml.parse(text);
        check(t.toString().equals(text), "an unchanged file stays byte for byte the same");
        check(t.get("networking.java", "motd", "").equals("a \"b\" # c"), "a hash inside quotes belongs to the value");
        check(t.getInt("networking.java", "max_players", 0) == 1000, "numbers with separators are read");
        check(t.get("networking.bedrock", "motd", "").equals("x"), "sections are kept apart");
        check(!t.getBoolean("", "white_list", true), "values above the first section are read");
        check(t.get("", "motd", null) == null, "a key of a section is not found at the top");
        t.set("", "white_list", true).set("networking.java", "motd", "§a\"q\"\\\nend");
        check(t.toString().startsWith("white_list = true # who may join\r\n"), "comments survive a change");
        check(t.toString().contains(" # shown\r\n"), "comments after text survive a change");
        check(PumpkinToml.parse(t.toString()).get("networking.java", "motd", "").equals("§a\"q\"\\\nend"), "text comes back as it was written");
        check(t.toString().split("\r\n", -1).length == text.split("\r\n", -1).length, "a line break in a value never adds a line");
        t.set("networking.java", "view_distance", 8).set("new.part", "on", true);
        check(t.getInt("networking.java", "view_distance", 0) == 8 && t.getInt("networking.bedrock", "view_distance", 0) == 0, "a missing key is added to its section");
        check(t.getBoolean("new.part", "on", false), "a missing section is added");
        Path dir = Files.createTempDirectory("dash-toml");
        Path file = dir.resolve("pumpkin.toml");
        Files.writeString(file, text);
        t.write(file);
        check(Files.readString(file).equals(t.toString()), "the file is replaced");
        try (var left = Files.list(dir)) {
            check(left.count() == 1, "no temporary file stays");
        }
        Files.delete(file);
        Files.delete(dir);
    }

    private static void management() {
        PumpkinToml t = PumpkinToml.parse("[networking.management]\nenabled = false\naddress = \"0.0.0.0:25585\"\nsecret = \"\"\n");
        check(Pumpkin.endpoint(t) == null, "no connection while it is off");
        Pumpkin.enableManagement(t);
        PumpkinRpc.Endpoint e = Pumpkin.endpoint(t);
        check(e != null && e.secret().matches("[A-Za-z0-9]{40}"), "a random secret is made");
        check(e.host().equals("127.0.0.1") && e.port() == 25585, "the own computer is asked");
        Pumpkin.enableManagement(t);
        check(Pumpkin.endpoint(t).secret().equals(e.secret()), "an existing secret stays");
        PumpkinToml empty = PumpkinToml.parse("");
        Pumpkin.enableManagement(empty);
        check(empty.get("networking.management", "address", "").equals("127.0.0.1:25585"), "only this computer can reach it by default");
    }

    private static void stop() throws IOException {
        Path folder = Files.createTempDirectory("dash-stop");
        try {
            check(PumpkinStop.newest(folder) == 0 && PumpkinStop.newest(folder.resolve("none")) == 0, "an empty or missing folder is quiet");
            Path old = Files.writeString(folder.resolve("a"), "x");
            Path fresh = Files.writeString(Files.createDirectory(folder.resolve("b")).resolve("c"), "x");
            Files.setLastModifiedTime(old, java.nio.file.attribute.FileTime.fromMillis(1_000));
            Files.setLastModifiedTime(fresh, java.nio.file.attribute.FileTime.fromMillis(9_000));
            check(PumpkinStop.newest(folder) == 9_000, "the last written file of all folders counts");
        } finally {
            try (var all = Files.walk(folder)) {
                all.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        for (String effect : PumpkinItems.UNSAFE) {
            check(dash.modules.ModulePlatform.EFFECTS.contains(effect), "a step with this name exists: " + effect);
        }
    }

    private static void commands() {
        for (String c : List.of("ban Steve", "/ban Steve", "minecraft:ban Steve", "stop", "whitelist on", "give Steve stone", "minecraft:tp a b")) {
            check(PumpkinCommands.kind(c) == PumpkinCommands.Kind.TRANSLATED, "Dash carries out " + c);
        }
        for (String c : List.of("effect give Steve speed", "minecraft:summon pig", "ban-ip 1.2.3.4")) {
            check(PumpkinCommands.kind(c) == PumpkinCommands.Kind.UNREACHABLE, "refused: " + c);
        }
        check(PumpkinCommands.kind("dash reload") == PumpkinCommands.Kind.PLUGIN, "commands of plugins run as before");
        check(PumpkinCommands.arguments(" ban  Steve bad  words ").equals(List.of("Steve", "bad", "words")), "arguments are split");
        check(PumpkinCommands.ticks("day") == 1000 && PumpkinCommands.ticks("10s") == 200 && PumpkinCommands.ticks("0.5d") == 12000
                && PumpkinCommands.ticks("6000") == 6000 && PumpkinCommands.ticks("-1") == -1 && PumpkinCommands.ticks("x") == -1, "times are read");
    }

    private static void answers() {
        String id = "069a79f4-44e9-4726-a5be-fca90e38aaf5";
        List<Pumpkin.Ban> bans = Pumpkin.bans(McpJson.parse("[{\"player\":{\"id\":\"" + id + "\",\"name\":\"Notch\"},\"reason\":\"r\",\"source\":\"s\",\"expires\":\"2030-01-01T00:00:00+00:00\"},{\"player\":{\"id\":\"broken\"}},{}]"));
        check(bans.size() == 1 && bans.get(0).name().equals("Notch") && bans.get(0).expires() == 1893456000000L, "bans are read, broken entries are skipped");
        check(Pumpkin.bans(null).isEmpty() && Pumpkin.named("text").isEmpty(), "unexpected answers are empty lists");
        List<Pumpkin.Rule> rules = Pumpkin.rules(McpJson.parse("[{\"key\":\"minecraft:keep_inventory\",\"type\":\"boolean\",\"value\":\"true\"},{\"key\":\"random_tick_speed\",\"type\":\"integer\",\"value\":\"3\"}]"));
        check(rules.get(0).key().equals("keep_inventory") && !rules.get(0).integer() && rules.get(1).integer(), "gamerules are read");
        check(Pumpkin.offlineId("Notch").toString().equals("b50ad385-829d-3141-a216-7e7d7539ba7f"), "ids of offline mode match the game");
    }

    private static void protocol() throws Exception {
        PumpkinRpc rpc = new PumpkinRpc();
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            Thread thread = new Thread(() -> serve(server), "fake-pumpkin");
            thread.setDaemon(true);
            thread.start();
            PumpkinRpc.Endpoint good = new PumpkinRpc.Endpoint("127.0.0.1", server.getLocalPort(), "right");
            check("minecraft:echo".equals(rpc.call(good, "minecraft:echo", Map.of("a", "ä"))), "an answer finds its call although a notification comes first");
            check("minecraft:again".equals(rpc.call(good, "minecraft:again", null)), "the connection is used again");
            try {
                rpc.call(good, "minecraft:refuse", null);
                check(false, "a refused call must fail");
            } catch (PumpkinRpc.Refused ex) {
                check(ex.getMessage().equals("not like this"), "the reason of the server is kept");
            }
            try {
                rpc.call(good, "minecraft:close", null);
                check(false, "a lost connection must fail");
            } catch (IOException ex) {
                check(!(ex instanceof PumpkinRpc.Refused), "a lost connection is no refusal");
            }
            check("minecraft:back".equals(rpc.call(good, "minecraft:back", null)), "it connects again after a lost connection");
            try {
                rpc.call(new PumpkinRpc.Endpoint("127.0.0.1", server.getLocalPort(), "wrong"), "minecraft:echo", null);
                check(false, "a wrong secret must fail");
            } catch (IOException ex) {
                check(!String.valueOf(ex.getMessage()).contains("wrong"), "the secret is never part of a message");
            }
            long start = System.nanoTime();
            try {
                rpc.call(good, "minecraft:echo", null);
                check(false, "calls pause after a failed connection");
            } catch (IOException ex) {
                check(System.nanoTime() - start < 500_000_000L, "a pause does not make anybody wait");
            }
            rpc.retryNow();
            check("minecraft:echo".equals(rpc.call(good, "minecraft:echo", null)), "a new attempt can be asked for");
        } finally {
            rpc.close();
        }
    }

    private static void serve(ServerSocket server) {
        while (!server.isClosed()) {
            try (Socket socket = server.accept()) {
                DataInputStream in = new DataInputStream(socket.getInputStream());
                OutputStream out = socket.getOutputStream();
                StringBuilder head = new StringBuilder();
                while (head.indexOf("\r\n\r\n") < 0) {
                    head.append((char) in.readUnsignedByte());
                }
                if (!head.toString().contains("Bearer right")) {
                    out.write("HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    continue;
                }
                String key = head.toString().split("(?i)sec-websocket-key: ")[1].split("\r\n")[0];
                String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
                out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: " + accept + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                while (true) {
                    in.readUnsignedByte();
                    int length = in.readUnsignedByte() & 0x7f;
                    length = length == 126 ? in.readUnsignedShort() : length;
                    byte[] mask = in.readNBytes(4);
                    byte[] data = in.readNBytes(length);
                    for (int i = 0; i < data.length; i++) {
                        data[i] ^= mask[i % 4];
                    }
                    Map<String, Object> request = McpJson.parseObject(new String(data, StandardCharsets.UTF_8));
                    String method = String.valueOf(request.get("method"));
                    if (method.equals("minecraft:close")) {
                        break;
                    }
                    send(out, "{\"jsonrpc\":\"2.0\",\"method\":\"minecraft:notification/players/joined\"}");
                    send(out, McpJson.write(method.equals("minecraft:refuse")
                            ? McpJson.obj("jsonrpc", "2.0", "id", request.get("id"), "error", McpJson.obj("code", -32602, "message", "Invalid params", "data", "not like this"))
                            : McpJson.obj("jsonrpc", "2.0", "id", request.get("id"), "result", method)));
                }
            } catch (Exception ex) {
                // the client went away; wait for the next one
            }
        }
    }

    private static void send(OutputStream out, String text) throws IOException {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        out.write(0x81);
        if (data.length < 126) {
            out.write(data.length);
        } else {
            out.write(126);
            out.write(data.length >> 8);
            out.write(data.length & 0xff);
        }
        out.write(data);
        out.flush();
    }

    private static void page() {
        String off = PumpkinModule.render(Pumpkin.State.OFF, true, 0, null, null);
        check(off.contains("Not connected") && off.contains("action=\"/pumpkin/connect\""), "the main admin can connect");
        check(!PumpkinModule.render(Pumpkin.State.OFF, false, 0, null, null).contains("/pumpkin/connect"), "others cannot");
        check(!PumpkinModule.render(Pumpkin.State.CONNECTED, true, 0, null, null).contains("/pumpkin/connect"), "nothing to do when connected");
        check(!PumpkinModule.render(Pumpkin.State.OFF, true, 0, "hacked", "<b>").contains("hacked"), "text from the address is not shown");
        check(PumpkinModule.render(Pumpkin.State.WAITING, true, 0, PumpkinModule.SAVED, null).contains("Saved."), "the result is shown");
    }

    /** A jar with a plugin.yml and one class file that contains the given names. */
    private static Path jar(Path file, String descriptor, String yml, int java, String names) throws IOException {
        try (var zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(file))) {
            zip.putNextEntry(new java.util.zip.ZipEntry(descriptor));
            zip.write(yml.getBytes(StandardCharsets.UTF_8));
            zip.putNextEntry(new java.util.zip.ZipEntry("x/Main.class"));
            zip.write(new byte[] {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 0, 0, 0, (byte) (java + 44)});
            zip.write(names.getBytes(StandardCharsets.UTF_8));
        }
        return file;
    }

    private static void clean(Path folder) throws IOException {
        try (var all = Files.walk(folder)) {
            all.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private static void pluginIndex() throws IOException {
        byte[] core = PumpkinCore.processor();
        check(new String(core, java.nio.charset.StandardCharsets.ISO_8859_1).contains("isTickThread") && core[0] == (byte) 0xCA, "the class for the menus is made");
        String h = "0123456789abcdef01234567";
        var index = PluginIndex.read(new java.io.BufferedReader(new java.io.StringReader("# note\nGood\t" + h + "\tW\tVault\nbad\t1" + h.substring(1) + "\tNp\t\nlost\t2" + h.substring(1)
                + "\tD\tCitizens\nbroken\tx\tW\t\nodd\t3" + h.substring(1) + "\tZ\t\nshort\n")));
        check(index.size() == 3 && index.working() == 1, "lines that make no sense are left out");
        var good = index.file(h.toUpperCase(java.util.Locale.ROOT) + "f".repeat(104));
        check(good != null && good.slug().equals("Good") && index.file("ab") == null && index.file(null) == null, "a file is found by its checksum");
        check(index.chipOf("x", h + "0").label().equals("Tested automatically") && index.chipOf("lost", "").label().equals("Other version tested") && index.chipOf("x", "") == null, "the chip of a card");
        check(PluginIndex.notes(index.project("bad")).equals(List.of(PluginIndex.FAILS, PluginIndex.PAPER)), "trouble on Paper too is not Pumpkin's fault");
        var shipped = PluginIndex.get();
        check(shipped.size() > 2000 && shipped.working() > shipped.size() / 2, "the list comes with Dash");
        Path dir = Files.createTempDirectory("dash-index");
        try {
            Path f = dir.resolve("a.jar");
            jar(f, "plugin.yml", "name: Deep\ndepend: [Citizens]\n", 21, "net/minecraft/server");
            var none = java.util.Set.<String>of();
            var has = java.util.Set.of("vault", "citizens");
            var r = PluginCheck.check(f, has, 25, "26.3", good, good);
            check(r.level() == PluginCheck.Level.GOOD && r.tested() && r.notes().equals(List.of(PluginIndex.WORKS)), "what was seen counts more than a guess");
            check(PluginCheck.check(f, java.util.Set.of("citizens"), 25, "26.3", good, good).notes().equals(List.of(PluginIndex.WORKS, "In the test it needed the plugin Vault.")), "the plugin it asked for is named");
            r = PluginCheck.check(f, none, 25, "26.3", index.project("lost"), null);
            check(r.level() == PluginCheck.Level.BAD && !r.tested() && r.notes().equals(List.of("It needs the plugin Citizens, which was not available for this Minecraft version.", PluginCheck.INTERNAL)), "a missing plugin is named once");
            check(PluginCheck.check(f, has, 25, "26.3", index.project("lost"), null).notes().equals(List.of(PluginCheck.INTERNAL)), "with the plugin there only the guess is left");
            check(PluginCheck.check(f, has, 25, "26.3", index.project("bad"), null).level() == PluginCheck.Level.CARE, "it may only need to be set up");
            check(PluginCheck.check(f, has, 25, "26.3", null, good).notes().equals(List.of(PluginIndex.OTHER, PluginCheck.INTERNAL)), "another version is called that");
        } finally {
            try (var all = Files.walk(dir)) {
                all.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private static void pluginCheck() throws IOException {
        Path dir = Files.createTempDirectory("dash-check");
        try {
            Path f = dir.resolve("a.jar");
            var r = PluginCheck.check(jar(f, "plugin.yml", "name: Quiet\nversion: '1.0' # first\n", 21, "org/bukkit/Bukkit"), java.util.Set.of(), 25, "26.3");
            check(r.level() == PluginCheck.Level.GOOD && r.name().equals("Quiet") && r.version().equals("1.0") && r.notes().equals(List.of(PluginCheck.CLEAN)), "nothing suspicious");
            check(PluginCheck.check(jar(f, "plugin.yml", "name: Deep\n", 21, "net/minecraft/server"), java.util.Set.of(), 25, "26.3").level() == PluginCheck.Level.CARE, "internal parts");
            check(PluginCheck.check(jar(f, "plugin.yml", "name: Mobs\n", 21, "org/bukkit/World spawnEntity"), java.util.Set.of(), 25, "26.3").notes().contains(PluginCheck.CREATES), "creates monsters");
            check(PluginCheck.check(jar(f, "plugin.yml", "name: Worlds\n", 21, "org/bukkit/WorldCreator"), java.util.Set.of(), 25, "26.3").level() == PluginCheck.Level.BAD, "creates worlds");
            check(PluginCheck.check(jar(f, "plugin.yml", "name: New\n", 26, ""), java.util.Set.of(), 25, "26.3").notes().equals(List.of("It needs Java 26, but Pumpkin runs its plugins on Java 25.")), "newer Java");
            check(PluginCheck.check(jar(f, "plugin.yml", "name: New\napi-version: 27.1\n", 21, ""), java.util.Set.of(), 25, "26.3").level() == PluginCheck.Level.BAD, "newer game");
            check(!PluginCheck.newer("1.21", "26.3") && !PluginCheck.newer("26.3", "26.3") && PluginCheck.newer("26.4", "26.3.1") && !PluginCheck.newer("none", "1"), "versions");
            var guard = jar(f, "plugin.yml", "name: Guard\ndepend: [WorldEdit, \"Vault\"]\n", 21, "");
            check(PluginCheck.check(guard, java.util.Set.of("vault"), 25, "26.3").notes().equals(List.of("It needs the plugin WorldEdit, which is not installed.")), "a missing plugin is named");
            check(PluginCheck.check(guard, java.util.Set.of("vault", "worldedit"), 25, "26.3").level() == PluginCheck.Level.GOOD, "all there");
            var known = PluginCheck.check(jar(f, "plugin.yml", "name: WorldEdit\n", 21, "net/minecraft/server"), java.util.Set.of(), 25, "26.3");
            check(known.tested() && known.level() == PluginCheck.Level.GOOD && known.notes().equals(List.of(PluginCheck.TESTED)), "a tried plugin needs no guess");
            check(PluginCheck.known("worldedit") && !PluginCheck.known("x") && !PluginCheck.known(null), "known before the download");
            check(PluginCheck.list("depend:\n  - A\n  - 'B'\nmain: x\n", "depend").equals(List.of("A", "B")) && PluginCheck.list("depend: [A,\n B]\n", "depend").equals(List.of("A", "B"))
                    && PluginCheck.list("softdepend: [A]\n", "depend").isEmpty(), "both ways to write a list");
            check(PluginCheck.paperDepends("name: x\ndependencies:\n  bootstrap:\n    Q:\n      load: BEFORE\n  server:\n    A:\n      load: BEFORE\n      required: true\n    B:\n      required: false\n    C:\n      load: AFTER\nother: 1\n")
                    .equals(List.of("A", "C")), "dependencies of Paper plugins");
            Files.writeString(f, "no zip");
            try {
                PluginCheck.check(f, java.util.Set.of(), 25, "26.3");
                check(false, "a broken file must fail");
            } catch (IOException expected) {
                // as it should
            }
            String json = PumpkinStore.json(new PluginCheck.Result("a\"<b", "1", PluginCheck.Level.CARE, false, List.of("x\"y")));
            check(McpJson.parse(json) instanceof Map<?, ?> m && m.get("name").equals("a\"<b") && m.get("level").equals("CARE") && !json.contains("<"), "the answer is valid JSON");
        } finally {
            clean(dir);
        }
        check(PumpkinStore.slashes("/set stone", "set"::equals).equals("//set stone") && PumpkinStore.slashes("/undo", "undo"::equals).equals("//undo"), "the second slash comes back");
        check(PumpkinStore.slashes("/size", l -> false).equals("/size") && PumpkinStore.slashes("//set", l -> true).equals("//set") && PumpkinStore.slashes("/", l -> true).equals("/"), "other commands stay");
    }

    private static void pluginWatch() throws IOException {
        Path root = Files.createTempDirectory("dash-watch");
        try {
            Path plugins = Files.createDirectories(root.resolve("plugins"));
            Path data = Files.createDirectories(plugins.resolve("Dash"));
            Files.createDirectories(root.resolve("logs"));
            jar(plugins.resolve("dash.jar"), "plugin.yml", "name: Dash\n", 21, "");
            for (String n : List.of("Fine", "Loud", "Dead", "Fresh")) {
                jar(plugins.resolve(n + ".jar"), "plugin.yml", "name: " + n + "\n", 21, "");
                Files.setLastModifiedTime(plugins.resolve(n + ".jar"), java.nio.file.attribute.FileTime.fromMillis(n.equals("Fresh") ? 9_000_000 : 1_000_000));
            }
            Files.setLastModifiedTime(plugins.resolve("dash.jar"), java.nio.file.attribute.FileTime.fromMillis(1_000_000));
            Files.writeString(root.resolve("logs/console.log"), "x ERROR Could not pass event PlayerJoinEvent to Loud v1\njava.lang.IllegalStateException: oh\n\tat a.b\nERROR Could not pass event E to Loud v1\n"
                    + "ERROR Error occurred while enabling Dead v1.0 (Is it up to date?)\njava.lang.Error: no\n");
            Files.writeString(data.resolve(PluginWatch.MARK), "");
            PluginWatch.settled(plugins, data, 5_000_000);
            String good = Files.readString(data.resolve(PluginWatch.GOOD));
            check(!Files.exists(data.resolve(PluginWatch.MARK)) && good.contains(Files.size(plugins.resolve("Fine.jar")) + " Fine.jar\n") && !good.contains("Fresh"), "only jars the server was started with are good");
            var loaded = List.of(new PluginWatch.Loaded("Dash", true), new PluginWatch.Loaded("Fine", true), new PluginWatch.Loaded("Loud", true), new PluginWatch.Loaded("Dead", false));
            Files.createDirectories(plugins.resolve(PluginWatch.ASIDE_DIR));
            jar(plugins.resolve(PluginWatch.ASIDE_DIR).resolve("Bad.jar"), "plugin.yml", "name: <Bad>\n", 21, "");
            var items = PluginWatch.items(root, 5_000_000, loaded, 25, "26.3");
            check(items.stream().map(i -> i.name() + "=" + i.state()).toList().equals(List.of("<Bad>=ASIDE", "Dead=OFF", "Fine=RUNS", "Fresh=NEW", "Loud=ERRORS")), "states: " + items);
            check(items.get(4).errors() == 2 && items.get(4).firstError().equals("java.lang.IllegalStateException: oh"), "errors are counted with their cause");
            String html = PumpkinStore.card(items, true);
            check(html.contains("action=\"/pumpkin/retry\"") && html.contains("&lt;Bad&gt;") && !html.contains("<Bad>") && html.contains("2 errors since the start"), "the list");
            check(!PumpkinStore.card(items, false).contains("/pumpkin/retry"), "only with the permission");
            check(!PluginWatch.retry(root, "../set-aside/Bad.jar") && !PluginWatch.retry(root, null) && !PluginWatch.remove(root, "../Fine.jar") && Files.exists(plugins.resolve("Fine.jar")), "no other files");
            check(PluginWatch.retry(root, "Bad.jar") && Files.exists(plugins.resolve("Bad.jar")), "another try");
            check(!PluginWatch.guarded(root), "no start script");
            Files.writeString(root.resolve("start.sh"), "x " + PluginWatch.MARK);
            check(PluginWatch.guarded(root), "the script of NeoDash");
            check(PumpkinStore.notice(true).contains(PumpkinStore.NOTICE_TITLE) && PumpkinStore.notice(false).contains("NeoDash"), "the notice");
        } finally {
            clean(root);
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }
}
