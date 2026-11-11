package com.minecraftaibridge.schematics;

import java.util.Objects;

import net.minecraft.world.level.block.state.BlockState;

public final class SchematicBlockStateTransform {
    private SchematicBlockStateTransform() {
    }

    public static BlockState apply(
            BlockState state,
            SchematicTransform.Rotation rotation,
            SchematicTransform.Mirror mirror
    ) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(rotation, "rotation");
        Objects.requireNonNull(mirror, "mirror");

        BlockState mirrored = switch (mirror) {
            case NONE -> state;
            case X -> state.mirror(net.minecraft.world.level.block.Mirror.FRONT_BACK);
            case Z -> state.mirror(net.minecraft.world.level.block.Mirror.LEFT_RIGHT);
        };
        return switch (rotation) {
            case NONE -> mirrored;
            case CLOCKWISE_90 -> mirrored.rotate(net.minecraft.world.level.block.Rotation.CLOCKWISE_90);
            case CLOCKWISE_180 -> mirrored.rotate(net.minecraft.world.level.block.Rotation.CLOCKWISE_180);
            case COUNTERCLOCKWISE_90 ->
                    mirrored.rotate(net.minecraft.world.level.block.Rotation.COUNTERCLOCKWISE_90);
        };
    }
}
