package com.minecraftaibridge.schematics;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

public record SchematicBuildPlan(
        String sourceFile,
        String hash,
        String dimension,
        SchematicTransform.Position origin,
        SchematicTransform.Rotation rotation,
        SchematicTransform.Mirror mirror,
        boolean replace,
        SchematicTransform.Size size,
        int volume,
        int unchangedCount,
        int conflictCount,
        int conflictDetailsOmitted,
        int needsAttentionCount,
        int needsAttentionOmitted,
        int replacementDetailsOmitted,
        Map<String, Integer> newBlocks,
        Map<String, Integer> replacedBlocks,
        Map<String, Integer> conflictingBlocks,
        List<String> conflicts,
        List<String> needsAttention,
        List<String> replacementDetails,
        List<PreviewBlock> previewBlocks,
        List<Change> changes
) {
    public enum PreviewKind {
        PLACE,
        REPLACE,
        CONFLICT,
        UNCHANGED,
        NEEDS_ATTENTION
    }

    public record PreviewBlock(BlockPos position, BlockState desiredState, PreviewKind kind) {
    }

    public record Change(BlockPos position, BlockState previousState, BlockState desiredState) {
    }

    public SchematicBuildPlan {
        newBlocks = Collections.unmodifiableMap(new TreeMap<>(newBlocks));
        replacedBlocks = Collections.unmodifiableMap(new TreeMap<>(replacedBlocks));
        conflictingBlocks = Collections.unmodifiableMap(new TreeMap<>(conflictingBlocks));
        conflicts = List.copyOf(conflicts);
        needsAttention = List.copyOf(needsAttention);
        replacementDetails = List.copyOf(replacementDetails);
        previewBlocks = List.copyOf(previewBlocks);
        changes = List.copyOf(changes);
    }

    public boolean preflightPassed() {
        return conflictCount == 0 && needsAttentionCount == 0;
    }

    public boolean proposalReady() {
        return conflictCount == 0 && !changes.isEmpty();
    }
}
