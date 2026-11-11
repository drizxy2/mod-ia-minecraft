package com.minecraftaibridge.bridge;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.minecraftaibridge.BridgeConfig;
import com.minecraftaibridge.MinecraftAIBridge;
import com.minecraftaibridge.schematics.SchematicBridgeService;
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
    private static final int PROTOCOL_VERSION = 2;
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
    private static final int MAX_SCHEMATIC_PAGE_SIZE = 10;
    private static final int MAX_RECIPE_INGREDIENTS = 16;
    private static final int MAX_RECIPE_ALTERNATIVES = 16;
    private static final int MAX_RECIPES = 100_000;
    private static final int MIN_TOKEN_LENGTH = 32;
    private static final Pattern REQUEST_ID_PATTERN =
            Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[1-5][0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}$");
    private static final Pattern PLAYER_NAME_PATTERN = Pattern.compile("^[A-Za-z0-9_]{1,16}$");
    private static final Pattern SCHEMATIC_BUILD_ID_PATTERN = Pattern.compile("^[0-9a-f]{10}$");

    private final AtomicReference<ServerStatus> latestStatus = new AtomicReference<>();
    private final AtomicReference<WorldInfoSnapshot> latestWorldInfo = new AtomicReference<>();
    private final AtomicReference<List<PlayerSnapshot>> latestPlayers =
            new AtomicReference<>(List.of());
    private final AtomicReference<List<PlayerInventorySnapshot>> latestInventories =
            new AtomicReference<>(List.of());
    private final AtomicReference<WebSocket> webSocket = new AtomicReference<>();
    private final AtomicBoolean closed = new AtomicBoolean();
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
                case "block_break_request" -> handleBlockBreakRequest(socket, request);
                case "player_region_request" -> handlePlayerRegionRequest(socket, request);
                case "registry_snapshot_request" -> handleRegistrySnapshotRequest(socket, request);
                case "quest_snapshot_request" -> handleQuestSnapshotRequest(socket, request);
                case "recipe_snapshot_request" -> handleRecipeSnapshotRequest(socket, request);
                case "schematic_catalog_request" -> handleSchematicCatalogRequest(socket, request);
                case "schematic_build_request" -> handleSchematicBuildRequest(socket, request);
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

    private static Boolean readBoolean(JsonObject request, String field) {
        if (!request.has(field)
                || !request.get(field).isJsonPrimitive()
                || !request.get(field).getAsJsonPrimitive().isBoolean()) {
            return null;
        }
        return request.get(field).getAsBoolean();
    }

    private void handleSchematicCatalogRequest(WebSocket socket, JsonObject request) {
        String operation = readString(request, "operation");
        String fileName = request.has("fileName") ? readString(request, "fileName") : null;
        String query = request.has("query") ? readString(request, "query") : null;
        Integer page = request.has("page") ? readInteger(request, "page") : null;
        Integer pageSize = request.has("pageSize") ? readInteger(request, "pageSize") : null;
        boolean paged = "list".equals(operation) || "search".equals(operation);
        boolean validShape = switch (operation == null ? "" : operation) {
            case "list" -> request.size() == 6 && page != null && pageSize != null;
            case "search" -> request.size() == 7 && query != null && page != null && pageSize != null;
            case "info", "materials" -> request.size() == 5 && fileName != null;
            default -> false;
        };
        if (!validShape
                || (paged && (page < 0 || page > 1_000_000
                || pageSize <= 0 || pageSize > MAX_SCHEMATIC_PAGE_SIZE))
                || (fileName != null && (fileName.isBlank() || fileName.length() > 255))
                || (query != null && (query.isBlank() || query.length() > 128))) {
            rejectRequest();
            return;
        }

        MinecraftServer activeServer = server;
        if (activeServer == null || closed.get()) {
            sendSchematicCatalogError(socket, request, operation, page, pageSize, "server_unavailable");
            return;
        }
        SchematicBridgeService.CatalogRequest catalogRequest = new SchematicBridgeService.CatalogRequest(
                operation, fileName, query, page == null ? 0 : page, pageSize == null ? MAX_SCHEMATIC_PAGE_SIZE : pageSize
        );
        SchematicBridgeService.requestCatalog(activeServer, catalogRequest, result -> {
            if (closed.get() || server != activeServer) {
                return;
            }
            JsonObject response = createResponseHeader("schematic_catalog_response", request);
            response.addProperty("operation", result.operation());
            response.add("page", GSON.toJsonTree(result.page()));
            response.add("pageSize", GSON.toJsonTree(result.pageSize()));
            response.add("total", GSON.toJsonTree(result.total()));
            response.addProperty("hasMore", result.hasMore());
            response.add("entries", GSON.toJsonTree(result.entries()));
            response.add("manifest", GSON.toJsonTree(result.manifest()));
            response.add("fileName", GSON.toJsonTree(result.fileName()));
            response.add("materials", GSON.toJsonTree(result.materials()));
            response.add("error", GSON.toJsonTree(result.error()));
            response.addProperty("observedAt", result.observedAt());
            if (GSON.toJson(response).length() > MAX_MESSAGE_CHARS) {
                sendSchematicCatalogError(
                        socket, request, operation, page, pageSize, "response_too_large");
                return;
            }
            sendResponse(socket, response);
        });
    }

    private void sendSchematicCatalogError(
            WebSocket socket,
            JsonObject request,
            String operation,
            Integer page,
            Integer pageSize,
            String error
    ) {
        JsonObject response = createResponseHeader("schematic_catalog_response", request);
        response.addProperty("operation", operation);
        response.add("page", GSON.toJsonTree(page));
        response.add("pageSize", GSON.toJsonTree(pageSize));
        response.add("total", null);
        response.addProperty("hasMore", false);
        response.add("entries", new JsonArray());
        response.add("manifest", null);
        response.add("fileName", null);
        response.add("materials", null);
        response.addProperty("error", error);
        response.addProperty("observedAt", Instant.now().toString());
        sendResponse(socket, response);
    }

    private void handleSchematicBuildRequest(WebSocket socket, JsonObject request) {
        String operation = readString(request, "operation");
        String id = request.has("id") ? readString(request, "id") : null;
        String fileName = request.has("fileName") ? readString(request, "fileName") : null;
        String dimension = request.has("dimension") ? readString(request, "dimension") : null;
        Integer x = request.has("x") ? readInteger(request, "x") : null;
        Integer y = request.has("y") ? readInteger(request, "y") : null;
        Integer z = request.has("z") ? readInteger(request, "z") : null;
        String rotation = request.has("rotation") ? readString(request, "rotation") : null;
        String mirror = request.has("mirror") ? readString(request, "mirror") : null;
        Boolean replace = request.has("replace") ? readBoolean(request, "replace") : null;
        boolean validShape = switch (operation == null ? "" : operation) {
            case "propose" -> request.size() == 12 && fileName != null && dimension != null
                    && x != null && y != null && z != null && rotation != null && mirror != null && replace != null;
            case "status" -> request.size() == 5 && id != null;
            default -> false;
        };
        if (!validShape
                || (fileName != null && (fileName.isBlank() || fileName.length() > 255))
                || (dimension != null && (dimension.length() > 255
                || ResourceLocation.tryParse(dimension) == null))
                || (x != null && (x < -MAX_HORIZONTAL_BLOCK_COORDINATE
                || x > MAX_HORIZONTAL_BLOCK_COORDINATE))
                || (y != null && (y < -MAX_HORIZONTAL_BLOCK_COORDINATE
                || y > MAX_HORIZONTAL_BLOCK_COORDINATE))
                || (z != null && (z < -MAX_HORIZONTAL_BLOCK_COORDINATE
                || z > MAX_HORIZONTAL_BLOCK_COORDINATE))
                || (rotation != null && !List.of("none", "cw90", "cw180", "ccw90").contains(rotation))
                || (mirror != null && !List.of("none", "x", "z").contains(mirror))
                || (id != null && !SCHEMATIC_BUILD_ID_PATTERN.matcher(id).matches())) {
            rejectRequest();
            return;
        }

        MinecraftServer activeServer = server;
        if (activeServer == null || closed.get()) {
            sendSchematicBuildError(socket, request, operation, "server_unavailable");
            return;
        }
        SchematicBridgeService.BuildRequest buildRequest = new SchematicBridgeService.BuildRequest(
                operation,
                id,
                fileName,
                dimension,
                x == null ? 0 : x,
                y == null ? 0 : y,
                z == null ? 0 : z,
                rotation,
                mirror,
                Boolean.TRUE.equals(replace)
        );
        SchematicBridgeService.requestBuild(activeServer, buildRequest, result -> {
            if (closed.get() || server != activeServer) {
                return;
            }
            JsonObject response = createResponseHeader("schematic_build_response", request);
            response.addProperty("operation", result.operation());
            response.add("id", GSON.toJsonTree(result.id()));
            response.add("hash", GSON.toJsonTree(result.hash()));
            response.add("state", GSON.toJsonTree(result.state()));
            response.add("total", GSON.toJsonTree(result.total()));
            response.add("applied", GSON.toJsonTree(result.applied()));
            response.add("undoRestored", GSON.toJsonTree(result.undoRestored()));
            response.add("undoSkipped", GSON.toJsonTree(result.undoSkipped()));
            response.add("expiresAtTick", GSON.toJsonTree(result.expiresAtTick()));
            response.add("detail", GSON.toJsonTree(result.detail()));
            response.add("plan", GSON.toJsonTree(result.plan()));
            response.add("error", GSON.toJsonTree(result.error()));
            response.addProperty("observedAt", result.observedAt());
            if (GSON.toJson(response).length() > MAX_MESSAGE_CHARS) {
                sendSchematicBuildError(socket, request, operation, "response_too_large");
                return;
            }
            sendResponse(socket, response);
        });
    }

    private void sendSchematicBuildError(
            WebSocket socket,
            JsonObject request,
            String operation,
            String error
    ) {
        JsonObject response = createResponseHeader("schematic_build_response", request);
        response.addProperty("operation", operation);
        response.add("id", null);
        response.add("hash", null);
        response.add("state", null);
        response.add("total", null);
        response.add("applied", null);
        response.add("undoRestored", null);
        response.add("undoSkipped", null);
        response.add("expiresAtTick", null);
        response.add("detail", null);
        response.add("plan", null);
        response.addProperty("error", error);
        response.addProperty("observedAt", Instant.now().toString());
        sendResponse(socket, response);
    }

    private void sendBlockStateError(WebSocket socket, JsonObject request, String error) {
        JsonObject response = createResponseHeader("block_state_response", request);
        response.add("block", null);
        response.addProperty("error", error);
        response.addProperty("observedAt", Instant.now().toString());
        sendResponse(socket, response);
    }

    private void handleBlockBreakRequest(WebSocket socket, JsonObject request) {
        String playerName = readString(request, "playerName");
        String dimension = readString(request, "dimension");
        String expectedBlockId = readString(request, "expectedBlockId");
        Integer x = readInteger(request, "x");
        Integer y = readInteger(request, "y");
        Integer z = readInteger(request, "z");
        if (request.size() != 9 || playerName == null
                || !PLAYER_NAME_PATTERN.matcher(playerName).matches()
                || dimension == null || dimension.length() > 255
                || expectedBlockId == null || expectedBlockId.length() > MAX_ITEM_ID_LENGTH
                || x == null || y == null || z == null) {
            rejectRequest();
            return;
        }

        ResourceLocation dimensionLocation = ResourceLocation.tryParse(dimension);
        if (dimensionLocation == null || !dimensionLocation.toString().equals(dimension)) {
            sendBlockBreakResponse(socket, request, dimension, x, y, z, null, null, "rejected", "invalid_dimension");
            return;
        }
        ResourceLocation blockLocation = ResourceLocation.tryParse(expectedBlockId);
        if (blockLocation == null || !blockLocation.toString().equals(expectedBlockId)) {
            sendBlockBreakResponse(socket, request, dimension, x, y, z, null, null, "rejected", "invalid_block");
            return;
        }
        if (!BridgeConfig.ALLOW_BREAK_BLOCK.get()) {
            sendBlockBreakResponse(socket, request, dimension, x, y, z, null, null, "rejected", "writes_disabled");
            return;
        }

        MinecraftServer activeServer = server;
        if (activeServer == null || closed.get()) {
            sendBlockBreakResponse(socket, request, dimension, x, y, z, null, null, "rejected", "server_unavailable");
            return;
        }
        try {
            activeServer.execute(() -> breakBlock(
                    activeServer, socket, request, playerName, dimensionLocation, x, y, z, expectedBlockId
            ));
        } catch (java.util.concurrent.RejectedExecutionException exception) {
            sendBlockBreakResponse(socket, request, dimension, x, y, z, null, null, "rejected", "server_unavailable");
        }
    }

    private void breakBlock(
            MinecraftServer activeServer,
            WebSocket socket,
            JsonObject request,
            String playerName,
            ResourceLocation dimensionLocation,
            int x,
            int y,
            int z,
            String expectedBlockId
    ) {
        String dimension = dimensionLocation.toString();
        if (!BridgeConfig.ALLOW_BREAK_BLOCK.get()) {
            sendBlockBreakResponse(socket, request, dimension, x, y, z, null, null, "rejected", "writes_disabled");
            return;
        }
        if (closed.get() || server != activeServer) {
            sendBlockBreakResponse(socket, request, dimension, x, y, z, null, null, "rejected", "server_unavailable");
            return;
        }
        if (x < -MAX_HORIZONTAL_BLOCK_COORDINATE || x > MAX_HORIZONTAL_BLOCK_COORDINATE
                || z < -MAX_HORIZONTAL_BLOCK_COORDINATE || z > MAX_HORIZONTAL_BLOCK_COORDINATE) {
            sendBlockBreakResponse(socket, request, dimension, x, y, z, null, null, "rejected", "coordinates_out_of_range");
            return;
        }
        ServerLevel level = activeServer.getLevel(ResourceKey.create(Registries.DIMENSION, dimensionLocation));
        if (level == null) {
            sendBlockBreakResponse(socket, request, dimension, x, y, z, null, null, "rejected", "dimension_not_found");
            return;
        }
        if (y < level.getMinBuildHeight() || y >= level.getMaxBuildHeight()) {
            sendBlockBreakResponse(socket, request, dimension, x, y, z, null, null, "rejected", "out_of_build_height");
            return;
        }
        ServerPlayer player = activeServer.getPlayerList().getPlayerByName(playerName);
        if (player == null) {
            sendBlockBreakResponse(socket, request, dimension, x, y, z, null, null, "rejected", "player_not_found");
            return;
        }
        if (player.serverLevel() != level) {
            sendBlockBreakResponse(socket, request, dimension, x, y, z, null, null, "rejected", "player_dimension_mismatch");
            return;
        }
        ResourceLocation blockLocation = ResourceLocation.tryParse(expectedBlockId);
        if (blockLocation == null || BuiltInRegistries.BLOCK.getOptional(blockLocation).isEmpty()) {
            sendBlockBreakResponse(socket, request, dimension, x, y, z, null, null, "rejected", "invalid_block");
            return;
        }

        LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk == null) {
            sendBlockBreakResponse(socket, request, dimension, x, y, z, null, null, "rejected", "chunk_not_loaded");
            return;
        }
        BlockPos position = new BlockPos(x, y, z);
        BlockState before = chunk.getBlockState(position);
        String blockIdBefore = BuiltInRegistries.BLOCK.getKey(before.getBlock()).toString();
        if (!expectedBlockId.equals(blockIdBefore)) {
            sendBlockBreakResponse(socket, request, dimension, x, y, z, blockIdBefore, blockIdBefore, "rejected", "state_changed");
            return;
        }
        if (!player.canInteractWithBlock(position, 1.0)) {
            sendBlockBreakResponse(socket, request, dimension, x, y, z, blockIdBefore, blockIdBefore, "rejected", "out_of_reach");
            return;
        }
        if (!player.gameMode.destroyBlock(position)) {
            String afterDenied = BuiltInRegistries.BLOCK.getKey(level.getBlockState(position).getBlock()).toString();
            sendBlockBreakResponse(socket, request, dimension, x, y, z, blockIdBefore, afterDenied, "rejected", "break_denied");
            return;
        }
        String blockIdAfter = BuiltInRegistries.BLOCK.getKey(level.getBlockState(position).getBlock()).toString();
        if (blockIdBefore.equals(blockIdAfter)) {
            sendBlockBreakResponse(socket, request, dimension, x, y, z, blockIdBefore, blockIdAfter, "rejected", "no_change");
            return;
        }
        sendBlockBreakResponse(socket, request, dimension, x, y, z, blockIdBefore, blockIdAfter, "broken", null);
    }

    private void sendBlockBreakResponse(
            WebSocket socket,
            JsonObject request,
            String dimension,
            int x,
            int y,
            int z,
            String blockIdBefore,
            String blockIdAfter,
            String state,
            String error
    ) {
        JsonObject response = createResponseHeader("block_break_response", request);
        response.addProperty("dimension", dimension);
        response.addProperty("x", x);
        response.addProperty("y", y);
        response.addProperty("z", z);
        response.addProperty("state", state);
        response.add("blockIdBefore", blockIdBefore == null ? null : GSON.toJsonTree(blockIdBefore));
        response.add("blockIdAfter", blockIdAfter == null ? null : GSON.toJsonTree(blockIdAfter));
        response.add("error", error == null ? null : GSON.toJsonTree(error));
        response.addProperty("observedAt", Instant.now().toString());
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
