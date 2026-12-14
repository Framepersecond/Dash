package dash.mcp;

import dash.api.ApiScope;
import dash.api.ApiTokenPolicy;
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
            return M3.banner("info", "This section is not available right now.", "info");
        }
        String user = request.user();
        boolean main = h.isMainAdmin(user);
        String panelUrl = h.configString("panel-url", "").trim();
        while (panelUrl.endsWith("/")) {
            panelUrl = panelUrl.substring(0, panelUrl.length() - 1);
        }
        String url = panelUrl.isEmpty() ? "{{URL}}" : panelUrl + McpHttpHandler.PATH;

        StringBuilder html = new StringBuilder("<div style=\"display:flex;flex-direction:column;gap:16px;max-width:980px\">");
        html.append(statusSection(s, main));
        html.append(endpointSection(url));
        html.append(presetSection(user));
        html.append(toolSection(s, main));
        html.append(originSection(s, main));
        html.append(logSection(s));
        html.append("<script>").append(SCRIPT).append("</script></div>");
        return html.toString();
    }

    private String statusSection(McpState s, boolean main) {
        StringBuilder html = new StringBuilder();
        if (s.enabled()) {
            html.append(M3.banner("check_circle", "AI access is on. Assistants with a valid API token can use the tools below.", "ok"));
        } else {
            html.append(M3.banner("block", "AI access is off. Nothing can connect until the main admin switches it on.", "warn"));
        }
        String body;
        if (main) {
            body = s.enabled()
                    ? M3.actionForm(ACTION_SWITCH, null, M3.button("danger", "emergency_home", "Switch off now",
                            M3.confirm("emergency_home", "Switch AI access off?",
                                    "Every assistant is cut off at once. Tokens stay valid for the normal API.", "Switch off", true)),
                            "enable", "0")
                    : M3.actionForm(ACTION_SWITCH, null, M3.button("filled", "toggle_on", "Switch AI access on", null), "enable", "1");
        } else {
            body = "<div style=\"font-size:13px;color:var(--onv)\">Only the main admin can switch AI access on or off.</div>";
        }
        return "<div style=\"display:flex;flex-direction:column;align-items:flex-start;gap:12px\"><div style=\"align-self:stretch\">" + html + "</div>" + body + "</div>";
    }

    private String endpointSection(String url) {
        StringBuilder body = new StringBuilder();
        body.append("<div style=\"font-size:13px;color:var(--onv)\">The MCP endpoint (Streamable HTTP, JSON-RPC 2.0). Assistants connect with an API token as a bearer token; the token is never shown on this page.</div>")
                .append(codeBlock("mcp-url", "Endpoint address", url))
                .append(codeBlock("mcp-json", "JSON configuration (Claude Desktop, Cursor and other clients that read mcpServers)",
                        "{\n  \"mcpServers\": {\n    \"dash\": {\n      \"type\": \"http\",\n      \"url\": \"" + url
                                + "\",\n      \"headers\": { \"Authorization\": \"Bearer <YOUR_TOKEN>\" }\n    }\n  }\n}"))
                .append(codeBlock("mcp-cli", "Claude Code",
                        "claude mcp add --transport http dash " + url + " --header \"Authorization: Bearer <YOUR_TOKEN>\""))
                .append(codeBlock("mcp-curl", "curl: list the tools",
                        "curl -s " + url + " \\\n  -H \"Authorization: Bearer <YOUR_TOKEN>\" \\\n  -H \"Content-Type: application/json\" \\\n"
                                + "  -H \"Accept: application/json, text/event-stream\" \\\n  -d '{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}'"));
        return M3.section("link", "Connect an assistant", null, body.toString());
    }

    private static String codeBlock(String id, String title, String text) {
        return "<div style=\"display:flex;flex-direction:column;gap:6px\">"
                + "<div style=\"display:flex;align-items:center;gap:8px;flex-wrap:wrap\"><div style=\"flex:1 1 200px;min-width:0;font-size:13px;font-weight:600;overflow-wrap:anywhere\">"
                + M3.esc(title) + "</div>"
                + M3.button("tonal", "content_copy", "Copy", "type=\"button\" data-mcp-copy=\"" + id + "\" aria-label=\"" + M3.esc("Copy: " + title) + "\"")
                + "</div><pre style=\"margin:0;padding:12px 14px;border-radius:16px;background:var(--bg);overflow-x:auto;font-family:'JetBrains Mono',monospace;font-size:12.5px;line-height:18px\"><code id=\""
                + id + "\" class=\"mcp-snip\" tabindex=\"0\">" + M3.esc(text) + "</code></pre></div>";
    }

    private String presetSection(String user) {
        ApiTokenPolicy.Rights rights = rights();
        StringBuilder body = new StringBuilder("<div style=\"font-size:13px;color:var(--onv)\">Create a token for an assistant in one step. It acts as you and can never do more than your own account may do. It is shown once.</div>")
                .append("<div style=\"display:grid;grid-template-columns:repeat(auto-fit,minmax(min(320px,100%),1fr));gap:12px\">")
                .append(presetCard("read", "MCP read-only", "Look but do not touch: status, console, players, Guardian, Intelligence, backups and tickets. Nothing can be changed.",
                        PRESET_READ_ONLY, user, rights))
                .append(presetCard("operator", "MCP operator", "Everything read-only plus files and the audit log, and the actions: console commands, kick, ban, whitelist, Autopilot approvals, backups and tickets. Write scopes need the right to create write tokens.",
                        PRESET_OPERATOR, user, rights))
                .append("</div><div>").append(M3.linkButton("outline", "key", "Manage API tokens", "/api-access", null)).append("</div>");
        return M3.section("vpn_key", "Token shortcut", null, body.toString());
    }

    private String presetCard(String id, String title, String text, List<ApiScope> scopes, String user, ApiTokenPolicy.Rights rights) {
        List<String> missing = new ArrayList<>();
        for (ApiScope scope : scopes) {
            if (!ApiTokenPolicy.mayPick(user, scope, rights)) {
                missing.add(scope.id());
            }
        }
        boolean allowed = ApiTokenPolicy.maySeeSection(user, rights) && missing.isEmpty();
        StringBuilder f = new StringBuilder("<form action=\"/api-access/create\" method=\"post\" style=\"display:flex;flex-direction:column;gap:12px;padding:16px;border-radius:24px;background:var(--bg)\">")
                .append("<div style=\"font-weight:600\">").append(M3.esc(title)).append("</div>")
                .append("<div style=\"font-size:13px;color:var(--onv)\">").append(M3.esc(text)).append("</div>")
                .append("<div style=\"display:flex;gap:6px;flex-wrap:wrap\">");
        for (ApiScope scope : scopes) {
            f.append(M3.chip(scope.id(), scope.dangerous() ? "warn" : "neutral"));
        }
        f.append("</div>");
        for (ApiScope scope : scopes) {
            f.append(M3.hidden("scope", scope.id()));
        }
        f.append(M3.field("Token name", "<input name=\"name\" required maxlength=\"" + ApiTokenPolicy.MAX_NAME_LENGTH + "\" autocomplete=\"off\" value=\""
                + M3.esc(title) + "\"" + (allowed ? "" : " disabled") + ">", "var(--bg)"));
        f.append(M3.field("Expires after", "<select name=\"expiry\"" + (allowed ? "" : " disabled") + "><option value=\"30\">30 days</option>"
                + "<option value=\"90\" selected>90 days (default)</option><option value=\"180\">180 days</option><option value=\"365\">365 days (maximum)</option></select>", "var(--bg)"));
        if (allowed) {
            f.append("<div style=\"display:flex;justify-content:flex-end\">").append(M3.button("filled", "add", "Create token", null)).append("</div>");
        } else {
            f.append("<div style=\"font-size:13px;color:var(--onv)\">Your account cannot create this token. ")
                    .append(ApiTokenPolicy.maySeeSection(user, rights) ? "Missing rights for: " + M3.esc(String.join(", ", missing)) + "."
                            : "You need access to API tokens.")
                    .append("</div>");
        }
        return f.append("</form>").toString();
    }

    private String toolSection(McpState s, boolean main) {
        StringBuilder body = new StringBuilder("<div style=\"font-size:13px;color:var(--onv)\">Every tool needs its scope on the token and the matching rights on the token owner at the moment of the call. A switched-off tool disappears for every assistant.</div>");
        String group = "";
        List<McpTool> ordered = new ArrayList<>(McpStandardTools.all());
        ordered.sort(java.util.Comparator.comparing((McpTool tool) -> !tool.readOnly()));
        for (McpTool tool : ordered) {
            String label = tool.readOnly() ? "Read" : "Change the server";
            if (!label.equals(group)) {
                group = label;
                body.append("<div style=\"font-size:12px;font-weight:600;letter-spacing:.6px;text-transform:uppercase;color:var(--onv);margin-top:8px\">")
                        .append(M3.esc(label)).append("</div>");
            }
            boolean on = s.toolEnabled(tool.name());
            StringBuilder chips = new StringBuilder("<div style=\"display:flex;gap:6px;flex-wrap:wrap;margin-top:6px\">")
                    .append(M3.chip(tool.scope().id(), tool.scope().dangerous() ? "warn" : "neutral"))
                    .append(M3.chip(tool.readOnly() ? "read-only" : tool.destructive() ? "destructive" : "changes data", tool.readOnly() ? "ok" : tool.destructive() ? "err" : "warn"));
            if (!on) {
                chips.append(M3.chip("switched off", "err"));
            }
            chips.append("</div>");
            String control = main
                    ? M3.actionForm(ACTION_TOOL, null,
                            M3.switchButton(on, (on ? "Switch off " : "Switch on ") + tool.name(), null, true),
                            "tool", tool.name(), "enable", on ? "0" : "1")
                    : M3.chip(on ? "on" : "off", on ? "ok" : "err");
            body.append("<div style=\"display:flex;align-items:flex-start;gap:12px;padding:12px 16px;border-radius:20px;background:var(--bg);min-width:0\">")
                    .append("<div style=\"flex:1;min-width:0\"><div style=\"font-weight:600;overflow-wrap:anywhere\">").append(M3.esc(tool.title()))
                    .append(" <code style=\"font-weight:400;font-size:12px;color:var(--onv)\">").append(M3.esc(tool.name())).append("</code></div>")
                    .append("<div style=\"font-size:12px;line-height:17px;color:var(--onv);overflow-wrap:anywhere\">").append(M3.esc(firstSentence(tool.description()))).append("</div>")
                    .append(chips)
                    .append("<div style=\"font-size:12px;color:var(--onv);margin-top:4px;overflow-wrap:anywhere\">Owner needs: ")
                    .append(M3.esc(String.join(", ", tool.permissions()))).append("</div></div>")
                    .append("<div style=\"flex:none;display:flex;align-items:center;min-height:48px\">").append(control).append("</div></div>");
        }
        return M3.section("build", "Tools", null, body.toString());
    }

    private String originSection(McpState s, boolean main) {
        String current = String.join(" ", s.allowedOrigins());
        StringBuilder body = new StringBuilder("<div style=\"font-size:13px;color:var(--onv)\">Scripts and desktop assistants send no Origin header and need nothing here. A browser page may only call the server when its origin is listed, "
                + "or is the panel's public address, or both the page and the server are on this machine (localhost). Anything else is refused.</div>");
        if (main) {
            body.append(M3.actionForm(ACTION_ORIGINS, "style=\"display:flex;flex-direction:column;gap:12px;width:100%\"",
                    M3.field("Allowed browser origins (separated by spaces)",
                            "<input name=\"origins\" maxlength=\"1000\" autocomplete=\"off\" placeholder=\"https://inspector.example.com\" value=\"" + M3.esc(current) + "\">", "var(--scl)")
                            + "<div style=\"display:flex;justify-content:flex-end\">" + M3.button("tonal", "save", "Save origins", null) + "</div>"));
        } else {
            body.append("<div>").append(current.isEmpty() ? M3.chip("none listed", "neutral") : M3.esc(current)).append("</div>");
        }
        return M3.section("shield", "Browser access", null, body.toString());
    }

    private String logSection(McpState s) {
        List<McpState.CallEntry> calls = s.calls();
        StringBuilder body = new StringBuilder("<div style=\"font-size:13px;color:var(--onv)\">The last " + McpState.LOG_SIZE
                + " calls (kept until the server restarts). The audit log keeps the complete history under the action MCP_CALL.</div>");
        if (calls.isEmpty()) {
            body.append(M3.empty("history", "No calls yet", "Calls from assistants appear here."));
        }
        for (McpState.CallEntry call : calls) {
            String tone = switch (call.status()) {
                case "ok" -> "ok";
                case "denied" -> "err";
                default -> "warn";
            };
            body.append("<div style=\"display:flex;align-items:flex-start;gap:12px;padding:10px 14px;border-radius:16px;background:var(--bg);min-width:0;flex-wrap:wrap\">")
                    .append("<div style=\"flex:1 1 260px;min-width:0\"><div style=\"font-weight:600;overflow-wrap:anywhere\">").append(M3.esc(call.tool())).append("</div>")
                    .append("<div style=\"font-size:12px;line-height:16px;color:var(--onv);overflow-wrap:anywhere\">")
                    .append(M3.esc(STAMP.format(Instant.ofEpochMilli(call.time()))))
                    .append(call.token().isEmpty() ? "" : " &middot; token " + M3.esc(call.token()))
                    .append(call.millis() > 0 ? " &middot; " + call.millis() + " ms" : "")
                    .append(call.summary().isEmpty() ? "" : "<br>" + M3.esc(call.summary())).append("</div></div>")
                    .append(M3.chip(call.status(), tone)).append("</div>");
        }
        return M3.section("history", "Call log", null, body.toString());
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
