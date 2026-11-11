import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import { BridgeState } from "./bridge/bridge-state.js";
import {
  blockPropertySchema,
  inventoryItemSchema,
  playerRegionSchema,
  questSnapshotSchema,
  recipeSnapshotSchema,
  schematicCatalogResponseSchema,
  schematicBuildResponseSchema,
} from "./bridge/protocol.js";
import {
  inspectSchematic,
  SchematicInspectionError,
} from "./schematics/schematic-reader.js";
import {
  downloadSchematic,
  SchematicDownloadError,
  schematicDownloadSettingsFromEnvironment,
  type SchematicDownloadSettings,
} from "./schematics/schematic-download.js";

export function createMcpServer(
  bridgeState: BridgeState,
  configuredSchematicDirectory = process.env.MINECRAFT_SCHEMATICS_DIR,
  schematicDownloadSettings: SchematicDownloadSettings = schematicDownloadSettingsFromEnvironment(),
): McpServer {
  const server = new McpServer({
    name: "minecraft-ai-bridge",
    version: "0.1.0",
  });
  const schematicCatalogOutputSchema = schematicCatalogResponseSchema
    .omit({ protocolVersion: true, type: true, requestId: true }).shape;
  const schematicBuildOutputSchema = schematicBuildResponseSchema
    .omit({ protocolVersion: true, type: true, requestId: true }).shape;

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
        "Inspects one block at explicit integer coordinates in a loaded dimension. Read-only; it never loads chunks or explores the world. Before using break_block, inspect the exact target and explain the expected block and effect to the user. Returns an explicit error if the dimension, height, or chunk is unavailable.",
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
    "break_block",
    {
      title: "Break a Minecraft block",
      description:
        "Immediately attempts to break exactly one block using the named online player's normal server-side block-breaking behavior, including vanilla drops and multiblock behavior (breaking either bed half can remove the bed). The server-side allowBreakBlock config defaults to false; when disabled, the request is rejected with writes_disabled. Only call after the user explicitly confirmed in this chat the bounded plan containing this exact player, dimension, position, expected block, and effect. This tool does not ask for confirmation, and the server cannot verify that chat confirmation occurred. The server requires the player to be in the requested dimension, within normal block reach, the chunk already loaded, and the current block ID to match expectedBlockId. This does not move the player and cannot place or set arbitrary blocks.",
      inputSchema: {
        playerName: z.string().regex(/^[A-Za-z0-9_]{1,16}$/),
        dimension: z.string().min(1).max(255).regex(/^[a-z0-9_.-]+:[a-z0-9/._-]+$/),
        x: z.number().int().safe().min(-30_000_000).max(30_000_000),
        y: z.number().int().safe().min(-30_000_000).max(30_000_000),
        z: z.number().int().safe().min(-30_000_000).max(30_000_000),
        expectedBlockId: z.string().min(1).max(255).regex(/^[a-z0-9_.-]+:[a-z0-9/._-]+$/),
      },
      outputSchema: {
        dimension: z.string().min(1).max(255),
        x: z.number().int().safe().min(-30_000_000).max(30_000_000),
        y: z.number().int().safe().min(-30_000_000).max(30_000_000),
        z: z.number().int().safe().min(-30_000_000).max(30_000_000),
        state: z.enum(["broken", "rejected"]),
        blockIdBefore: z.string().min(1).max(255).regex(/^[a-z0-9_.-]+:[a-z0-9/._-]+$/).nullable(),
        blockIdAfter: z.string().min(1).max(255).regex(/^[a-z0-9_.-]+:[a-z0-9/._-]+$/).nullable(),
        error: z.enum([
          "server_unavailable",
          "invalid_dimension",
          "dimension_not_found",
          "player_not_found",
          "player_dimension_mismatch",
          "coordinates_out_of_range",
          "out_of_build_height",
          "chunk_not_loaded",
          "invalid_block",
          "state_changed",
          "out_of_reach",
          "break_denied",
          "no_change",
        ]).nullable(),
        observedAt: z.string().datetime({ offset: true }),
      },
    },
    async ({ playerName, dimension, x, y, z, expectedBlockId }) => {
      try {
        const result = await bridgeState.breakBlock(playerName, dimension, x, y, z, expectedBlockId);
        return {
          content: [{ type: "text", text: JSON.stringify(result) }],
          structuredContent: result,
          isError: result.state === "rejected",
        };
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown bridge error";
        return {
          content: [{ type: "text", text: `Minecraft block break failed: ${message}` }],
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
    "download_schematic",
    {
      title: "Download a schematic",
      description:
        "Downloads one .schem, .litematic, or .nbt file to the local schematics/downloads directory. Disabled by default and restricted to exact HTTPS domains configured by the operator. The file is size-bounded, validated with the local NBT decompression/depth limits, and never overwrites an existing file. Before writing, asks the user to confirm the final URL, domain, byte size, SHA-256, and license note. Downloading never creates a build plan or changes the Minecraft world.",
      inputSchema: {
        url: z.string().min(1).max(2048).url(),
      },
      outputSchema: {
        downloaded: z.boolean(),
        error: z.enum([
          "download_disabled",
          "download_not_configured",
          "invalid_url",
          "insecure_url",
          "domain_not_allowed",
          "redirect_not_allowed",
          "too_many_redirects",
          "http_error",
          "file_too_large",
          "unsupported_extension",
          "invalid_file_name",
          "invalid_schematic",
          "limits_exceeded",
          "schematics_directory_unavailable",
          "unsafe_download_directory",
          "file_already_exists",
          "confirmation_declined",
          "confirmation_unavailable",
        ]).nullable(),
        url: z.string().url().nullable(),
        domain: z.string().min(1).nullable(),
        finalUrl: z.string().url().nullable(),
        finalDomain: z.string().min(1).nullable(),
        fileName: z.string().min(1).nullable(),
        sizeBytes: z.number().int().nonnegative().nullable(),
        sha256: z.string().regex(/^[0-9a-f]{64}$/).nullable(),
        sidecarFileName: z.string().min(1).nullable(),
        licenseNote: z.string().max(500).nullable(),
      },
    },
    async ({ url }) => {
      try {
        const result = await downloadSchematic(
          configuredSchematicDirectory ?? bridgeState.schematicsDirectory,
          url,
          schematicDownloadSettings,
          async (preview) => {
            if (!server.server.getClientCapabilities()?.elicitation?.form) {
              throw new SchematicDownloadError("confirmation_unavailable");
            }
            const response = await server.server.elicitInput({
              mode: "form",
              message: [
                "Confirme explicitamente a gravação local deste schematic.",
                `URL solicitada: ${preview.url}`,
                `Domínio solicitado: ${preview.domain}`,
                `URL final: ${preview.finalUrl}`,
                `Domínio final: ${preview.finalDomain}`,
                `Tamanho: ${preview.sizeBytes} bytes`,
                `SHA-256: ${preview.sha256}`,
                `Arquivo: ${preview.fileName}`,
                "O conteúdo foi baixado e validado em arquivo temporário, já removido; nenhum arquivo foi salvo em schematics/downloads. Segredos na query da URL e fragmentos são ocultados.",
              ].join("\n"),
              requestedSchema: {
                type: "object",
                properties: {
                  confirm: {
                    type: "boolean",
                    title: "Confirmar gravação",
                    description: "Gravar o arquivo e o sidecar na pasta schematics/downloads?",
                    default: false,
                  },
                  licenseNote: {
                    type: "string",
                    title: "Nota de licença",
                    description: "Informe a licença verificada ou que ela não foi verificada.",
                    minLength: 1,
                    maxLength: 500,
                  },
                },
                required: ["confirm", "licenseNote"],
              },
            });
            if (
              response.action !== "accept" ||
              response.content?.confirm !== true ||
              typeof response.content.licenseNote !== "string"
            ) {
              return { accepted: false };
            }
            return { accepted: true, licenseNote: response.content.licenseNote };
          },
        );
        const output = {
          downloaded: true,
          error: null,
          url: result.url,
          domain: result.domain,
          finalUrl: result.finalUrl,
          finalDomain: result.finalDomain,
          fileName: result.fileName,
          sizeBytes: result.sizeBytes,
          sha256: result.sha256,
          sidecarFileName: result.sidecarFileName,
          licenseNote: result.licenseNote,
        };
        return {
          content: [{
            type: "text",
            text: `Download salvo: ${result.url} -> ${result.finalUrl} | domínio ${result.domain} -> ${result.finalDomain} | ${result.sizeBytes} bytes | SHA-256 ${result.sha256} | ${result.fileName}`,
          }],
          structuredContent: output,
        };
      } catch (error) {
        if (!(error instanceof SchematicDownloadError)) throw error;
        const output = {
          downloaded: false,
          error: error.code,
          url: null,
          domain: null,
          finalUrl: null,
          finalDomain: null,
          fileName: null,
          sizeBytes: null,
          sha256: null,
          sidecarFileName: null,
          licenseNote: null,
        };
        return {
          content: [{ type: "text", text: `Schematic download unavailable: ${error.code}` }],
          structuredContent: output,
          isError: true,
        };
      }
    },
  );

  server.registerTool(
    "list_schematics",
    {
      title: "List server schematics",
      description:
        "Lists a bounded page of schematic files from the active Minecraft server's schematics directory. Read-only; does not load chunks or change the world.",
      inputSchema: {
        page: z.number().int().nonnegative().max(1_000_000).default(0),
        pageSize: z.number().int().positive().max(10).default(10),
      },
      outputSchema: schematicCatalogOutputSchema,
    },
    async ({ page = 0, pageSize = 10 }) => {
      try {
        const result = await bridgeState.requestSchematicCatalog({ operation: "list", page, pageSize });
        return {
          content: [{ type: "text", text: JSON.stringify(result) }],
          structuredContent: result,
          ...(result.error ? { isError: true } : {}),
        };
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown bridge error";
        return {
          content: [{ type: "text", text: `Minecraft schematic list unavailable: ${message}` }],
          isError: true,
        };
      }
    },
  );

  server.registerTool(
    "search_schematics",
    {
      title: "Search server schematics",
      description:
        "Searches server schematic filenames, metadata terms, and block IDs using all query terms. Returns a bounded page; read-only.",
      inputSchema: {
        query: z.string().min(1).max(128),
        page: z.number().int().nonnegative().max(1_000_000).default(0),
        pageSize: z.number().int().positive().max(10).default(10),
      },
      outputSchema: schematicCatalogOutputSchema,
    },
    async ({ query, page = 0, pageSize = 10 }) => {
      try {
        const result = await bridgeState.requestSchematicCatalog({
          operation: "search", query, page, pageSize,
        });
        return {
          content: [{ type: "text", text: JSON.stringify(result) }],
          structuredContent: result,
          ...(result.error ? { isError: true } : {}),
        };
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown bridge error";
        return {
          content: [{ type: "text", text: `Minecraft schematic search unavailable: ${message}` }],
          isError: true,
        };
      }
    },
  );

  server.registerTool(
    "get_schematic_info",
    {
      title: "Get server schematic information",
      description:
        "Returns a bounded manifest for one schematic file on the active Minecraft server. Read-only; excludes metadata author/name fields.",
      inputSchema: {
        fileName: z.string().min(1).max(255),
      },
      outputSchema: schematicCatalogOutputSchema,
    },
    async ({ fileName }) => {
      try {
        const result = await bridgeState.requestSchematicCatalog({ operation: "info", fileName });
        return {
          content: [{ type: "text", text: JSON.stringify(result) }],
          structuredContent: result,
          ...(result.error ? { isError: true } : {}),
        };
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown bridge error";
        return {
          content: [{ type: "text", text: `Minecraft schematic info unavailable: ${message}` }],
          isError: true,
        };
      }
    },
  );

  server.registerTool(
    "get_schematic_materials",
    {
      title: "Get server schematic materials",
      description:
        "Resolves schematic block types against the active server registries and returns bounded item requirements and Needs attention diagnostics. It does not read player inventory or change the world.",
      inputSchema: {
        fileName: z.string().min(1).max(255),
      },
      outputSchema: schematicCatalogOutputSchema,
    },
    async ({ fileName }) => {
      try {
        const result = await bridgeState.requestSchematicCatalog({ operation: "materials", fileName });
        return {
          content: [{ type: "text", text: JSON.stringify(result) }],
          structuredContent: result,
          ...(result.error ? { isError: true } : {}),
        };
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown bridge error";
        return {
          content: [{ type: "text", text: `Minecraft schematic materials unavailable: ${message}` }],
          isError: true,
        };
      }
    },
  );

  server.registerTool(
    "propose_schematic_build",
    {
      title: "Propose a schematic build",
      description:
        "Creates a bounded schematic build proposal and returns its exact plan summary and hash; it never changes blocks. The server-side allowSchematicBuild setting defaults to false. If enabled, an operator must review and approve the proposal in-game. This MCP tool cannot approve, cancel, or undo. Destinations must already be loaded; replace=true explicitly permits replacing non-air blocks and reports the affected types.",
      inputSchema: {
        fileName: z.string().min(1).max(255),
        dimension: z.string().min(1).max(255).regex(/^[a-z0-9_.-]+:[a-z0-9/._-]+$/),
        x: z.number().int().safe().min(-30_000_000).max(30_000_000),
        y: z.number().int().safe().min(-30_000_000).max(30_000_000),
        z: z.number().int().safe().min(-30_000_000).max(30_000_000),
        rotation: z.enum(["none", "cw90", "cw180", "ccw90"]),
        mirror: z.enum(["none", "x", "z"]),
        replace: z.boolean().default(false),
      },
      outputSchema: schematicBuildOutputSchema,
    },
    async ({ fileName, dimension, x, y, z, rotation, mirror, replace = false }) => {
      try {
        const result = await bridgeState.requestSchematicBuild({
          operation: "propose",
          fileName,
          dimension,
          x,
          y,
          z,
          rotation,
          mirror,
          replace,
        });
        const text = result.error
          ? `Schematic build proposal unavailable: ${result.error}`
          : JSON.stringify(result);
        return {
          content: [{ type: "text", text }],
          structuredContent: result,
          isError: result.error !== null,
        };
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown bridge error";
        return {
          content: [{ type: "text", text: `Schematic build proposal unavailable: ${message}` }],
          isError: true,
        };
      }
    },
  );

  server.registerTool(
    "get_schematic_build_status",
    {
      title: "Get schematic build status",
      description:
        "Reads the lifecycle status of one schematic proposal or approved build. Read-only; it cannot approve, cancel, or undo operations.",
      inputSchema: {
        id: z.string().regex(/^[0-9a-f]{10}$/),
      },
      outputSchema: schematicBuildOutputSchema,
    },
    async ({ id }) => {
      try {
        const result = await bridgeState.requestSchematicBuild({ operation: "status", id });
        const text = result.error
          ? `Schematic build status unavailable: ${result.error}`
          : JSON.stringify(result);
        return {
          content: [{ type: "text", text }],
          structuredContent: result,
          isError: result.error !== null,
        };
      } catch (error) {
        const message = error instanceof Error ? error.message : "Unknown bridge error";
        return {
          content: [{ type: "text", text: `Schematic build status unavailable: ${message}` }],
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
