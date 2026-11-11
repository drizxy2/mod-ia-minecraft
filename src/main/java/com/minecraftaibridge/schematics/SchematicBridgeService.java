package com.minecraftaibridge.schematics;

import com.minecraftaibridge.MinecraftAIBridge;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.neoforged.fml.loading.FMLPaths;

public final class SchematicBridgeService {
    private static final int MAX_RESULT_DETAILS = 5;
    private static final int MAX_DETAIL_LENGTH = 256;
    private static final int MAX_BUILD_DETAILS = 3;
    private static final int MAX_BUILD_DETAIL_LENGTH = 192;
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

    public record BuildRequest(
            String operation,
            String id,
            String fileName,
            String dimension,
            int x,
            int y,
            int z,
            String rotation,
            String mirror,
            boolean replace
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

    public record BuildTypeCount(String blockId, int count) {
    }

    public record BuildPlanSnapshot(
            String fileName,
            String dimension,
            SchematicTransform.Position origin,
            String rotation,
            String mirror,
            boolean replace,
            SchematicTransform.Size size,
            int volume,
            int unchangedCount,
            int conflictCount,
            int needsAttentionCount,
            List<BuildTypeCount> newBlocks,
            int newBlockTypeCount,
            int newBlockTypesOmitted,
            List<BuildTypeCount> replacedBlocks,
            int replacedBlockTypeCount,
            int replacedBlockTypesOmitted,
            List<BuildTypeCount> conflictingBlocks,
            int conflictingBlockTypeCount,
            int conflictingBlockTypesOmitted,
            List<String> conflicts,
            int conflictsOmitted,
            List<String> needsAttention,
            int needsAttentionOmitted,
            List<String> replacementDetails,
            int replacementDetailsOmitted
    ) {
        public BuildPlanSnapshot {
            newBlocks = List.copyOf(newBlocks);
            replacedBlocks = List.copyOf(replacedBlocks);
            conflictingBlocks = List.copyOf(conflictingBlocks);
            conflicts = List.copyOf(conflicts);
            needsAttention = List.copyOf(needsAttention);
            replacementDetails = List.copyOf(replacementDetails);
        }
    }

    public record BuildResult(
            String operation,
            String id,
            String hash,
            String state,
            Integer total,
            Integer applied,
            Integer undoRestored,
            Integer undoSkipped,
            Long expiresAtTick,
            String detail,
            BuildPlanSnapshot plan,
            String error,
            String observedAt
    ) {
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

    public static void requestBuild(
            MinecraftServer server,
            BuildRequest request,
            Consumer<BuildResult> response
    ) {
        if ("status".equals(request.operation())) {
            executeBuildOnServer(server, request, response, () -> respondBuildStatus(server, request, response));
            return;
        }
        if (!"propose".equals(request.operation())) {
            response.accept(buildError(request.operation(), "invalid_operation"));
            return;
        }
        try {
            FILE_WORKER.execute(() -> readBuildDocument(server, request, response));
        } catch (RejectedExecutionException exception) {
            response.accept(buildError(request.operation(), "schematic_worker_busy"));
        }
    }

    private static void readBuildDocument(
            MinecraftServer server,
            BuildRequest request,
            Consumer<BuildResult> response
    ) {
        try {
            SchematicDocument document = new SchematicCatalog(
                    FMLPaths.GAMEDIR.get().resolve("schematics")
            ).readDocument(request.fileName());
            executeBuildOnServer(
                    server, request, response, () -> proposeBuild(server, request, document, response));
        } catch (SchematicException exception) {
            executeBuildError(server, request, response, exception.code().name().toLowerCase(Locale.ROOT));
        } catch (RuntimeException exception) {
            MinecraftAIBridge.LOGGER.error(
                    "Schematic MCP build request failed ({})",
                    exception.getClass().getSimpleName()
            );
            executeBuildError(server, request, response, "internal_error");
        }
    }

    private static void proposeBuild(
            MinecraftServer server,
            BuildRequest request,
            SchematicDocument document,
            Consumer<BuildResult> response
    ) {
        ResourceLocation dimensionLocation = ResourceLocation.tryParse(request.dimension());
        if (dimensionLocation == null) {
            response.accept(buildError(request.operation(), "invalid_dimension"));
            return;
        }
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, dimensionLocation));
        if (level == null) {
            response.accept(buildError(request.operation(), "dimension_not_found"));
            return;
        }

        SchematicTransform.Rotation rotation;
        SchematicTransform.Mirror mirror;
        try {
            rotation = parseRotation(request.rotation());
            mirror = parseMirror(request.mirror());
        } catch (IllegalArgumentException exception) {
            response.accept(buildError(request.operation(), "invalid_transform"));
            return;
        }

        SchematicBuildPlan plan;
        try {
            plan = SchematicBuildPlanner.create(
                    document,
                    server.registryAccess().registryOrThrow(Registries.BLOCK),
                    SchematicBuildPlanner.worldView(level),
                    new SchematicTransform.Position(request.x(), request.y(), request.z()),
                    rotation,
                    mirror,
                    request.replace()
            );
        } catch (IllegalArgumentException exception) {
            String code = document.dimensions().volume() > SchematicBuildPlanner.MAX_PLAN_VOLUME
                    ? "limits_exceeded"
                    : "invalid_plan";
            response.accept(buildError(request.operation(), code));
            return;
        }

        SchematicBuildService service = SchematicBuildService.forServer(server);
        SchematicBuildService.Result result = service.propose(plan);
        SchematicBuildService.Status status = result.proposalId() == null
                ? null
                : service.status(result.proposalId()).orElse(null);
        if (result.success() && status == null) {
            response.accept(buildError(request.operation(), "internal_error"));
            return;
        }
        response.accept(buildResult(
                request.operation(),
                status,
                plan,
                result.success() ? null : result.message()
        ));
    }

    private static void respondBuildStatus(
            MinecraftServer server,
            BuildRequest request,
            Consumer<BuildResult> response
    ) {
        Optional<SchematicBuildService.Status> status =
                SchematicBuildService.forServer(server).status(request.id());
        if (status.isEmpty()) {
            response.accept(buildError(request.operation(), "build_not_found"));
            return;
        }
        response.accept(buildResult(request.operation(), status.get(), null, null));
    }

    private static void executeBuildOnServer(
            MinecraftServer server,
            BuildRequest request,
            Consumer<BuildResult> response,
            Runnable action
    ) {
        try {
            server.execute(() -> {
                if (server.isStopped()) {
                    response.accept(buildError(request.operation(), "server_unavailable"));
                } else {
                    action.run();
                }
            });
        } catch (RejectedExecutionException exception) {
            response.accept(buildError(request.operation(), "server_unavailable"));
        }
    }

    private static void executeBuildError(
            MinecraftServer server,
            BuildRequest request,
            Consumer<BuildResult> response,
            String error
    ) {
        executeBuildOnServer(server, request, response, () -> response.accept(buildError(request.operation(), error)));
    }

    private static BuildResult buildResult(
            String operation,
            SchematicBuildService.Status status,
            SchematicBuildPlan plan,
            String error
    ) {
        BuildPlanSnapshot planSnapshot = plan == null ? null : snapshot(plan);
        return new BuildResult(
                operation,
                status == null ? null : status.id(),
                status == null ? plan == null ? null : plan.hash() : status.hash(),
                status == null ? null : status.state(),
                status == null ? null : status.total(),
                status == null ? null : status.applied(),
                status == null ? null : status.undoRestored(),
                status == null ? null : status.undoSkipped(),
                status == null || status.expiresAtTick() == 0 ? null : status.expiresAtTick(),
                status == null ? null : limit(status.detail(), MAX_BUILD_DETAIL_LENGTH),
                planSnapshot,
                error,
                Instant.now().toString()
        );
    }

    private static BuildPlanSnapshot snapshot(SchematicBuildPlan plan) {
        List<BuildTypeCount> newBlocks = typeCounts(plan.newBlocks());
        List<BuildTypeCount> replacedBlocks = typeCounts(plan.replacedBlocks());
        List<BuildTypeCount> conflictingBlocks = typeCounts(plan.conflictingBlocks());
        List<String> conflicts = details(plan.conflicts());
        List<String> needsAttention = details(plan.needsAttention());
        List<String> replacementDetails = details(plan.replacementDetails());
        return new BuildPlanSnapshot(
                plan.sourceFile(),
                plan.dimension(),
                plan.origin(),
                plan.rotation().name().toLowerCase(Locale.ROOT),
                plan.mirror().name().toLowerCase(Locale.ROOT),
                plan.replace(),
                plan.size(),
                plan.volume(),
                plan.unchangedCount(),
                plan.conflictCount(),
                plan.needsAttentionCount(),
                newBlocks,
                plan.newBlocks().size(),
                plan.newBlocks().size() - newBlocks.size(),
                replacedBlocks,
                plan.replacedBlocks().size(),
                plan.replacedBlocks().size() - replacedBlocks.size(),
                conflictingBlocks,
                plan.conflictingBlocks().size(),
                plan.conflictingBlocks().size() - conflictingBlocks.size(),
                conflicts,
                plan.conflictDetailsOmitted() + plan.conflicts().size() - conflicts.size(),
                needsAttention,
                plan.needsAttentionOmitted() + plan.needsAttention().size() - needsAttention.size(),
                replacementDetails,
                plan.replacementDetailsOmitted() + plan.replacementDetails().size() - replacementDetails.size()
        );
    }

    private static List<BuildTypeCount> typeCounts(Map<String, Integer> counts) {
        return counts.entrySet().stream()
                .limit(MAX_BUILD_DETAILS)
                .map(entry -> new BuildTypeCount(entry.getKey(), entry.getValue()))
                .toList();
    }

    private static List<String> details(List<String> values) {
        return values.stream()
                .limit(MAX_BUILD_DETAILS)
                .map(value -> limit(value, MAX_BUILD_DETAIL_LENGTH))
                .toList();
    }

    private static BuildResult buildError(String operation, String code) {
        return new BuildResult(
                operation, null, null, null, null, null, null, null, null, null, null, code,
                Instant.now().toString()
        );
    }

    private static SchematicTransform.Rotation parseRotation(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "none" -> SchematicTransform.Rotation.NONE;
            case "cw90" -> SchematicTransform.Rotation.CLOCKWISE_90;
            case "cw180" -> SchematicTransform.Rotation.CLOCKWISE_180;
            case "ccw90" -> SchematicTransform.Rotation.COUNTERCLOCKWISE_90;
            default -> throw new IllegalArgumentException("Invalid schematic rotation.");
        };
    }

    private static SchematicTransform.Mirror parseMirror(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "none" -> SchematicTransform.Mirror.NONE;
            case "x" -> SchematicTransform.Mirror.X;
            case "z" -> SchematicTransform.Mirror.Z;
            default -> throw new IllegalArgumentException("Invalid schematic mirror.");
        };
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
