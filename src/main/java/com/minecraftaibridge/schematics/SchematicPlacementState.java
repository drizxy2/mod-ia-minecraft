package com.minecraftaibridge.schematics;

import java.util.Objects;

public record SchematicPlacementState(
        SchematicTransform.Position offset,
        SchematicTransform.Rotation rotation,
        SchematicTransform.Mirror mirror,
        boolean replace
) {
    public SchematicPlacementState {
        Objects.requireNonNull(offset, "offset");
        Objects.requireNonNull(rotation, "rotation");
        Objects.requireNonNull(mirror, "mirror");
    }

    public static SchematicPlacementState initial() {
        return new SchematicPlacementState(
                new SchematicTransform.Position(0, 0, 0),
                SchematicTransform.Rotation.NONE,
                SchematicTransform.Mirror.NONE,
                false
        );
    }

    public SchematicPlacementState move(int x, int y, int z) {
        return new SchematicPlacementState(
                new SchematicTransform.Position(
                        Math.addExact(offset.x(), x),
                        Math.addExact(offset.y(), y),
                        Math.addExact(offset.z(), z)
                ),
                rotation,
                mirror,
                replace
        );
    }

    public SchematicPlacementState rotateClockwise() {
        SchematicTransform.Rotation next = switch (rotation) {
            case NONE -> SchematicTransform.Rotation.CLOCKWISE_90;
            case CLOCKWISE_90 -> SchematicTransform.Rotation.CLOCKWISE_180;
            case CLOCKWISE_180 -> SchematicTransform.Rotation.COUNTERCLOCKWISE_90;
            case COUNTERCLOCKWISE_90 -> SchematicTransform.Rotation.NONE;
        };
        return new SchematicPlacementState(offset, next, mirror, replace);
    }

    public SchematicPlacementState cycleMirror() {
        SchematicTransform.Mirror next = switch (mirror) {
            case NONE -> SchematicTransform.Mirror.X;
            case X -> SchematicTransform.Mirror.Z;
            case Z -> SchematicTransform.Mirror.NONE;
        };
        return new SchematicPlacementState(offset, rotation, next, replace);
    }

    public SchematicPlacementState toggleReplace() {
        return new SchematicPlacementState(offset, rotation, mirror, !replace);
    }

    public SchematicTransform.Position originAt(SchematicTransform.Position anchor) {
        Objects.requireNonNull(anchor, "anchor");
        return new SchematicTransform.Position(
                Math.addExact(anchor.x(), offset.x()),
                Math.addExact(anchor.y(), offset.y()),
                Math.addExact(anchor.z(), offset.z())
        );
    }
}
