import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import { startBridgeSocketServer } from "./bridge/socket-server.js";
import { createMcpServer } from "./mcp-server.js";

async function main(): Promise<void> {
  const bridge = await startBridgeSocketServer();
  const mcpServer = createMcpServer(bridge.state);

  const transport = new StdioServerTransport();
  try {
    await mcpServer.connect(transport);
  } catch (error) {
    await bridge.close();
    throw error;
  }

  let stopping: Promise<void> | undefined;
  const shutdown = (): Promise<void> => {
    stopping ??= (async () => {
      try {
        await bridge.close();
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown bridge shutdown error";
        console.error(`Error while shutting down Minecraft bridge: ${message}`);
        process.exitCode = 1;
      }
      try {
        await mcpServer.close();
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown MCP shutdown error";
        console.error(`Error while shutting down MCP server: ${message}`);
        process.exitCode = 1;
      }
    })();
    return stopping;
  };
  const transportOnClose = transport.onclose;
  transport.onclose = () => {
    transportOnClose?.();
    void shutdown();
  };
  process.once("SIGINT", () => void shutdown());
  process.once("SIGTERM", () => void shutdown());
}

main().catch((error: unknown) => {
  console.error("Minecraft AI Bridge MCP server failed to start");
  if (error instanceof Error) {
    console.error(error.message);
  }
  process.exitCode = 1;
});
