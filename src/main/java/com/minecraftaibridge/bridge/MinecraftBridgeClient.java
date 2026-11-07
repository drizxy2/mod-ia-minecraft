package com.minecraftaibridge.bridge;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.minecraftaibridge.MinecraftAIBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.fml.loading.FMLPaths;

import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class MinecraftBridgeClient implements AutoCloseable {
    private static final Gson GSON = new GsonBuilder().serializeNulls().create();
    private static final int PROTOCOL_VERSION = 1;
    private static final int MAX_MESSAGE_CHARS = 8_192;
    private static final int MAX_DIMENSIONS = 16;
    private static final int MAIN_INVENTORY_SLOTS = 36;
    private static final int ARMOR_INVENTORY_SLOTS = 4;
    private static final int OFFHAND_INVENTORY_SLOT = 40;
    private static final int MAX_ITEM_ID_LENGTH = 255;
    private static final int MAX_BLOCK_PROPERTIES = 32;
    private static final int MAX_BLOCK_PROPERTY_TEXT_LENGTH = 128;
    private static final int MAX_HORIZONTAL_BLOCK_COORDINATE = 30_000_000;
    private static final int MAX_QUEST_PAGE_SIZE = 10;
    private static final int MAX_QUESTS = 10_000;
    private static final int MAX_QUEST_DEPENDENCIES = 16;
    private static final int MAX_RECIPE_PAGE_SIZE = 5;
    private static final int MAX_RECIPE_INGREDIENTS = 16;
    private static final int MAX_RECIPE_ALTERNATIVES = 16;
    private static final int MAX_RECIPES = 100_000;
    private static final int MAX_BLOCK_BATCH_SIZE = 8;
    private static final int MAX_PENDING_BLOCK_BATCHES = 32;
    private static final long BLOCK_BATCH_TTL_MILLIS = 120_000;
    private static final long TERMINAL_BATCH_RETENTION_MILLIS = 300_000;
    private static final int MIN_TOKEN_LENGTH = 32;
    private static final Pattern REQUEST_ID_PATTERN =
            Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[1-5][0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}$");
    private static final Pattern PLAYER_NAME_PATTERN = Pattern.compile("^[A-Za-z0-9_]{1,16}$");

    private final AtomicReference<ServerStatus> latestStatus = new AtomicReference<>();
    private final AtomicReference<WorldInfoSnapshot> latestWorldInfo = new AtomicReference<>();
    private final AtomicReference<List<PlayerSnapshot>> latestPlayers =
            new AtomicReference<>(List.of());
    private final AtomicReference<List<PlayerInventorySnapshot>> latestInventories =
            new AtomicReference<>(List.of());
    private final AtomicReference<WebSocket> webSocket = new AtomicReference<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Map<String, PendingBlockBatch> blockBatches = new HashMap<>();
    private volatile boolean writesEnabled;
    private final AtomicBoolean reconnectScheduled = new AtomicBoolean();
    private final AtomicInteger reconnectAttempts = new AtomicInteger();
    private final ScheduledExecutorService reconnectExecutor =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "minecraft-ai-bridge-reconnect");
                thread.setDaemon(true);
                return thread;
            });
    private final HttpClient httpClient = HttpClient.newHttpClient();

    private URI endpoint;
    private String token;
    private long startedAtMillis;
    private volatile MinecraftServer server;

    public void start(MinecraftServer server) {
        this.server = server;
        startedAtMillis = System.currentTimeMillis();
        updateStatus(server);

        String configuredToken = System.getenv("MINECRAFT_BRIDGE_TOKEN");
        if (configuredToken == null || configuredToken.length() < MIN_TOKEN_LENGTH) {
            MinecraftAIBridge.LOGGER.warn(
                    "Bridge desativada: defina MINECRAFT_BRIDGE_TOKEN com pelo menos {} caracteres.",
                    MIN_TOKEN_LENGTH
            );
            return;
        }

        String configuredEndpoint = System.getenv().getOrDefault(
                "MINECRAFT_BRIDGE_URL",
                "ws://127.0.0.1:8765"
        );
        try {
            URI parsedEndpoint = URI.create(configuredEndpoint);
            String scheme = parsedEndpoint.getScheme();
            String host = parsedEndpoint.getHost();
            boolean loopbackHost = host != null && (
                    "127.0.0.1".equalsIgnoreCase(host)
                            || "localhost".equalsIgnoreCase(host)
                            || "::1".equals(host)
                            || "[::1]".equalsIgnoreCase(host)
            );
            if ((!("ws".equals(scheme) || "wss".equals(scheme))
                    || host == null
                    || ("ws".equals(scheme) && !loopbackHost))) {
                throw new IllegalArgumentException("endpoint deve ser uma URL ws:// ou wss:// válida");
            }
            endpoint = parsedEndpoint;
            token = configuredToken;
        } catch (IllegalArgumentException exception) {
            MinecraftAIBridge.LOGGER.error("Bridge desativada: MINECRAFT_BRIDGE_URL inválida.");
            return;
        }

        connect();
    }

    public void updateStatus(MinecraftServer server) {
        String observedAt = Instant.now().toString();
        latestStatus.set(new ServerStatus(
                true,
                MinecraftAIBridge.MINECRAFT_VERSION,
                MinecraftAIBridge.NEOFORGE_VERSION,
                MinecraftAIBridge.MOD_VERSION,
                server.isDedicatedServer() ? "dedicated" : "integrated",
                server.getPlayerList().getPlayerCount(),
                server.getPlayerList().getMaxPlayers(),
                Math.max(0, (System.currentTimeMillis() - startedAtMillis) / 1_000),
                observedAt
        ));

        List<PlayerSnapshot> players = server.getPlayerList().getPlayers().stream()
                .map(player -> new PlayerSnapshot(
                        player.getGameProfile().getName(),
                        player.serverLevel().dimension().location().toString(),
                        player.getX(),
                        player.getY(),
                        player.getZ(),
                        player.getYRot(),
                        player.getXRot(),
                        player.getHealth(),
                        player.getMaxHealth(),
                        player.getFoodData().getFoodLevel(),
                        player.experienceLevel
                ))
                .toList();
        latestPlayers.set(players);
        latestInventories.set(server.getPlayerList().getPlayers().stream()
                .map(MinecraftBridgeClient::snapshotInventory)
                .toList());

        List<DimensionSnapshot> dimensions = new ArrayList<>();
        for (ServerLevel level : server.getAllLevels()) {
            long playerCount = players.stream()
                    .filter(player -> player.dimension().equals(level.dimension().location().toString()))
                    .count();
            dimensions.add(new DimensionSnapshot(
                    level.dimension().location().toString(),
                    level.getGameTime(),
                    level.getDayTime(),
                    level.isRaining(),
                    level.isThundering(),
                    Math.toIntExact(playerCount)
            ));
        }
        boolean dimensionsTruncated = dimensions.size() > MAX_DIMENSIONS;
        latestWorldInfo.set(new WorldInfoSnapshot(
                players.size(),
                dimensions.stream().limit(MAX_DIMENSIONS).toList(),
                dimensionsTruncated,
                observedAt
        ));
    }

    private void connect() {
        if (closed.get() || endpoint == null || token == null) {
            return;
        }
        httpClient.newWebSocketBuilder()
                .header("Authorization", "Bearer " + token)
                .connectTimeout(java.time.Duration.ofSeconds(5))
                .buildAsync(endpoint, new BridgeListener())
                .exceptionally(exception -> {
                    MinecraftAIBridge.LOGGER.debug("Bridge WebSocket indisponível; nova tentativa agendada.");
                    scheduleReconnect();
                    return null;
                });
    }

    private void scheduleReconnect() {
        if (closed.get() || !reconnectScheduled.compareAndSet(false, true)) {
            return;
        }
        int attempt = Math.min(reconnectAttempts.getAndIncrement(), 5);
        long delaySeconds = Math.min(30, 1L << attempt);
        reconnectExecutor.schedule(() -> {
            reconnectScheduled.set(false);
            connect();
        }, delaySeconds, TimeUnit.SECONDS);
    }

    private void handleMessage(WebSocket socket, String message) {
        if (message.length() > MAX_MESSAGE_CHARS) {
            MinecraftAIBridge.LOGGER.warn("Mensagem rejeitada: excede o limite de tamanho.");
            socket.sendClose(WebSocket.NORMAL_CLOSURE, "message too large");
            return;
        }
        try {
            JsonObject request = JsonParser.parseString(message).getAsJsonObject();
            if (!isValidRequestHeader(request)) {
                MinecraftAIBridge.LOGGER.warn("Mensagem rejeitada: tipo, versão ou identificador inválido.");
                return;
            }

            String type = request.get("type").getAsString();
            switch (type) {
                case "status_request" -> {
                    if (request.size() != 3) {
                        rejectRequest();
                        return;
                    }
                    ServerStatus status = latestStatus.get();
                    if (status != null) {
                        MinecraftAIBridge.LOGGER.info("Status request received from the local bridge.");
                        JsonObject response = createResponseHeader("status_response", request);
                        response.add("status", GSON.toJsonTree(status));
                        sendResponse(socket, response);
                    }
                }
                case "world_info_request" -> {
                    if (request.size() != 3) {
                        rejectRequest();
                        return;
                    }
                    WorldInfoSnapshot worldInfo = latestWorldInfo.get();
                    if (worldInfo != null) {
                        MinecraftAIBridge.LOGGER.info("Read-only world info request received.");
                        JsonObject response = createResponseHeader("world_info_response", request);
                        response.add("worldInfo", GSON.toJsonTree(worldInfo));
                        sendResponse(socket, response);
                    }
                }
                case "player_state_request" -> handlePlayerStateRequest(socket, request);
                case "player_inventory_request" -> handlePlayerInventoryRequest(socket, request);
                case "block_state_request" -> handleBlockStateRequest(socket, request);
                case "block_batch_propose_request" -> handleBlockBatchProposeRequest(socket, request);
                case "block_batch_status_request" -> handleBlockBatchStatusRequest(socket, request);
                case "player_region_request" -> handlePlayerRegionRequest(socket, request);
                case "registry_snapshot_request" -> handleRegistrySnapshotRequest(socket, request);
                case "quest_snapshot_request" -> handleQuestSnapshotRequest(socket, request);
                case "recipe_snapshot_request" -> handleRecipeSnapshotRequest(socket, request);
                default -> rejectRequest();
            }
        } catch (RuntimeException exception) {
            MinecraftAIBridge.LOGGER.warn("Mensagem rejeitada: JSON inválido.");
        }
    }

    private boolean isValidRequestHeader(JsonObject request) {
        return request.has("type")
                && request.get("type").isJsonPrimitive()
                && request.get("type").getAsJsonPrimitive().isString()
                && request.has("protocolVersion")
                && request.get("protocolVersion").isJsonPrimitive()
                && request.get("protocolVersion").getAsInt() == PROTOCOL_VERSION
                && request.has("requestId")
                && request.get("requestId").isJsonPrimitive()
                && request.get("requestId").getAsJsonPrimitive().isString()
                && REQUEST_ID_PATTERN.matcher(request.get("requestId").getAsString()).matches();
    }

    private void handlePlayerStateRequest(WebSocket socket, JsonObject request) {
        String playerName = null;
        if (request.has("playerName")) {
            if (!request.get("playerName").isJsonPrimitive()
                    || !request.get("playerName").getAsJsonPrimitive().isString()) {
                rejectRequest();
                return;
            }
            playerName = request.get("playerName").getAsString();
            if (!PLAYER_NAME_PATTERN.matcher(playerName).matches()) {
                rejectRequest();
                return;
            }
        }
        if (request.size() != (playerName == null ? 3 : 4)) {
            rejectRequest();
            return;
        }

        List<PlayerSnapshot> players = latestPlayers.get();
        PlayerSnapshot selected = null;
        String error = null;
        if (players.isEmpty()) {
            error = "no_players_online";
        } else if (playerName == null && players.size() > 1) {
            error = "player_name_required";
        } else if (playerName == null) {
            selected = players.get(0);
        } else {
            String requestedPlayerName = playerName;
            selected = players.stream()
                    .filter(player -> player.name().equalsIgnoreCase(requestedPlayerName))
                    .findFirst()
                    .orElse(null);
            if (selected == null) {
                error = "player_not_found";
            }
        }

        MinecraftAIBridge.LOGGER.info("Read-only player state request received.");
        JsonObject response = createResponseHeader("player_state_response", request);
        response.add("player", selected == null ? null : GSON.toJsonTree(selected));
        response.addProperty("error", error);
        response.addProperty("observedAt", Instant.now().toString());
        sendResponse(socket, response);
    }

    private void handlePlayerInventoryRequest(WebSocket socket, JsonObject request) {
        String playerName = null;
        if (request.has("playerName")) {
            if (!request.get("playerName").isJsonPrimitive()
                    || !request.get("playerName").getAsJsonPrimitive().isString()) {
                rejectRequest();
                return;
            }
            playerName = request.get("playerName").getAsString();
            if (!PLAYER_NAME_PATTERN.matcher(playerName).matches()) {
                rejectRequest();
                return;
            }
        }
        if (request.size() != (playerName == null ? 3 : 4)) {
            rejectRequest();
            return;
        }

        List<PlayerInventorySnapshot> inventories = latestInventories.get();
        PlayerInventorySnapshot selected = null;
        String error = null;
        if (inventories.isEmpty()) {
            error = "no_players_online";
        } else if (playerName == null && inventories.size() > 1) {
            error = "player_name_required";
        } else if (playerName == null) {
            selected = inventories.get(0);
        } else {
            String requestedPlayerName = playerName;
            selected = inventories.stream()
                    .filter(inventory -> inventory.name().equalsIgnoreCase(requestedPlayerName))
                    .findFirst()
                    .orElse(null);
            if (selected == null) {
                error = "player_not_found";
            }
        }

        MinecraftAIBridge.LOGGER.info("Read-only player inventory request received.");
        JsonObject response = createResponseHeader("player_inventory_response", request);
        response.addProperty("error", error);
        response.addProperty("observedAt", Instant.now().toString());
        if (selected == null) {
            response.add("player", null);
        } else {
            JsonObject player = new JsonObject();
            player.addProperty("name", selected.name());
            JsonArray items = GSON.toJsonTree(selected.items()).getAsJsonArray();
            player.add("items", items);
            player.addProperty("itemsTruncated", selected.itemsTruncated());
            response.add("player", player);
            while (GSON.toJson(response).length() > MAX_MESSAGE_CHARS && !items.isEmpty()) {
                items.remove(items.size() - 1);
                player.addProperty("itemsTruncated", true);
            }
        }
        sendResponse(socket, response);
    }

    private void handleBlockStateRequest(WebSocket socket, JsonObject request) {
        if (request.size() != 7
                || !request.has("dimension")
                || !request.get("dimension").isJsonPrimitive()
                || !request.get("dimension").getAsJsonPrimitive().isString()) {
            rejectRequest();
            return;
        }

        String dimension = request.get("dimension").getAsString();
        Integer x = readInteger(request, "x");
        Integer y = readInteger(request, "y");
        Integer z = readInteger(request, "z");
        if (x == null || y == null || z == null) {
            rejectRequest();
            return;
        }
        if (dimension.length() > 255) {
            rejectRequest();
            return;
        }

        ResourceLocation dimensionLocation = ResourceLocation.tryParse(dimension);
        if (dimensionLocation == null || !dimensionLocation.toString().equals(dimension)) {
            sendBlockStateError(socket, request, "invalid_dimension");
            return;
        }

        MinecraftServer activeServer = server;
        if (activeServer == null || closed.get()) {
            sendBlockStateError(socket, request, "server_unavailable");
            return;
        }
        try {
            activeServer.execute(() -> inspectBlock(
                    activeServer, socket, request, dimensionLocation, x, y, z
            ));
        } catch (java.util.concurrent.RejectedExecutionException exception) {
            sendBlockStateError(socket, request, "server_unavailable");
        }
    }

    private void inspectBlock(
            MinecraftServer activeServer,
            WebSocket socket,
            JsonObject request,
            ResourceLocation dimensionLocation,
            int x,
            int y,
            int z
    ) {
        if (closed.get() || server != activeServer) {
            sendBlockStateError(socket, request, "server_unavailable");
            return;
        }
        if (x < -MAX_HORIZONTAL_BLOCK_COORDINATE || x > MAX_HORIZONTAL_BLOCK_COORDINATE
                || z < -MAX_HORIZONTAL_BLOCK_COORDINATE || z > MAX_HORIZONTAL_BLOCK_COORDINATE) {
            sendBlockStateError(socket, request, "coordinates_out_of_range");
            return;
        }

        ResourceKey<Level> dimensionKey = ResourceKey.create(Registries.DIMENSION, dimensionLocation);
        ServerLevel level = activeServer.getLevel(dimensionKey);
        if (level == null) {
            sendBlockStateError(socket, request, "dimension_not_found");
            return;
        }
        if (y < level.getMinBuildHeight() || y >= level.getMaxBuildHeight()) {
            sendBlockStateError(socket, request, "out_of_build_height");
            return;
        }

        BlockPos position = new BlockPos(x, y, z);
        LevelChunk chunk = level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
        if (chunk == null) {
            sendBlockStateError(socket, request, "chunk_not_loaded");
            return;
        }

        BlockState state = chunk.getBlockState(position);
        String blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        List<BlockPropertySnapshot> properties = new ArrayList<>();
        List<Map.Entry<Property<?>, Comparable<?>>> stateProperties =
                new ArrayList<>(state.getValues().entrySet());
        stateProperties.sort(Comparator.comparing(entry -> entry.getKey().getName()));
        boolean propertiesTruncated = stateProperties.size() > MAX_BLOCK_PROPERTIES;
        for (Map.Entry<Property<?>, Comparable<?>> entry : stateProperties.stream()
                .limit(MAX_BLOCK_PROPERTIES)
                .toList()) {
            String name = entry.getKey().getName();
            String value = getPropertyValueName(entry.getKey(), entry.getValue());
            if (name.length() > MAX_BLOCK_PROPERTY_TEXT_LENGTH
                    || value.length() > MAX_BLOCK_PROPERTY_TEXT_LENGTH) {
                propertiesTruncated = true;
                continue;
            }
            properties.add(new BlockPropertySnapshot(name, value));
        }

        MinecraftAIBridge.LOGGER.info("Read-only block state request received.");
        BlockSnapshot snapshot = new BlockSnapshot(
                dimensionLocation.toString(),
                x,
                y,
                z,
                blockId,
                state.isAir(),
                properties,
                propertiesTruncated
        );
        sendBlockStateResponse(socket, request, snapshot);
    }

    private static <T extends Comparable<T>> String getPropertyValueName(
            Property<T> property,
            Comparable<?> value
    ) {
        return property.getPossibleValues().stream()
                .filter(value::equals)
                .findFirst()
                .map(property::getName)
                .orElseThrow(() -> new IllegalStateException("Block state contains an unknown property value"));
    }

    private static Integer readInteger(JsonObject request, String field) {
        if (!request.has(field)
                || !request.get(field).isJsonPrimitive()
                || !request.get(field).getAsJsonPrimitive().isNumber()) {
            return null;
        }
        try {
            return request.get(field).getAsBigDecimal().intValueExact();
        } catch (ArithmeticException | NumberFormatException exception) {
            return null;
        }
    }

    private static String readString(JsonObject request, String field) {
        if (!request.has(field)
                || !request.get(field).isJsonPrimitive()
                || !request.get(field).getAsJsonPrimitive().isString()) {
            return null;
        }
        return request.get(field).getAsString();
    }

    private void sendBlockStateError(WebSocket socket, JsonObject request, String error) {
        JsonObject response = createResponseHeader("block_state_response", request);
        response.add("block", null);
        response.addProperty("error", error);
        response.addProperty("observedAt", Instant.now().toString());
        sendResponse(socket, response);
    }

    private void handleBlockBatchProposeRequest(WebSocket socket, JsonObject request) {
        String batchId = readString(request, "batchId");
        String dimension = readString(request, "dimension");
        if (request.size() != 6
                || batchId == null
                || !REQUEST_ID_PATTERN.matcher(batchId).matches()
                || dimension == null
                || dimension.length() > 255
                || !request.has("changes")
                || !request.get("changes").isJsonArray()) {
            rejectRequest();
            return;
        }
        JsonArray changes = request.getAsJsonArray("changes");
        if (changes.isEmpty() || changes.size() > MAX_BLOCK_BATCH_SIZE) {
            rejectRequest();
            return;
        }
        ResourceLocation dimensionLocation = ResourceLocation.tryParse(dimension);
        if (dimensionLocation == null || !dimensionLocation.toString().equals(dimension)) {
            sendBlockBatchProposeError(socket, request, batchId, "invalid_dimension");
            return;
        }
        MinecraftServer activeServer = server;
        if (activeServer == null || closed.get()) {
            sendBlockBatchProposeError(socket, request, batchId, "server_unavailable");
            return;
        }
        try {
            activeServer.execute(() -> proposeBlockBatch(
                    activeServer, socket, request, batchId, dimensionLocation, changes
            ));
        } catch (java.util.concurrent.RejectedExecutionException exception) {
            sendBlockBatchProposeError(socket, request, batchId, "server_unavailable");
        }
    }

    private void proposeBlockBatch(
            MinecraftServer activeServer,
            WebSocket socket,
            JsonObject request,
            String batchId,
            ResourceLocation dimensionLocation,
            JsonArray changes
    ) {
        if (closed.get() || server != activeServer) {
            sendBlockBatchProposeError(socket, request, batchId, "server_unavailable");
            return;
        }
        pruneBlockBatches();
        if (blockBatches.containsKey(batchId)) {
            sendBlockBatchProposeError(socket, request, batchId, "batch_id_in_use");
            return;
        }
        long activeBatches = blockBatches.values().stream()
                .filter(batch -> "awaiting_approval".equals(batch.state))
                .count();
        if (activeBatches >= MAX_PENDING_BLOCK_BATCHES) {
            sendBlockBatchProposeError(socket, request, batchId, "too_many_pending");
            return;
        }
        ServerLevel level = activeServer.getLevel(
                ResourceKey.create(Registries.DIMENSION, dimensionLocation)
        );
        if (level == null) {
            sendBlockBatchProposeError(socket, request, batchId, "dimension_not_found");
            return;
        }

        List<BlockChange> parsedChanges = new ArrayList<>();
        Set<BlockPos> positions = new LinkedHashSet<>();
        for (var element : changes) {
            if (!element.isJsonObject()) {
                rejectRequest();
                return;
            }
            JsonObject change = element.getAsJsonObject();
            if (change.size() != 4) {
                rejectRequest();
                return;
            }
            Integer x = readInteger(change, "x");
            Integer y = readInteger(change, "y");
            Integer z = readInteger(change, "z");
            String blockId = readString(change, "blockId");
            if (x == null || y == null || z == null || blockId == null || blockId.length() > MAX_ITEM_ID_LENGTH) {
                rejectRequest();
                return;
            }
            if (x < -MAX_HORIZONTAL_BLOCK_COORDINATE || x > MAX_HORIZONTAL_BLOCK_COORDINATE
                    || z < -MAX_HORIZONTAL_BLOCK_COORDINATE || z > MAX_HORIZONTAL_BLOCK_COORDINATE) {
                sendBlockBatchProposeError(socket, request, batchId, "coordinates_out_of_range");
                return;
            }
            if (y < level.getMinBuildHeight() || y >= level.getMaxBuildHeight()) {
                sendBlockBatchProposeError(socket, request, batchId, "out_of_build_height");
                return;
            }
            ResourceLocation blockLocation = ResourceLocation.tryParse(blockId);
            if (blockLocation == null || !blockLocation.toString().equals(blockId)) {
                sendBlockBatchProposeError(socket, request, batchId, "invalid_block");
                return;
            }
            Block targetBlock = BuiltInRegistries.BLOCK.getOptional(blockLocation).orElse(null);
            if (targetBlock == null) {
                sendBlockBatchProposeError(socket, request, batchId, "invalid_block");
                return;
            }
            BlockState targetState = targetBlock.defaultBlockState();
            if (targetBlock instanceof EntityBlock) {
                sendBlockBatchProposeError(socket, request, batchId, "unsafe_block");
                return;
            }
            BlockPos position = new BlockPos(x, y, z);
            if (!positions.add(position)) {
                sendBlockBatchProposeError(socket, request, batchId, "duplicate_position");
                return;
            }
            LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            if (chunk == null) {
                sendBlockBatchProposeError(socket, request, batchId, "chunk_not_loaded");
                return;
            }
            BlockState expectedState = chunk.getBlockState(position);
            if (expectedState.getBlock() instanceof EntityBlock) {
                sendBlockBatchProposeError(socket, request, batchId, "unsafe_block");
                return;
            }
            if (expectedState.equals(targetState)) {
                sendBlockBatchProposeError(socket, request, batchId, "no_change");
                return;
            }
            parsedChanges.add(new BlockChange(position, expectedState, targetState, blockId));
        }

        long expiresAtMillis = System.currentTimeMillis() + BLOCK_BATCH_TTL_MILLIS;
        PendingBlockBatch batch = new PendingBlockBatch(
                batchId,
                level,
                List.copyOf(parsedChanges),
                expiresAtMillis,
                System.currentTimeMillis()
        );
        blockBatches.put(batchId, batch);
        JsonObject response = createResponseHeader("block_batch_propose_response", request);
        response.addProperty("batchId", batchId);
        response.addProperty("dimension", dimensionLocation.toString());
        response.addProperty("state", "awaiting_approval");
        response.addProperty("changeCount", parsedChanges.size());
        JsonArray preview = new JsonArray();
        for (BlockChange change : parsedChanges) {
            JsonObject entry = new JsonObject();
            entry.addProperty("x", change.position.getX());
            entry.addProperty("y", change.position.getY());
            entry.addProperty("z", change.position.getZ());
            entry.addProperty("blockId", change.blockId);
            preview.add(entry);
        }
        response.add("changes", preview);
        response.addProperty("expiresAt", Instant.ofEpochMilli(expiresAtMillis).toString());
        response.add("error", null);
        sendResponse(socket, response);
    }

    private void handleBlockBatchStatusRequest(WebSocket socket, JsonObject request) {
        String batchId = readString(request, "batchId");
        if (request.size() != 4 || batchId == null || !REQUEST_ID_PATTERN.matcher(batchId).matches()) {
            rejectRequest();
            return;
        }
        MinecraftServer activeServer = server;
        if (activeServer == null || closed.get()) {
            sendBlockBatchStatusError(socket, request, batchId, "server_unavailable");
            return;
        }
        try {
            activeServer.execute(() -> {
                pruneBlockBatches();
                PendingBlockBatch batch = blockBatches.get(batchId);
                JsonObject response = createResponseHeader("block_batch_status_response", request);
                response.addProperty("batchId", batchId);
                if (batch == null) {
                    response.addProperty("state", "not_found");
                    response.addProperty("appliedCount", 0);
                    response.addProperty("error", "batch_not_found");
                    response.add("expiresAt", null);
                } else {
                    expireBatchIfNeeded(batch);
                    response.addProperty("state", batch.state);
                    response.addProperty("appliedCount", batch.appliedCount);
                    if (batch.error == null) {
                        response.add("error", null);
                    } else {
                        response.addProperty("error", batch.error);
                    }
                    if ("awaiting_approval".equals(batch.state)) {
                        response.addProperty("expiresAt", Instant.ofEpochMilli(batch.expiresAtMillis).toString());
                    } else {
                        response.add("expiresAt", null);
                    }
                }
                sendResponse(socket, response);
            });
        } catch (java.util.concurrent.RejectedExecutionException exception) {
            sendBlockBatchStatusError(socket, request, batchId, "server_unavailable");
        }
    }

    public void setWritesEnabled(boolean enabled) {
        writesEnabled = enabled;
        if (!enabled) {
            for (PendingBlockBatch batch : blockBatches.values()) {
                if ("awaiting_approval".equals(batch.state)) {
                    batch.state = "rejected";
                    batch.error = "writes_disabled";
                }
            }
        }
    }

    public boolean approveBlockBatch(String batchId) {
        PendingBlockBatch batch = blockBatches.get(batchId);
        if (batch == null || !"awaiting_approval".equals(batch.state)) {
            return false;
        }
        expireBatchIfNeeded(batch);
        if (!"awaiting_approval".equals(batch.state)) {
            return false;
        }
        if (!writesEnabled) {
            batch.state = "rejected";
            batch.error = "writes_disabled";
            return false;
        }
        MinecraftServer activeServer = server;
        if (activeServer == null || closed.get()) {
            batch.state = "rejected";
            batch.error = "server_unavailable";
            return false;
        }
        for (BlockChange change : batch.changes) {
            LevelChunk chunk = batch.level.getChunkSource()
                    .getChunkNow(change.position.getX() >> 4, change.position.getZ() >> 4);
            if (chunk == null) {
                batch.state = "rejected";
                batch.error = "chunk_not_loaded";
                return false;
            }
            if (!chunk.getBlockState(change.position).equals(change.expectedState)) {
                batch.state = "rejected";
                batch.error = "state_changed";
                return false;
            }
        }
        for (BlockChange change : batch.changes) {
            if (!batch.level.getBlockState(change.position).equals(change.expectedState)) {
                batch.state = batch.appliedCount == 0 ? "rejected" : "partially_applied";
                batch.error = "state_changed";
                return false;
            }
            boolean changed = batch.level.setBlock(change.position, change.targetState, Block.UPDATE_ALL);
            if (!changed || batch.level.getBlockState(change.position).getBlock() != change.targetState.getBlock()) {
                batch.state = batch.appliedCount == 0 ? "rejected" : "partially_applied";
                batch.error = "block_update_failed";
                return false;
            }
            batch.appliedCount++;
        }
        batch.state = "applied";
        return true;
    }

    private void pruneBlockBatches() {
        long cutoff = System.currentTimeMillis() - TERMINAL_BATCH_RETENTION_MILLIS;
        blockBatches.values().forEach(this::expireBatchIfNeeded);
        blockBatches.values().removeIf(batch ->
                !"awaiting_approval".equals(batch.state) && batch.createdAtMillis < cutoff
        );
    }

    private void expireBatchIfNeeded(PendingBlockBatch batch) {
        if ("awaiting_approval".equals(batch.state)
                && System.currentTimeMillis() >= batch.expiresAtMillis) {
            batch.state = "expired";
            batch.error = "batch_expired";
        }
    }

    private void sendBlockBatchProposeError(
            WebSocket socket,
            JsonObject request,
            String batchId,
            String error
    ) {
        JsonObject response = createResponseHeader("block_batch_propose_response", request);
        response.addProperty("batchId", batchId);
        response.addProperty("dimension", request.get("dimension").getAsString());
        response.addProperty("state", "rejected");
        response.add("changeCount", null);
        response.add("changes", new JsonArray());
        response.add("expiresAt", null);
        response.addProperty("error", error);
        sendResponse(socket, response);
    }

    private void sendBlockBatchStatusError(
            WebSocket socket,
            JsonObject request,
            String batchId,
            String error
    ) {
        JsonObject response = createResponseHeader("block_batch_status_response", request);
        response.addProperty("batchId", batchId);
        response.addProperty("state", "unavailable");
        response.addProperty("appliedCount", 0);
        response.addProperty("error", error);
        response.add("expiresAt", null);
        sendResponse(socket, response);
    }

    private void sendBlockStateResponse(WebSocket socket, JsonObject request, BlockSnapshot snapshot) {
        JsonObject response = createResponseHeader("block_state_response", request);
        response.add("block", GSON.toJsonTree(snapshot));
        response.add("error", null);
        response.addProperty("observedAt", Instant.now().toString());
        JsonObject block = response.getAsJsonObject("block");
        JsonArray properties = block.getAsJsonArray("properties");
        while (GSON.toJson(response).length() > MAX_MESSAGE_CHARS && !properties.isEmpty()) {
            properties.remove(properties.size() - 1);
            block.addProperty("propertiesTruncated", true);
        }
        sendResponse(socket, response);
    }

    private void handleRegistrySnapshotRequest(WebSocket socket, JsonObject request) {
        if (request.size() != 6) {
            rejectRequest();
            return;
        }
        if (!request.has("kind")
                || !request.get("kind").isJsonPrimitive()
                || !request.get("kind").getAsJsonPrimitive().isString()) {
            rejectRequest();
            return;
        }
        String kind = request.get("kind").getAsString();
        Integer page = readInteger(request, "page");
        Integer pageSize = readInteger(request, "pageSize");
        if (page == null || pageSize == null || page < 0 || pageSize <= 0 || pageSize > 50) {
            rejectRequest();
            return;
        }
        if (!List.of("mods", "items", "blocks", "tags", "recipes").contains(kind)) {
            sendRegistrySnapshotError(socket, request, "invalid_kind");
            return;
        }

        MinecraftServer activeServer = server;
        if (activeServer == null || closed.get()) {
            sendRegistrySnapshotError(socket, request, "server_unavailable");
            return;
        }
        try {
            activeServer.execute(() -> inspectRegistrySnapshot(
                    activeServer, socket, request, kind, page, pageSize
            ));
        } catch (java.util.concurrent.RejectedExecutionException exception) {
            sendRegistrySnapshotError(socket, request, "server_unavailable");
        }
    }

    private void inspectRegistrySnapshot(
            MinecraftServer activeServer,
            WebSocket socket,
            JsonObject request,
            String kind,
            int page,
            int pageSize
    ) {
        if (closed.get() || server != activeServer) {
            sendRegistrySnapshotError(socket, request, "server_unavailable");
            return;
        }

        List<RegistryEntrySnapshot> entries = collectRegistryEntries(activeServer, kind);
        int total = entries.size();
        int pageStart = page * pageSize;
        if ((total == 0 && page > 0) || (total > 0 && pageStart >= total)) {
            sendRegistrySnapshotError(socket, request, "page_out_of_range");
            return;
        }

        int pageEnd = Math.min(pageStart + pageSize, total);
        List<RegistryEntrySnapshot> pageEntries = entries.subList(pageStart, pageEnd);
        String observedAt = Instant.now().toString();
        JsonObject response = createResponseHeader("registry_snapshot_response", request);
        response.add("snapshot", GSON.toJsonTree(new RegistrySnapshot(kind, page, pageSize, total, pageEntries, observedAt)));
        response.add("error", null);
        response.addProperty("observedAt", observedAt);
        sendResponse(socket, response);
    }

    private void sendRegistrySnapshotError(WebSocket socket, JsonObject request, String error) {
        JsonObject response = createResponseHeader("registry_snapshot_response", request);
        response.add("snapshot", null);
        response.addProperty("error", error);
        response.addProperty("observedAt", Instant.now().toString());
        sendResponse(socket, response);
    }

    private void handleRecipeSnapshotRequest(WebSocket socket, JsonObject request) {
        Integer page = readInteger(request, "page");
        Integer pageSize = readInteger(request, "pageSize");
        if (request.size() != 5 || page == null || pageSize == null || page < 0
                || page > 1_000_000 || pageSize <= 0 || pageSize > MAX_RECIPE_PAGE_SIZE) {
            rejectRequest();
            return;
        }

        MinecraftServer activeServer = server;
        if (activeServer == null || closed.get()) {
            sendRecipeSnapshotError(socket, request, "server_unavailable");
            return;
        }
        try {
            activeServer.execute(() -> inspectRecipeSnapshot(activeServer, socket, request, page, pageSize));
        } catch (java.util.concurrent.RejectedExecutionException exception) {
            sendRecipeSnapshotError(socket, request, "server_unavailable");
        }
    }

    private void inspectRecipeSnapshot(
            MinecraftServer activeServer,
            WebSocket socket,
            JsonObject request,
            int page,
            int pageSize
    ) {
        if (closed.get() || server != activeServer) {
            sendRecipeSnapshotError(socket, request, "server_unavailable");
            return;
        }

        try {
            var activeRecipes = activeServer.getRecipeManager().getRecipes();
            if (activeRecipes.size() > MAX_RECIPES) {
                sendRecipeSnapshotError(socket, request, "too_many_recipes");
                return;
            }
            List<RecipeHolder<?>> recipes = activeRecipes.stream()
                    .sorted(Comparator.comparing(holder -> holder.id().toString()))
                    .toList();
            long pageStart = (long) page * pageSize;
            if ((recipes.isEmpty() && page > 0) || (!recipes.isEmpty() && pageStart >= recipes.size())) {
                sendRecipeSnapshotError(socket, request, "page_out_of_range");
                return;
            }

            int pageEnd = (int) Math.min(pageStart + pageSize, recipes.size());
            List<RecipeEntrySnapshot> entries = new ArrayList<>(pageEnd - (int) pageStart);
            for (RecipeHolder<?> holder : recipes.subList((int) pageStart, pageEnd)) {
                entries.add(snapshotRecipe(activeServer, holder));
            }

            String observedAt = Instant.now().toString();
            JsonObject response = createResponseHeader("recipe_snapshot_response", request);
            response.add("snapshot", GSON.toJsonTree(new RecipeSnapshot(
                    page, pageSize, recipes.size(), entries, observedAt
            )));
            response.add("error", null);
            response.addProperty("observedAt", observedAt);
            if (GSON.toJson(response).length() > MAX_MESSAGE_CHARS) {
                sendRecipeSnapshotError(socket, request, "response_too_large");
                return;
            }
            sendResponse(socket, response);
        } catch (RuntimeException | LinkageError exception) {
            MinecraftAIBridge.LOGGER.warn(
                    "Recipe snapshot is unavailable for API type {}.",
                    exception.getClass().getSimpleName()
            );
            sendRecipeSnapshotError(socket, request, "recipe_data_unavailable");
        }
    }

    private static RecipeEntrySnapshot snapshotRecipe(MinecraftServer activeServer, RecipeHolder<?> holder) {
        Recipe<?> recipe = holder.value();
        List<Ingredient> recipeIngredients = recipe.getIngredients();
        int ingredientCount = Math.min(recipeIngredients.size(), MAX_RECIPE_INGREDIENTS);
        List<RecipeIngredientSnapshot> ingredients = new ArrayList<>(ingredientCount);
        for (int ingredientIndex = 0; ingredientIndex < ingredientCount; ingredientIndex++) {
            ItemStack[] matchingItems = recipeIngredients.get(ingredientIndex).getItems();
            int alternativeCount = Math.min(matchingItems.length, MAX_RECIPE_ALTERNATIVES);
            List<ItemStackSnapshot> alternatives = new ArrayList<>(alternativeCount);
            for (int itemIndex = 0; itemIndex < alternativeCount; itemIndex++) {
                ItemStack stack = matchingItems[itemIndex];
                if (!stack.isEmpty()) {
                    alternatives.add(snapshotItemStack(stack));
                }
            }
            ingredients.add(new RecipeIngredientSnapshot(
                    alternatives, matchingItems.length > MAX_RECIPE_ALTERNATIVES
            ));
        }

        ItemStack result = recipe.getResultItem(activeServer.registryAccess());
        ItemStackSnapshot displayResult = result.isEmpty() ? null : snapshotItemStack(result);
        return new RecipeEntrySnapshot(
                holder.id().toString(),
                ingredients,
                recipeIngredients.size() > MAX_RECIPE_INGREDIENTS,
                displayResult
        );
    }

    private static ItemStackSnapshot snapshotItemStack(ItemStack stack) {
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (itemId == null) {
            throw new IllegalStateException("Recipe item is not registered.");
        }
        return new ItemStackSnapshot(itemId.toString(), stack.getCount());
    }

    private void sendRecipeSnapshotError(WebSocket socket, JsonObject request, String error) {
        JsonObject response = createResponseHeader("recipe_snapshot_response", request);
        response.add("snapshot", null);
        response.addProperty("error", error);
        response.addProperty("observedAt", Instant.now().toString());
        sendResponse(socket, response);
    }

    private void handleQuestSnapshotRequest(WebSocket socket, JsonObject request) {
        String playerName = null;
        if (request.has("playerName")) {
            if (!request.get("playerName").isJsonPrimitive()
                    || !request.get("playerName").getAsJsonPrimitive().isString()) {
                rejectRequest();
                return;
            }
            playerName = request.get("playerName").getAsString();
            if (!PLAYER_NAME_PATTERN.matcher(playerName).matches()) {
                rejectRequest();
                return;
            }
        }
        Integer page = readInteger(request, "page");
        Integer pageSize = readInteger(request, "pageSize");
        if (page == null || pageSize == null || page < 0 || page > 1_000_000
                || pageSize <= 0 || pageSize > MAX_QUEST_PAGE_SIZE
                || request.size() != (playerName == null ? 5 : 6)) {
            rejectRequest();
            return;
        }

        MinecraftServer activeServer = server;
        if (activeServer == null || closed.get()) {
            sendQuestSnapshotError(socket, request, "server_unavailable");
            return;
        }
        String requestedPlayerName = playerName;
        try {
            activeServer.execute(() -> inspectQuestSnapshot(
                    activeServer, socket, request, requestedPlayerName, page, pageSize
            ));
        } catch (java.util.concurrent.RejectedExecutionException exception) {
            sendQuestSnapshotError(socket, request, "server_unavailable");
        }
    }

    private void inspectQuestSnapshot(
            MinecraftServer activeServer,
            WebSocket socket,
            JsonObject request,
            String playerName,
            int page,
            int pageSize
    ) {
        if (closed.get() || server != activeServer) {
            sendQuestSnapshotError(socket, request, "server_unavailable");
            return;
        }
        try {
            Class.forName(
                    "dev.ftb.mods.ftbquests.api.FTBQuestsAPI",
                    false,
                    MinecraftBridgeClient.class.getClassLoader()
            );
        } catch (ClassNotFoundException exception) {
            sendQuestSnapshotError(socket, request, "quests_unavailable");
            return;
        } catch (LinkageError exception) {
            MinecraftAIBridge.LOGGER.warn(
                    "FTB Quests API classes could not be loaded ({}).",
                    exception.getClass().getSimpleName()
            );
            sendQuestSnapshotError(socket, request, "integration_incompatible");
            return;
        }

        List<ServerPlayer> players = activeServer.getPlayerList().getPlayers();
        ServerPlayer selected = null;
        String error = null;
        if (players.isEmpty()) {
            error = "no_players_online";
        } else if (playerName == null && players.size() > 1) {
            error = "player_name_required";
        } else if (playerName == null) {
            selected = players.get(0);
        } else {
            String requestedPlayerName = playerName;
            selected = players.stream()
                    .filter(player -> player.getGameProfile().getName().equalsIgnoreCase(requestedPlayerName))
                    .findFirst()
                    .orElse(null);
            if (selected == null) {
                error = "player_not_found";
            }
        }
        if (selected == null) {
            sendQuestSnapshotError(socket, request, error);
            return;
        }

        try {
            QuestEntries questEntries = collectQuestEntries(selected);
            if (questEntries == null) {
                sendQuestSnapshotError(socket, request, "player_progress_unavailable");
                return;
            }
            long pageStart = (long) page * pageSize;
            if ((questEntries.total() == 0 && page > 0)
                    || (questEntries.total() > 0 && pageStart >= questEntries.total())) {
                sendQuestSnapshotError(socket, request, "page_out_of_range");
                return;
            }

            int pageEnd = (int) Math.min(pageStart + pageSize, questEntries.total());
            List<QuestEntrySnapshot> pageEntries =
                    questEntries.entries().subList((int) pageStart, pageEnd);
            String observedAt = Instant.now().toString();
            JsonObject response = createResponseHeader("quest_snapshot_response", request);
            response.add("snapshot", GSON.toJsonTree(new QuestSnapshot(
                    page, pageSize, questEntries.total(), "ftb_team", pageEntries, observedAt
            )));
            response.add("error", null);
            response.addProperty("observedAt", observedAt);
            if (GSON.toJson(response).length() > MAX_MESSAGE_CHARS) {
                sendQuestSnapshotError(socket, request, "response_too_large");
                return;
            }
            sendResponse(socket, response);
        } catch (ClassNotFoundException exception) {
            sendQuestSnapshotError(socket, request, "quests_unavailable");
        } catch (QuestSnapshotLimitException exception) {
            sendQuestSnapshotError(socket, request, "too_many_quests");
        } catch (ReflectiveOperationException | LinkageError | ClassCastException | IllegalArgumentException
                 | IllegalStateException exception) {
            MinecraftAIBridge.LOGGER.warn(
                    "FTB Quests read-only integration is unavailable for API type {}.",
                    exception.getClass().getSimpleName()
            );
            sendQuestSnapshotError(socket, request, "integration_incompatible");
        }
    }

    private static QuestEntries collectQuestEntries(ServerPlayer player)
            throws ReflectiveOperationException {
        Class<?> apiClass = Class.forName("dev.ftb.mods.ftbquests.api.FTBQuestsAPI");
        Object api = apiClass.getMethod("api").invoke(null);
        Class<?> apiInterface = Class.forName("dev.ftb.mods.ftbquests.api.FTBQuestsAPI$API");
        Object questFile = apiInterface.getMethod("getQuestFile", boolean.class).invoke(api, false);
        if (questFile == null) {
            throw new IllegalStateException("FTB Quests server data is unavailable.");
        }

        Class<?> questFileInterface = Class.forName("dev.ftb.mods.ftbquests.api.QuestFile");
        Object teamDataResult = questFileInterface
                .getMethod("getTeamData", net.minecraft.world.entity.player.Player.class)
                .invoke(questFile, player);
        if (!(teamDataResult instanceof Optional<?> teamDataOptional) || teamDataOptional.isEmpty()) {
            return null;
        }
        Object teamData = teamDataOptional.orElseThrow();

        List<Object> quests = new ArrayList<>();
        Consumer<Object> questCollector = quest -> {
            if (quests.size() <= MAX_QUESTS) {
                quests.add(quest);
            }
        };
        questFileInterface.getMethod("forAllQuests", Consumer.class).invoke(questFile, questCollector);
        if (quests.size() > MAX_QUESTS) {
            throw new QuestSnapshotLimitException();
        }
        quests.sort(Comparator.comparingLong(quest -> readQuestId(quest)));

        List<QuestEntrySnapshot> entries = new ArrayList<>(quests.size());
        for (Object quest : quests) {
            String questId = Long.toString(readQuestId(quest));
            Object chapter = invokeNoArgs(quest, "getQuestChapter");
            String chapterId = chapter == null ? null : Long.toString(readQuestId(chapter));
            boolean completed = invokeBooleanWithObject(teamData, "isCompleted", quest);
            boolean started = !completed && invokeBooleanWithObject(teamData, "isStarted", quest);
            Object optionalValue = invokeNoArgs(quest, "isOptional");
            Object requiredValue = invokeNoArgs(quest, "getMinRequiredDependencies");
            if (!(optionalValue instanceof Boolean isOptional)
                    || !(requiredValue instanceof Number required)
                    || required.intValue() < 0) {
                throw new IllegalStateException("FTB Quests returned an unsupported quest shape.");
            }

            DependencySnapshot dependencies = readQuestDependencies(quest);
            entries.add(new QuestEntrySnapshot(
                    questId,
                    chapterId,
                    completed ? "completed" : started ? "started" : "not_started",
                    dependencies.ids(),
                    dependencies.truncated(),
                    required.intValue(),
                    isOptional
            ));
        }
        return new QuestEntries(entries.size(), entries);
    }

    private static DependencySnapshot readQuestDependencies(Object quest) throws ReflectiveOperationException {
        Object value = invokeNoArgs(quest, "streamDependencies");
        if (!(value instanceof Stream<?> stream)) {
            throw new IllegalStateException("FTB Quests returned an unsupported dependency collection.");
        }
        try (stream) {
            List<?> dependencies = stream.limit(MAX_QUEST_DEPENDENCIES + 1L).toList();
            boolean truncated = dependencies.size() > MAX_QUEST_DEPENDENCIES;
            List<String> ids = dependencies.stream()
                    .limit(MAX_QUEST_DEPENDENCIES)
                    .map(dependency -> Long.toString(readQuestId(dependency)))
                    .toList();
            return new DependencySnapshot(ids, truncated);
        }
    }

    private static long readQuestId(Object questObject) {
        try {
            Object id = invokeNoArgs(questObject, "getId");
            if (id instanceof Number number) {
                return number.longValue();
            }
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("FTB Quests returned an unsupported object ID.", exception);
        }
        throw new IllegalStateException("FTB Quests returned an unsupported object ID.");
    }

    private static Object invokeNoArgs(Object target, String methodName) throws ReflectiveOperationException {
        return target.getClass().getMethod(methodName).invoke(target);
    }

    private static boolean invokeBooleanWithObject(Object target, String methodName, Object argument)
            throws ReflectiveOperationException {
        Method method = java.util.Arrays.stream(target.getClass().getMethods())
                .filter(candidate -> candidate.getName().equals(methodName))
                .filter(candidate -> candidate.getParameterCount() == 1)
                .filter(candidate -> candidate.getParameterTypes()[0].isInstance(argument))
                .findFirst()
                .orElseThrow(() -> new NoSuchMethodException(methodName));
        Object value = method.invoke(target, argument);
        if (value instanceof Boolean result) {
            return result;
        }
        throw new IllegalStateException("FTB Quests returned an unsupported progress value.");
    }

    private void sendQuestSnapshotError(WebSocket socket, JsonObject request, String error) {
        JsonObject response = createResponseHeader("quest_snapshot_response", request);
        response.add("snapshot", null);
        response.addProperty("error", error);
        response.addProperty("observedAt", Instant.now().toString());
        sendResponse(socket, response);
    }

    private static List<RegistryEntrySnapshot> collectRegistryEntries(MinecraftServer activeServer, String kind) {
        return switch (kind) {
            case "mods" -> {
                Map<String, Integer> namespaceCounts = new java.util.LinkedHashMap<>();
                BuiltInRegistries.ITEM.keySet().forEach(key -> namespaceCounts.merge(key.getNamespace(), 1, Integer::sum));
                BuiltInRegistries.BLOCK.keySet().forEach(key -> namespaceCounts.merge(key.getNamespace(), 1, Integer::sum));
                activeServer.getRecipeManager().getRecipes().forEach(holder -> namespaceCounts.merge(holder.id().getNamespace(), 1, Integer::sum));
                yield namespaceCounts.entrySet().stream()
                        .sorted(Map.Entry.comparingByKey())
                        .map(entry -> new RegistryEntrySnapshot(entry.getKey(), entry.getKey(), entry.getValue()))
                        .toList();
            }
            case "items" -> BuiltInRegistries.ITEM.keySet().stream()
                    .map(ResourceLocation::toString)
                    .sorted()
                    .map(id -> new RegistryEntrySnapshot(id, id, 0))
                    .toList();
            case "blocks" -> BuiltInRegistries.BLOCK.keySet().stream()
                    .map(ResourceLocation::toString)
                    .sorted()
                    .map(id -> new RegistryEntrySnapshot(id, id, 0))
                    .toList();
            case "tags" -> collectTagEntries();
            case "recipes" -> activeServer.getRecipeManager().getRecipes().stream()
                    .map(holder -> holder.id().toString())
                    .sorted()
                    .map(id -> new RegistryEntrySnapshot(id, id, 0))
                    .toList();
            default -> List.of();
        };
    }

    private static List<RegistryEntrySnapshot> collectTagEntries() {
        Set<String> tagIds = new LinkedHashSet<>();
        collectTagIdsFromRegistry(BuiltInRegistries.BLOCK, tagIds);
        collectTagIdsFromRegistry(BuiltInRegistries.ITEM, tagIds);
        return tagIds.stream()
                .sorted()
                .map(id -> new RegistryEntrySnapshot(id, id, 0))
                .toList();
    }

    private static void collectTagIdsFromRegistry(Object registry, Set<String> tagIds) {
        if (registry == null) {
            return;
        }

        for (String methodName : List.of("getTags", "getTagKeys", "getTagNames", "tags")) {
            try {
                Method method = registry.getClass().getMethod(methodName);
                Object value = method.invoke(registry);
                if (value == null) {
                    continue;
                }
                if (value instanceof Iterable<?> iterable) {
                    iterable.forEach(candidate -> addTagCandidate(tagIds, candidate));
                } else if (value instanceof java.util.stream.Stream<?> stream) {
                    stream.forEach(candidate -> addTagCandidate(tagIds, candidate));
                }
            } catch (ReflectiveOperationException ignored) {
                // Registry tags are not always exposed through the same method names across versions.
            }
        }
    }

    private static void addTagCandidate(Set<String> tagIds, Object candidate) {
        if (candidate == null) {
            return;
        }
        if (candidate instanceof Map.Entry<?, ?> entry) {
            addTagCandidate(tagIds, entry.getKey());
            return;
        }
        if (candidate instanceof ResourceLocation resourceLocation) {
            tagIds.add(resourceLocation.toString());
            return;
        }

        for (String methodName : List.of("location", "id")) {
            try {
                Method method = candidate.getClass().getMethod(methodName);
                Object resolved = method.invoke(candidate);
                if (resolved instanceof ResourceLocation resourceLocation) {
                    tagIds.add(resourceLocation.toString());
                    return;
                }
                if (resolved != null) {
                    String serialized = String.valueOf(resolved);
                    if (!serialized.isBlank()) {
                        tagIds.add(serialized.replaceFirst("^#", ""));
                        return;
                    }
                }
            } catch (ReflectiveOperationException ignored) {
                // Some tag wrappers do not expose a location/id accessor.
            }
        }

        String serialized = String.valueOf(candidate).replaceFirst("^#", "");
        if (!serialized.isBlank() && serialized.contains(":")) {
            tagIds.add(serialized);
        }
    }

    private void handlePlayerRegionRequest(WebSocket socket, JsonObject request) {
        String playerName = null;
        if (request.has("playerName")) {
            if (!request.get("playerName").isJsonPrimitive()
                    || !request.get("playerName").getAsJsonPrimitive().isString()) {
                rejectRequest();
                return;
            }
            playerName = request.get("playerName").getAsString();
            if (!PLAYER_NAME_PATTERN.matcher(playerName).matches()) {
                rejectRequest();
                return;
            }
        }
        if (request.size() != (playerName == null ? 3 : 4)) {
            rejectRequest();
            return;
        }

        MinecraftServer activeServer = server;
        if (activeServer == null || closed.get()) {
            sendPlayerRegionError(socket, request, "server_unavailable");
            return;
        }
        String requestedPlayerName = playerName;
        try {
            activeServer.execute(() -> inspectPlayerRegion(
                    activeServer, socket, request, requestedPlayerName
            ));
        } catch (java.util.concurrent.RejectedExecutionException exception) {
            sendPlayerRegionError(socket, request, "server_unavailable");
        }
    }

    private void inspectPlayerRegion(
            MinecraftServer activeServer,
            WebSocket socket,
            JsonObject request,
            String playerName
    ) {
        if (closed.get() || server != activeServer) {
            sendPlayerRegionError(socket, request, "server_unavailable");
            return;
        }

        List<ServerPlayer> players = activeServer.getPlayerList().getPlayers();
        ServerPlayer selected = null;
        String error = null;
        if (players.isEmpty()) {
            error = "no_players_online";
        } else if (playerName == null && players.size() > 1) {
            error = "player_name_required";
        } else if (playerName == null) {
            selected = players.get(0);
        } else {
            String requestedPlayerName = playerName;
            selected = players.stream()
                    .filter(player -> player.getGameProfile().getName().equalsIgnoreCase(requestedPlayerName))
                    .findFirst()
                    .orElse(null);
            if (selected == null) {
                error = "player_not_found";
            }
        }

        MinecraftAIBridge.LOGGER.info("Read-only player region request received.");
        if (selected == null) {
            sendPlayerRegionError(socket, request, error);
            return;
        }

        ServerLevel level = selected.serverLevel();
        BlockPos center = BlockPos.containing(selected.getX(), selected.getY(), selected.getZ());
        List<RegionBlockSnapshot> blocks = new ArrayList<>(75);
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int dx = -2; dx <= 2; dx++) {
                    int x = center.getX() + dx;
                    int y = center.getY() + dy;
                    int z = center.getZ() + dz;
                    if (x < -MAX_HORIZONTAL_BLOCK_COORDINATE || x > MAX_HORIZONTAL_BLOCK_COORDINATE
                            || z < -MAX_HORIZONTAL_BLOCK_COORDINATE || z > MAX_HORIZONTAL_BLOCK_COORDINATE) {
                        blocks.add(new RegionBlockSnapshot(
                                x, y, z, "coordinates_out_of_range", null, null
                        ));
                        continue;
                    }
                    if (y < level.getMinBuildHeight() || y >= level.getMaxBuildHeight()) {
                        blocks.add(new RegionBlockSnapshot(
                                x, y, z, "out_of_build_height", null, null
                        ));
                        continue;
                    }

                    BlockPos position = new BlockPos(x, y, z);
                    LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                    if (chunk == null) {
                        blocks.add(new RegionBlockSnapshot(
                                x, y, z, "chunk_not_loaded", null, null
                        ));
                        continue;
                    }

                    BlockState state = chunk.getBlockState(position);
                    String blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                    if (blockId.length() > MAX_ITEM_ID_LENGTH) {
                        blocks.add(new RegionBlockSnapshot(
                                x, y, z, "block_id_too_long", null, null
                        ));
                    } else {
                        blocks.add(new RegionBlockSnapshot(x, y, z, "loaded", blockId, state.isAir()));
                    }
                }
            }
        }

        RegionSnapshot snapshot = new RegionSnapshot(
                level.dimension().location().toString(),
                center.getX(),
                center.getY(),
                center.getZ(),
                blocks,
                false
        );
        sendPlayerRegionResponse(socket, request, snapshot);
    }

    private void sendPlayerRegionError(WebSocket socket, JsonObject request, String error) {
        JsonObject response = createResponseHeader("player_region_response", request);
        response.add("region", null);
        response.addProperty("error", error);
        response.addProperty("observedAt", Instant.now().toString());
        sendResponse(socket, response);
    }

    private void sendPlayerRegionResponse(WebSocket socket, JsonObject request, RegionSnapshot snapshot) {
        JsonObject response = createResponseHeader("player_region_response", request);
        response.add("region", GSON.toJsonTree(snapshot));
        response.add("error", null);
        response.addProperty("observedAt", Instant.now().toString());
        JsonObject region = response.getAsJsonObject("region");
        JsonArray blocks = region.getAsJsonArray("blocks");
        while (GSON.toJson(response).length() > MAX_MESSAGE_CHARS && !blocks.isEmpty()) {
            blocks.remove(blocks.size() - 1);
            region.addProperty("blocksTruncated", true);
        }
        sendResponse(socket, response);
    }

    private static PlayerInventorySnapshot snapshotInventory(ServerPlayer player) {
        List<ItemSnapshot> items = new ArrayList<>();
        boolean itemsTruncated = false;
        for (int slot = 0; slot < MAIN_INVENTORY_SLOTS; slot++) {
            itemsTruncated |= addItemSnapshot(items, player, "main", slot, slot);
        }
        for (int slot = 0; slot < ARMOR_INVENTORY_SLOTS; slot++) {
            itemsTruncated |= addItemSnapshot(items, player, "armor", slot, MAIN_INVENTORY_SLOTS + slot);
        }
        itemsTruncated |= addItemSnapshot(items, player, "offhand", 0, OFFHAND_INVENTORY_SLOT);
        return new PlayerInventorySnapshot(player.getGameProfile().getName(), List.copyOf(items), itemsTruncated);
    }

    private static boolean addItemSnapshot(
            List<ItemSnapshot> items,
            ServerPlayer player,
            String slotType,
            int slot,
            int inventoryIndex
    ) {
        ItemStack stack = player.getInventory().getItem(inventoryIndex);
        if (stack.isEmpty()) {
            return false;
        }
        String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        if (itemId.length() > MAX_ITEM_ID_LENGTH) {
            return true;
        }
        items.add(new ItemSnapshot(slotType, slot, itemId, stack.getCount()));
        return false;
    }

    private JsonObject createResponseHeader(String type, JsonObject request) {
        JsonObject response = new JsonObject();
        response.addProperty("protocolVersion", PROTOCOL_VERSION);
        response.addProperty("type", type);
        response.addProperty("requestId", request.get("requestId").getAsString());
        return response;
    }

    private void sendResponse(WebSocket socket, JsonObject response) {
        socket.sendText(GSON.toJson(response), true).whenComplete((ignored, error) -> {
            if (error != null) {
                MinecraftAIBridge.LOGGER.warn("Could not send read-only response to the local bridge.");
            }
        });
    }

    private void rejectRequest() {
        MinecraftAIBridge.LOGGER.warn("Read-only request rejected: invalid type or properties.");
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        server = null;
        WebSocket activeSocket = webSocket.getAndSet(null);
        if (activeSocket != null) {
            activeSocket.sendClose(WebSocket.NORMAL_CLOSURE, "Minecraft server stopping");
        }
        reconnectExecutor.shutdownNow();
        token = null;
    }

    private record ServerStatus(
            boolean connected,
            String gameVersion,
            String neoForgeVersion,
            String modVersion,
            String serverType,
            int onlinePlayers,
            int maxPlayers,
            long uptimeSeconds,
            String observedAt
    ) {
    }

    private record WorldInfoSnapshot(
            int onlinePlayers,
            List<DimensionSnapshot> dimensions,
            boolean dimensionsTruncated,
            String observedAt
    ) {
    }

    private record DimensionSnapshot(
            String dimension,
            long gameTime,
            long dayTime,
            boolean raining,
            boolean thundering,
            int playerCount
    ) {
    }

    private record PlayerSnapshot(
            String name,
            String dimension,
            double x,
            double y,
            double z,
            float yaw,
            float pitch,
            float health,
            float maxHealth,
            int foodLevel,
            int experienceLevel
    ) {
    }

    private record PlayerInventorySnapshot(String name, List<ItemSnapshot> items, boolean itemsTruncated) {
    }

    private record ItemSnapshot(String slotType, int slot, String itemId, int count) {
    }

    private record BlockSnapshot(
            String dimension,
            int x,
            int y,
            int z,
            String blockId,
            boolean isAir,
            List<BlockPropertySnapshot> properties,
            boolean propertiesTruncated
    ) {
    }

    private record BlockChange(
            BlockPos position,
            BlockState expectedState,
            BlockState targetState,
            String blockId
    ) {
    }

    private static final class PendingBlockBatch {
        private final String batchId;
        private final ServerLevel level;
        private final List<BlockChange> changes;
        private final long expiresAtMillis;
        private final long createdAtMillis;
        private String state = "awaiting_approval";
        private int appliedCount;
        private String error;

        private PendingBlockBatch(
                String batchId,
                ServerLevel level,
                List<BlockChange> changes,
                long expiresAtMillis,
                long createdAtMillis
        ) {
            this.batchId = batchId;
            this.level = level;
            this.changes = changes;
            this.expiresAtMillis = expiresAtMillis;
            this.createdAtMillis = createdAtMillis;
        }
    }

    private record BlockPropertySnapshot(String name, String value) {
    }

    private record RegionSnapshot(
            String dimension,
            int centerX,
            int centerY,
            int centerZ,
            List<RegionBlockSnapshot> blocks,
            boolean blocksTruncated
    ) {
    }

    private record RegionBlockSnapshot(
            int x,
            int y,
            int z,
            String status,
            String blockId,
            Boolean isAir
    ) {
    }

    private record RegistrySnapshot(
            String kind,
            int page,
            int pageSize,
            int total,
            List<RegistryEntrySnapshot> entries,
            String observedAt
    ) {
    }

    private record RegistryEntrySnapshot(
            String id,
            String label,
            int count
    ) {
    }

    private record RecipeSnapshot(
            int page,
            int pageSize,
            int total,
            List<RecipeEntrySnapshot> entries,
            String observedAt
    ) {
    }

    private record RecipeEntrySnapshot(
            String recipeId,
            List<RecipeIngredientSnapshot> ingredients,
            boolean ingredientsTruncated,
            ItemStackSnapshot displayResult
    ) {
    }

    private record RecipeIngredientSnapshot(
            List<ItemStackSnapshot> alternatives,
            boolean alternativesTruncated
    ) {
    }

    private record ItemStackSnapshot(String itemId, int count) {
    }

    private record QuestEntries(int total, List<QuestEntrySnapshot> entries) {
    }

    private record QuestSnapshot(
            int page,
            int pageSize,
            int total,
            String progressScope,
            List<QuestEntrySnapshot> entries,
            String observedAt
    ) {
    }

    private record QuestEntrySnapshot(
            String questId,
            String chapterId,
            String status,
            List<String> dependencyIds,
            boolean dependenciesTruncated,
            int requiredDependencies,
            boolean optional
    ) {
    }

    private record DependencySnapshot(List<String> ids, boolean truncated) {
    }

    private static final class QuestSnapshotLimitException extends RuntimeException {
    }

    private final class BridgeListener implements WebSocket.Listener {
        private final StringBuilder fragments = new StringBuilder();

        @Override
        public void onOpen(WebSocket socket) {
            if (closed.get()) {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "Minecraft server stopping");
                return;
            }
            webSocket.set(socket);
            reconnectAttempts.set(0);
            JsonObject hello = new JsonObject();
            hello.addProperty("protocolVersion", PROTOCOL_VERSION);
            hello.addProperty("type", "server_hello");
            hello.addProperty("modId", MinecraftAIBridge.MOD_ID);
            hello.addProperty("gameVersion", MinecraftAIBridge.MINECRAFT_VERSION);
            hello.addProperty("neoForgeVersion", MinecraftAIBridge.NEOFORGE_VERSION);
            hello.addProperty("modVersion", MinecraftAIBridge.MOD_VERSION);
            MinecraftServer activeServer = server;
            if (activeServer != null && !activeServer.isDedicatedServer()) {
                hello.addProperty(
                        "schematicsDirectory",
                        FMLPaths.GAMEDIR.get().resolve("schematics")
                                .toAbsolutePath().normalize().toString()
                );
            }
            socket.sendText(GSON.toJson(hello), true);
            socket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            if (fragments.length() + data.length() > MAX_MESSAGE_CHARS) {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "message too large");
                return null;
            }
            fragments.append(data);
            if (last) {
                handleMessage(socket, fragments.toString());
                fragments.setLength(0);
            }
            socket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket socket, int statusCode, String reason) {
            webSocket.compareAndSet(socket, null);
            scheduleReconnect();
            return null;
        }

        @Override
        public void onError(WebSocket socket, Throwable error) {
            webSocket.compareAndSet(socket, null);
            scheduleReconnect();
        }
    }
}
