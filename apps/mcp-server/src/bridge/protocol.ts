import { z } from "zod";
import { basename, isAbsolute, normalize } from "node:path";

export const PROTOCOL_VERSION = 1;

const protocolHeader = {
  protocolVersion: z.literal(PROTOCOL_VERSION),
};

export const serverHelloSchema = z
  .object({
    ...protocolHeader,
    type: z.literal("server_hello"),
    modId: z.literal("minecraftaibridge"),
    gameVersion: z.string().min(1).max(32),
    neoForgeVersion: z.string().min(1).max(32),
    modVersion: z.string().min(1).max(32),
    schematicsDirectory: z
      .string()
      .min(1)
      .max(1_024)
      .optional()
      .refine(
        (directory) =>
          directory === undefined ||
          (isAbsolute(directory) && basename(normalize(directory)) === "schematics"),
        "schematicsDirectory must be an absolute path ending in schematics",
      ),
  })
  .strict();

export const minecraftStatusSchema = z
  .object({
    connected: z.literal(true),
    gameVersion: z.string().min(1).max(32),
    neoForgeVersion: z.string().min(1).max(32),
    modVersion: z.string().min(1).max(32),
    serverType: z.enum(["dedicated", "integrated"]),
    onlinePlayers: z.number().int().nonnegative(),
    maxPlayers: z.number().int().positive(),
    uptimeSeconds: z.number().int().nonnegative(),
    observedAt: z.string().datetime({ offset: true }),
  })
  .strict();

export const statusRequestSchema = z
  .object({
    ...protocolHeader,
    type: z.literal("status_request"),
    requestId: z.string().uuid(),
  })
  .strict();

export const worldInfoRequestSchema = z
  .object({
    ...protocolHeader,
    type: z.literal("world_info_request"),
    requestId: z.string().uuid(),
  })
  .strict();

export const playerStateRequestSchema = z
  .object({
    ...protocolHeader,
    type: z.literal("player_state_request"),
    requestId: z.string().uuid(),
    playerName: z.string().min(1).max(16).optional(),
  })
  .strict();

export const playerInventoryRequestSchema = z
  .object({
    ...protocolHeader,
    type: z.literal("player_inventory_request"),
    requestId: z.string().uuid(),
    playerName: z.string().min(1).max(16).optional(),
  })
  .strict();

export const blockStateRequestSchema = z
  .object({
    ...protocolHeader,
    type: z.literal("block_state_request"),
    requestId: z.string().uuid(),
    dimension: z.string().min(1).max(255).regex(/^[a-z0-9_.-]+:[a-z0-9/._-]+$/),
    x: z.number().int().safe().min(-30_000_000).max(30_000_000),
    y: z.number().int().safe().min(-30_000_000).max(30_000_000),
    z: z.number().int().safe().min(-30_000_000).max(30_000_000),
  })
  .strict();

export const playerRegionRequestSchema = z
  .object({
    ...protocolHeader,
    type: z.literal("player_region_request"),
    requestId: z.string().uuid(),
    playerName: z.string().min(1).max(16).optional(),
  })
  .strict();

export const statusResponseSchema = z
  .object({
    ...protocolHeader,
    type: z.literal("status_response"),
    requestId: z.string().uuid(),
    status: minecraftStatusSchema,
  })
  .strict();

export const dimensionInfoSchema = z
  .object({
    dimension: z.string().min(1).max(255),
    gameTime: z.number().int(),
    dayTime: z.number().int(),
    raining: z.boolean(),
    thundering: z.boolean(),
    playerCount: z.number().int().nonnegative(),
  })
  .strict();

export const worldInfoSchema = z
  .object({
    onlinePlayers: z.number().int().nonnegative(),
    dimensions: z.array(dimensionInfoSchema).max(16),
    dimensionsTruncated: z.boolean(),
    observedAt: z.string().datetime({ offset: true }),
  })
  .strict();

export const worldInfoResponseSchema = z
  .object({
    protocolVersion: z.literal(PROTOCOL_VERSION),
    type: z.literal("world_info_response"),
    requestId: z.string().uuid(),
    worldInfo: worldInfoSchema,
  })
  .strict();

export const playerStateSchema = z
  .object({
    name: z.string().min(1).max(16),
    dimension: z.string().min(1).max(255),
    x: z.number().finite(),
    y: z.number().finite(),
    z: z.number().finite(),
    yaw: z.number().finite(),
    pitch: z.number().finite(),
    health: z.number().finite().nonnegative(),
    maxHealth: z.number().finite().positive(),
    foodLevel: z.number().int().min(0).max(20),
    experienceLevel: z.number().int().nonnegative(),
  })
  .strict();

export const playerStateResponseSchema = z
  .object({
    protocolVersion: z.literal(PROTOCOL_VERSION),
    type: z.literal("player_state_response"),
    requestId: z.string().uuid(),
    player: playerStateSchema.nullable(),
    error: z.enum(["no_players_online", "player_name_required", "player_not_found"]).nullable(),
    observedAt: z.string().datetime({ offset: true }),
  })
  .strict();

export const inventoryItemSchema = z
  .object({
    slotType: z.enum(["main", "armor", "offhand"]),
    slot: z.number().int().min(0).max(35),
    itemId: z.string().min(1).max(255).regex(/^[a-z0-9_.-]+:[a-z0-9/._-]+$/),
    count: z.number().int().positive(),
  })
  .strict()
  .superRefine((item, context) => {
    const maxSlot = item.slotType === "main" ? 35 : item.slotType === "armor" ? 3 : 0;
    if (item.slot > maxSlot) {
      context.addIssue({
        code: "custom",
        message: "slot is outside the range for its slot type",
        path: ["slot"],
      });
    }
  });

export const playerInventorySchema = z
  .object({
    name: z.string().min(1).max(16),
    items: z.array(inventoryItemSchema).max(41),
    itemsTruncated: z.boolean(),
  })
  .strict()
  .superRefine((player, context) => {
    const occupiedSlots = new Set<string>();
    for (const [index, item] of player.items.entries()) {
      const key = `${item.slotType}:${item.slot}`;
      if (occupiedSlots.has(key)) {
        context.addIssue({
          code: "custom",
          message: "inventory slot must be unique",
          path: ["items", index, "slot"],
        });
      }
      occupiedSlots.add(key);
    }
  });

export const playerInventoryResponseSchema = z
  .object({
    protocolVersion: z.literal(PROTOCOL_VERSION),
    type: z.literal("player_inventory_response"),
    requestId: z.string().uuid(),
    player: playerInventorySchema.nullable(),
    error: z.enum(["no_players_online", "player_name_required", "player_not_found"]).nullable(),
    observedAt: z.string().datetime({ offset: true }),
  })
  .strict();

export const blockPropertySchema = z
  .object({
    name: z.string().min(1).max(128),
    value: z.string().min(1).max(128),
  })
  .strict();

export const blockStateSchema = z
  .object({
    dimension: z.string().min(1).max(255).regex(/^[a-z0-9_.-]+:[a-z0-9/._-]+$/),
    x: z.number().int().safe().min(-30_000_000).max(30_000_000),
    y: z.number().int().safe().min(-30_000_000).max(30_000_000),
    z: z.number().int().safe().min(-30_000_000).max(30_000_000),
    blockId: z.string().min(1).max(255).regex(/^[a-z0-9_.-]+:[a-z0-9/._-]+$/),
    isAir: z.boolean(),
    properties: z.array(blockPropertySchema).max(32),
    propertiesTruncated: z.boolean(),
  })
  .strict();

export const blockStateResponseSchema = z
  .object({
    protocolVersion: z.literal(PROTOCOL_VERSION),
    type: z.literal("block_state_response"),
    requestId: z.string().uuid(),
    block: blockStateSchema.nullable(),
    error: z
      .enum([
        "invalid_dimension",
        "dimension_not_found",
        "coordinates_out_of_range",
        "out_of_build_height",
        "chunk_not_loaded",
        "server_unavailable",
      ])
      .nullable(),
    observedAt: z.string().datetime({ offset: true }),
  })
  .strict();

export const blockBatchChangeSchema = z
  .object({
    x: z.number().int().safe().min(-30_000_000).max(30_000_000),
    y: z.number().int().safe().min(-30_000_000).max(30_000_000),
    z: z.number().int().safe().min(-30_000_000).max(30_000_000),
    blockId: z.string().min(1).max(255).regex(/^[a-z0-9_.-]+:[a-z0-9/._-]+$/),
  })
  .strict();

export const blockBatchProposeRequestSchema = z
  .object({
    protocolVersion: z.literal(PROTOCOL_VERSION),
    type: z.literal("block_batch_propose_request"),
    requestId: z.string().uuid(),
    batchId: z.string().uuid(),
    dimension: z.string().min(1).max(255).regex(/^[a-z0-9_.-]+:[a-z0-9/._-]+$/),
    changes: z
      .array(blockBatchChangeSchema)
      .min(1)
      .max(8)
      .superRefine((changes, context) => {
        const positions = new Set<string>();
        for (const [index, change] of changes.entries()) {
          const position = `${change.x},${change.y},${change.z}`;
          if (positions.has(position)) {
            context.addIssue({
              code: "custom",
              message: "block positions in a batch must be unique",
              path: [index],
            });
          }
          positions.add(position);
        }
      }),
  })
  .strict();

export const blockBatchProposeResponseSchema = z
  .object({
    protocolVersion: z.literal(PROTOCOL_VERSION),
    type: z.literal("block_batch_propose_response"),
    requestId: z.string().uuid(),
    batchId: z.string().uuid(),
    dimension: z.string().min(1).max(255),
    state: z.enum(["awaiting_approval", "rejected"]),
    changeCount: z.number().int().positive().max(8).nullable(),
    changes: z.array(blockBatchChangeSchema).max(8),
    expiresAt: z.string().datetime({ offset: true }).nullable(),
    error: z.enum([
      "server_unavailable",
      "invalid_dimension",
      "dimension_not_found",
      "coordinates_out_of_range",
      "out_of_build_height",
      "chunk_not_loaded",
      "invalid_block",
      "unsafe_block",
      "duplicate_position",
      "too_many_pending",
      "batch_id_in_use",
      "no_change",
    ]).nullable(),
  })
  .strict();

export const blockBatchStatusRequestSchema = z
  .object({
    protocolVersion: z.literal(PROTOCOL_VERSION),
    type: z.literal("block_batch_status_request"),
    requestId: z.string().uuid(),
    batchId: z.string().uuid(),
  })
  .strict();

export const blockBatchStatusResponseSchema = z
  .object({
    protocolVersion: z.literal(PROTOCOL_VERSION),
    type: z.literal("block_batch_status_response"),
    requestId: z.string().uuid(),
    batchId: z.string().uuid(),
    state: z.enum([
      "awaiting_approval",
      "applied",
      "partially_applied",
      "rejected",
      "expired",
      "not_found",
      "unavailable",
    ]),
    appliedCount: z.number().int().nonnegative().max(8),
    error: z.enum([
      "writes_disabled",
      "batch_expired",
      "batch_not_found",
      "state_changed",
      "chunk_not_loaded",
      "block_update_failed",
      "server_unavailable",
    ]).nullable(),
    expiresAt: z.string().datetime({ offset: true }).nullable(),
  })
  .strict();

export const regionBlockSchema = z
  .object({
    x: z.number().int().safe().min(-30_000_002).max(30_000_002),
    y: z.number().int().safe().min(-30_000_000).max(30_000_000),
    z: z.number().int().safe().min(-30_000_002).max(30_000_002),
    status: z.enum([
      "loaded",
      "chunk_not_loaded",
      "out_of_build_height",
      "coordinates_out_of_range",
      "block_id_too_long",
    ]),
    blockId: z.string().min(1).max(255).regex(/^[a-z0-9_.-]+:[a-z0-9/._-]+$/).nullable(),
    isAir: z.boolean().nullable(),
  })
  .strict()
  .superRefine((block, context) => {
    const isLoaded = block.status === "loaded";
    if (
      (isLoaded && (block.blockId === null || block.isAir === null)) ||
      (!isLoaded && (block.blockId !== null || block.isAir !== null))
    ) {
      context.addIssue({
        code: "custom",
        message: "only loaded positions include block state",
      });
    }
  });

export const playerRegionSchema = z
  .object({
    dimension: z.string().min(1).max(255).regex(/^[a-z0-9_.-]+:[a-z0-9/._-]+$/),
    centerX: z.number().int().safe().min(-30_000_000).max(30_000_000),
    centerY: z.number().int().safe().min(-30_000_000).max(30_000_000),
    centerZ: z.number().int().safe().min(-30_000_000).max(30_000_000),
    blocks: z.array(regionBlockSchema).max(75),
    blocksTruncated: z.boolean(),
  })
  .strict();

export const playerRegionResponseSchema = z
  .object({
    protocolVersion: z.literal(PROTOCOL_VERSION),
    type: z.literal("player_region_response"),
    requestId: z.string().uuid(),
    region: playerRegionSchema.nullable(),
    error: z.enum(["no_players_online", "player_name_required", "player_not_found", "server_unavailable"]).nullable(),
    observedAt: z.string().datetime({ offset: true }),
  })
  .strict();

export const registrySnapshotKindSchema = z.enum(["mods", "items", "blocks", "tags", "recipes"]);

export const registryEntrySchema = z
  .object({
    id: z.string().min(1).max(255),
    label: z.string().min(1).max(255).optional(),
    count: z.number().int().nonnegative().optional(),
  })
  .strict();

export const registrySnapshotSchema = z
  .object({
    kind: registrySnapshotKindSchema,
    page: z.number().int().nonnegative(),
    pageSize: z.number().int().positive().max(50),
    total: z.number().int().nonnegative(),
    entries: z.array(registryEntrySchema).max(50),
    observedAt: z.string().datetime({ offset: true }),
  })
  .strict();

export const registrySnapshotRequestSchema = z
  .object({
    protocolVersion: z.literal(PROTOCOL_VERSION),
    type: z.literal("registry_snapshot_request"),
    requestId: z.string().uuid(),
    kind: registrySnapshotKindSchema,
    page: z.number().int().nonnegative(),
    pageSize: z.number().int().positive().max(50),
  })
  .strict();

export const registrySnapshotResponseSchema = z
  .object({
    protocolVersion: z.literal(PROTOCOL_VERSION),
    type: z.literal("registry_snapshot_response"),
    requestId: z.string().uuid(),
    snapshot: registrySnapshotSchema.nullable(),
    error: z.enum(["server_unavailable", "invalid_kind", "page_out_of_range"]).nullable(),
    observedAt: z.string().datetime({ offset: true }),
  })
  .strict();

export const itemStackSnapshotSchema = z
  .object({
    itemId: z.string().min(1).max(255),
    count: z.number().int().positive().max(2_147_483_647),
  })
  .strict();

export const recipeIngredientSchema = z
  .object({
    alternatives: z.array(itemStackSnapshotSchema).max(16),
    alternativesTruncated: z.boolean(),
  })
  .strict();

export const recipeEntrySchema = z
  .object({
    recipeId: z.string().min(1).max(255),
    ingredients: z.array(recipeIngredientSchema).max(16),
    ingredientsTruncated: z.boolean(),
    displayResult: itemStackSnapshotSchema.nullable(),
  })
  .strict();

export const recipeSnapshotSchema = z
  .object({
    page: z.number().int().nonnegative(),
    pageSize: z.number().int().positive().max(5),
    total: z.number().int().nonnegative().max(100_000),
    entries: z.array(recipeEntrySchema).max(5),
    observedAt: z.string().datetime({ offset: true }),
  })
  .strict();

export const recipeSnapshotRequestSchema = z
  .object({
    protocolVersion: z.literal(PROTOCOL_VERSION),
    type: z.literal("recipe_snapshot_request"),
    requestId: z.string().uuid(),
    page: z.number().int().nonnegative().max(1_000_000),
    pageSize: z.number().int().positive().max(5),
  })
  .strict();

export const recipeSnapshotResponseSchema = z
  .object({
    protocolVersion: z.literal(PROTOCOL_VERSION),
    type: z.literal("recipe_snapshot_response"),
    requestId: z.string().uuid(),
    snapshot: recipeSnapshotSchema.nullable(),
    error: z.enum([
      "server_unavailable",
      "page_out_of_range",
      "too_many_recipes",
      "response_too_large",
      "recipe_data_unavailable",
    ]).nullable(),
    observedAt: z.string().datetime({ offset: true }),
  })
  .strict();

export const questEntrySchema = z
  .object({
    questId: z.string().min(1).max(20),
    chapterId: z.string().min(1).max(20).nullable(),
    status: z.enum(["not_started", "started", "completed"]),
    dependencyIds: z.array(z.string().min(1).max(20)).max(16),
    dependenciesTruncated: z.boolean(),
    requiredDependencies: z.number().int().nonnegative(),
    optional: z.boolean(),
  })
  .strict();

export const questSnapshotSchema = z
  .object({
    page: z.number().int().nonnegative(),
    pageSize: z.number().int().positive().max(10),
    total: z.number().int().nonnegative().max(10_000),
    progressScope: z.literal("ftb_team"),
    entries: z.array(questEntrySchema).max(10),
    observedAt: z.string().datetime({ offset: true }),
  })
  .strict();

export const questSnapshotRequestSchema = z
  .object({
    protocolVersion: z.literal(PROTOCOL_VERSION),
    type: z.literal("quest_snapshot_request"),
    requestId: z.string().uuid(),
    playerName: z.string().regex(/^[A-Za-z0-9_]{1,16}$/).optional(),
    page: z.number().int().nonnegative().max(1_000_000),
    pageSize: z.number().int().positive().max(10),
  })
  .strict();

export const questSnapshotResponseSchema = z
  .object({
    protocolVersion: z.literal(PROTOCOL_VERSION),
    type: z.literal("quest_snapshot_response"),
    requestId: z.string().uuid(),
    snapshot: questSnapshotSchema.nullable(),
    error: z.enum([
      "server_unavailable",
      "quests_unavailable",
      "no_players_online",
      "player_name_required",
      "player_not_found",
      "player_progress_unavailable",
      "page_out_of_range",
      "integration_incompatible",
      "too_many_quests",
      "response_too_large",
    ]).nullable(),
    observedAt: z.string().datetime({ offset: true }),
  })
  .strict();

export const bridgeMessageSchema = z.discriminatedUnion("type", [
  serverHelloSchema,
  statusResponseSchema,
  worldInfoResponseSchema,
  playerStateResponseSchema,
  playerInventoryResponseSchema,
  blockStateResponseSchema,
  blockBatchProposeResponseSchema,
  blockBatchStatusResponseSchema,
  playerRegionResponseSchema,
  registrySnapshotResponseSchema,
  questSnapshotResponseSchema,
  recipeSnapshotResponseSchema,
]);

export type MinecraftStatus = z.infer<typeof minecraftStatusSchema>;
export type ServerHello = z.infer<typeof serverHelloSchema>;
export type BridgeMessage = z.infer<typeof bridgeMessageSchema>;
export type WorldInfo = z.infer<typeof worldInfoSchema>;
export type PlayerState = z.infer<typeof playerStateSchema>;
export type PlayerInventory = z.infer<typeof playerInventorySchema>;
export type BlockState = z.infer<typeof blockStateSchema>;
export type BlockBatchChange = z.infer<typeof blockBatchChangeSchema>;
export type PlayerRegion = z.infer<typeof playerRegionSchema>;
export type RegistrySnapshot = z.infer<typeof registrySnapshotSchema>;
export type RegistryEntry = z.infer<typeof registryEntrySchema>;
export type QuestSnapshot = z.infer<typeof questSnapshotSchema>;
export type RecipeSnapshot = z.infer<typeof recipeSnapshotSchema>;
