import assert from "node:assert/strict";
import test from "node:test";
import {
  bridgeMessageSchema,
  blockStateRequestSchema,
  blockStateResponseSchema,
  blockStateSchema,
  blockBreakRequestSchema,
  blockBreakResponseSchema,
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
  schematicCatalogRequestSchema,
  schematicCatalogResponseSchema,
  schematicBuildRequestSchema,
  schematicBuildResponseSchema,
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

test("accepts a real server status matching the current bridge protocol", () => {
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

test("requires a UUID request id and protocol version 2", () => {
  assert.equal(
    statusRequestSchema.safeParse({
      protocolVersion: 2,
      type: "status_request",
      requestId: "7b04d960-6168-40cc-9bb4-75e38469fe69",
    }).success,
    true,
  );
  assert.equal(
    statusRequestSchema.safeParse({
      protocolVersion: 1,
      type: "status_request",
      requestId: "7b04d960-6168-40cc-9bb4-75e38469fe69",
    }).success,
    false,
  );
});

test("accepts only absolute client schematic directory paths ending in schematics", () => {
  const hello = {
    protocolVersion: 2,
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

test("validates the bounded server schematic catalog operations", () => {
  const header = {
    protocolVersion: 2,
    type: "schematic_catalog_request",
    requestId: "7b04d960-6168-40cc-9bb4-75e38469fe69",
  };
  for (const request of [
    { ...header, operation: "list", page: 0, pageSize: 10 },
    { ...header, operation: "search", query: "stone", page: 0, pageSize: 10 },
    { ...header, operation: "info", fileName: "tree.schem" },
    { ...header, operation: "materials", fileName: "tree.schem" },
  ]) {
    assert.equal(schematicCatalogRequestSchema.safeParse(request).success, true);
  }
  assert.equal(
    schematicCatalogRequestSchema.safeParse({
      ...header, operation: "list", page: 0, pageSize: 11,
    }).success,
    false,
  );
  assert.equal(
    schematicCatalogRequestSchema.safeParse({
      ...header, operation: "info", fileName: "tree.schem", page: 0,
    }).success,
    false,
  );
  assert.equal(
    schematicCatalogRequestSchema.safeParse({
      ...header, operation: "delete", fileName: "tree.schem",
    }).success,
    false,
  );
});

test("validates bounded schematic catalog results without exposing player inventory", () => {
  const response = {
    protocolVersion: 2,
    type: "schematic_catalog_response",
    requestId: "7b04d960-6168-40cc-9bb4-75e38469fe69",
    operation: "materials",
    page: null,
    pageSize: null,
    total: 1,
    hasMore: false,
    entries: [],
    manifest: null,
    fileName: "tree.schem",
    materials: {
      materials: [{ itemId: "minecraft:oak_planks", required: 2, blocks: "minecraft:oak_planks x2" }],
      materialCount: 1,
      materialsOmitted: 0,
      unknownBlocks: [],
      unknownBlockCount: 0,
      unknownBlocksOmitted: 0,
      needsAttention: [],
      needsAttentionCount: 0,
      needsAttentionOmitted: 0,
      blockEntitiesWithoutPosition: 0,
      entityCount: 0,
      inventoryAvailable: false,
    },
    error: null,
    observedAt: new Date().toISOString(),
  };
  assert.equal(schematicCatalogResponseSchema.safeParse(response).success, true);
  assert.equal(
    schematicCatalogResponseSchema.safeParse({
      ...response,
      materials: { ...response.materials, inventoryAvailable: true },
    }).success,
    false,
  );
  assert.equal(
    schematicCatalogResponseSchema.safeParse({
      ...response,
      unexpected: "extra",
    }).success,
    false,
  );
});

test("validates bounded schematic build proposal and status contracts only", () => {
  const header = {
    protocolVersion: 2,
    type: "schematic_build_request",
    requestId: "7b04d960-6168-40cc-9bb4-75e38469fe69",
  };
  const proposeRequest = {
    ...header,
    operation: "propose",
    fileName: "tree.schem",
    dimension: "minecraft:overworld",
    x: 10,
    y: 64,
    z: -5,
    rotation: "cw90",
    mirror: "none",
    replace: false,
  };
  assert.equal(schematicBuildRequestSchema.safeParse(proposeRequest).success, true);
  assert.equal(
    schematicBuildRequestSchema.safeParse({ ...proposeRequest, operation: "approve" }).success,
    false,
  );
  assert.equal(
    schematicBuildRequestSchema.safeParse({ ...proposeRequest, replace: "true" }).success,
    false,
  );
  assert.equal(
    schematicBuildRequestSchema.safeParse({
      ...header, operation: "status", id: "../unsafe",
    }).success,
    false,
  );
  assert.equal(
    schematicBuildRequestSchema.safeParse({
      ...header, operation: "status", id: "0123456789",
    }).success,
    true,
  );

  const response = {
    protocolVersion: 2,
    type: "schematic_build_response",
    requestId: proposeRequest.requestId,
    operation: "propose",
    id: "0123456789",
    hash: "a".repeat(64),
    state: "PROPOSED",
    total: 1,
    applied: 0,
    undoRestored: 0,
    undoSkipped: 0,
    expiresAtTick: 6000,
    detail: null,
    plan: {
      fileName: "tree.schem",
      dimension: "minecraft:overworld",
      origin: { x: 10, y: 64, z: -5 },
      rotation: "clockwise_90",
      mirror: "none",
      replace: false,
      size: { x: 80, y: 60, z: 38 },
      volume: 182400,
      unchangedCount: 0,
      conflictCount: 0,
      needsAttentionCount: 0,
      newBlocks: [{ blockId: "minecraft:stone", count: 1 }],
      newBlockTypeCount: 1,
      newBlockTypesOmitted: 0,
      replacedBlocks: [],
      replacedBlockTypeCount: 0,
      replacedBlockTypesOmitted: 0,
      conflictingBlocks: [],
      conflictingBlockTypeCount: 0,
      conflictingBlockTypesOmitted: 0,
      conflicts: [],
      conflictsOmitted: 0,
      needsAttention: [],
      needsAttentionOmitted: 0,
      replacementDetails: [],
      replacementDetailsOmitted: 0,
    },
    error: null,
    observedAt: new Date().toISOString(),
  };
  assert.equal(schematicBuildResponseSchema.safeParse(response).success, true);
  assert.equal(
    schematicBuildResponseSchema.safeParse({
      ...response,
      state: "APPROVED",
    }).success,
    false,
  );
  assert.equal(
    schematicBuildResponseSchema.safeParse({
      ...response,
      operation: "status",
      plan: null,
      id: null,
      hash: null,
      state: null,
      total: null,
      applied: null,
      undoRestored: null,
      undoSkipped: null,
      expiresAtTick: null,
      error: "schematic_build_disabled",
      unexpected: true,
    }).success,
    false,
  );
});

test("validates direct, exact-target block break requests and responses", () => {
  const request = {
    protocolVersion: 2,
    type: "block_break_request",
    requestId: "7b04d960-6168-40cc-9bb4-75e38469fe69",
    playerName: "TestPlayer",
    dimension: "minecraft:overworld",
    x: 1,
    y: 64,
    z: 2,
    expectedBlockId: "minecraft:stone",
  };
  assert.equal(blockBreakRequestSchema.safeParse(request).success, true);
  assert.equal(
    blockBreakRequestSchema.safeParse({
      ...request,
      expectedBlockId: "not a block id",
    }).success,
    false,
  );

  const response = {
    protocolVersion: 2,
    type: "block_break_response",
    requestId: request.requestId,
    dimension: request.dimension,
    x: request.x,
    y: request.y,
    z: request.z,
    state: "broken",
    blockIdBefore: request.expectedBlockId,
    blockIdAfter: "minecraft:air",
    error: null,
    observedAt: new Date().toISOString(),
  };
  assert.equal(blockBreakResponseSchema.safeParse(response).success, true);
  assert.equal(
    blockBreakResponseSchema.safeParse({
      ...response,
      state: "rejected",
      error: "state_changed",
    }).success,
    true,
  );
  assert.equal(
    blockBreakResponseSchema.safeParse({
      ...response,
      dimension: "invalid dimension",
      state: "rejected",
      blockIdBefore: null,
      blockIdAfter: null,
      error: "invalid_dimension",
    }).success,
    true,
  );
  assert.equal(
    blockBreakResponseSchema.safeParse({
      ...response,
      state: "rejected",
      blockIdBefore: null,
      blockIdAfter: null,
      error: "writes_disabled",
    }).success,
    true,
  );
});

test("rejects response messages with unrecognized protocol properties", () => {
  assert.equal(
    bridgeMessageSchema.safeParse({
      protocolVersion: 2,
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
      protocolVersion: 2,
      type: "player_state_request",
      requestId: "7b04d960-6168-40cc-9bb4-75e38469fe69",
      playerName: "Steve_1",
    }).success,
    true,
  );
  assert.equal(
    playerStateRequestSchema.safeParse({
      protocolVersion: 2,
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
      protocolVersion: 2,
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
    protocolVersion: 2,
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
      protocolVersion: 2,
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
    protocolVersion: 2,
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
      protocolVersion: 2,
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
      protocolVersion: 2,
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
    protocolVersion: 2,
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
    protocolVersion: 2,
    type: "registry_snapshot_response",
    requestId: request.requestId,
    snapshot,
    error: null,
    observedAt: new Date().toISOString(),
  }).success, true);
  assert.equal(
    registrySnapshotResponseSchema.safeParse({
      protocolVersion: 2,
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
    protocolVersion: 2,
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
    protocolVersion: 2,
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
    protocolVersion: 2,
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
    protocolVersion: 2,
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
