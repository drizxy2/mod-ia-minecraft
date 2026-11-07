import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import { BridgeState } from "./bridge/bridge-state.js";
import {
  blockBatchChangeSchema,
  blockPropertySchema,
  inventoryItemSchema,
  playerRegionSchema,
  questSnapshotSchema,
  recipeSnapshotSchema,
} from "./bridge/protocol.js";
import {
  inspectSchematic,
  SchematicInspectionError,
} from "./schematics/schematic-reader.js";

export function createMcpServer(
  bridgeState: BridgeState,
  configuredSchematicDirectory = process.env.MINECRAFT_SCHEMATICS_DIR,
): McpServer {
  const server = new McpServer({
    name: "minecraft-ai-bridge",
    version: "0.1.0",
  });

  server.registerTool(
    "minecraft_status",
    {
      title: "Minecraft server status",
      description:
        "Consulta o status real de um servidor Minecraft conectado localmente pelo mod Minecraft AI Bridge.",
      inputSchema: {},
      outputSchema: {
        connected: z.literal(true),
        gameVersion: z.string(),
        neoForgeVersion: z.string(),
        modVersion: z.string(),
        serverType: z.enum(["dedicated", "integrated"]),
        onlinePlayers: z.number().int().nonnegative(),
        maxPlayers: z.number().int().positive(),
        uptimeSeconds: z.number().int().nonnegative(),
        observedAt: z.string().datetime({ offset: true }),
      },
    },
    async () => {
      try {
        const status = await bridgeState.requestStatus();
        return {
          content: [{ type: "text", text: JSON.stringify(status) }],
          structuredContent: status,
        };
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown bridge error";
        return {
          content: [{ type: "text", text: `Minecraft status unavailable: ${message}` }],
          isError: true,
        };
      }
    },
  );

  server.registerTool(
    "get_world_info",
    {
      title: "Minecraft world information",
      description:
        "Consulta dimensões, horário, clima e contagem de jogadores do servidor conectado. Não altera o mundo.",
      inputSchema: {},
      outputSchema: {
        onlinePlayers: z.number().int().nonnegative(),
        dimensions: z.array(
          z.object({
            dimension: z.string().max(255),
            gameTime: z.number().int(),
            dayTime: z.number().int(),
            raining: z.boolean(),
            thundering: z.boolean(),
            playerCount: z.number().int().nonnegative(),
          }),
        ),
        dimensionsTruncated: z.boolean(),
        observedAt: z.string().datetime({ offset: true }),
      },
    },
    async () => {
      try {
        const worldInfo = await bridgeState.requestWorldInfo();
        return {
          content: [{ type: "text", text: JSON.stringify(worldInfo) }],
          structuredContent: worldInfo,
        };
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown bridge error";
        return {
          content: [{ type: "text", text: `Minecraft world info unavailable: ${message}` }],
          isError: true,
        };
      }
    },
  );

  server.registerTool(
    "get_player_state",
    {
      title: "Minecraft player state",
      description:
        "Consulta posição, dimensão e estado básico de um jogador online. Se houver mais de um jogador, informe o nome exato. Não altera o mundo.",
      inputSchema: {
        playerName: z.string().min(1).max(16).optional(),
      },
      outputSchema: {
        player: z
          .object({
            name: z.string(),
            dimension: z.string().max(255),
            x: z.number(),
            y: z.number(),
            z: z.number(),
            yaw: z.number(),
            pitch: z.number(),
            health: z.number().nonnegative(),
            maxHealth: z.number().positive(),
            foodLevel: z.number().int().min(0).max(20),
            experienceLevel: z.number().int().nonnegative(),
          })
          .nullable(),
        error: z
          .enum(["no_players_online", "player_name_required", "player_not_found"])
          .nullable(),
        observedAt: z.string().datetime({ offset: true }),
      },
    },
    async ({ playerName }) => {
      try {
        const result = await bridgeState.requestPlayerState(playerName);
        const text = result.error
          ? `Player state unavailable: ${result.error}`
          : JSON.stringify(result.player);
        return {
          content: [{ type: "text", text }],
          structuredContent: result,
          isError: result.error !== null,
        };
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown bridge error";
        return {
          content: [{ type: "text", text: `Minecraft player state unavailable: ${message}` }],
          isError: true,
        };
      }
    },
  );

  server.registerTool(
    "get_player_inventory",
    {
      title: "Minecraft player inventory",
      description:
        "Consulta os itens, quantidades e slots do inventário de um jogador online. Não inclui componentes, dados personalizados nem altera o mundo. Se houver mais de um jogador, informe o nome exato.",
      inputSchema: {
        playerName: z.string().min(1).max(16).optional(),
      },
      outputSchema: {
        player: z
          .object({
            name: z.string().min(1).max(16),
            items: z.array(inventoryItemSchema).max(41),
            itemsTruncated: z.boolean(),
          })
          .nullable(),
        error: z
          .enum(["no_players_online", "player_name_required", "player_not_found"])
          .nullable(),
        observedAt: z.string().datetime({ offset: true }),
      },
    },
    async ({ playerName }) => {
      try {
        const result = await bridgeState.requestPlayerInventory(playerName);
        const text = result.error
          ? `Player inventory unavailable: ${result.error}`
          : JSON.stringify(result.player);
        return {
          content: [{ type: "text", text }],
          structuredContent: result,
          isError: result.error !== null,
        };
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown bridge error";
        return {
          content: [{ type: "text", text: `Minecraft player inventory unavailable: ${message}` }],
          isError: true,
        };
      }
    },
  );

  server.registerTool(
    "get_block_state",
    {
      title: "Minecraft block state",
      description:
        "Inspects one block at explicit integer coordinates in a loaded dimension. Read-only; it never loads chunks or explores the world. Before proposing a block batch, inspect every target position and use these observed states to explain the exact effect; after approval, inspect the affected positions again. Returns an explicit error if the dimension, height, or chunk is unavailable.",
      inputSchema: {
        dimension: z.string().min(1).max(255).regex(/^[a-z0-9_.-]+:[a-z0-9/._-]+$/),
        x: z.number().int().safe().min(-30_000_000).max(30_000_000),
        y: z.number().int().safe().min(-30_000_000).max(30_000_000),
        z: z.number().int().safe().min(-30_000_000).max(30_000_000),
      },
      outputSchema: {
        block: z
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
          .nullable(),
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
      },
    },
    async ({ dimension, x, y, z }) => {
      try {
        const result = await bridgeState.requestBlockState(dimension, x, y, z);
        const text = result.error
          ? `Block state unavailable: ${result.error}`
          : JSON.stringify(result.block);
        return {
          content: [{ type: "text", text }],
          structuredContent: result,
          isError: result.error !== null,
        };
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown bridge error";
        return {
          content: [{ type: "text", text: `Minecraft block state unavailable: ${message}` }],
          isError: true,
        };
      }
    },
  );

  server.registerTool(
    "propose_block_batch",
    {
      title: "Propose Minecraft block changes",
      description:
        "Prepares a read-only preview of 1 to 8 block changes; group a coherent small action in one batch instead of proposing known changes one block at a time. Before proposing, inspect every target position. After the proposal returns, explain the observed-to-target changes and intended effect to the user before requesting approval of its exact batch ID. This tool never edits the world or approves a proposal. Only after presenting the exact preview may the server operator enable writes with /minecraftaibridge writes enable and explicitly approve this batch ID in Minecraft with /minecraftaibridge approve <batchId>. After explicit approval, check the batch status and reread affected blocks before reporting the result or planning another batch. This does not move the player.",
      inputSchema: {
        dimension: z.string().min(1).max(255).regex(/^[a-z0-9_.-]+:[a-z0-9/._-]+$/),
        changes: z.array(blockBatchChangeSchema).min(1).max(8),
      },
      outputSchema: {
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
      },
    },
    async ({ dimension, changes }) => {
      try {
        const result = await bridgeState.proposeBlockBatch(dimension, changes);
        const description = result.state === "awaiting_approval"
          ? `Batch ${result.batchId} awaits operator approval in Minecraft.`
          : `Block batch rejected: ${result.error}`;
        return {
          content: [{ type: "text", text: `${description}\n${JSON.stringify(result)}` }],
          structuredContent: result,
          isError: result.state === "rejected",
        };
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown bridge error";
        return {
          content: [{ type: "text", text: `Could not propose block batch: ${message}` }],
          isError: true,
        };
      }
    },
  );

  server.registerTool(
    "get_block_batch_status",
    {
      title: "Minecraft block batch status",
      description:
        "Read-only status for one proposed batch. After the operator explicitly approves or rejects the exact batch in Minecraft, check this status and reread every affected block before reporting the result or proposing follow-up changes. An awaiting_approval status does not mean changes were applied; never approve on the operator's behalf.",
      inputSchema: { batchId: z.string().uuid() },
      outputSchema: {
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
      },
    },
    async ({ batchId }) => {
      try {
        const result = await bridgeState.requestBlockBatchStatus(batchId);
        return {
          content: [{ type: "text", text: JSON.stringify(result) }],
          structuredContent: result,
          isError:
            result.state === "rejected" ||
            result.state === "expired" ||
            result.state === "not_found" ||
            result.state === "unavailable",
        };
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown bridge error";
        return {
          content: [{ type: "text", text: `Block batch status unavailable: ${message}` }],
          isError: true,
        };
      }
    },
  );

  server.registerTool(
    "get_player_region",
    {
      title: "Minecraft player region",
      description:
        "Inspects at most 75 block positions in a 5×3×5 box centered on the selected online player's current block position. Read-only; never loads chunks. Positions in unloaded chunks and outside build height are explicitly marked.",
      inputSchema: {
        playerName: z.string().min(1).max(16).optional(),
      },
      outputSchema: {
        region: playerRegionSchema.nullable(),
        error: z
          .enum(["no_players_online", "player_name_required", "player_not_found", "server_unavailable"])
          .nullable(),
        observedAt: z.string().datetime({ offset: true }),
      },
    },
    async ({ playerName }) => {
      try {
        const result = await bridgeState.requestPlayerRegion(playerName);
        const text = result.error
          ? `Player region unavailable: ${result.error}`
          : JSON.stringify(result.region);
        return {
          content: [{ type: "text", text }],
          structuredContent: result,
          isError: result.error !== null,
        };
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown bridge error";
        return {
          content: [{ type: "text", text: `Minecraft player region unavailable: ${message}` }],
          isError: true,
        };
      }
    },
  );

  server.registerTool(
    "get_recipe_snapshot",
    {
      title: "Minecraft effective recipe snapshot",
      description:
        "Returns a bounded page of recipes from the active server RecipeManager, with item-ID ingredient alternatives and the recipe's display-result preview. It does not read pack scripts, include item components, or infer recipe provenance.",
      inputSchema: {
        page: z.number().int().nonnegative().max(1_000_000).default(0),
        pageSize: z.number().int().positive().max(5).default(2),
      },
      outputSchema: {
        snapshot: recipeSnapshotSchema.nullable(),
        error: z
          .enum([
            "server_unavailable",
            "page_out_of_range",
            "too_many_recipes",
            "response_too_large",
            "recipe_data_unavailable",
          ])
          .nullable(),
        observedAt: z.string().datetime({ offset: true }),
      },
    },
    async ({ page = 0, pageSize = 2 }) => {
      try {
        const result = await bridgeState.requestRecipeSnapshot(page, pageSize);
        const text = result.error
          ? `Minecraft recipe snapshot unavailable: ${result.error}`
          : JSON.stringify(result.snapshot);
        return {
          content: [{ type: "text", text }],
          structuredContent: result,
          isError: result.error !== null,
        };
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown bridge error";
        return {
          content: [{ type: "text", text: `Minecraft recipe snapshot unavailable: ${message}` }],
          isError: true,
        };
      }
    },
  );

  server.registerTool(
    "get_quest_snapshot",
    {
      title: "Minecraft quest progress snapshot",
      description:
        "Returns a bounded page of FTB Quests IDs, dependency IDs, and read-only team progress for an online player. Quest descriptions and reward text are intentionally omitted.",
      inputSchema: {
        playerName: z.string().regex(/^[A-Za-z0-9_]{1,16}$/).optional(),
        page: z.number().int().nonnegative().max(1_000_000).default(0),
        pageSize: z.number().int().positive().max(10).default(10),
      },
      outputSchema: {
        snapshot: questSnapshotSchema.nullable(),
        error: z
          .enum([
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
          ])
          .nullable(),
        observedAt: z.string().datetime({ offset: true }),
      },
    },
    async ({ playerName, page = 0, pageSize = 10 }) => {
      try {
        const result = await bridgeState.requestQuestSnapshot(playerName, page, pageSize);
        const text = result.error
          ? `Minecraft quest snapshot unavailable: ${result.error}`
          : JSON.stringify(result.snapshot);
        return {
          content: [{ type: "text", text }],
          structuredContent: result,
          isError: result.error !== null,
        };
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown bridge error";
        return {
          content: [{ type: "text", text: `Minecraft quest snapshot unavailable: ${message}` }],
          isError: true,
        };
      }
    },
  );

  server.registerTool(
    "inspect_schematic",
    {
      title: "Minecraft schematic preview",
      description:
        "Reads a local schematic from the configured import directory and returns bounded dimensions and block counts. Read-only; does not apply blocks or expose entity/block-entity data.",
      inputSchema: {
        fileName: z.string().min(1).max(255),
        page: z.number().int().nonnegative().max(1_000_000).default(0),
        pageSize: z.number().int().positive().max(50).default(20),
      },
      outputSchema: {
        snapshot: z.object({
          fileName: z.string().min(1).max(255),
          format: z.enum(["litematic", "schematic", "sponge_schematic", "vanilla_structure"]),
          dimensions: z.object({
            x: z.number().int().positive(),
            y: z.number().int().positive(),
            z: z.number().int().positive(),
          }).strict(),
          totalBlocks: z.number().int().positive(),
          nonAirBlocks: z.number().int().nonnegative(),
          uniqueBlockTypes: z.number().int().nonnegative(),
          page: z.number().int().nonnegative(),
          pageSize: z.number().int().positive().max(50),
          palette: z.array(z.object({
            blockId: z.string().min(1).max(255),
            count: z.number().int().positive(),
          }).strict()).max(50),
          hasMore: z.boolean(),
        }).strict().nullable(),
        error: z.enum([
          "schematics_directory_unavailable",
          "invalid_file_name",
          "file_not_found",
          "file_not_regular",
          "path_outside_directory",
          "unsupported_format",
          "file_too_large",
          "invalid_schematic",
          "limits_exceeded",
          "page_out_of_range",
        ]).nullable(),
      },
    },
    async ({ fileName, page = 0, pageSize = 20 }) => {
      try {
        const snapshot = await inspectSchematic(
          configuredSchematicDirectory ?? bridgeState.schematicsDirectory,
          fileName,
          page,
          pageSize,
        );
        const result = { snapshot, error: null };
        return {
          content: [{ type: "text", text: JSON.stringify(snapshot) }],
          structuredContent: result,
        };
      } catch (error) {
        if (error instanceof SchematicInspectionError) {
          const result = { snapshot: null, error: error.code };
          return {
            content: [{ type: "text", text: `Schematic preview unavailable: ${error.code}` }],
            structuredContent: result,
            isError: true,
          };
        }
        return {
          content: [{ type: "text", text: "Schematic preview failed: internal_error" }],
          isError: true,
        };
      }
    },
  );

  server.registerTool(
    "get_registry_snapshot",
    {
      title: "Minecraft registry snapshot",
      description:
        "Lists a bounded page of registered content from the active server, such as mod namespaces, item IDs, block IDs and recipe IDs. Read-only and page-limited for safe discovery.",
      inputSchema: {
        kind: z.enum(["mods", "items", "blocks", "tags", "recipes"]),
        page: z.number().int().nonnegative().default(0),
        pageSize: z.number().int().positive().max(50).default(20),
      },
      outputSchema: {
        snapshot: z
          .object({
            kind: z.enum(["mods", "items", "blocks", "tags", "recipes"]),
            page: z.number().int().nonnegative(),
            pageSize: z.number().int().positive().max(50),
            total: z.number().int().nonnegative(),
            entries: z.array(
              z.object({
                id: z.string().min(1).max(255),
                label: z.string().min(1).max(255).optional(),
                count: z.number().int().nonnegative().optional(),
              }).strict(),
            ).max(50),
            observedAt: z.string().datetime({ offset: true }),
          })
          .nullable(),
        error: z.enum(["server_unavailable", "invalid_kind", "page_out_of_range"]).nullable(),
        observedAt: z.string().datetime({ offset: true }),
      },
    },
    async ({ kind, page = 0, pageSize = 20 }) => {
      try {
        const result = await bridgeState.requestRegistrySnapshot(kind, page, pageSize);
        const text = result.error
          ? `Registry snapshot unavailable: ${result.error}`
          : JSON.stringify(result.snapshot);
        return {
          content: [{ type: "text", text }],
          structuredContent: result,
          isError: result.error !== null,
        };
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown bridge error";
        return {
          content: [{ type: "text", text: `Minecraft registry snapshot unavailable: ${message}` }],
          isError: true,
        };
      }
    },
  );

  return server;
}
