package com.minecraftaibridge.schematics;

import com.minecraftaibridge.MinecraftAIBridge;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.properties.Half;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(MinecraftAIBridge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SchematicBlockStateTransformGameTests {
    private SchematicBlockStateTransformGameTests() {
    }

    @GameTest(template = "empty")
    public static void rotatesAndMirrorsFacing(GameTestHelper helper) {
        var northFacingStairs = Blocks.OAK_STAIRS.defaultBlockState()
                .setValue(StairBlock.FACING, Direction.NORTH);

        helper.assertTrue(
                SchematicBlockStateTransform.apply(
                        northFacingStairs,
                        SchematicTransform.Rotation.CLOCKWISE_90,
                        SchematicTransform.Mirror.NONE
                ).getValue(StairBlock.FACING) == Direction.EAST,
                "Clockwise rotation must turn north-facing stairs east."
        );
        helper.assertTrue(
                SchematicBlockStateTransform.apply(
                        Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST),
                        SchematicTransform.Rotation.NONE,
                        SchematicTransform.Mirror.X
                ).getValue(StairBlock.FACING) == Direction.WEST,
                "X mirroring must turn east-facing stairs west."
        );
        helper.assertTrue(
                SchematicBlockStateTransform.apply(
                        northFacingStairs,
                        SchematicTransform.Rotation.NONE,
                        SchematicTransform.Mirror.Z
                ).getValue(StairBlock.FACING) == Direction.SOUTH,
                "Z mirroring must turn north-facing stairs south."
        );
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void rotatesPillarAxisAndKeepsItUnderMirror(GameTestHelper helper) {
        var xAxisLog = Blocks.OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.X);

        helper.assertTrue(
                SchematicBlockStateTransform.apply(
                        xAxisLog,
                        SchematicTransform.Rotation.CLOCKWISE_90,
                        SchematicTransform.Mirror.NONE
                ).getValue(RotatedPillarBlock.AXIS) == Direction.Axis.Z,
                "Clockwise rotation must turn an X-axis log to Z."
        );
        helper.assertTrue(
                SchematicBlockStateTransform.apply(
                        xAxisLog,
                        SchematicTransform.Rotation.NONE,
                        SchematicTransform.Mirror.X
                ).getValue(RotatedPillarBlock.AXIS) == Direction.Axis.X,
                "Horizontal mirroring must preserve an X-axis log."
        );
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void preservesStairHalfUnderRotationAndMirror(GameTestHelper helper) {
        var upperStairs = Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.HALF, Half.TOP);

        helper.assertTrue(
                SchematicBlockStateTransform.apply(
                        upperStairs,
                        SchematicTransform.Rotation.CLOCKWISE_90,
                        SchematicTransform.Mirror.Z
                ).getValue(StairBlock.HALF) == Half.TOP,
                "Horizontal transforms must preserve the stair half."
        );
        helper.succeed();
    }
}
