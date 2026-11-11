package com.minecraftaibridge.schematics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SchematicPlacementStateTest {
    @Test
    void appliesOffsetsToTheCrosshairAnchorAndCyclesTransforms() {
        SchematicPlacementState state = SchematicPlacementState.initial()
                .move(1, -2, 3)
                .rotateClockwise()
                .cycleMirror()
                .toggleReplace();

        assertEquals(
                new SchematicTransform.Position(11, 62, -2),
                state.originAt(new SchematicTransform.Position(10, 64, -5))
        );
        assertEquals(SchematicTransform.Rotation.CLOCKWISE_90, state.rotation());
        assertEquals(SchematicTransform.Mirror.X, state.mirror());
        assertTrue(state.replace());

        assertEquals(
                SchematicTransform.Rotation.NONE,
                state.rotateClockwise().rotateClockwise().rotateClockwise().rotation()
        );
        assertEquals(SchematicTransform.Mirror.NONE, state.cycleMirror().cycleMirror().mirror());
        assertFalse(state.toggleReplace().replace());
    }

    @Test
    void rejectsOffsetOverflowRatherThanWrappingCoordinates() {
        SchematicPlacementState state = SchematicPlacementState.initial()
                .move(Integer.MAX_VALUE, 0, 0);

        assertThrows(ArithmeticException.class, () -> state.move(1, 0, 0));
    }
}
