import assert from "node:assert/strict";
import test from "node:test";
import {
  bridgeMessageSchema,
  blockStateRequestSchema,
  blockStateResponseSchema,
  blockStateSchema,
  blockBatchProposeRequestSchema,
  blockBatchProposeResponseSchema,
  blockBatchStatusRequestSchema,
  blockBatchStatusResponseSchema,
  minecraftStatusSchema,
  playerInventoryRequestSchema,
  playerInventorySchema,
  playerRegionRequestSchema,
  playerRegionResponseSchema,
  playerRegionSchema,
  regionBlockSchema,
  playerStateRequestSchema,
  registrySnapshotRequestSchema,
  registrySnapshotResponseSchema,
  questSnapshotRequestSchema,
  questSnapshotResponseSchema,
  recipeSnapshotRequestSchema,
  recipeSnapshotResponseSchema,
  serverHelloSchema,
  statusRequestSchema,
  worldInfoSchema,
} from "./protocol.js";

const validStatus = {
  connected: true,
  gameVersion: "1.21.1",
  neoForgeVersion: "21.1.215",
  modVersion: "0.1.0",
  serverType: "dedicated",
  onlinePlayers: 1,
  maxPlayers: 20,
  uptimeSeconds: 30,
  observedAt: "2026-11-03T22:00:00.000Z",
};

test("accepts a real server status matching protocol v1", () => {
  assert.equal(minecraftStatusSchema.safeParse(validStatus).success, true);
});

test("rejects status with invalid values or additional fields", () => {
  assert.equal(
    minecraftStatusSchema.safeParse({ ...validStatus, onlinePlayers: -1 }).success,
    false,
  );
  assert.equal(
    minecraftStatusSchema.safeParse({ ...validStatus, fakeFallback: true }).success,
    false,
  );
});

test("requires a UUID request id and the supported protocol version", () => {
  assert.equal(
    statusRequestSchema.safeParse({
      protocolVersion: 1,
      type: "status_request",
      requestId: "7b04d960-6168-40cc-9bb4-75e38469fe69",
    }).success,
    true,
  );
  assert.equal(
    statusRequestSchema.safeParse({
      protocolVersion: 2,
      type: "status_request",
      requestId: "not-a-uuid",
    }).success,
    false,
  );
});

test("accepts only absolute client schematic directory paths ending in schematics", () => {
  const hello = {
    protocolVersion: 1,
    type: "server_hello",
    modId: "minecraftaibridge",
    gameVersion: "1.21.1",
    neoForgeVersion: "21.1.215",
    modVersion: "0.1.0",
  };
  assert.equal(serverHelloSchema.safeParse(hello).success, true);
  assert.equal(
    serverHelloSchema.safeParse({
      ...hello,
      schematicsDirectory: "relative\\schematics",
    }).success,
    false,
  );
  assert.equal(
    serverHelloSchema.safeParse({
      ...hello,
      schematicsDirectory: "C:\\instance\\config",
    }).success,
    false,
  );
});

test("validates bounded block batch proposals and status responses", () => {
  const request = {
    protocolVersion: 1,
    type: "block_batch_propose_request",
    requestId: "7b04d960-6168-40cc-9bb4-75e38469fe69",
    batchId: "75e38469-6168-40cc-9bb4-7b04d9606168",
    dimension: "minecraft:overworld",
    changes: [{ x: 1, y: 64, z: 2, blockId: "minecraft:stone" }],
  };
  assert.equal(blockBatchProposeRequestSchema.safeParse(request).success, true);
  assert.equal(
    blockBatchProposeRequestSchema.safeParse({
      ...request,
      changes: [request.changes[0], request.changes[0]],
    }).success,
    false,
  );
  assert.equal(
    blockBatchProposeRequestSchema.safeParse({
      ...request,
      changes: Array.from({ length: 9 }, (_, x) => ({
        x,
        y: 64,
        z: 2,
        blockId: "minecraft:stone",
      })),
    }).success,
    false,
  );

  const proposal = {
    protocolVersion: 1,
    type: "block_batch_propose_response",
    requestId: request.requestId,
    batchId: request.batchId,
    dimension: request.dimension,
    state: "awaiting_approval",
    changeCount: 1,
    changes: request.changes,
    expiresAt: new Date(Date.now() + 60_000).toISOString(),
    error: null,
  };
  assert.equal(blockBatchProposeResponseSchema.safeParse(proposal).success, true);
  assert.equal(
    blockBatchProposeResponseSchema.safeParse({
      ...proposal,
      changes: undefined,
    }).success,
    false,
  );
  assert.equal(
    blockBatchStatusRequestSchema.safeParse({
      protocolVersion: 1,
      type: "block_batch_status_request",
      requestId: request.requestId,
      batchId: request.batchId,
    }).success,
    true,
  );
  assert.equal(
    blockBatchStatusResponseSchema.safeParse({
      protocolVersion: 1,
      type: "block_batch_status_response",
      requestId: request.requestId,
      batchId: request.batchId,
      state: "applied",
      appliedCount: 1,
      error: null,
      expiresAt: null,
    }).success,
    true,
  );
  assert.equal(
    blockBatchStatusResponseSchema.safeParse({
      protocolVersion: 1,
      type: "block_batch_status_response",
      requestId: request.requestId,
      batchId: request.batchId,
      state: "unavailable",
      appliedCount: 0,
      error: "server_unavailable",
      expiresAt: null,
    }).success,
    true,
  );
});

test("rejects response messages with unrecognized protocol properties", () => {
  assert.equal(
    bridgeMessageSchema.safeParse({
      protocolVersion: 1,
      type: "status_response",
      requestId: "7b04d960-6168-40cc-9bb4-75e38469fe69",
      status: validStatus,
      secret: "unexpected",
    }).success,
    false,
  );
});

test("validates bounded read-only world and player requests", () => {
  assert.equal(
    worldInfoSchema.safeParse({
      onlinePlayers: 1,
      dimensions: [{
        dimension: "minecraft:overworld",
        gameTime: 100,
        dayTime: 100,
        raining: false,
        thundering: false,
        playerCount: 1,
      }],
      dimensionsTruncated: false,
      observedAt: new Date().toISOString(),
    }).success,
    true,
  );
  assert.equal(
    worldInfoSchema.safeParse({
      onlinePlayers: 0,
      dimensions: Array.from({ length: 17 }, () => ({
        dimension: "minecraft:overworld",
        gameTime: 1,
        dayTime: 1,
        raining: false,
        thundering: false,
        playerCount: 0,
      })),
      dimensionsTruncated: true,
      observedAt: new Date().toISOString(),
    }).success,
    false,
  );
  assert.equal(
    playerStateRequestSchema.safeParse({
      protocolVersion: 1,
      type: "player_state_request",
      requestId: "7b04d960-6168-40cc-9bb4-75e38469fe69",
      playerName: "Steve_1",
    }).success,
    true,
  );
  assert.equal(
    playerStateRequestSchema.safeParse({
      protocolVersion: 1,
      type: "player_state_request",
      requestId: "7b04d960-6168-40cc-9bb4-75e38469fe69",
      playerName: "player-name-is-too-long",
    }).success,
    false,
  );
});

test("validates bounded player inventory snapshots without item metadata", () => {
  const validPlayer = {
    name: "Steve",
    itemsTruncated: false,
    items: [
      { slotType: "main", slot: 0, itemId: "minecraft:stone", count: 32 },
      { slotType: "armor", slot: 3, itemId: "minecraft:iron_helmet", count: 1 },
      { slotType: "offhand", slot: 0, itemId: "minecraft:shield", count: 1 },
    ],
  };
  assert.equal(playerInventorySchema.safeParse(validPlayer).success, true);
  assert.equal(
    playerInventorySchema.safeParse({
      ...validPlayer,
      items: [...validPlayer.items, validPlayer.items[0]],
    }).success,
    false,
  );
  assert.equal(
    playerInventorySchema.safeParse({
      ...validPlayer,
      items: [{ slotType: "armor", slot: 4, itemId: "minecraft:helmet", count: 1 }],
    }).success,
    false,
  );
  assert.equal(
    playerInventorySchema.safeParse({
      ...validPlayer,
      items: [{ slotType: "main", slot: 0, itemId: "minecraft:stone", count: 1, components: {} }],
    }).success,
    false,
  );
  assert.equal(
    playerInventoryRequestSchema.safeParse({
      protocolVersion: 1,
      type: "player_inventory_request",
      requestId: "7b04d960-6168-40cc-9bb4-75e38469fe69",
      playerName: "Steve",
    }).success,
    true,
  );
});

test("validates one-block queries and bounded block-state snapshots", () => {
  const validBlock = {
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
  };
  assert.equal(blockStateSchema.safeParse(validBlock).success, true);
  assert.equal(
    blockStateSchema.safeParse({
      ...validBlock,
      properties: Array.from({ length: 33 }, (_, index) => ({
        name: `property_${index}`,
        value: "value",
      })),
    }).success,
    false,
  );
  assert.equal(
    blockStateSchema.safeParse({ ...validBlock, blockId: "Minecraft:stone" }).success,
    false,
  );

  const validRequest = {
    protocolVersion: 1,
    type: "block_state_request",
    requestId: "7b04d960-6168-40cc-9bb4-75e38469fe69",
    dimension: "minecraft:overworld",
    x: 10,
    y: 64,
    z: -5,
  };
  assert.equal(blockStateRequestSchema.safeParse(validRequest).success, true);
  assert.equal(
    blockStateRequestSchema.safeParse({ ...validRequest, x: 30_000_001 }).success,
    false,
  );
  assert.equal(
    blockStateRequestSchema.safeParse({ ...validRequest, dimension: "../../world" }).success,
    false,
  );
  assert.equal(
    blockStateRequestSchema.safeParse({ ...validRequest, y: 1.5 }).success,
    false,
  );
  assert.equal(
    blockStateResponseSchema.safeParse({
      protocolVersion: 1,
      type: "block_state_response",
      requestId: validRequest.requestId,
      block: null,
      error: "chunk_not_loaded",
      observedAt: new Date().toISOString(),
    }).success,
    true,
  );
});

test("validates bounded player-region requests and partial block snapshots", () => {
  const request = {
    protocolVersion: 1,
    type: "player_region_request",
    requestId: "7b04d960-6168-40cc-9bb4-75e38469fe69",
    playerName: "Steve",
  };
  assert.equal(playerRegionRequestSchema.safeParse(request).success, true);
  assert.equal(
    playerRegionRequestSchema.safeParse({ ...request, playerName: "name-is-too-long-for-mc" }).success,
    false,
  );

  const loadedBlock = {
    x: 10,
    y: 64,
    z: -5,
    status: "loaded",
    blockId: "minecraft:stone",
    isAir: false,
  };
  const unloadedBlock = {
    x: 11,
    y: 64,
    z: -5,
    status: "chunk_not_loaded",
    blockId: null,
    isAir: null,
  };
  assert.equal(regionBlockSchema.safeParse(loadedBlock).success, true);
  assert.equal(regionBlockSchema.safeParse(unloadedBlock).success, true);
  assert.equal(
    regionBlockSchema.safeParse({ ...unloadedBlock, blockId: "minecraft:stone" }).success,
    false,
  );

  const region = {
    dimension: "minecraft:overworld",
    centerX: 10,
    centerY: 64,
    centerZ: -5,
    blocks: [loadedBlock, unloadedBlock],
    blocksTruncated: false,
  };
  assert.equal(playerRegionSchema.safeParse(region).success, true);
  assert.equal(
    playerRegionSchema.safeParse({
      ...region,
      blocks: Array.from({ length: 76 }, () => loadedBlock),
    }).success,
    false,
  );
  assert.equal(
    playerRegionResponseSchema.safeParse({
      protocolVersion: 1,
      type: "player_region_response",
      requestId: request.requestId,
      region,
      error: null,
      observedAt: new Date().toISOString(),
    }).success,
    true,
  );
  assert.equal(
    playerRegionResponseSchema.safeParse({
      protocolVersion: 1,
      type: "player_region_response",
      requestId: request.requestId,
      region: null,
      error: "player_name_required",
      observedAt: new Date().toISOString(),
    }).success,
    true,
  );
});

test("validates bounded registry snapshots and paginated discovery", () => {
  const request = {
    protocolVersion: 1,
    type: "registry_snapshot_request",
    requestId: "7b04d960-6168-40cc-9bb4-75e38469fe69",
    kind: "tags",
    page: 1,
    pageSize: 25,
  };
  assert.equal(registrySnapshotRequestSchema.safeParse(request).success, true);
  assert.equal(
    registrySnapshotRequestSchema.safeParse({ ...request, pageSize: 0 }).success,
    false,
  );
  assert.equal(
    registrySnapshotRequestSchema.safeParse({ ...request, kind: "unknown" }).success,
    false,
  );

  const snapshot = {
    kind: "blocks",
    page: 0,
    pageSize: 20,
    total: 3,
    entries: [
      { id: "minecraft:stone", label: "Stone" },
      { id: "minecraft:dirt", count: 1 },
      { id: "minecraft:grass_block" },
    ],
    observedAt: new Date().toISOString(),
  };
  assert.equal(registrySnapshotResponseSchema.safeParse({
    protocolVersion: 1,
    type: "registry_snapshot_response",
    requestId: request.requestId,
    snapshot,
    error: null,
    observedAt: new Date().toISOString(),
  }).success, true);
  assert.equal(
    registrySnapshotResponseSchema.safeParse({
      protocolVersion: 1,
      type: "registry_snapshot_response",
      requestId: request.requestId,
      snapshot: { ...snapshot, kind: "tags" },
      error: null,
      observedAt: new Date().toISOString(),
    }).success,
    true,
  );
});

test("validates read-only paginated FTB Quests progress snapshots", () => {
  const request = {
    protocolVersion: 1,
    type: "quest_snapshot_request",
    requestId: "7b04d960-6168-40cc-9bb4-75e38469fe69",
    playerName: "Steve_1",
    page: 0,
    pageSize: 10,
  };
  assert.equal(questSnapshotRequestSchema.safeParse(request).success, true);
  assert.equal(
    questSnapshotRequestSchema.safeParse({ ...request, playerName: "not a player" }).success,
    false,
  );
  assert.equal(
    questSnapshotRequestSchema.safeParse({ ...request, pageSize: 11 }).success,
    false,
  );

  const observedAt = new Date().toISOString();
  const response = {
    protocolVersion: 1,
    type: "quest_snapshot_response",
    requestId: request.requestId,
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
      observedAt,
    },
    error: null,
    observedAt,
  };
  assert.equal(questSnapshotResponseSchema.safeParse(response).success, true);
  assert.equal(questSnapshotResponseSchema.safeParse({
    ...response,
    snapshot: {
      ...response.snapshot,
      entries: [{ ...response.snapshot.entries[0], status: "unknown" }],
    },
  }).success, false);
  assert.equal(questSnapshotResponseSchema.safeParse({
    ...response,
    snapshot: null,
    error: "quests_unavailable",
  }).success, true);
});

test("validates bounded active recipe snapshots and display previews", () => {
  const request = {
    protocolVersion: 1,
    type: "recipe_snapshot_request",
    requestId: "7b04d960-6168-40cc-9bb4-75e38469fe69",
    page: 0,
    pageSize: 2,
  };
  assert.equal(recipeSnapshotRequestSchema.safeParse(request).success, true);
  assert.equal(
    recipeSnapshotRequestSchema.safeParse({ ...request, pageSize: 6 }).success,
    false,
  );
  assert.equal(
    recipeSnapshotRequestSchema.safeParse({ ...request, page: -1 }).success,
    false,
  );

  const observedAt = new Date().toISOString();
  const response = {
    protocolVersion: 1,
    type: "recipe_snapshot_response",
    requestId: request.requestId,
    snapshot: {
      page: 0,
      pageSize: 2,
      total: 1,
      entries: [
        {
          recipeId: "minecraft:stick",
          ingredients: [
            {
              alternatives: [
                { itemId: "minecraft:oak_planks", count: 1 },
                { itemId: "minecraft:spruce_planks", count: 1 },
              ],
              alternativesTruncated: false,
            },
          ],
          ingredientsTruncated: false,
          displayResult: { itemId: "minecraft:stick", count: 4 },
        },
      ],
      observedAt,
    },
    error: null,
    observedAt,
  };
  assert.equal(recipeSnapshotResponseSchema.safeParse(response).success, true);
  assert.equal(recipeSnapshotResponseSchema.safeParse({
    ...response,
    snapshot: {
      ...response.snapshot,
      entries: [{
        ...response.snapshot.entries[0],
        displayResult: { itemId: "minecraft:stick", count: 0 },
      }],
    },
  }).success, false);
  assert.equal(recipeSnapshotResponseSchema.safeParse({
    ...response,
    snapshot: null,
    error: "recipe_data_unavailable",
  }).success, true);
});
