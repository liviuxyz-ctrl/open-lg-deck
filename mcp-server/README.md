# 🤖 OpenLG Deck MCP Server (`openlg-mcp`)

Zero-dependency stdio **Model Context Protocol (MCP)** server so any AI agent (Antigravity, Claude Code, Cursor, Codex, OpenCode) can inspect live TV telemetry (channel, EPG show, 234-channel tuner, 3× MACs, volume, sound output, foreground app) and control your LG webOS TV directly over LAN.

## Auto-Configuration
By default, `openlg-mcp` reads your paired TVs (IP, TLS port, `client-key`, MAC, room nickname) directly from `../web-bridge/data/paired-tvs.json`. Pair once in the Browser Deck and every AI agent works immediately!

Optional env overrides: `OPENLG_STORE_PATH`, `OPENLG_TV_HOST`, `OPENLG_TV_PORT`, `OPENLG_TV_TLS=1`, `OPENLG_CLIENT_KEY`.

## Register with your AI Agent

### Claude Code
```bash
claude mcp add openlg-tv -- node /path/to/open-lg-deck/mcp-server/server.mjs
```

### Antigravity / Cursor (`mcp_config.json`)
```json
{
  "mcpServers": {
    "openlg-tv": {
      "command": "node",
      "args": ["/path/to/open-lg-deck/mcp-server/server.mjs"]
    }
  }
}
```

## Run Tests
```bash
cd mcp-server && npm test
```
