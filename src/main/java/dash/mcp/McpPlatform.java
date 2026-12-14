package dash.mcp;

import dash.api.TokenApiBackend;

import java.nio.file.Path;
import java.util.List;

/**
 * The few things the MCP tools need that neither the token API ({@link TokenApiBackend}) nor the read API
 * ({@code DashReadApi}) offers. One implementation per platform (Paper, Forge, Fabric); everything else of the MCP
 * server is platform free.
 */
public interface McpPlatform {

    /** One staff ticket or note as the tools show it (no full body: only a short excerpt). */
    record TicketRow(String id, String type, String status, String priority, String author, String title,
            String target, long createdAtEpochMillis, String excerpt) {
    }

    /** The server folder the file tools work in; nothing outside it is ever readable. */
    Path serverRoot();

    /** The panel's own data folder (password hashes, secrets, databases): never readable through MCP. */
    Path panelDataDir();

    /** Newest tickets first; {@code status} empty = all. */
    List<TicketRow> tickets(String status, int limit);

    /** Creates a ticket; the message says what happened and contains no secrets. */
    TokenApiBackend.Outcome createTicket(String title, String body, String priority, String player, String author);
}
