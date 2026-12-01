import assert from "node:assert/strict";
import { once } from "node:events";
import test from "node:test";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import WebSocket from "ws";
import { startBridgeSocketServer } from "./socket-server.js";
import { createMcpServer } from "../mcp-server.js";

const TOKEN = "test-token-with-at-least-thirty-two-characters";

test("rejects unknown tools and malformed or oversized bridge payloads, then reconnects", async () => {
  const bridge = await startBridgeSocketServer(TOKEN, 0);
  const sockets: WebSocket[] = [];
  const mcpServer = createMcpServer(bridge.state);
  const client = new Client({ name: "bridge-resilience-test", version: "1.0.0" });
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();

  const connectMod = async () => {
    const socket = new WebSocket(`ws://127.0.0.1:${bridge.port}`, {
      headers: { Authorization: `Bearer ${TOKEN}` },
    });
    sockets.push(socket);
    await once(socket, "open");
    socket.send(JSON.stringify({
      protocolVersion: 2,
      type: "server_hello",
      modId: "minecraftaibridge",
      gameVersion: "1.21.1",
      neoForgeVersion: "21.1.215",
      modVersion: "0.1.0",
    }));

    const connectedDeadline = Date.now() + 2_000;
    while (!bridge.state.isConnected && Date.now() < connectedDeadline) {
      await new Promise((resolve) => setTimeout(resolve, 5));
    }
    assert.equal(bridge.state.isConnected, true);
    return socket;
  };
  const waitUntilDisconnected = async () => {
    const disconnectedDeadline = Date.now() + 2_000;
    while (bridge.state.isConnected && Date.now() < disconnectedDeadline) {
      await new Promise((resolve) => setTimeout(resolve, 5));
    }
    assert.equal(bridge.state.isConnected, false);
  };

  try {
    await mcpServer.connect(serverTransport);
    await client.connect(clientTransport);
    const unknownToolResult = await client.callTool({
      name: "minecraft_tool_that_does_not_exist",
      arguments: {},
    });
    assert.equal(unknownToolResult.isError, true);

    const firstSocket = await connectMod();
    const malformedClose = once(firstSocket, "close");
    firstSocket.send("{");
    assert.equal((await malformedClose)[0], 1007);
    await waitUntilDisconnected();

    const secondSocket = await connectMod();
    const oversizedClose = once(secondSocket, "close");
    secondSocket.send("x".repeat(8_193));
    assert.equal((await oversizedClose)[0], 1009);
    await waitUntilDisconnected();

    await connectMod();
    assert.equal(bridge.state.isConnected, true);
  } finally {
    await client.close();
    await mcpServer.close();
    for (const socket of sockets) {
      socket.close();
    }
    await bridge.close();
  }
});
