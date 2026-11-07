import assert from "node:assert/strict";
import { once } from "node:events";
import test from "node:test";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import WebSocket from "ws";
import { startBridgeSocketServer } from "./socket-server.js";
import { createMcpServer } from "../mcp-server.js";

const TOKEN = "test-token-with-at-least-thirty-two-characters";

test("requires bridge authentication and exposes block proposals and live status through MCP", async () => {
  const bridge = await startBridgeSocketServer(TOKEN, 0);
  let modSocket: WebSocket | undefined;
  let client: Client | undefined;
  let mcpServer: ReturnType<typeof createMcpServer> | undefined;
  try {
    const unauthorized = new WebSocket(`ws://127.0.0.1:${bridge.port}`, {
      headers: { Authorization: "Bearer incorrect-token" },
    });
    const [, handshakeResponse] = await once(unauthorized, "unexpected-response");
    assert.equal(handshakeResponse.statusCode, 401);

    modSocket = new WebSocket(`ws://127.0.0.1:${bridge.port}`, {
      headers: { Authorization: `Bearer ${TOKEN}` },
    });
    await once(modSocket, "open");
    modSocket.send(
      JSON.stringify({
        protocolVersion: 1,
        type: "server_hello",
        modId: "minecraftaibridge",
        gameVersion: "1.21.1",
        neoForgeVersion: "21.1.215",
        modVersion: "0.1.0",
      }),
    );
    const connectedDeadline = Date.now() + 2_000;
    while (!bridge.state.isConnected && Date.now() < connectedDeadline) {
      await new Promise((resolve) => setTimeout(resolve, 5));
    }
    assert.equal(bridge.state.isConnected, true);

    const statusRequest = new Promise<Record<string, unknown>>((resolve, reject) => {
      modSocket?.once("message", (data, isBinary) => {
        if (isBinary) {
          reject(new Error("Expected a text status request"));
          return;
        }
        resolve(JSON.parse(data.toString()) as Record<string, unknown>);
      });
    });
    mcpServer = createMcpServer(bridge.state);
    client = new Client({ name: "bridge-integration-test", version: "1.0.0" });
    const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
    await mcpServer.connect(serverTransport);
    await client.connect(clientTransport);

    const tools = await client.listTools();
    const proposalTool = tools.tools.find((tool) => tool.name === "propose_block_batch");
    const batchStatusTool = tools.tools.find((tool) => tool.name === "get_block_batch_status");
    const blockStateTool = tools.tools.find((tool) => tool.name === "get_block_state");
    assert.match(proposalTool?.description ?? "", /coherent small action in one batch/i);
    assert.match(proposalTool?.description ?? "", /before requesting approval of its exact batch ID/i);
    assert.match(proposalTool?.description ?? "", /explicitly approve this batch ID in Minecraft/i);
    assert.match(batchStatusTool?.description ?? "", /reread every affected block/i);
    assert.match(batchStatusTool?.description ?? "", /never approve on the operator's behalf/i);
    assert.match(blockStateTool?.description ?? "", /after approval, inspect the affected positions again/i);
    assert.deepEqual(
      tools.tools.map((tool) => tool.name),
      [
        "minecraft_status",
        "get_world_info",
        "get_player_state",
        "get_player_inventory",
        "get_block_state",
        "propose_block_batch",
        "get_block_batch_status",
        "get_player_region",
        "get_recipe_snapshot",
        "get_quest_snapshot",
        "inspect_schematic",
        "get_registry_snapshot",
      ],
    );

    const resultPromise = client.callTool({
      name: "minecraft_status",
      arguments: {},
    });
    const request = await statusRequest;
    assert.equal(request.type, "status_request");
    const requestId = request.requestId;
    assert.equal(typeof requestId, "string");

    const status = {
      connected: true,
      gameVersion: "1.21.1",
      neoForgeVersion: "21.1.215",
      modVersion: "0.1.0",
      serverType: "dedicated",
      onlinePlayers: 2,
      maxPlayers: 20,
      uptimeSeconds: 42,
      observedAt: new Date().toISOString(),
    };
    modSocket.send(
      JSON.stringify({
        protocolVersion: 1,
        type: "status_response",
        requestId,
        status,
      }),
    );

    const result = await resultPromise;
    assert.equal(result.isError, undefined);
    assert.deepEqual(result.structuredContent, status);

    const proposalRequestPromise = new Promise<Record<string, unknown>>((resolve, reject) => {
      modSocket?.once("message", (data, isBinary) => {
        if (isBinary) {
          reject(new Error("Expected a text block batch proposal"));
          return;
        }
        resolve(JSON.parse(data.toString()) as Record<string, unknown>);
      });
    });
    const proposalResultPromise = client.callTool({
      name: "propose_block_batch",
      arguments: {
        dimension: "minecraft:overworld",
        changes: [{ x: 1, y: 64, z: 2, blockId: "minecraft:stone" }],
      },
    });
    const proposalRequest = await proposalRequestPromise;
    assert.equal(proposalRequest.type, "block_batch_propose_request");
    const proposalChanges = [{ x: 1, y: 64, z: 2, blockId: "minecraft:stone" }];
    const proposalResult = {
      protocolVersion: 1,
      type: "block_batch_propose_response",
      requestId: proposalRequest.requestId,
      batchId: proposalRequest.batchId,
      dimension: "minecraft:overworld",
      state: "awaiting_approval",
      changeCount: 1,
      changes: proposalChanges,
      expiresAt: new Date(Date.now() + 60_000).toISOString(),
      error: null,
    };
    modSocket?.send(JSON.stringify(proposalResult));
    const proposalToolResult = await proposalResultPromise;
    assert.equal(proposalToolResult.isError, false);
    assert.deepEqual(proposalToolResult.structuredContent, {
      batchId: proposalRequest.batchId,
      dimension: "minecraft:overworld",
      state: "awaiting_approval",
      changeCount: 1,
      changes: proposalChanges,
      expiresAt: proposalResult.expiresAt,
      error: null,
    });

    const batchStatusRequestPromise = new Promise<Record<string, unknown>>((resolve, reject) => {
      modSocket?.once("message", (data, isBinary) => {
        if (isBinary) {
          reject(new Error("Expected a text block batch status request"));
          return;
        }
        resolve(JSON.parse(data.toString()) as Record<string, unknown>);
      });
    });
    const batchStatusResultPromise = client.callTool({
      name: "get_block_batch_status",
      arguments: { batchId: proposalRequest.batchId },
    });
    const batchStatusRequest = await batchStatusRequestPromise;
    assert.equal(batchStatusRequest.type, "block_batch_status_request");
    const batchStatusResult = {
      protocolVersion: 1,
      type: "block_batch_status_response",
      requestId: batchStatusRequest.requestId,
      batchId: proposalRequest.batchId,
      state: "awaiting_approval",
      appliedCount: 0,
      error: null,
      expiresAt: proposalResult.expiresAt,
    };
    modSocket?.send(JSON.stringify(batchStatusResult));
    const batchStatusToolResult = await batchStatusResultPromise;
    assert.equal(batchStatusToolResult.isError, false);
    assert.deepEqual(batchStatusToolResult.structuredContent, {
      batchId: proposalRequest.batchId,
      state: "awaiting_approval",
      appliedCount: 0,
      error: null,
      expiresAt: proposalResult.expiresAt,
    });
  } finally {
    if (client) {
      await client.close();
    }
    if (mcpServer) {
      await mcpServer.close();
    }
    modSocket?.close();
    await bridge.close();
  }
});

test("returns read-only world, player, block, region, inventory, registry, quest, and recipe snapshots through MCP", async () => {
  const bridge = await startBridgeSocketServer(TOKEN, 0);
  const modSocket = new WebSocket(`ws://127.0.0.1:${bridge.port}`, {
    headers: { Authorization: "Bearer " + TOKEN },
  });
  const mcpServer = createMcpServer(bridge.state);
  const client = new Client({ name: "bridge-world-test", version: "1.0.0" });
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();

  try {
    await once(modSocket, "open");
    modSocket.send(
      JSON.stringify({
        protocolVersion: 1,
        type: "server_hello",
        modId: "minecraftaibridge",
        gameVersion: "1.21.1",
        neoForgeVersion: "21.1.215",
        modVersion: "0.1.0",
      }),
    );
    const connectedDeadline = Date.now() + 2_000;
    while (!bridge.state.isConnected && Date.now() < connectedDeadline) {
      await new Promise((resolve) => setTimeout(resolve, 5));
    }

    await mcpServer.connect(serverTransport);
    await client.connect(clientTransport);

    const takeRequest = () =>
      new Promise<Record<string, unknown>>((resolve, reject) => {
        modSocket.once("message", (data, isBinary) => {
          if (isBinary) {
            reject(new Error("Expected a text read-only request"));
            return;
          }
          resolve(JSON.parse(data.toString()) as Record<string, unknown>);
        });
      });

    const worldRequestPromise = takeRequest();
    const worldResultPromise = client.callTool({ name: "get_world_info", arguments: {} });
    const worldRequest = await worldRequestPromise;
    assert.equal(worldRequest.type, "world_info_request");
    const worldInfo = {
      onlinePlayers: 1,
      dimensions: [{
        dimension: "minecraft:overworld",
        gameTime: 123,
        dayTime: 456,
        raining: false,
        thundering: false,
        playerCount: 1,
      }],
      dimensionsTruncated: false,
      observedAt: new Date().toISOString(),
    };
    modSocket.send(
      JSON.stringify({
        protocolVersion: 1,
        type: "world_info_response",
        requestId: worldRequest.requestId,
        worldInfo,
      }),
    );
    const worldResult = await worldResultPromise;
    assert.equal(worldResult.isError, undefined);
    assert.deepEqual(worldResult.structuredContent, worldInfo);

    const playerRequestPromise = takeRequest();
    const playerResultPromise = client.callTool({
      name: "get_player_state",
      arguments: { playerName: "Steve" },
    });
    const playerRequest = await playerRequestPromise;
    assert.equal(playerRequest.type, "player_state_request");
    assert.equal(playerRequest.playerName, "Steve");
    const playerResultData = {
      player: {
        name: "Steve",
        dimension: "minecraft:overworld",
        x: 1.5,
        y: 64,
        z: -2.5,
        yaw: 90,
        pitch: 0,
        health: 20,
        maxHealth: 20,
        foodLevel: 20,
        experienceLevel: 0,
      },
      error: null,
      observedAt: new Date().toISOString(),
    };
    modSocket.send(
      JSON.stringify({
        protocolVersion: 1,
        type: "player_state_response",
        requestId: playerRequest.requestId,
        ...playerResultData,
      }),
    );
    const playerResult = await playerResultPromise;
    assert.equal(playerResult.isError, false);
    assert.deepEqual(playerResult.structuredContent, playerResultData);

    const inventoryRequestPromise = takeRequest();
    const inventoryResultPromise = client.callTool({
      name: "get_player_inventory",
      arguments: { playerName: "Steve" },
    });
    const inventoryRequest = await inventoryRequestPromise;
    assert.equal(inventoryRequest.type, "player_inventory_request");
    assert.equal(inventoryRequest.playerName, "Steve");
    const inventoryResultData = {
      player: {
        name: "Steve",
        itemsTruncated: false,
        items: [
          { slotType: "main", slot: 0, itemId: "minecraft:stone", count: 32 },
          { slotType: "armor", slot: 3, itemId: "minecraft:iron_helmet", count: 1 },
          { slotType: "offhand", slot: 0, itemId: "minecraft:shield", count: 1 },
        ],
      },
      error: null,
      observedAt: new Date().toISOString(),
    };
    modSocket.send(
      JSON.stringify({
        protocolVersion: 1,
        type: "player_inventory_response",
        requestId: inventoryRequest.requestId,
        ...inventoryResultData,
      }),
    );
    const inventoryResult = await inventoryResultPromise;
    assert.equal(inventoryResult.isError, false);
    assert.deepEqual(inventoryResult.structuredContent, inventoryResultData);

    const blockRequestPromise = takeRequest();
    const blockResultPromise = client.callTool({
      name: "get_block_state",
      arguments: { dimension: "minecraft:overworld", x: 10, y: 64, z: -5 },
    });
    const blockRequest = await blockRequestPromise;
    assert.equal(blockRequest.type, "block_state_request");
    assert.equal(blockRequest.dimension, "minecraft:overworld");
    assert.equal(blockRequest.x, 10);
    const blockResultData = {
      block: {
        dimension: "minecraft:overworld",
        x: 10,
        y: 64,
        z: -5,
        blockId: "minecraft:oak_log",
        isAir: false,
        properties: [
          { name: "axis", value: "y" },
          { name: "waterlogged", value: "false" },
        ],
        propertiesTruncated: false,
      },
      error: null,
      observedAt: new Date().toISOString(),
    };
    modSocket.send(
      JSON.stringify({
        protocolVersion: 1,
        type: "block_state_response",
        requestId: blockRequest.requestId,
        ...blockResultData,
      }),
    );
    const blockResult = await blockResultPromise;
    assert.equal(blockResult.isError, false);
    assert.deepEqual(blockResult.structuredContent, blockResultData);

    const regionRequestPromise = takeRequest();
    const regionResultPromise = client.callTool({
      name: "get_player_region",
      arguments: { playerName: "Steve" },
    });
    const regionRequest = await regionRequestPromise;
    assert.equal(regionRequest.type, "player_region_request");
    assert.equal(regionRequest.playerName, "Steve");
    const regionResultData = {
      region: {
        dimension: "minecraft:overworld",
        centerX: 10,
        centerY: 64,
        centerZ: -5,
        blocks: [
          { x: 10, y: 64, z: -5, status: "loaded", blockId: "minecraft:stone", isAir: false },
          { x: 11, y: 64, z: -5, status: "chunk_not_loaded", blockId: null, isAir: null },
        ],
        blocksTruncated: false,
      },
      error: null,
      observedAt: new Date().toISOString(),
    };
    modSocket.send(
      JSON.stringify({
        protocolVersion: 1,
        type: "player_region_response",
        requestId: regionRequest.requestId,
        ...regionResultData,
      }),
    );
    const regionResult = await regionResultPromise;
    assert.equal(regionResult.isError, false);
    assert.deepEqual(regionResult.structuredContent, regionResultData);

    const registryRequestPromise = takeRequest();
    const registryResultPromise = client.callTool({
      name: "get_registry_snapshot",
      arguments: { kind: "mods", page: 0, pageSize: 10 },
    });
    const registryRequest = await registryRequestPromise;
    assert.equal(registryRequest.type, "registry_snapshot_request");
    assert.equal(registryRequest.kind, "mods");
    assert.equal(registryRequest.page, 0);
    assert.equal(registryRequest.pageSize, 10);
    const registryResultData = {
      snapshot: {
        kind: "mods",
        page: 0,
        pageSize: 10,
        total: 1,
        entries: [{ id: "minecraft", label: "minecraft", count: 42 }],
        observedAt: new Date().toISOString(),
      },
      error: null,
      observedAt: new Date().toISOString(),
    };
    modSocket.send(
      JSON.stringify({
        protocolVersion: 1,
        type: "registry_snapshot_response",
        requestId: registryRequest.requestId,
        ...registryResultData,
      }),
    );
    const registryResult = await registryResultPromise;
    assert.equal(registryResult.isError, false);
    assert.deepEqual(registryResult.structuredContent, registryResultData);

    const questRequestPromise = takeRequest();
    const questResultPromise = client.callTool({
      name: "get_quest_snapshot",
      arguments: { playerName: "Steve", page: 0, pageSize: 10 },
    });
    const questRequest = await questRequestPromise;
    assert.equal(questRequest.type, "quest_snapshot_request");
    assert.equal(questRequest.playerName, "Steve");
    assert.equal(questRequest.page, 0);
    assert.equal(questRequest.pageSize, 10);
    const questResultData = {
      snapshot: {
        page: 0,
        pageSize: 10,
        total: 1,
        progressScope: "ftb_team",
        entries: [
          {
            questId: "1234",
            chapterId: "42",
            status: "started",
            dependencyIds: ["1233"],
            dependenciesTruncated: false,
            requiredDependencies: 1,
            optional: false,
          },
        ],
        observedAt: new Date().toISOString(),
      },
      error: null,
      observedAt: new Date().toISOString(),
    };
    modSocket.send(
      JSON.stringify({
        protocolVersion: 1,
        type: "quest_snapshot_response",
        requestId: questRequest.requestId,
        ...questResultData,
      }),
    );
    const questResult = await questResultPromise;
    assert.equal(questResult.isError, false);
    assert.deepEqual(questResult.structuredContent, questResultData);

    const recipeRequestPromise = takeRequest();
    const recipeResultPromise = client.callTool({
      name: "get_recipe_snapshot",
      arguments: { page: 1, pageSize: 2 },
    });
    const recipeRequest = await recipeRequestPromise;
    assert.equal(recipeRequest.type, "recipe_snapshot_request");
    assert.equal(recipeRequest.page, 1);
    assert.equal(recipeRequest.pageSize, 2);
    const recipeResultData = {
      snapshot: {
        page: 1,
        pageSize: 2,
        total: 3,
        entries: [
          {
            recipeId: "minecraft:stick",
            ingredients: [
              {
                alternatives: [{ itemId: "minecraft:oak_planks", count: 1 }],
                alternativesTruncated: false,
              },
            ],
            ingredientsTruncated: false,
            displayResult: { itemId: "minecraft:stick", count: 4 },
          },
        ],
        observedAt: new Date().toISOString(),
      },
      error: null,
      observedAt: new Date().toISOString(),
    };
    modSocket.send(
      JSON.stringify({
        protocolVersion: 1,
        type: "recipe_snapshot_response",
        requestId: recipeRequest.requestId,
        ...recipeResultData,
      }),
    );
    const recipeResult = await recipeResultPromise;
    assert.equal(recipeResult.isError, false);
    assert.deepEqual(recipeResult.structuredContent, recipeResultData);

    const invalidRecipePagePromise = takeRequest();
    const invalidRecipeResultPromise = client.callTool({
      name: "get_recipe_snapshot",
      arguments: { page: 1_000_000, pageSize: 5 },
    });
    const invalidRecipeRequest = await invalidRecipePagePromise;
    const invalidRecipeResultData = {
      snapshot: null,
      error: "page_out_of_range",
      observedAt: new Date().toISOString(),
    };
    modSocket.send(JSON.stringify({
      protocolVersion: 1,
      type: "recipe_snapshot_response",
      requestId: invalidRecipeRequest.requestId,
      ...invalidRecipeResultData,
    }));
    const invalidRecipeResult = await invalidRecipeResultPromise;
    assert.equal(invalidRecipeResult.isError, true);
    assert.deepEqual(invalidRecipeResult.structuredContent, invalidRecipeResultData);
  } finally {
    await client.close();
    await mcpServer.close();
    modSocket.close();
    await bridge.close();
  }
});

test("fails MCP status explicitly when no authenticated mod is connected", async () => {
  const bridge = await startBridgeSocketServer(TOKEN, 0);
  const mcpServer = createMcpServer(bridge.state);
  const client = new Client({ name: "bridge-offline-test", version: "1.0.0" });
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
  await mcpServer.connect(serverTransport);
  await client.connect(clientTransport);

  try {
    const result = await client.callTool({
      name: "minecraft_status",
      arguments: {},
    });
    assert.equal(result.isError, true);
    assert.ok(Array.isArray(result.content));
    const textContent = result.content.find(
      (item): item is { type: "text"; text: string } =>
        typeof item === "object" &&
        item !== null &&
        "type" in item &&
        item.type === "text" &&
        "text" in item &&
        typeof item.text === "string",
    );
    assert.match(textContent?.text ?? "", /not connected/);
  } finally {
    await client.close();
    await mcpServer.close();
    await bridge.close();
  }
});

test("reports invalid response fields without disconnecting the bridge", async () => {
  const bridge = await startBridgeSocketServer(TOKEN, 0);
  const modSocket = new WebSocket(`ws://127.0.0.1:${bridge.port}`, {
    headers: { Authorization: `Bearer ${TOKEN}` },
  });
  const mcpServer = createMcpServer(bridge.state);
  const client = new Client({ name: "bridge-invalid-response-test", version: "1.0.0" });
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();

  try {
    await once(modSocket, "open");
    modSocket.send(JSON.stringify({
      protocolVersion: 1,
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

    await mcpServer.connect(serverTransport);
    await client.connect(clientTransport);

    const requestPromise = new Promise<Record<string, unknown>>((resolve, reject) => {
      modSocket.once("message", (data, isBinary) => {
        if (isBinary) {
          reject(new Error("Expected a text block-state request"));
          return;
        }
        resolve(JSON.parse(data.toString()) as Record<string, unknown>);
      });
    });
    const resultPromise = client.callTool({
      name: "get_block_state",
      arguments: { dimension: "minecraft:overworld", x: 1, y: 64, z: 2 },
    });
    const request = await requestPromise;
    modSocket.send(JSON.stringify({
      protocolVersion: 1,
      type: "block_state_response",
      requestId: request.requestId,
      block: {
        dimension: "minecraft:overworld",
        x: "1",
        y: 64,
        z: 2,
        blockId: "minecraft:stone",
        isAir: false,
        properties: [],
        propertiesTruncated: false,
      },
      error: null,
      observedAt: new Date().toISOString(),
    }));

    const result = await resultPromise;
    assert.equal(result.isError, true);
    assert.ok(Array.isArray(result.content));
    const textContent = result.content.find(
      (item): item is { type: "text"; text: string } =>
        typeof item === "object" &&
        item !== null &&
        "type" in item &&
        item.type === "text" &&
        "text" in item &&
        typeof item.text === "string",
    );
    assert.match(
      textContent?.text ?? "",
      /Invalid Minecraft block state response: block\.x:invalid_type/,
    );
    assert.equal(bridge.state.isConnected, true);
  } finally {
    await client.close();
    await mcpServer.close();
    modSocket.close();
    await bridge.close();
  }
});

test("correlates concurrent status requests when responses arrive out of order", async () => {
  const bridge = await startBridgeSocketServer(TOKEN, 0);
  const modSocket = new WebSocket(`ws://127.0.0.1:${bridge.port}`, {
    headers: { Authorization: `Bearer ${TOKEN}` },
  });

  try {
    await once(modSocket, "open");
    modSocket.send(
      JSON.stringify({
        protocolVersion: 1,
        type: "server_hello",
        modId: "minecraftaibridge",
        gameVersion: "1.21.1",
        neoForgeVersion: "21.1.215",
        modVersion: "0.1.0",
      }),
    );
    const connectedDeadline = Date.now() + 2_000;
    while (!bridge.state.isConnected && Date.now() < connectedDeadline) {
      await new Promise((resolve) => setTimeout(resolve, 5));
    }
    assert.equal(bridge.state.isConnected, true);

    const incoming = new Promise<Record<string, unknown>[]>((resolve, reject) => {
      const requests: Record<string, unknown>[] = [];
      const onMessage = (data: WebSocket.RawData, isBinary: boolean) => {
        if (isBinary) {
          reject(new Error("Expected text status requests"));
          return;
        }
        requests.push(JSON.parse(data.toString()) as Record<string, unknown>);
        if (requests.length === 2) {
          modSocket.off("message", onMessage);
          resolve(requests);
        }
      };
      modSocket.on("message", onMessage);
    });

    const firstStatus = bridge.state.requestStatus();
    const secondStatus = bridge.state.requestStatus();
    const [firstRequest, secondRequest] = await incoming;
    assert.ok(firstRequest);
    assert.ok(secondRequest);
    assert.notEqual(firstRequest.requestId, secondRequest.requestId);

    const createStatus = (onlinePlayers: number) => ({
      connected: true,
      gameVersion: "1.21.1",
      neoForgeVersion: "21.1.215",
      modVersion: "0.1.0",
      serverType: "dedicated",
      onlinePlayers,
      maxPlayers: 20,
      uptimeSeconds: 42,
      observedAt: new Date().toISOString(),
    });
    const respond = (request: Record<string, unknown>, onlinePlayers: number) => {
      modSocket.send(
        JSON.stringify({
          protocolVersion: 1,
          type: "status_response",
          requestId: request.requestId,
          status: createStatus(onlinePlayers),
        }),
      );
    };

    respond(secondRequest, 2);
    respond(firstRequest, 1);
    const [firstResult, secondResult] = await Promise.all([firstStatus, secondStatus]);
    assert.equal(firstResult.onlinePlayers, 1);
    assert.equal(secondResult.onlinePlayers, 2);
  } finally {
    modSocket.close();
    await bridge.close();
  }
});
