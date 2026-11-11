package com.minecraftaibridge.schematics;

import java.util.Objects;

public final class SchematicTransform {
    private SchematicTransform() {
    }

    public enum Rotation {
        NONE,
        CLOCKWISE_90,
        CLOCKWISE_180,
        COUNTERCLOCKWISE_90
    }

    public enum Mirror {
        NONE,
        X,
        Z
    }

    public record Size(int x, int y, int z) {
        public Size {
            if (x <= 0 || y <= 0 || z <= 0) {
                throw new IllegalArgumentException("Schematic dimensions must be positive.");
            }
        }
    }

    public record Position(int x, int y, int z) {
    }

    public static Size transformedSize(Size size, Rotation rotation) {
        Objects.requireNonNull(size, "size");
        Objects.requireNonNull(rotation, "rotation");
        return switch (rotation) {
            case NONE, CLOCKWISE_180 -> size;
            case CLOCKWISE_90, COUNTERCLOCKWISE_90 -> new Size(size.z(), size.y(), size.x());
        };
    }

    public static Position apply(
            Position localPosition,
            Size size,
            Position origin,
            Rotation rotation,
            Mirror mirror
    ) {
        Objects.requireNonNull(localPosition, "localPosition");
        Objects.requireNonNull(size, "size");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(rotation, "rotation");
        Objects.requireNonNull(mirror, "mirror");
        if (localPosition.x() < 0 || localPosition.x() >= size.x()
                || localPosition.y() < 0 || localPosition.y() >= size.y()
                || localPosition.z() < 0 || localPosition.z() >= size.z()) {
            throw new IllegalArgumentException("Block position is outside schematic bounds.");
        }

        int x = mirror == Mirror.X ? size.x() - 1 - localPosition.x() : localPosition.x();
        int z = mirror == Mirror.Z ? size.z() - 1 - localPosition.z() : localPosition.z();
        Position rotated = switch (rotation) {
            case NONE -> new Position(x, localPosition.y(), z);
            case CLOCKWISE_90 -> new Position(size.z() - 1 - z, localPosition.y(), x);
            case CLOCKWISE_180 -> new Position(size.x() - 1 - x, localPosition.y(), size.z() - 1 - z);
            case COUNTERCLOCKWISE_90 -> new Position(z, localPosition.y(), size.x() - 1 - x);
        };
        return new Position(
                Math.addExact(origin.x(), rotated.x()),
                Math.addExact(origin.y(), rotated.y()),
                Math.addExact(origin.z(), rotated.z())
        );
    }
}
