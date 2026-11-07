import { randomUUID } from "node:crypto";
import WebSocket from "ws";
import {
  PROTOCOL_VERSION,
  blockStateRequestSchema,
  blockBatchProposeRequestSchema,
  blockBatchStatusRequestSchema,
  bridgeMessageSchema,
  playerStateRequestSchema,
  playerInventoryRequestSchema,
  playerRegionRequestSchema,
  registrySnapshotRequestSchema,
  questSnapshotRequestSchema,
  recipeSnapshotRequestSchema,
  statusRequestSchema,
  worldInfoRequestSchema,
  type MinecraftStatus,
  type BlockState,
  type BlockBatchChange,
  type PlayerRegion,
  type PlayerState,
  type PlayerInventory,
  type WorldInfo,
  type BridgeMessage,
  type RegistrySnapshot,
  type QuestSnapshot,
  type RecipeSnapshot,
  type ServerHello,
} from "./protocol.js";

type PendingRequest = {
  responseType:
    | "status_response"
    | "world_info_response"
    | "player_state_response"
    | "player_inventory_response"
    | "block_state_response"
    | "block_batch_propose_response"
    | "block_batch_status_response"
    | "player_region_response"
    | "registry_snapshot_response"
    | "quest_snapshot_response"
    | "recipe_snapshot_response";
  label: string;
  resolve: (message: BridgeMessage) => void;
  reject: (error: Error) => void;
  timeout: NodeJS.Timeout;
};

export class BridgeState {
  private socket: WebSocket | undefined;
  private hello: ServerHello | undefined;
  private readonly pending = new Map<string, PendingRequest>();

  get schematicsDirectory(): string | undefined {
    return this.hello?.schematicsDirectory;
  }

  proposeBlockBatch(
    dimension: string,
    changes: BlockBatchChange[],
    timeoutMs = 5_000,
  ): Promise<{
    batchId: string;
    dimension: string;
    state: "awaiting_approval" | "rejected";
    changeCount: number | null;
    changes: BlockBatchChange[];
    expiresAt: string | null;
    error: string | null;
  }> {
    const request = blockBatchProposeRequestSchema.parse({
      protocolVersion: PROTOCOL_VERSION,
      type: "block_batch_propose_request",
      requestId: randomUUID(),
      batchId: randomUUID(),
      dimension,
      changes,
    });
    return this.request(
      request,
      "block_batch_propose_response",
      "block batch proposal",
      (message) => {
        if (message.type !== "block_batch_propose_response") {
          throw new Error("Unexpected Minecraft block batch proposal response");
        }
        return {
          batchId: message.batchId,
          dimension: message.dimension,
          state: message.state,
          changeCount: message.changeCount,
          changes: message.changes,
          expiresAt: message.expiresAt,
          error: message.error,
        };
      },
      timeoutMs,
    );
  }

  requestBlockBatchStatus(
    batchId: string,
    timeoutMs = 5_000,
  ): Promise<{
    batchId: string;
    state:
      | "awaiting_approval"
      | "applied"
      | "partially_applied"
      | "rejected"
      | "expired"
      | "not_found"
      | "unavailable";
    appliedCount: number;
    error: string | null;
    expiresAt: string | null;
  }> {
    const request = blockBatchStatusRequestSchema.parse({
      protocolVersion: PROTOCOL_VERSION,
      type: "block_batch_status_request",
      requestId: randomUUID(),
      batchId,
    });
    return this.request(
      request,
      "block_batch_status_response",
      "block batch status",
      (message) => {
        if (message.type !== "block_batch_status_response") {
          throw new Error("Unexpected Minecraft block batch status response");
        }
        return {
          batchId: message.batchId,
          state: message.state,
          appliedCount: message.appliedCount,
          error: message.error,
          expiresAt: message.expiresAt,
        };
      },
      timeoutMs,
    );
  }

  get isConnected(): boolean {
    return this.socket?.readyState === WebSocket.OPEN && this.hello !== undefined;
  }

  attach(socket: WebSocket): void {
    const previousSocket = this.socket;
    this.disconnect(new Error("Minecraft bridge connection replaced"));
    if (previousSocket && previousSocket !== socket && previousSocket.readyState === WebSocket.OPEN) {
      previousSocket.close(4001, "Bridge connection replaced");
    }
    this.socket = socket;
    this.hello = undefined;

    socket.on("message", (data, isBinary) => {
      const payload = Buffer.isBuffer(data)
        ? data
        : Array.isArray(data)
          ? Buffer.concat(data)
          : Buffer.from(data);
      if (isBinary || payload.byteLength > 8_192) {
        socket.close(1009, "Invalid message size or type");
        return;
      }
      this.receive(socket, payload.toString("utf8"));
    });

    socket.on("close", (code, reason) => {
      console.error(
        `Minecraft bridge WebSocket closed (code ${code}, reason length ${reason.byteLength})`,
      );
      this.disconnectSocket(socket);
    });
    socket.on("error", () => {
      console.error("Minecraft bridge WebSocket error");
      this.disconnectSocket(socket);
    });
  }

  requestStatus(timeoutMs = 4_000): Promise<MinecraftStatus> {
    const request = statusRequestSchema.parse({
      protocolVersion: PROTOCOL_VERSION,
      type: "status_request",
      requestId: randomUUID(),
    });
    return this.request(request, "status_response", "status", (message) => {
      if (message.type !== "status_response") {
        throw new Error("Unexpected Minecraft status response");
      }
      return message.status;
    }, timeoutMs);
  }

  requestWorldInfo(timeoutMs = 4_000): Promise<WorldInfo> {
    const request = worldInfoRequestSchema.parse({
      protocolVersion: PROTOCOL_VERSION,
      type: "world_info_request",
      requestId: randomUUID(),
    });
    return this.request(request, "world_info_response", "world info", (message) => {
      if (message.type !== "world_info_response") {
        throw new Error("Unexpected Minecraft world info response");
      }
      return message.worldInfo;
    }, timeoutMs);
  }

  requestPlayerState(playerName?: string, timeoutMs = 4_000): Promise<{
    player: PlayerState | null;
    error: "no_players_online" | "player_name_required" | "player_not_found" | null;
    observedAt: string;
  }> {
    const request = playerStateRequestSchema.parse({
      protocolVersion: PROTOCOL_VERSION,
      type: "player_state_request",
      requestId: randomUUID(),
      ...(playerName === undefined ? {} : { playerName }),
    });
    return this.request(request, "player_state_response", "player state", (message) => {
      if (message.type !== "player_state_response") {
        throw new Error("Unexpected Minecraft player state response");
      }
      return {
        player: message.player,
        error: message.error,
        observedAt: message.observedAt,
      };
    }, timeoutMs);
  }

  requestPlayerInventory(playerName?: string, timeoutMs = 4_000): Promise<{
    player: PlayerInventory | null;
    error: "no_players_online" | "player_name_required" | "player_not_found" | null;
    observedAt: string;
  }> {
    const request = playerInventoryRequestSchema.parse({
      protocolVersion: PROTOCOL_VERSION,
      type: "player_inventory_request",
      requestId: randomUUID(),
      ...(playerName === undefined ? {} : { playerName }),
    });
    return this.request(
      request,
      "player_inventory_response",
      "player inventory",
      (message) => {
        if (message.type !== "player_inventory_response") {
          throw new Error("Unexpected Minecraft player inventory response");
        }
        return {
          player: message.player,
          error: message.error,
          observedAt: message.observedAt,
        };
      },
      timeoutMs,
    );
  }

  requestBlockState(
    dimension: string,
    x: number,
    y: number,
    z: number,
    timeoutMs = 4_000,
  ): Promise<{
    block: BlockState | null;
    error:
      | "invalid_dimension"
      | "dimension_not_found"
      | "coordinates_out_of_range"
      | "out_of_build_height"
      | "chunk_not_loaded"
      | "server_unavailable"
      | null;
    observedAt: string;
  }> {
    const request = blockStateRequestSchema.parse({
      protocolVersion: PROTOCOL_VERSION,
      type: "block_state_request",
      requestId: randomUUID(),
      dimension,
      x,
      y,
      z,
    });
    return this.request(request, "block_state_response", "block state", (message) => {
      if (message.type !== "block_state_response") {
        throw new Error("Unexpected Minecraft block state response");
      }
      return {
        block: message.block,
        error: message.error,
        observedAt: message.observedAt,
      };
    }, timeoutMs);
  }

  requestPlayerRegion(playerName?: string, timeoutMs = 4_000): Promise<{
    region: PlayerRegion | null;
    error:
      | "no_players_online"
      | "player_name_required"
      | "player_not_found"
      | "server_unavailable"
      | null;
    observedAt: string;
  }> {
    const request = playerRegionRequestSchema.parse({
      protocolVersion: PROTOCOL_VERSION,
      type: "player_region_request",
      requestId: randomUUID(),
      ...(playerName === undefined ? {} : { playerName }),
    });
    return this.request(request, "player_region_response", "player region", (message) => {
      if (message.type !== "player_region_response") {
        throw new Error("Unexpected Minecraft player region response");
      }
      return {
        region: message.region,
        error: message.error,
        observedAt: message.observedAt,
      };
    }, timeoutMs);
  }

  requestRegistrySnapshot(
    kind: "mods" | "items" | "blocks" | "tags" | "recipes",
    page = 0,
    pageSize = 20,
    timeoutMs = 4_000,
  ): Promise<{
    snapshot: RegistrySnapshot | null;
    error: "server_unavailable" | "invalid_kind" | "page_out_of_range" | null;
    observedAt: string;
  }> {
    const request = registrySnapshotRequestSchema.parse({
      protocolVersion: PROTOCOL_VERSION,
      type: "registry_snapshot_request",
      requestId: randomUUID(),
      kind,
      page,
      pageSize,
    });
    return this.request(request, "registry_snapshot_response", "registry snapshot", (message) => {
      if (message.type !== "registry_snapshot_response") {
        throw new Error("Unexpected Minecraft registry snapshot response");
      }
      return {
        snapshot: message.snapshot,
        error: message.error,
        observedAt: message.observedAt,
      };
    }, timeoutMs);
  }

  requestQuestSnapshot(
    playerName: string | undefined,
    page = 0,
    pageSize = 10,
    timeoutMs = 10_000,
  ): Promise<{
    snapshot: QuestSnapshot | null;
    error:
      | "server_unavailable"
      | "quests_unavailable"
      | "no_players_online"
      | "player_name_required"
      | "player_not_found"
      | "player_progress_unavailable"
      | "page_out_of_range"
      | "integration_incompatible"
      | "too_many_quests"
      | "response_too_large"
      | null;
    observedAt: string;
  }> {
    const request = questSnapshotRequestSchema.parse({
      protocolVersion: PROTOCOL_VERSION,
      type: "quest_snapshot_request",
      requestId: randomUUID(),
      ...(playerName === undefined ? {} : { playerName }),
      page,
      pageSize,
    });
    return this.request(request, "quest_snapshot_response", "quest snapshot", (message) => {
      if (message.type !== "quest_snapshot_response") {
        throw new Error("Unexpected Minecraft quest snapshot response");
      }
      return {
        snapshot: message.snapshot,
        error: message.error,
        observedAt: message.observedAt,
      };
    }, timeoutMs);
  }

  requestRecipeSnapshot(
    page = 0,
    pageSize = 2,
    timeoutMs = 5_000,
  ): Promise<{
    snapshot: RecipeSnapshot | null;
    error:
      | "server_unavailable"
      | "page_out_of_range"
      | "too_many_recipes"
      | "response_too_large"
      | "recipe_data_unavailable"
      | null;
    observedAt: string;
  }> {
    const request = recipeSnapshotRequestSchema.parse({
      protocolVersion: PROTOCOL_VERSION,
      type: "recipe_snapshot_request",
      requestId: randomUUID(),
      page,
      pageSize,
    });
    return this.request(request, "recipe_snapshot_response", "recipe snapshot", (message) => {
      if (message.type !== "recipe_snapshot_response") {
        throw new Error("Unexpected Minecraft recipe snapshot response");
      }
      return {
        snapshot: message.snapshot,
        error: message.error,
        observedAt: message.observedAt,
      };
    }, timeoutMs);
  }

  private request<T>(
    request: object & { requestId: string },
    responseType: PendingRequest["responseType"],
    label: string,
    select: (message: BridgeMessage) => T,
    timeoutMs: number,
  ): Promise<T> {
    const socket = this.socket;
    if (!socket || socket.readyState !== WebSocket.OPEN || !this.hello) {
      return Promise.reject(new Error("Minecraft server is not connected to the bridge"));
    }

    return new Promise<T>((resolve, reject) => {
      const timeout = setTimeout(() => {
        this.pending.delete(request.requestId);
        console.error(`Timed out waiting for Minecraft ${label} response`);
        reject(new Error(`Timed out waiting for Minecraft ${label}`));
      }, timeoutMs);
      this.pending.set(request.requestId, {
        responseType,
        label,
        resolve: (message) => {
          try {
            resolve(select(message));
          } catch (error) {
            reject(error instanceof Error ? error : new Error(`Invalid Minecraft ${label} response`));
          }
        },
        reject,
        timeout,
      });
      console.error(`Minecraft ${label} request sent`);
      socket.send(JSON.stringify(request), (error) => {
        if (error) {
          const pending = this.pending.get(request.requestId);
          if (pending) {
            clearTimeout(pending.timeout);
            this.pending.delete(request.requestId);
            console.error(`Could not send Minecraft ${label} request`);
            pending.reject(new Error(`Could not send ${label} request to Minecraft`));
          }
        }
      });
    });
  }

  close(): void {
    const socket = this.socket;
    this.disconnectSocket(socket);
    socket?.close(1000, "MCP server stopping");
  }

  private receive(socket: WebSocket, rawMessage: string): void {
    if (socket !== this.socket) {
      return;
    }
    let json: unknown;
    try {
      json = JSON.parse(rawMessage) as unknown;
    } catch {
      socket.close(1007, "Invalid JSON");
      return;
    }

    const result = bridgeMessageSchema.safeParse(json);
    if (!result.success) {
      const issues = result.error.issues
        .slice(0, 8)
        .map((issue) => `${issue.path.join(".") || "<root>"}:${issue.code}`)
        .join(", ");
      const candidate = json as { type?: unknown; requestId?: unknown };
      if (typeof candidate.requestId === "string") {
        const pending = this.pending.get(candidate.requestId);
        if (pending && candidate.type === pending.responseType) {
          clearTimeout(pending.timeout);
          this.pending.delete(candidate.requestId);
          const error = `Invalid Minecraft ${pending.label} response: ${issues}`;
          console.error(error);
          pending.reject(new Error(error));
          return;
        }
      }
      console.error(`Rejected bridge message: schema validation failed (${issues})`);
      socket.close(1008, "Invalid protocol message");
      return;
    }

    const message = result.data;
    if (message.type === "server_hello") {
      this.hello = message;
      console.error("Minecraft mod handshake completed");
      return;
    }

    const pending = this.pending.get(message.requestId);
    if (!pending) {
      console.error("Ignored Minecraft response without a pending request");
      return;
    }
    clearTimeout(pending.timeout);
    this.pending.delete(message.requestId);
    if (message.type !== pending.responseType) {
      pending.reject(new Error("Minecraft bridge response type did not match the request"));
      return;
    }
    console.error(`Minecraft ${message.type.replace("_response", "")} response received`);
    pending.resolve(message);
  }

  private disconnectSocket(socket: WebSocket | undefined): void {
    if (!socket || socket !== this.socket) {
      return;
    }
    this.disconnect(new Error("Minecraft bridge connection closed"));
  }

  private disconnect(reason: Error): void {
    this.socket = undefined;
    this.hello = undefined;
    for (const [requestId, pending] of this.pending) {
      clearTimeout(pending.timeout);
      pending.reject(reason);
      this.pending.delete(requestId);
    }
  }
}
