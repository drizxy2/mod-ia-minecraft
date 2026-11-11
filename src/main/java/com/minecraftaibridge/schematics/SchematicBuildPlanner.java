package com.minecraftaibridge.schematics;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

public final class SchematicBuildPlanner {
    public static final int MAX_PLAN_VOLUME = 4096;
    private static final int MAX_DIAGNOSTICS = 100;
    private static final int MAX_REPLACEMENT_DETAILS = 100;

    public interface WorldView {
        String dimension();

        int minBuildHeight();

        int maxBuildHeight();

        boolean insideWorldBorder(BlockPos position);

        boolean isChunkLoaded(BlockPos position);

        BlockState getBlockState(BlockPos position);
    }

    private record PaletteResolution(BlockState state, List<String> reasons) {
    }

    private SchematicBuildPlanner() {
    }

    public static WorldView worldView(ServerLevel level) {
        return new WorldView() {
            @Override
            public String dimension() {
                return level.dimension().location().toString();
            }

            @Override
            public int minBuildHeight() {
                return level.getMinBuildHeight();
            }

            @Override
            public int maxBuildHeight() {
                return level.getMaxBuildHeight();
            }

            @Override
            public boolean insideWorldBorder(BlockPos position) {
                return level.getWorldBorder().isWithinBounds(position);
            }

            @Override
            public boolean isChunkLoaded(BlockPos position) {
                return level.hasChunkAt(position);
            }

            @Override
            public BlockState getBlockState(BlockPos position) {
                return level.getBlockState(position);
            }
        };
    }

    public static SchematicBuildPlan create(
            SchematicDocument document,
            Registry<Block> blockRegistry,
            WorldView world,
            SchematicTransform.Position origin,
            SchematicTransform.Rotation rotation,
            SchematicTransform.Mirror mirror,
            boolean replace
    ) {
        if (document == null || blockRegistry == null || world == null
                || origin == null || rotation == null || mirror == null) {
            throw new IllegalArgumentException("Build plan inputs must be present.");
        }
        int volume = document.dimensions().volume();
        if (volume > MAX_PLAN_VOLUME) {
            throw new IllegalArgumentException(
                    "schematic volume " + volume + " exceeds the plan limit " + MAX_PLAN_VOLUME + "."
            );
        }
        SchematicTransform.Size schematicSize = new SchematicTransform.Size(
                document.dimensions().x(),
                document.dimensions().y(),
                document.dimensions().z()
        );

        String hash = planHash(document, world.dimension(), origin, rotation, mirror, replace);
        Map<String, Integer> newBlocks = new TreeMap<>();
        Map<String, Integer> replacedBlocks = new TreeMap<>();
        Map<String, Integer> conflictingBlocks = new TreeMap<>();
        List<String> conflicts = new ArrayList<>();
        List<String> needsAttention = new ArrayList<>();
        List<String> replacementDetails = new ArrayList<>();
        List<SchematicBuildPlan.PreviewBlock> previewBlocks = new ArrayList<>();
        List<SchematicBuildPlan.Change> changes = new ArrayList<>();
        PaletteResolution[] palette = resolvePalette(document, blockRegistry);
        int conflictCount = 0;
        int needsAttentionCount = 0;
        int replacementDetailsOmitted = 0;
        int unchangedCount = 0;
        int width = document.dimensions().x();
        int length = document.dimensions().z();

        for (int index = 0; index < document.blockCount(); index++) {
            SchematicDocument.PaletteEntry paletteEntry = document.palette().get(document.paletteIndexAt(index));
            if (isAir(paletteEntry.blockId())) {
                continue;
            }

            int localX = index % width;
            int localZ = (index / width) % length;
            int localY = index / (width * length);
            int paletteIndex = document.paletteIndexAt(index);
            PaletteResolution resolution = palette[paletteIndex];
            LinkedHashSet<String> reasons = new LinkedHashSet<>(resolution.reasons());
            if (document.hasBlockEntityAt(index)) {
                reasons.add("block_entity");
            }
            if (!reasons.isEmpty()) {
                needsAttentionCount += addDiagnostic(
                        needsAttention,
                        "Needs attention: " + paletteEntry.stateName() + " at "
                                + localX + "," + localY + "," + localZ + " ("
                                + String.join(", ", reasons) + ")."
                );
                continue;
            }

            BlockPos destination;
            BlockState desired;
            try {
                SchematicTransform.Position transformed = SchematicTransform.apply(
                        new SchematicTransform.Position(localX, localY, localZ),
                        schematicSize,
                        origin,
                        rotation,
                        mirror
                );
                destination = new BlockPos(transformed.x(), transformed.y(), transformed.z());
                desired = SchematicBlockStateTransform.apply(resolution.state(), rotation, mirror);
            } catch (ArithmeticException | IllegalArgumentException exception) {
                conflictCount += addDiagnostic(
                        conflicts,
                        "Conflict: coordinate transform failed at " + localX + "," + localY + "," + localZ + "."
                );
                continue;
            }

            if (destination.getY() < world.minBuildHeight() || destination.getY() >= world.maxBuildHeight()) {
                previewBlocks.add(new SchematicBuildPlan.PreviewBlock(
                        destination.immutable(), desired, SchematicBuildPlan.PreviewKind.CONFLICT
                ));
                conflictCount += addDiagnostic(
                        conflicts,
                        "Conflict: destination " + position(destination) + " is outside build height "
                                + world.minBuildHeight() + ".." + (world.maxBuildHeight() - 1) + "."
                );
                continue;
            }
            if (!world.insideWorldBorder(destination)) {
                previewBlocks.add(new SchematicBuildPlan.PreviewBlock(
                        destination.immutable(), desired, SchematicBuildPlan.PreviewKind.CONFLICT
                ));
                conflictCount += addDiagnostic(
                        conflicts,
                        "Conflict: destination " + position(destination) + " is outside the world border."
                );
                continue;
            }
            if (!world.isChunkLoaded(destination)) {
                previewBlocks.add(new SchematicBuildPlan.PreviewBlock(
                        destination.immutable(), desired, SchematicBuildPlan.PreviewKind.CONFLICT
                ));
                conflictCount += addDiagnostic(
                        conflicts,
                        "Conflict: chunk is not loaded at " + position(destination) + "; chunks are never force-loaded."
                );
                continue;
            }

            BlockState previous = world.getBlockState(destination);
            if (previous.hasBlockEntity()) {
                previewBlocks.add(new SchematicBuildPlan.PreviewBlock(
                        destination.immutable(), desired, SchematicBuildPlan.PreviewKind.NEEDS_ATTENTION
                ));
                needsAttentionCount += addDiagnostic(
                        needsAttention,
                        "Needs attention: destination " + position(destination)
                                + " contains a block entity and cannot be replaced."
                );
                continue;
            }
            if (!previous.getFluidState().isEmpty()) {
                previewBlocks.add(new SchematicBuildPlan.PreviewBlock(
                        destination.immutable(), desired, SchematicBuildPlan.PreviewKind.NEEDS_ATTENTION
                ));
                needsAttentionCount += addDiagnostic(
                        needsAttention,
                        "Needs attention: destination " + position(destination)
                                + " contains a liquid and cannot be replaced."
                );
                continue;
            }
            if (previous.isAir()) {
                previewBlocks.add(new SchematicBuildPlan.PreviewBlock(
                        destination.immutable(), desired, SchematicBuildPlan.PreviewKind.PLACE
                ));
                newBlocks.merge(blockId(blockRegistry, desired), 1, Integer::sum);
                changes.add(new SchematicBuildPlan.Change(destination.immutable(), previous, desired));
            } else if (previous.equals(desired)) {
                previewBlocks.add(new SchematicBuildPlan.PreviewBlock(
                        destination.immutable(), desired, SchematicBuildPlan.PreviewKind.UNCHANGED
                ));
                unchangedCount++;
            } else if (replace) {
                previewBlocks.add(new SchematicBuildPlan.PreviewBlock(
                        destination.immutable(), desired, SchematicBuildPlan.PreviewKind.REPLACE
                ));
                String previousBlockId = blockId(blockRegistry, previous);
                replacedBlocks.merge(previousBlockId, 1, Integer::sum);
                if (replacementDetails.size() < MAX_REPLACEMENT_DETAILS) {
                    replacementDetails.add(
                            "Will destroy " + previousBlockId + " at " + position(destination)
                                    + " and place " + blockId(blockRegistry, desired) + "."
                    );
                } else {
                    replacementDetailsOmitted++;
                }
                changes.add(new SchematicBuildPlan.Change(destination.immutable(), previous, desired));
            } else {
                previewBlocks.add(new SchematicBuildPlan.PreviewBlock(
                        destination.immutable(), desired, SchematicBuildPlan.PreviewKind.CONFLICT
                ));
                String previousBlockId = blockId(blockRegistry, previous);
                conflictingBlocks.merge(previousBlockId, 1, Integer::sum);
                conflictCount += addDiagnostic(
                        conflicts,
                        "Conflict: non-air " + previousBlockId + " at " + position(destination)
                                + "; pass --replace to include it in the destruction preview."
                );
            }
        }

        if (document.unlocatedBlockEntityCount() > 0) {
            needsAttentionCount += addDiagnostic(
                    needsAttention,
                    "Needs attention: " + document.unlocatedBlockEntityCount()
                            + " block entity record(s) have no usable position."
            );
        }
        if (document.entityCount() > 0) {
            needsAttentionCount += addDiagnostic(
                    needsAttention,
                    "Needs attention: " + document.entityCount()
                            + " entity record(s) are not supported by block construction."
            );
        }

        return new SchematicBuildPlan(
                document.fileName(),
                hash,
                world.dimension(),
                origin,
                rotation,
                mirror,
                replace,
                SchematicTransform.transformedSize(schematicSize, rotation),
                volume,
                unchangedCount,
                conflictCount,
                Math.max(0, conflictCount - conflicts.size()),
                needsAttentionCount,
                Math.max(0, needsAttentionCount - needsAttention.size()),
                replacementDetailsOmitted,
                newBlocks,
                replacedBlocks,
                conflictingBlocks,
                conflicts,
                needsAttention,
                replacementDetails,
                previewBlocks,
                changes
        );
    }

    private static PaletteResolution[] resolvePalette(SchematicDocument document, Registry<Block> blockRegistry) {
        PaletteResolution[] result = new PaletteResolution[document.palette().size()];
        for (int paletteIndex = 0; paletteIndex < result.length; paletteIndex++) {
            if (document.paletteUsage(paletteIndex) == 0) {
                result[paletteIndex] = new PaletteResolution(null, List.of());
                continue;
            }
            SchematicDocument.PaletteEntry entry = document.palette().get(paletteIndex);
            ResourceLocation id = ResourceLocation.tryParse(entry.blockId());
            Optional<Block> block = id == null ? Optional.empty() : blockRegistry.getOptional(id);
            if (block.isEmpty()) {
                result[paletteIndex] = new PaletteResolution(null, List.of("unknown_block"));
                continue;
            }

            Block value = block.get();
            BlockState state = value.defaultBlockState();
            List<String> reasons = new ArrayList<>();
            for (Map.Entry<String, String> propertyValue : entry.properties().entrySet()) {
                Property<?> property = value.getStateDefinition().getProperty(propertyValue.getKey());
                if (property == null) {
                    reasons.add("invalid_state_properties");
                    continue;
                }
                BlockState updated = setProperty(state, property, propertyValue.getValue());
                if (updated == null) {
                    reasons.add("invalid_state_properties");
                } else {
                    state = updated;
                }
            }
            if (!state.getFluidState().isEmpty()) {
                reasons.add("liquid");
            }
            if (state.hasBlockEntity()) {
                reasons.add("block_entity");
            }
            if (value.asItem() == Items.AIR) {
                reasons.add("no_placement_item");
            }
            result[paletteIndex] = new PaletteResolution(state, List.copyOf(new LinkedHashSet<>(reasons)));
        }
        return result;
    }

    private static <T extends Comparable<T>> BlockState setProperty(
            BlockState state,
            Property<T> property,
            String value
    ) {
        return property.getValue(value).map(parsed -> state.setValue(property, parsed)).orElse(null);
    }

    private static String planHash(
            SchematicDocument document,
            String dimension,
            SchematicTransform.Position origin,
            SchematicTransform.Rotation rotation,
            SchematicTransform.Mirror mirror,
            boolean replace
    ) {
        String canonical = String.join("\n",
                "schematic-build-plan-v1",
                document.contentSha256(),
                document.fileName(),
                dimension,
                origin.x() + "," + origin.y() + "," + origin.z(),
                rotation.name(),
                mirror.name(),
                replace ? "replace_non_air" : "air_only"
        );
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    private static String blockId(Registry<Block> registry, BlockState state) {
        ResourceLocation id = registry.getKey(state.getBlock());
        return id == null ? "unknown" : id.toString();
    }

    private static boolean isAir(String blockId) {
        return blockId.equals("minecraft:air")
                || blockId.equals("minecraft:cave_air")
                || blockId.equals("minecraft:void_air");
    }

    private static int addDiagnostic(List<String> diagnostics, String message) {
        if (diagnostics.size() < MAX_DIAGNOSTICS) {
            diagnostics.add(message);
        }
        return 1;
    }

    private static String position(BlockPos position) {
        return position.getX() + "," + position.getY() + "," + position.getZ();
    }
}
