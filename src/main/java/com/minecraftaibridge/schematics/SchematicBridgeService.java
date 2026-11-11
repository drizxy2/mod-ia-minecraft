package com.minecraftaibridge.schematics;

import com.minecraftaibridge.MinecraftAIBridge;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.neoforged.fml.loading.FMLPaths;

public final class SchematicBridgeService {
    private static final int MAX_RESULT_DETAILS = 5;
    private static final int MAX_DETAIL_LENGTH = 256;
    private static final ThreadPoolExecutor FILE_WORKER = new ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(4),
            runnable -> {
                Thread thread = new Thread(runnable, "minecraft-ai-bridge-schematic-mcp");
                thread.setDaemon(true);
                return thread;
            }
    );

    public record CatalogRequest(
            String operation,
            String fileName,
            String query,
            int page,
            int pageSize
    ) {
    }

    public record ManifestSnapshot(
            String fileName,
            String format,
            Long sizeBytes,
            String sha256,
            SchematicDocument.Dimensions dimensions,
            Integer blockCount,
            Integer nonAirBlockCount,
            Integer uniqueBlockTypes,
            Integer formatVersion,
            Integer dataVersion,
            Integer blockEntityCount,
            Integer unlocatedBlockEntityCount,
            Integer entityCount,
            String status
    ) {
    }

    public record MaterialLineSnapshot(String itemId, int required, String blocks) {
    }

    public record UnknownBlockSnapshot(String blockId, int count) {
    }

    public record MaterialsSnapshot(
            List<MaterialLineSnapshot> materials,
            int materialCount,
            int materialsOmitted,
            List<UnknownBlockSnapshot> unknownBlocks,
            int unknownBlockCount,
            int unknownBlocksOmitted,
            List<String> needsAttention,
            int needsAttentionCount,
            int needsAttentionOmitted,
            int blockEntitiesWithoutPosition,
            int entityCount,
            boolean inventoryAvailable
    ) {
        public MaterialsSnapshot {
            materials = List.copyOf(materials);
            unknownBlocks = List.copyOf(unknownBlocks);
            needsAttention = List.copyOf(needsAttention);
        }
    }

    public record CatalogResult(
            String operation,
            Integer page,
            Integer pageSize,
            Integer total,
            boolean hasMore,
            List<ManifestSnapshot> entries,
            ManifestSnapshot manifest,
            String fileName,
            MaterialsSnapshot materials,
            String error,
            String observedAt
    ) {
        public CatalogResult {
            entries = List.copyOf(entries);
        }
    }

    private SchematicBridgeService() {
    }

    public static void requestCatalog(
            MinecraftServer server,
            CatalogRequest request,
            Consumer<CatalogResult> response
    ) {
        try {
            FILE_WORKER.execute(() -> readCatalog(server, request, response));
        } catch (RejectedExecutionException exception) {
            response.accept(error(request.operation(), request.page(), request.pageSize(), "schematic_worker_busy"));
        }
    }

    private static void readCatalog(
            MinecraftServer server,
            CatalogRequest request,
            Consumer<CatalogResult> response
    ) {
        SchematicCatalog catalog = new SchematicCatalog(FMLPaths.GAMEDIR.get().resolve("schematics"));
        try {
            switch (request.operation()) {
                case "list" -> respondCatalogPage(server, request, response, catalog.list());
                case "search" -> respondCatalogPage(server, request, response, catalog.search(request.query()));
                case "info" -> respondOnServer(server, response, new CatalogResult(
                        "info", null, null, 1, false, List.of(),
                        snapshot(catalog.info(request.fileName())), request.fileName(), null, null,
                        Instant.now().toString()
                ));
                case "materials" -> {
                    SchematicDocument document = catalog.readDocument(request.fileName());
                    respondMaterials(server, request, response, document);
                }
                default -> respondOnServer(
                        server, response, error(request.operation(), null, null, "invalid_operation"));
            }
        } catch (SchematicException exception) {
            respondOnServer(
                    server,
                    response,
                    error(request.operation(), request.page(), request.pageSize(),
                            exception.code().name().toLowerCase(Locale.ROOT))
            );
        } catch (RuntimeException exception) {
            MinecraftAIBridge.LOGGER.error(
                    "Schematic MCP catalog request failed ({})",
                    exception.getClass().getSimpleName()
            );
            respondOnServer(
                    server,
                    response,
                    error(request.operation(), request.page(), request.pageSize(), "internal_error")
            );
        }
    }

    private static void respondCatalogPage(
            MinecraftServer server,
            CatalogRequest request,
            Consumer<CatalogResult> response,
            List<SchematicManifest> manifests
    ) {
        long start = (long) request.page() * request.pageSize();
        if ((manifests.isEmpty() && request.page() > 0) || (!manifests.isEmpty() && start >= manifests.size())) {
            respondOnServer(
                    server,
                    response,
                    error(request.operation(), request.page(), request.pageSize(), "page_out_of_range")
            );
            return;
        }
        int end = (int) Math.min(start + request.pageSize(), manifests.size());
        List<ManifestSnapshot> entries = manifests.subList((int) start, end).stream()
                .map(SchematicBridgeService::snapshot)
                .toList();
        respondOnServer(server, response, new CatalogResult(
                request.operation(),
                request.page(),
                request.pageSize(),
                manifests.size(),
                end < manifests.size(),
                entries,
                null,
                null,
                null,
                null,
                Instant.now().toString()
        ));
    }

    private static void respondMaterials(
            MinecraftServer server,
            CatalogRequest request,
            Consumer<CatalogResult> response,
            SchematicDocument document
    ) {
        try {
            server.execute(() -> {
                if (server.isStopped()) {
                    return;
                }
                try {
                    Registry<Block> blockRegistry =
                            server.registryAccess().registryOrThrow(Registries.BLOCK);
                    Registry<Item> itemRegistry =
                            server.registryAccess().registryOrThrow(Registries.ITEM);
                    SchematicMaterials.Preparation preparation =
                            SchematicMaterials.prepare(document, blockRegistry, itemRegistry);
                    if (!preparation.unknownBlocks().isEmpty()) {
                        response.accept(materialsResult(request, document, preparation, null));
                        return;
                    }
                    FILE_WORKER.execute(() -> {
                        try {
                            SchematicMaterials.Report report = SchematicMaterials.analyze(
                                    document, preparation, Map.of(), false);
                            respondOnServer(
                                    server,
                                    response,
                                    materialsResult(request, document, preparation, report)
                            );
                        } catch (RuntimeException exception) {
                            MinecraftAIBridge.LOGGER.error(
                                    "Schematic MCP materials analysis failed ({})",
                                    exception.getClass().getSimpleName()
                            );
                            respondOnServer(
                                    server,
                                    response,
                                    error("materials", null, null, "internal_error")
                            );
                        }
                    });
                } catch (RejectedExecutionException exception) {
                    response.accept(error("materials", null, null, "schematic_worker_busy"));
                } catch (RuntimeException exception) {
                    MinecraftAIBridge.LOGGER.error(
                            "Schematic MCP materials preparation failed ({})",
                            exception.getClass().getSimpleName()
                    );
                    response.accept(error("materials", null, null, "internal_error"));
                }
            });
        } catch (RejectedExecutionException exception) {
            response.accept(error("materials", null, null, "server_unavailable"));
        }
    }

    private static CatalogResult materialsResult(
            CatalogRequest request,
            SchematicDocument document,
            SchematicMaterials.Preparation preparation,
            SchematicMaterials.Report report
    ) {
        List<UnknownBlockSnapshot> unknownBlocks = preparation.unknownBlocks().stream()
                .limit(MAX_RESULT_DETAILS)
                .map(entry -> new UnknownBlockSnapshot(entry.blockId(), entry.count()))
                .toList();
        int unknownBlocksOmitted = preparation.unknownBlocks().size() - unknownBlocks.size();
        List<MaterialLineSnapshot> materialLines = report == null
                ? List.of()
                : report.materials().stream()
                        .limit(MAX_RESULT_DETAILS)
                        .map(entry -> new MaterialLineSnapshot(
                                entry.itemId(), entry.required(), limit(entry.blocks(), MAX_DETAIL_LENGTH)))
                        .toList();
        List<String> needsAttention = report == null
                ? List.of()
                : report.attention().stream()
                        .limit(MAX_RESULT_DETAILS)
                        .map(entry -> limit(entry, MAX_DETAIL_LENGTH))
                        .toList();
        int materialCount = report == null ? 0 : report.materials().size() + report.materialsOmitted();
        int materialsOmitted = report == null
                ? 0
                : report.materialsOmitted() + report.materials().size() - materialLines.size();
        int needsAttentionOmitted = report == null
                ? 0
                : report.attentionOmitted() + report.attention().size() - needsAttention.size();
        MaterialsSnapshot materials = new MaterialsSnapshot(
                materialLines,
                materialCount,
                materialsOmitted,
                unknownBlocks,
                preparation.unknownBlocks().size(),
                unknownBlocksOmitted,
                needsAttention,
                report == null ? 0 : report.attentionCount(),
                needsAttentionOmitted,
                document.unlocatedBlockEntityCount(),
                document.entityCount(),
                false
        );
        return new CatalogResult(
                "materials", null, null, materialCount, false, List.of(), null,
                document.fileName(), materials, null, Instant.now().toString()
        );
    }

    private static ManifestSnapshot snapshot(SchematicManifest manifest) {
        return new ManifestSnapshot(
                manifest.fileName(),
                manifest.format(),
                manifest.sizeBytes(),
                manifest.sha256(),
                manifest.dimensions(),
                manifest.blockCount(),
                manifest.nonAirBlockCount(),
                manifest.uniqueBlockTypes(),
                manifest.formatVersion(),
                manifest.dataVersion(),
                manifest.blockEntityCount(),
                manifest.unlocatedBlockEntityCount(),
                manifest.entityCount(),
                manifest.status()
        );
    }

    private static void respondOnServer(
            MinecraftServer server,
            Consumer<CatalogResult> response,
            CatalogResult result
    ) {
        try {
            server.execute(() -> {
                if (!server.isStopped()) {
                    response.accept(result);
                }
            });
        } catch (RejectedExecutionException exception) {
            response.accept(error(result.operation(), result.page(), result.pageSize(), "server_unavailable"));
        }
    }

    private static CatalogResult error(String operation, Integer page, Integer pageSize, String code) {
        return new CatalogResult(
                operation,
                page,
                pageSize,
                null,
                false,
                List.of(),
                null,
                null,
                null,
                code,
                Instant.now().toString()
        );
    }

    private static String limit(String value, int maxLength) {
        if (value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength - 3) + "...";
    }
}
