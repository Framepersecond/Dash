package dash.web;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import dash.Dash;
import dash.StatsCollector;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Dashboard screen of the "Dash M3 Expressive v2" design, fed with live server data. */
public class DashboardPage {

    /** Platform-neutral view of an online player. */
    private record OnlinePlayer(String name, String world) {
    }

    private static List<OnlinePlayer> onlinePlayers() {
        List<OnlinePlayer> players = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            players.add(new OnlinePlayer(p.getName(), dash.Worlds.name(p.getWorld())));
        }
        return players;
    }

    private static StatsCollector.StatsSample latestStats() {
        StatsCollector collector = Dash.getStatsCollector();
        return collector == null ? null : collector.getLatest();
    }

    public static String render() {
        boolean canKick = HtmlTemplate.can("dash.web.players.kick");
        boolean canBan = HtmlTemplate.can("dash.web.players.ban");
        boolean canCommand = HtmlTemplate.can("dash.web.console.command");
        boolean canConsole = HtmlTemplate.can("dash.web.console.read");
        boolean canControl = HtmlTemplate.can("dash.web.server.control");

        List<OnlinePlayer> online = onlinePlayers();
        int maxPlayers = HtmlTemplate.maxPlayers();
        StatsCollector.StatsSample s = latestStats();
        double tps = s == null ? 20.0 : Math.min(20.0, s.tps);
        double mspt = s == null ? 0 : s.mspt;
        long ramUsed = s == null ? 0 : s.ramUsed;
        long ramMax = s == null ? Math.max(1, Runtime.getRuntime().maxMemory() / 1024 / 1024) : Math.max(1, s.ramMax);
        int ow = s == null ? 0 : s.overworldChunks;
        int nether = s == null ? 0 : s.netherChunks;
        int end = s == null ? 0 : s.endChunks;
        int chunks = ow + nether + end;
        boolean chunksKnown = !dash.pumpkin.Pumpkin.active();
        int ramPct = (int) Math.round(ramUsed * 100.0 / ramMax);
        long upSec = ManagementFactory.getRuntimeMXBean().getUptime() / 1000L;

        StringBuilder html = new StringBuilder(24_000);
        html.append("<div data-screen-label=\"Dashboard\" style=\"display:flex;flex-direction:column;gap:16px\">").append(dash.guide.GuideModule.invitation());

        // ---------------------------------------------------------------- row 1
        html.append("<div style=\"display:flex;flex-wrap:wrap;gap:16px\">");

        // Hero: server status
        html.append("<section id=\"dash-hero\" style=\"flex:2 1 440px;background:var(--pc);color:var(--opc);transition:background .7s cubic-bezier(.2,0,0,1),color .7s;border-radius:48px 48px 48px 16px;padding:28px 32px;display:flex;flex-direction:column;gap:24px;position:relative;overflow:hidden;min-height:280px;box-sizing:border-box\">")
                .append(M3.shapeSvg(0, 320, "var(--p)", "position:absolute;right:-90px;bottom:-120px;pointer-events:none;opacity:.35;animation:m3spin 60s linear infinite"))
                .append("<div style=\"display:flex;gap:8px;flex-wrap:wrap;position:relative\">")
                .append("<span style=\"height:32px;padding:0 14px;border-radius:16px;background:var(--bg);color:var(--on);display:flex;align-items:center;gap:6px;font-size:13px;font-weight:600\"><span class=\"material-symbols-rounded\" style=\"font-size:18px\">dns</span>")
                .append(M3.esc(HtmlTemplate.platformLabel())).append("</span>")
                .append("<a href=\"/whats-new\" title=\"What's new\" data-new-chip style=\"min-height:0!important;color:inherit;text-decoration:none;height:32px;padding:0 14px;border-radius:16px;border:1px solid var(--opc);display:flex;align-items:center;font-size:13px;font-weight:600;box-sizing:border-box\">Dash ")
                .append(M3.esc(HtmlTemplate.dashVersion())).append("</a></div>")
                .append("<div style=\"position:relative\"><div style=\"font-size:14px;font-weight:600;letter-spacing:.4px\">Server status</div>")
                .append("<div style=\"display:flex;align-items:center;gap:14px\">")
                .append("<span data-hero-busy hidden><m3-loader size=\"44\" color=\"currentColor\"></m3-loader></span>")
                .append("<span data-hero-dot aria-hidden=\"true\" style=\"width:18px;height:18px;border-radius:9px;background:var(--ok);animation:m3pulse 2.4s ease-out infinite;transition:background .5s;flex:none\"></span>")
                .append("<span data-hero-label style=\"font-size:64px;line-height:72px;font-weight:800;font-variation-settings:'wdth' 130;letter-spacing:-1.5px\">Online</span></div></div>")
                .append("<div style=\"display:flex;gap:36px;flex-wrap:wrap;position:relative\">")
                .append("<div><div style=\"font-size:12px;font-weight:600;letter-spacing:.5px;opacity:.85\">UPTIME</div><div data-hero-uptime data-up=\"").append(upSec)
                .append("\" style=\"font-size:24px;line-height:32px;font-weight:650;font-variation-settings:'wdth' 110;font-variant-numeric:tabular-nums\">")
                .append(uptime(upSec)).append("</div></div>")
                .append("<div><div style=\"font-size:12px;font-weight:600;letter-spacing:.5px;opacity:.85\">PLAYERS</div><div style=\"font-size:24px;line-height:32px;font-weight:650;font-variation-settings:'wdth' 110\"><m3-count data-k=\"players\" value=\"")
                .append(online.size()).append("\"></m3-count> / <span data-k=\"maxPlayers\">").append(maxPlayers).append("</span></div></div>")
                .append("<div><div style=\"font-size:12px;font-weight:600;letter-spacing:.5px;opacity:.85\">CPU</div><div style=\"font-size:24px;line-height:32px;font-weight:650;font-variation-settings:'wdth' 110;font-variant-numeric:tabular-nums\"><m3-count data-k=\"cpu\" value=\"").append(s == null ? 0 : Math.round(s.cpuUsage)).append("\"></m3-count>%</div></div>")
                .append("</div>")
                .append("<div style=\"display:flex;gap:8px;flex-wrap:wrap;margin-top:auto;position:relative\">");
        if (canControl) {
            html.append("<div style=\"display:flex;gap:2px\">")
                    .append("<button type=\"button\" data-m3-act=\"restart\" style=\"height:48px;padding:0 20px;border:0;border-radius:24px 8px 8px 24px;background:var(--p);color:var(--op);display:flex;align-items:center;gap:8px;cursor:pointer;font-size:15px;font-weight:600\" style-active=\"border-radius:24px\"><span class=\"material-symbols-rounded\" data-hero-picon style=\"font-size:20px\">refresh</span><span data-hero-primary>Restart</span></button>")
                    .append("<button type=\"button\" data-m3-act=\"stop\" data-hero-stop style=\"height:48px;opacity:1;padding:0 20px;border:0;border-radius:8px 24px 24px 8px;background:var(--ec);color:var(--oec);display:flex;align-items:center;gap:8px;cursor:pointer;font-size:15px;font-weight:600\" style-active=\"border-radius:24px\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">power_settings_new</span>Stop</button>")
                    .append("</div>");
        }
        if (canConsole) {
            html.append("<a href=\"/console\" class=\"m3b\" style=\"height:48px;padding:0 20px;border:1px solid var(--opc);border-radius:24px;background:transparent;color:var(--opc);display:flex;align-items:center;gap:8px;cursor:pointer;font-size:15px;font-weight:600\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">terminal</span>Open console</a>");
        }
        html.append("</div></section>");

        // TPS health
        String[] chip = tpsChip(tps);
        html.append("<section style=\"flex:1 1 230px;background:var(--scl);border-radius:32px;padding:20px;display:flex;flex-direction:column;gap:8px;box-sizing:border-box\">")
                .append("<div style=\"display:flex;align-items:center;justify-content:space-between;gap:8px\"><span style=\"font-size:16px;font-weight:600\">TPS health</span>")
                .append("<span data-tps-chip style=\"height:28px;padding:0 12px;border-radius:14px;background:").append(chip[1]).append(";color:").append(chip[2])
                .append(";font-size:12px;font-weight:700;display:flex;align-items:center;transition:background .3s var(--std),color .3s var(--std)\">").append(chip[0]).append("</span></div>")
                .append("<div style=\"position:relative;width:184px;height:184px;margin:auto\">")
                .append("<m3-ring data-k=\"tpsFrac\" role=\"img\" aria-label=\"TPS\" value=\"").append(fmt(tps / 20.0, 4)).append("\" size=\"184\" stroke=\"10\" waves=\"14\" amp=\"4\" color=\"var(--p)\" track=\"var(--sc2)\" style=\"position:absolute;inset:0\"></m3-ring>")
                .append("<div style=\"position:absolute;inset:0;display:flex;flex-direction:column;align-items:center;justify-content:center\"><span style=\"font-size:52px;line-height:56px;font-weight:800;font-variation-settings:'wdth' 125;letter-spacing:-1px\"><m3-count data-k=\"tps\" value=\"")
                .append(fmt(tps, 2)).append("\" decimals=\"1\"></m3-count></span><span style=\"font-size:13px;color:var(--onv)\">of 20.0 ticks/s</span></div></div></section>");

        // RAM + MSPT + chunks
        html.append("<div style=\"flex:1 1 260px;display:flex;flex-direction:column;gap:16px\">")
                .append("<section style=\"background:var(--scl);border-radius:32px;padding:20px;display:flex;flex-direction:column;gap:10px\">")
                .append("<div style=\"display:flex;align-items:center;gap:10px\"><span class=\"material-symbols-rounded\" style=\"color:var(--t)\">memory</span><span style=\"font-size:16px;font-weight:600;flex:1\">RAM usage</span><span data-k=\"ramPct\" style=\"font-size:13px;color:var(--onv);font-variant-numeric:tabular-nums\">")
                .append(ramPct).append("%</span></div>")
                .append("<div style=\"font-size:28px;line-height:36px;font-weight:700;font-variation-settings:'wdth' 115\"><m3-count data-k=\"ramUsed\" value=\"").append(ramUsed)
                .append("\"></m3-count> / <span data-k=\"ramMax\">").append(M3.num(ramMax)).append("</span> MB</div>")
                .append("<m3-wave data-k=\"ramFrac\" value=\"").append(fmt(ramUsed / (double) ramMax, 4)).append("\" color=\"var(--t)\" track=\"var(--tc)\" height=\"16\" stroke=\"5\" amp=\"3\"></m3-wave></section>")
                .append("<div style=\"display:flex;gap:16px;flex:1\">")
                .append("<section style=\"flex:1;background:var(--tc);color:var(--otc);border-radius:32px 32px 32px 12px;padding:18px 20px;display:flex;flex-direction:column;justify-content:space-between;gap:8px;min-width:0\"><span style=\"font-size:12px;font-weight:700;letter-spacing:.6px\">MSPT</span><span style=\"font-size:36px;line-height:40px;font-weight:800;font-variation-settings:'wdth' 125;\"><m3-count data-k=\"mspt\" value=\"")
                .append(fmt(mspt, 2)).append("\" decimals=\"1\"></m3-count></span><span style=\"font-size:12px\">ms per tick</span></section>")
                .append("<section style=\"flex:1;background:var(--sc2);color:var(--osc2);border-radius:32px 32px 12px 32px;padding:18px 20px;display:flex;flex-direction:column;justify-content:space-between;gap:8px;min-width:0\"><span style=\"font-size:12px;font-weight:700;letter-spacing:.6px\">CHUNKS</span><span style=\"font-size:36px;line-height:40px;font-weight:800;font-variation-settings:'wdth' 125\">")
                .append(chunksKnown ? "<m3-count data-k=\"chunks\" value=\"" + chunks + "\"></m3-count>" : "–").append("</span><span style=\"font-size:12px\">").append(chunksKnown ? "loaded now" : "not known on Pumpkin").append("</span></section>")
                .append("</div></div>");
        html.append("</div>");

        // Autopilot: diagnosis headline, last action with undo and pending approvals (empty without the right).
        html.append(AutopilotUi.dashboardCard());

        // ---------------------------------------------------------------- row 2
        html.append("<div style=\"display:flex;flex-wrap:wrap;gap:16px;align-items:stretch\">");

        // Online players
        html.append("<section style=\"flex:1 1 300px;max-width:100%;background:var(--scl);border-radius:32px;padding:20px 12px 16px;display:flex;flex-direction:column;gap:8px;box-sizing:border-box\">")
                .append("<div data-live-players-head style=\"display:flex;align-items:center;justify-content:space-between;padding:0 8px 4px\"><span style=\"font-size:16px;font-weight:600\">Online players</span>")
                .append("<span style=\"height:28px;padding:0 12px;border-radius:14px;background:var(--okc);color:var(--onokc);font-size:12px;font-weight:700;display:flex;align-items:center;font-family:'JetBrains Mono',monospace\">")
                .append(online.size()).append('/').append(maxPlayers).append("</span></div>")
                .append("<div data-live-players style=\"display:flex;flex-direction:column;gap:2px\">");
        for (OnlinePlayer p : online) {
            String name = p.name();
            String safe = M3.esc(name);
            html.append("<div data-m3-go=\"/players/").append(safe).append("/profile\" style=\"display:flex;align-items:center;gap:12px;padding:8px;border-radius:20px;cursor:pointer;transition:background .2s\" style-hover=\"background:var(--sch)\">")
                    .append(M3.avatar(name, M3.indexFor(name), 40, 16, 750, "var(--scl)"))
                    .append("<div style=\"flex:1;min-width:0\"><div style=\"font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis\">").append(safe)
                    .append("</div><div style=\"font-size:12px;line-height:16px;color:var(--onv)\">").append(M3.esc(p.world())).append("</div></div>");
            if (canKick) {
                html.append(M3.actionForm("kick", "data-toast=\"Kicked " + safe + "\"",
                        "<button type=\"submit\" title=\"Kick\" aria-label=\"Kick " + safe + "\" data-m3-nobusy style=\"width:48px;height:48px;border-radius:24px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer;flex:none\" style-hover=\"background:var(--schh);color:var(--on)\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:20px\">logout</span></button>",
                        "player", name));
            }
            if (canBan) {
                html.append(M3.actionForm("ban", M3.confirm("block", "Ban " + name + "?",
                                name + " is disconnected and can’t rejoin until unbanned. The ban is recorded in the audit log.", "Ban player", true)
                                + " data-toast=\"" + safe + " was banned\"",
                        "<button type=\"submit\" title=\"Ban\" aria-label=\"Ban " + safe + "\" data-m3-nobusy style=\"width:48px;height:48px;border-radius:24px;border:0;background:transparent;color:var(--onv);display:grid;place-items:center;cursor:pointer;flex:none\" style-hover=\"background:var(--ec);color:var(--oec)\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:20px\">block</span></button>",
                        "player", name));
            }
            html.append("</div>");
        }
        if (online.isEmpty()) {
            html.append("<div style=\"padding:20px 8px;display:flex;flex-direction:column;align-items:center;gap:6px;text-align:center;color:var(--onv)\"><span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:32px\">group_off</span>No players online</div>");
        }
        html.append("</div>");
        if (chunksKnown) {
            html.append("<div style=\"margin-top:auto;padding:12px 8px 0;display:flex;flex-direction:column;gap:10px\"><span style=\"font-size:12px;font-weight:600;letter-spacing:.5px;color:var(--onv)\">LOADED CHUNKS</span>")
                .append("<div style=\"display:flex;gap:3px;height:12px\">")
                .append("<span data-bar=\"ow\" style=\"flex:").append(Math.max(ow, chunks == 0 ? 1 : 0)).append(";background:var(--ok);border-radius:6px 2px 2px 6px;transition:flex .6s cubic-bezier(.2,0,0,1)\"></span>")
                .append("<span data-bar=\"nether\" style=\"flex:").append(Math.max(nether, chunks == 0 ? 1 : 0)).append(";background:var(--e);border-radius:2px;transition:flex .6s cubic-bezier(.2,0,0,1)\"></span>")
                .append("<span data-bar=\"end\" style=\"flex:").append(Math.max(end, chunks == 0 ? 1 : 0)).append(";background:var(--t);border-radius:2px 6px 6px 2px;transition:flex .6s cubic-bezier(.2,0,0,1)\"></span></div>")
                .append("<div style=\"display:grid;grid-template-columns:repeat(3,1fr);gap:8px\">")
                .append("<div><div data-k=\"ow\" style=\"font:600 16px/22px 'JetBrains Mono',monospace;color:var(--ok)\">").append(M3.num(ow)).append("</div><div style=\"font-size:12px;color:var(--onv)\">Overworld</div></div>")
                .append("<div><div data-k=\"nether\" style=\"font:600 16px/22px 'JetBrains Mono',monospace;color:var(--e)\">").append(M3.num(nether)).append("</div><div style=\"font-size:12px;color:var(--onv)\">Nether</div></div>")
                .append("<div><div data-k=\"end\" style=\"font:600 16px/22px 'JetBrains Mono',monospace;color:var(--t)\">").append(M3.num(end)).append("</div><div style=\"font-size:12px;color:var(--onv)\">End</div></div>")
                .append("</div></div>");
        }
        html.append("</section>");

        // Server console
        if (canConsole) {
            html.append("<section style=\"flex:3 1 480px;max-width:100%;background:var(--scl0);border:1px solid var(--olv);border-radius:32px;display:flex;flex-direction:column;overflow:hidden;box-sizing:border-box\">")
                    .append("<div style=\"display:flex;align-items:center;gap:10px;padding:14px 14px 14px 22px;border-bottom:1px solid var(--olv)\"><span class=\"material-symbols-rounded\" style=\"color:var(--p);font-size:20px\">terminal</span><span style=\"font-size:15px;font-weight:600;flex:1\">Server console</span>")
                    .append("<span style=\"display:flex;align-items:center;gap:6px;font-size:12px;color:var(--ok);font-weight:600\"><span style=\"width:8px;height:8px;border-radius:4px;background:var(--ok)\"></span>Streaming</span>")
                    .append("<a href=\"/console\" class=\"m3b\" style=\"height:48px;padding:0 16px;border:0;border-radius:24px;background:transparent;color:var(--p);font-weight:600;cursor:pointer;display:flex;align-items:center;gap:4px\" style-hover=\"background:var(--scl)\">Expand<span class=\"material-symbols-rounded\" aria-hidden=\"true\" style=\"font-size:18px\">open_in_full</span></a></div>")
                    .append("<div id=\"dash-console\" role=\"log\" aria-live=\"off\" aria-label=\"Server console\" tabindex=\"0\" style=\"height:300px;flex:none;overflow-y:auto;padding:14px 22px;font:13px/22px 'JetBrains Mono',monospace;display:flex;flex-direction:column\"><div data-m3-skel aria-hidden=\"true\"><span class=\"m3-skel m3-skel-text\" style=\"width:70%\"></span><span class=\"m3-skel m3-skel-text\" style=\"width:52%\"></span><span class=\"m3-skel m3-skel-text\" style=\"width:61%\"></span></div></div>")
                    .append("<div style=\"padding:12px;border-top:1px solid var(--olv);display:flex;gap:8px;align-items:center\">");
            if (canCommand) {
                html.append("<label style=\"flex:1;display:flex;align-items:center;gap:8px;height:52px;border-radius:26px;background:var(--sch);padding:0 8px 0 18px;min-width:0;box-sizing:border-box\"><span style=\"font:600 15px 'JetBrains Mono',monospace;color:var(--p)\">/</span>")
                        .append("<input id=\"m3-cmd\" aria-label=\"Admin command\" autocomplete=\"off\" spellcheck=\"false\" placeholder=\"Enter admin command…\" style=\"flex:1;min-width:0;border:0;background:none;outline:none;color:var(--on);font:14px 'JetBrains Mono',monospace;padding:0;box-shadow:none\"></label>")
                        .append("<button type=\"button\" id=\"dash-cmd-send\" aria-label=\"Send\" style=\"width:52px;height:52px;border-radius:18px;border:0;background:var(--p);color:var(--op);display:grid;place-items:center;cursor:pointer;flex:none\" style-hover=\"border-radius:26px\"><span class=\"material-symbols-rounded\">arrow_forward</span></button>");
            } else {
                html.append("<div style=\"flex:1;display:flex;align-items:center;gap:8px;height:52px;border-radius:26px;background:var(--sch);padding:0 18px;color:var(--onv)\"><span class=\"material-symbols-rounded\" style=\"font-size:20px\">lock</span>No command permission for this account.</div>");
            }
            html.append("</div></section>");
        }
        html.append("</div>");
        // Feature modules: their cards, one wrapping row at the end (empty without modules or rights).
        html.append(FeatureUi.dashboardCards());
        html.append("</div>");
        html.append(script(canConsole && canCommand));
        return HtmlTemplate.page("Dashboard", "/", html.toString());
    }

    private static String[] tpsChip(double tps) {
        if (tps >= 19) return new String[]{"Healthy", "var(--okc)", "var(--onokc)"};
        if (tps >= 18) return new String[]{"Watch", "var(--warnc)", "var(--onwarnc)"};
        return new String[]{"Lagging", "var(--ec)", "var(--oec)"};
    }

    private static String uptime(long seconds) {
        long d = seconds / 86400, h = seconds % 86400 / 3600, m = seconds % 3600 / 60, s = seconds % 60;
        return d + "d " + h + "h " + String.format(Locale.ROOT, "%02dm %02ds", m, s);
    }

    private static String fmt(double value, int decimals) {
        return String.format(Locale.ROOT, "%." + decimals + "f", value);
    }

    private static String script(boolean canSend) {
        return "<script>(function(){\n"
                + "var $=function(s){return document.querySelector(s);},K=function(k){return document.querySelectorAll('[data-k=\"'+k+'\"]');};\n"
                + "function set(k,v){K(k).forEach(function(el){if(el.tagName.indexOf('M3-')===0)el.setAttribute('value',v);else el.textContent=v;});}\n"
                + "function pad(n){return String(n).padStart(2,'0');}\n"
                + "function upText(s){return Math.floor(s/86400)+'d '+Math.floor(s%86400/3600)+'h '+pad(Math.floor(s%3600/60))+'m '+pad(s%60)+'s';}\n"
                + "var hero=$('#dash-hero');\n"
                + "function renderState(st){if(!hero)return;var on=st==='online',re=st==='restarting';\n"
                + " hero.style.background=on?'var(--pc)':re?'var(--warnc)':'var(--ec)';hero.style.color=on?'var(--opc)':re?'var(--onwarnc)':'var(--oec)';\n"
                + " var lbl=hero.querySelector('[data-hero-label]');if(lbl)lbl.textContent=on?'Online':re?'Starting':'Offline';\n"
                + " var busy=hero.querySelector('[data-hero-busy]'),dot=hero.querySelector('[data-hero-dot]');if(busy)busy.hidden=!re;if(dot){dot.hidden=re;dot.style.background=on?'var(--ok)':'var(--e)';dot.style.animation=on?'m3pulse 2.4s ease-out infinite':'none';}\n"
                + " var pr=hero.querySelector('[data-hero-primary]'),pi=hero.querySelector('[data-hero-picon]'),sp=hero.querySelector('[data-hero-stop]');if(pr)pr.textContent=st==='offline'?'Start':'Restart';if(pi)pi.textContent=st==='offline'?'play_arrow':'refresh';if(sp)sp.style.opacity=on?'1':'.5';\n"
                + " if(!on){set('tpsFrac',0);set('tps',0);set('mspt',0);set('cpu',0);var u=hero.querySelector('[data-hero-uptime]');if(u)u.textContent='—';}}\n"
                + "function chip(t){var c=$('[data-tps-chip]');if(!c)return;var a=t>=19?['Healthy','var(--okc)','var(--onokc)']:t>=18?['Watch','var(--warnc)','var(--onwarnc)']:['Lagging','var(--ec)','var(--oec)'];c.textContent=a[0];c.style.background=a[1];c.style.color=a[2];}\n"
                + "m3.onStats(function(s){if(m3.serverState()!=='online')return;var tps=Math.min(20,s.tps);set('tps',tps);set('tpsFrac',tps/20);chip(tps);set('mspt',s.mspt);set('cpu',Math.round(s.cpu));\n"
                + " set('ramUsed',Math.round(s.ramUsed));set('ramMax',Math.round(s.ramMax).toLocaleString('en-US'));set('ramPct',Math.round(s.ramUsed/s.ramMax*100)+'%');set('ramFrac',s.ramUsed/s.ramMax);\n"
                + " if(s.players!=null)set('players',s.players);if(s.maxPlayers!=null)set('maxPlayers',s.maxPlayers);\n"
                + " var c=s.chunks;set('chunks',c.ow+c.nether+c.end);set('ow',c.ow.toLocaleString('en-US'));set('nether',c.nether.toLocaleString('en-US'));set('end',c.end.toLocaleString('en-US'));\n"
                + " var none=c.ow+c.nether+c.end===0;[['ow',c.ow],['nether',c.nether],['end',c.end]].forEach(function(x){var b=document.querySelector('[data-bar=\"'+x[0]+'\"]');if(b)b.style.flex=String(none?1:x[1]);});});\n"
                + "m3.pageOn('m3:server',function(e){renderState(e.detail);});renderState(m3.serverState());\n"
                + "m3.every(function(){var u=hero&&hero.querySelector('[data-hero-uptime]');if(!u||m3.serverState()!=='online')return;var s=m3.uptimeSec();if(s==null){s=+u.getAttribute('data-up')+Math.floor((Date.now()-start)/1000);}u.textContent=upText(s);},1000);var start=Date.now();\n"
                + "var con=document.getElementById('dash-console');if(con){var c=m3.console(con,{gap:12});\n"
                + (canSend ? " var inp=document.getElementById('m3-cmd'),pend=false,send=function(){var v=inp.value;if(!v.trim()||pend)return;pend=true;c.send(v).then(function(ok){if(ok)inp.value='';}).then(function(){pend=false;});};inp.addEventListener('keydown',function(e){if(e.isComposing||e.keyCode===229)return;if(e.key==='Enter'){e.preventDefault();send();}});document.getElementById('dash-cmd-send').addEventListener('click',send);\n" : "")
                + "}\n"
                + "m3.live('[data-live-players],[data-live-players-head]',10000);\n"
                + "})();</script>";
    }
}
