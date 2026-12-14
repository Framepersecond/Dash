package dash.mcp;

import dash.api.DashReadApi;
import dash.api.TokenApiBackend;
import dash.api.TokenApiV1;

import java.util.function.Supplier;

/**
 * The services behind the tools: the token API (every write and most reads go through its endpoints, so the rules
 * exist only once), the read API for status and players, the token backend for the console tail, and the platform
 * extras.
 */
public record McpServices(TokenApiV1 tokenApi, TokenApiBackend backend, Supplier<DashReadApi> readApi,
        McpPlatform platform) {
}
