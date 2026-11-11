package com.minecraftaibridge.schematics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class SchematicTransformTest {
    private static final SchematicTransform.Size SIZE = new SchematicTransform.Size(3, 2, 4);
    private static final SchematicTransform.Position ORIGIN = new SchematicTransform.Position(10, 64, -5);

    @Test
    void rotatesCoordinatesAndDimensionsAroundTheDestinationOrigin() {
        SchematicTransform.Position point = new SchematicTransform.Position(1, 0, 2);

        assertEquals(
                new SchematicTransform.Position(11, 64, -3),
                SchematicTransform.apply(point, SIZE, ORIGIN, SchematicTransform.Rotation.NONE, SchematicTransform.Mirror.NONE)
        );
        assertEquals(
                new SchematicTransform.Position(11, 64, -4),
                SchematicTransform.apply(point, SIZE, ORIGIN, SchematicTransform.Rotation.CLOCKWISE_90, SchematicTransform.Mirror.NONE)
        );
        assertEquals(
                new SchematicTransform.Position(11, 64, -4),
                SchematicTransform.apply(point, SIZE, ORIGIN, SchematicTransform.Rotation.CLOCKWISE_180, SchematicTransform.Mirror.NONE)
        );
        assertEquals(
                new SchematicTransform.Position(12, 64, -4),
                SchematicTransform.apply(point, SIZE, ORIGIN, SchematicTransform.Rotation.COUNTERCLOCKWISE_90, SchematicTransform.Mirror.NONE)
        );

        assertEquals(new SchematicTransform.Size(3, 2, 4),
                SchematicTransform.transformedSize(SIZE, SchematicTransform.Rotation.CLOCKWISE_180));
        assertEquals(new SchematicTransform.Size(4, 2, 3),
                SchematicTransform.transformedSize(SIZE, SchematicTransform.Rotation.CLOCKWISE_90));
        assertEquals(new SchematicTransform.Size(4, 2, 3),
                SchematicTransform.transformedSize(SIZE, SchematicTransform.Rotation.COUNTERCLOCKWISE_90));
    }

    @Test
    void mirrorsEachHorizontalAxisBeforeRotation() {
        SchematicTransform.Position point = new SchematicTransform.Position(0, 1, 1);
        assertEquals(
                new SchematicTransform.Position(12, 65, -4),
                SchematicTransform.apply(point, SIZE, ORIGIN, SchematicTransform.Rotation.NONE, SchematicTransform.Mirror.X)
        );
        assertEquals(
                new SchematicTransform.Position(10, 65, -3),
                SchematicTransform.apply(point, SIZE, ORIGIN, SchematicTransform.Rotation.NONE, SchematicTransform.Mirror.Z)
        );
        assertEquals(
                new SchematicTransform.Position(12, 65, -3),
                SchematicTransform.apply(point, SIZE, ORIGIN, SchematicTransform.Rotation.CLOCKWISE_90, SchematicTransform.Mirror.X)
        );
    }

    @Test
    void rejectsInvalidSizesPositionsAndCoordinateOverflow() {
        assertThrows(IllegalArgumentException.class, () -> new SchematicTransform.Size(0, 1, 1));
        assertThrows(
                IllegalArgumentException.class,
                () -> SchematicTransform.apply(
                        new SchematicTransform.Position(3, 0, 0),
                        SIZE,
                        ORIGIN,
                        SchematicTransform.Rotation.NONE,
                        SchematicTransform.Mirror.NONE
                )
        );
        assertThrows(
                ArithmeticException.class,
                () -> SchematicTransform.apply(
                        new SchematicTransform.Position(1, 0, 0),
                        SIZE,
                        new SchematicTransform.Position(Integer.MAX_VALUE, 0, 0),
                        SchematicTransform.Rotation.NONE,
                        SchematicTransform.Mirror.NONE
                )
        );
    }
}
