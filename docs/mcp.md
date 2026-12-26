# Connect an AI (MCP)

Let the assistant you already use read status, console and players, and act if you allow it. It is good for questions like "why is the server slow?" answered from real data. Dash ships no AI of its own: it speaks the open Model Context Protocol. It is off until the main admin switches it on, uses scoped tokens and every call is written to the audit log.

## Steps

1. **Switch the API on.** Tokens belong to the HTTP API, which is off by default (`api.enabled`). The main admin switches it on at the top of the page **API access**.
2. **Switch MCP on.** On the page **AI access** the main admin switches MCP on. Until then the address `/mcp` answers "not found".
3. **Create a token.** The page **AI access** has two presets, *MCP read-only* and *MCP operator*. Start with read-only. The token is shown once; nobody can pick more rights than their own.
4. **Paste the connection into your assistant.** The page shows the endpoint and ready-to-copy snippets for common clients. The token itself is never printed there.

## It does not work

- **The client gets 404 from `/mcp`.** MCP is switched off. The main admin switches it on at **AI access**.
- **The client gets 401 or 403.** The token is missing, expired or revoked, or the tool needs a scope the token lacks. Create a new token with the right preset on **AI access**.
- **A browser based client is blocked.** Add its address to the allowed origins on **AI access** (main admin).
