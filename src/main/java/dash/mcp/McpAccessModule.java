package dash.mcp;

import dash.api.ApiScope;
import dash.api.ApiTokenPolicy;
import dash.adm.SecUi;
import dash.feature.FeatureHost;
import dash.feature.FeatureModule;
import dash.feature.FeatureRequest;
import dash.feature.FeatureResponse;
import dash.web.M3;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The "AI access" page: where a human connects an AI assistant to Dash through MCP (platform free, host services only).
 *
 * <ul>
 *   <li>the endpoint address and copy-and-paste connection snippets for common clients (the token itself is never shown here);</li>
 *   <li>token presets "MCP read-only" and "MCP operator" that post to the normal token creation of <i>API access</i>
 *       (same rules: nobody can pick more than their own rights);</li>
 *   <li>the tool list with its scope, behaviour and a per-tool switch;</li>
 *   <li>the last {@value McpState#LOG_SIZE} calls and the kill switch.</li>
 * </ul>
 * Anybody with {@value #PERMISSION} sees the page; only the <b>main admin</b> switches MCP on or off, switches tools and
 * edits the allowed origins. MCP is off until the main admin switches it on.
 */
public final class McpAccessModule implements FeatureModule {

    public static final String ID = "ai-access";
    public static final String PERMISSION = "dash.web.mcp.read";
    public static final String PAGE = "/ai-access";
    public static final String ACTION_SWITCH = "mcp_switch";
    public static final String ACTION_TOOL = "mcp_tool_toggle";
    public static final String ACTION_ORIGINS = "mcp_origins_save";

    static final List<ApiScope> PRESET_READ_ONLY = List.of(ApiScope.READ_STATUS, ApiScope.READ_CONSOLE, ApiScope.READ_PLAYERS,
            ApiScope.READ_GUARDIAN, ApiScope.READ_INTELLIGENCE, ApiScope.READ_BACKUPS, ApiScope.READ_TICKETS);
    static final List<ApiScope> PRESET_OPERATOR = List.of(ApiScope.READ_STATUS, ApiScope.READ_CONSOLE, ApiScope.READ_PLAYERS,
            ApiScope.READ_GUARDIAN, ApiScope.READ_INTELLIGENCE, ApiScope.READ_BACKUPS, ApiScope.READ_TICKETS, ApiScope.READ_FILES,
            ApiScope.READ_AUDIT, ApiScope.WRITE_CONSOLE, ApiScope.WRITE_PLAYERS, ApiScope.WRITE_AUTOPILOT, ApiScope.WRITE_BACKUPS,
            ApiScope.WRITE_TICKETS);

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC);

    private volatile FeatureHost host;
    private volatile McpState state;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "AI access";
    }

    @Override
    public void onEnable(FeatureHost host) {
        this.host = host;
        this.state = McpState.forDir(mcpDir(host.dataDir()));
    }

    /** The folder of the switches file; the platform handler must use the same one. */
    public static java.nio.file.Path mcpDir(java.nio.file.Path dataDir) {
        return dataDir.resolve("mcp");
    }

    @Override
    public List<Route> routes() {
        return List.of(Route.get(PAGE, PERMISSION, r -> FeatureResponse.page("AI access", page(r))));
    }

    @Override
    public List<Action> actions() {
        return List.of(
                Action.of(ACTION_SWITCH, PERMISSION, this::switchMcp).adminOnly(),
                Action.of(ACTION_TOOL, PERMISSION, this::toggleTool).adminOnly(),
                Action.of(ACTION_ORIGINS, PERMISSION, this::saveOrigins).adminOnly());
    }

    @Override
    public List<NavItem> navItems() {
        return List.of(NavItem.of("AI access", PAGE, "smart_toy", PERMISSION).inGroup("Admin"));
    }

    @Override
    public List<String> translations() {
        return TEXTS;
    }

    // ------------------------------------------------------------------ actions

    private ActionResult switchMcp(FeatureRequest request) {
        boolean enable = "1".equals(request.form("enable"));
        state.setEnabled(enable);
        host.audit(enable ? "MCP_SWITCH_ON" : "MCP_SWITCH_OFF", "mcp.enabled=" + enable, request.user(), request.clientIp());
        return ActionResult.ok(enable ? "AI access is on." : "AI access is off. All MCP calls are refused.");
    }

    private ActionResult toggleTool(FeatureRequest request) {
        String name = request.form("tool") == null ? "" : request.form("tool");
        boolean known = McpStandardTools.all().stream().anyMatch(tool -> tool.name().equals(name));
        if (!known) {
            return ActionResult.failed("Unknown tool.");
        }
        boolean enable = "1".equals(request.form("enable"));
        state.setToolEnabled(name, enable);
        host.audit("MCP_TOOL_SWITCH", "tool=" + name + " enabled=" + enable, request.user(), request.clientIp());
        return ActionResult.ok(enable ? "Tool switched on." : "Tool switched off.");
    }

    private ActionResult saveOrigins(FeatureRequest request) {
        String raw = request.form("origins") == null ? "" : request.form("origins");
        List<String> origins = new ArrayList<>();
        for (String part : raw.split("[,\\s]+")) {
            if (part.isBlank()) {
                continue;
            }
            String normalized = McpHttpHandler.normalizeOrigin(part);
            if (normalized == null || part.length() > 200) {
                return ActionResult.failed("\"" + clip(part) + "\" is not a valid origin. Use the form https://example.com or http://localhost:6274.");
            }
            origins.add(normalized);
            if (origins.size() > 16) {
                return ActionResult.failed("At most 16 origins can be listed.");
            }
        }
        state.setAllowedOrigins(origins);
        host.audit("MCP_ORIGINS", "origins=" + origins.size(), request.user(), request.clientIp());
        return ActionResult.ok("Allowed origins saved.");
    }

    // ------------------------------------------------------------------ page

    private ApiTokenPolicy.Rights rights() {
        FeatureHost h = host;
        return new ApiTokenPolicy.Rights() {
            @Override
            public boolean isMainAdmin(String user) {
                return h.isMainAdmin(user);
            }

            @Override
            public boolean has(String user, String permission) {
                return h.hasPermission(user, permission);
            }
        };
    }

    private String page(FeatureRequest request) {
        FeatureHost h = host;
        McpState s = state;
        if (h == null || s == null) {
            return SecUi.page("ai", SecUi.note("info", "info", "This section is not available right now."));
        }
        String user = request.user();
        boolean main = h.isMainAdmin(user);
        String panelUrl = h.configString("panel-url", "").trim();
        while (panelUrl.endsWith("/")) {
            panelUrl = panelUrl.substring(0, panelUrl.length() - 1);
        }
        String url = panelUrl.isEmpty() ? "{{URL}}" : panelUrl + McpHttpHandler.PATH;

        StringBuilder html = new StringBuilder(32_000).append(SecUi.open("ai"));
        html.append(statusSection(s, main));
        html.append("<div class=\"sx-cols\"><div class=\"sx-stack\">");
        html.append(endpointSection(url));
        html.append(toolSection(s, main));
        html.append("</div><aside class=\"sx-stack\">");
        html.append(presetSection(user));
        html.append(originSection(s, main));
        html.append(logSection(s));
        html.append("</aside></div><script>").append(SCRIPT).append("</script>").append(SecUi.close());
        return html.toString();
    }

    private String statusSection(McpState s, boolean main) {
        String body;
        if (main) {
            body = s.enabled()
                    ? M3.actionForm(ACTION_SWITCH, null, SecUi.button("danger", "emergency_home", "Switch off now",
                            M3.confirm("emergency_home", "Switch AI access off?",
                                    "Every assistant is cut off at once. Tokens stay valid for the normal API.", "Switch off", true)),
                            "enable", "0")
                    : M3.actionForm(ACTION_SWITCH, null, SecUi.button("filled", "toggle_on", "Switch AI access on", null), "enable", "1");
        } else {
            body = "<p class=\"sx-small\">Only the main admin can switch AI access on or off.</p>";
        }
        int tools = 0;
        int total = 0;
        for (McpTool tool : McpStandardTools.all()) {
            total++;
            if (s.toolEnabled(tool.name())) {
                tools++;
            }
        }
        String stats = SecUi.stat(tools + " / " + total, "Tools on", "") + SecUi.stat(Integer.toString(s.calls().size()), "Recent calls", "");
        SecUi.heroArt("network");
        return SecUi.hero(s.enabled() ? "ok" : "warn", s.enabled() ? "smart_toy" : "block", 1, "AI access",
                s.enabled() ? "Assistants can use this panel" : "AI access is off",
                s.enabled() ? "AI access is on. Assistants with a valid API token can use the tools below."
                        : "AI access is off. Nothing can connect until the main admin switches it on.",
                body, stats);
    }

    private String endpointSection(String url) {
        StringBuilder body = new StringBuilder();
        body.append("<p class=\"sx-note\">The MCP endpoint (Streamable HTTP, JSON-RPC 2.0). Assistants connect with an API token as a bearer token; the token is never shown on this page.</p>");
        body.append("<div data-sx-tabs><div class=\"sx-tabs\" role=\"tablist\">")
                .append(tab("url", "Address")).append(tab("json", "JSON configuration")).append(tab("cli", "Claude Code")).append(tab("curl", "curl")).append("</div>")
                .append(pane("url", codeBlock("mcp-url", "Endpoint address", url)))
                .append(pane("json", codeBlock("mcp-json", "JSON configuration (Claude Desktop, Cursor and other clients that read mcpServers)",
                        "{\n  \"mcpServers\": {\n    \"dash\": {\n      \"type\": \"http\",\n      \"url\": \"" + url
                                + "\",\n      \"headers\": { \"Authorization\": \"Bearer <YOUR_TOKEN>\" }\n    }\n  }\n}")))
                .append(pane("cli", codeBlock("mcp-cli", "Claude Code",
                        "claude mcp add --transport http dash " + url + " --header \"Authorization: Bearer <YOUR_TOKEN>\"")))
                .append(pane("curl", codeBlock("mcp-curl", "curl: list the tools",
                        "curl -s " + url + " \\\n  -H \"Authorization: Bearer <YOUR_TOKEN>\" \\\n  -H \"Content-Type: application/json\" \\\n"
                                + "  -H \"Accept: application/json, text/event-stream\" \\\n  -d '{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}'")))
                .append("</div>");
        return SecUi.card("link", "Connect an assistant", "info", null, body.toString());
    }

    private static String tab(String id, String label) {
        return "<button type=\"button\" role=\"tab\" class=\"sx-tab\" data-sx-tab=\"" + id + "\" aria-selected=\"false\">" + M3.esc(label) + "</button>";
    }

    private static String pane(String id, String html) {
        return "<div data-sx-pane=\"" + id + "\" role=\"tabpanel\">" + html + "</div>";
    }

    private static String codeBlock(String id, String title, String text) {
        return "<div class=\"sx-snip\"><div class=\"top\"><b>" + M3.esc(title) + "</b>"
                + SecUi.smallButton("tonal", "content_copy", "Copy", "type=\"button\" data-mcp-copy=\"" + id + "\" aria-label=\"" + M3.esc("Copy: " + title) + "\"")
                + "</div><pre class=\"sx-code\"><code id=\"" + id + "\" class=\"mcp-snip\" tabindex=\"0\">" + M3.esc(text) + "</code></pre></div>";
    }

    private String presetSection(String user) {
        ApiTokenPolicy.Rights rights = rights();
        StringBuilder body = new StringBuilder("<p class=\"sx-note\">Create a token for an assistant in one step. It acts as you and can never do more than your own account may do. It is shown once.</p>")
                .append("<div class=\"sx-stack tight\">")
                .append(presetCard("read", "MCP read-only", "Look but do not touch: status, console, players, Guardian, Intelligence, backups and tickets. Nothing can be changed.",
                        PRESET_READ_ONLY, user, rights))
                .append(presetCard("operator", "MCP operator", "Everything read-only plus files and the audit log, and the actions: console commands, kick, ban, whitelist, Autopilot approvals, backups and tickets. Write scopes need the right to create write tokens.",
                        PRESET_OPERATOR, user, rights))
                .append("</div><div class=\"sx-actions\">").append(SecUi.link("outline", "key", "Manage API tokens", "/api-access", null)).append("</div>");
        return SecUi.card("vpn_key", "Token shortcut", "sec", null, body.toString());
    }

    private String presetCard(String id, String title, String text, List<ApiScope> scopes, String user, ApiTokenPolicy.Rights rights) {
        List<String> missing = new ArrayList<>();
        for (ApiScope scope : scopes) {
            if (!ApiTokenPolicy.mayPick(user, scope, rights)) {
                missing.add(scope.id());
            }
        }
        boolean allowed = ApiTokenPolicy.maySeeSection(user, rights) && missing.isEmpty();
        StringBuilder f = new StringBuilder("<form action=\"/api-access/create\" method=\"post\" class=\"sx-preset\">")
                .append("<b>").append(M3.esc(title)).append("</b>")
                .append("<p class=\"sx-small\">").append(M3.esc(text)).append("</p>")
                .append("<div class=\"sx-chips\">");
        for (ApiScope scope : scopes) {
            f.append(SecUi.chip(scope.id(), scope.dangerous() ? "warn" : "neutral"));
        }
        f.append("</div>");
        for (ApiScope scope : scopes) {
            f.append(M3.hidden("scope", scope.id()));
        }
        f.append(SecUi.field("Token name", "<input name=\"name\" required maxlength=\"" + ApiTokenPolicy.MAX_NAME_LENGTH + "\" autocomplete=\"off\" value=\""
                + M3.esc(title) + "\"" + (allowed ? "" : " disabled") + ">"));
        f.append(SecUi.field("Expires after", "<select name=\"expiry\"" + (allowed ? "" : " disabled") + "><option value=\"30\">30 days</option>"
                + "<option value=\"90\" selected>90 days (default)</option><option value=\"180\">180 days</option><option value=\"365\">365 days (maximum)</option></select>"));
        if (allowed) {
            f.append("<div class=\"sx-actions end\">").append(SecUi.smallButton("filled", "add", "Create token", null)).append("</div>");
        } else {
            f.append("<p class=\"sx-small\">Your account cannot create this token. ")
                    .append(ApiTokenPolicy.maySeeSection(user, rights) ? "Missing rights for: " + M3.esc(String.join(", ", missing)) + "."
                            : "You need access to API tokens.")
                    .append("</p>");
        }
        return f.append("</form>").toString();
    }

    private String toolSection(McpState s, boolean main) {
        StringBuilder body = new StringBuilder("<p class=\"sx-note\">Every tool needs its scope on the token and the matching rights on the token owner at the moment of the call. A switched-off tool disappears for every assistant.</p>");
        String group = "";
        boolean open = false;
        List<McpTool> ordered = new ArrayList<>(McpStandardTools.all());
        ordered.sort(java.util.Comparator.comparing((McpTool tool) -> !tool.readOnly()));
        for (McpTool tool : ordered) {
            String label = tool.readOnly() ? "Read" : "Change the server";
            if (!label.equals(group)) {
                if (open) {
                    body.append("</div>");
                }
                group = label;
                open = true;
                body.append("<h3 class=\"sx-h3 sx-grp\">").append(M3.esc(label)).append("</h3><div class=\"sx-tools\">");
            }
            boolean on = s.toolEnabled(tool.name());
            StringBuilder chips = new StringBuilder("<div class=\"sx-chips\">")
                    .append(SecUi.chip(tool.scope().id(), tool.scope().dangerous() ? "warn" : "neutral"))
                    .append(SecUi.chip(tool.readOnly() ? "read-only" : tool.destructive() ? "destructive" : "changes data", tool.readOnly() ? "ok" : tool.destructive() ? "err" : "warn"));
            if (!on) {
                chips.append(SecUi.chip("switched off", "err"));
            }
            chips.append("</div>");
            String control = main
                    ? M3.actionForm(ACTION_TOOL, null,
                            M3.switchButton(on, (on ? "Switch off " : "Switch on ") + tool.name(), null, true),
                            "tool", tool.name(), "enable", on ? "0" : "1")
                    : SecUi.chip(on ? "on" : "off", on ? "ok" : "err");
            body.append("<article class=\"sx-tool").append(on ? "" : " off").append("\"><div class=\"tx\"><b>").append(M3.esc(tool.title()))
                    .append(" <code>").append(M3.esc(tool.name())).append("</code></b>")
                    .append("<small>").append(M3.esc(firstSentence(tool.description()))).append("</small>")
                    .append(chips)
                    .append("<small>Owner needs: ").append(M3.esc(String.join(", ", tool.permissions()))).append("</small></div>")
                    .append("<div class=\"ctl\">").append(control).append("</div></article>");
        }
        if (open) {
            body.append("</div>");
        }
        return SecUi.card("build", "Tools", "tert", null, body.toString());
    }

    private String originSection(McpState s, boolean main) {
        String current = String.join(" ", s.allowedOrigins());
        StringBuilder body = new StringBuilder("<p class=\"sx-note\">Scripts and desktop assistants send no Origin header and need nothing here. A browser page may only call the server when its origin is listed, "
                + "or is the panel's public address, or both the page and the server are on this machine (localhost). Anything else is refused.</p>");
        if (main) {
            body.append(M3.actionForm(ACTION_ORIGINS, "class=\"sx-form\"",
                    SecUi.field("Allowed browser origins (separated by spaces)",
                            "<input name=\"origins\" maxlength=\"1000\" autocomplete=\"off\" placeholder=\"https://inspector.example.com\" value=\"" + M3.esc(current) + "\">")
                            + SecUi.button("tonal", "save", "Save origins", null)));
        } else {
            body.append("<div>").append(current.isEmpty() ? SecUi.chip("none listed", "neutral") : M3.esc(current)).append("</div>");
        }
        return SecUi.card("shield", "Browser access", "sec", null, body.toString());
    }

    private String logSection(McpState s) {
        List<McpState.CallEntry> calls = s.calls();
        StringBuilder body = new StringBuilder("<p class=\"sx-note\">The last " + McpState.LOG_SIZE
                + " calls (kept until the server restarts). The audit log keeps the complete history under the action MCP_CALL.</p>");
        if (calls.isEmpty()) {
            body.append(SecUi.empty("history", "No calls yet", "Calls from assistants appear here.", null));
        } else {
            body.append("<ol class=\"sx-timeline\">");
        }
        for (McpState.CallEntry call : calls) {
            String tone = switch (call.status()) {
                case "ok" -> "ok";
                case "denied" -> "err";
                default -> "warn";
            };
            body.append("<li data-tone=\"").append(tone).append("\"><span class=\"node\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\">")
                    .append("ok".equals(call.status()) ? "check" : "denied".equals(call.status()) ? "block" : "priority_high").append("</span></span><div class=\"tx\"><b>")
                    .append(M3.esc(call.tool())).append("</b><small>")
                    .append(M3.esc(STAMP.format(Instant.ofEpochMilli(call.time()))))
                    .append(call.token().isEmpty() ? "" : " &middot; token " + M3.esc(call.token()))
                    .append(call.millis() > 0 ? " &middot; " + call.millis() + " ms" : "")
                    .append(call.summary().isEmpty() ? "" : "<br>" + M3.esc(call.summary())).append("</small></div>")
                    .append(SecUi.chip(call.status(), tone)).append("</li>");
        }
        if (!calls.isEmpty()) {
            body.append("</ol>");
        }
        return SecUi.card("history", "Call log", "info", null, body.toString());
    }

    // ------------------------------------------------------------------ helpers

    private static String firstSentence(String text) {
        int dot = text.indexOf(". ");
        String sentence = dot > 0 ? text.substring(0, dot + 1) : text;
        return sentence.length() > 220 ? sentence.substring(0, 220) + "..." : sentence;
    }

    private static String clip(String value) {
        return value.length() <= 60 ? value : value.substring(0, 60);
    }

    /** Fills the endpoint address from the browser's own origin and wires the copy buttons. */
    private static final String SCRIPT = "(function(){var u=location.origin+(window.dashBasePath||'')+'/mcp';"
            + "document.querySelectorAll('.mcp-snip').forEach(function(e){if(e.textContent.indexOf('{{URL}}')>=0)e.textContent=e.textContent.split('{{URL}}').join(u);});"
            + "document.querySelectorAll('[data-mcp-copy]').forEach(function(b){b.addEventListener('click',function(){"
            + "var el=document.getElementById(b.getAttribute('data-mcp-copy'));if(!el)return;var t=el.textContent;"
            + "var done=function(){if(window.m3&&m3.toast)m3.toast('Copied');};"
            + "var fallback=function(){var r=document.createRange();r.selectNodeContents(el);var s=getSelection();s.removeAllRanges();s.addRange(r);if(window.m3&&m3.toast)m3.toast('Selected: press Ctrl+C to copy');};"
            + "if(navigator.clipboard&&navigator.clipboard.writeText){navigator.clipboard.writeText(t).then(done,fallback);}else{fallback();}});});})();";

    private static final List<String> TEXTS = buildTexts();

    private static List<String> buildTexts() {
        List<String> texts = new ArrayList<>(List.of(
                "AI access", "Tools", "Call log", "Browser access", "Connect an assistant", "Token shortcut",
                "AI access is on. Assistants with a valid API token can use the tools below.",
                "AI access is off. Nothing can connect until the main admin switches it on.",
                "Only the main admin can switch AI access on or off.",
                "Switch AI access on", "Switch off now", "Switch AI access off?",
                "Every assistant is cut off at once. Tokens stay valid for the normal API.", "Switch off",
                "AI access is on.", "AI access is off. All MCP calls are refused.",
                "The MCP endpoint (Streamable HTTP, JSON-RPC 2.0). Assistants connect with an API token as a bearer token; the token is never shown on this page.",
                "Endpoint address", "Copy", "curl: list the tools", "Claude Code",
                "JSON configuration (Claude Desktop, Cursor and other clients that read mcpServers)",
                "Create a token for an assistant in one step. It acts as you and can never do more than your own account may do. It is shown once.",
                "MCP read-only", "Look but do not touch: status, console, players, Guardian, Intelligence, backups and tickets. Nothing can be changed.",
                "MCP operator", "Everything read-only plus files and the audit log, and the actions: console commands, kick, ban, whitelist, Autopilot approvals, backups and tickets. Write scopes need the right to create write tokens.",
                "Token name", "Expires after", "30 days", "90 days (default)", "180 days", "365 days (maximum)", "Create token",
                "Your account cannot create this token. ", "You need access to API tokens.", "Manage API tokens",
                "Every tool needs its scope on the token and the matching rights on the token owner at the moment of the call. A switched-off tool disappears for every assistant.",
                "Read", "Change the server", "switched off", "on", "off", "read-only", "destructive", "changes data",
                "Tool switched on.", "Tool switched off.", "Unknown tool.",
                "Scripts and desktop assistants send no Origin header and need nothing here. A browser page may only call the server when its origin is listed, or is the panel's public address, or both the page and the server are on this machine (localhost). Anything else is refused.",
                "Allowed browser origins (separated by spaces)", "Save origins", "none listed", "Allowed origins saved.",
                "At most 16 origins can be listed.",
                "No calls yet", "Calls from assistants appear here.",
                "This section is not available right now.", "Open the AI access page (MCP connection details and call log)"));
        for (ApiScope scope : ApiScope.selectableTokenScopes()) {
            if (scope == ApiScope.READ_FILES || scope == ApiScope.READ_TICKETS || scope == ApiScope.WRITE_TICKETS) {
                texts.add(scope.description());
            }
        }
        return List.copyOf(texts);
    }

    /** Lower-case helper kept package-private for tests. */
    static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }
}
