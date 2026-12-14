package dash;

import dash.api.TokenApiBackend;
import dash.mcp.McpPlatform;
import dash.web.StaffPage;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Paper side of the MCP tools: the server and data folders and the staff tickets. */
public final class PaperMcpPlatform implements McpPlatform {

    private final JavaPlugin plugin;

    public PaperMcpPlatform(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public Path serverRoot() {
        return Bukkit.getWorldContainer().toPath().toAbsolutePath().normalize();
    }

    @Override
    public Path panelDataDir() {
        return plugin.getDataFolder().toPath().toAbsolutePath().normalize();
    }

    @Override
    public List<TicketRow> tickets(String status, int limit) {
        List<TicketRow> rows = new ArrayList<>();
        for (StaffPage.TicketSummary item : StaffPage.summaries(plugin.getDataFolder().toPath(), status, limit)) {
            rows.add(new TicketRow(item.id(), item.type(), item.status(), item.priority(), item.author(), item.title(),
                    item.target(), item.createdAt(), item.excerpt()));
        }
        return rows;
    }

    @Override
    public TokenApiBackend.Outcome createTicket(String title, String body, String priority, String player, String author) {
        String message = StaffPage.createDetailed(plugin.getDataFolder().toPath(), title, body, priority, player, author, "other");
        boolean created = message.toLowerCase(Locale.ROOT).contains("created");
        return created ? TokenApiBackend.Outcome.ok("Ticket created.") : TokenApiBackend.Outcome.failed(message);
    }
}
