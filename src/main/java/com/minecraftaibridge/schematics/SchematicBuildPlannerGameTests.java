package com.minecraftaibridge.schematics;

import com.minecraftaibridge.MinecraftAIBridge;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(MinecraftAIBridge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SchematicBuildPlannerGameTests {
    private SchematicBuildPlannerGameTests() {
    }

    @GameTest(template = "empty")
    public static void plansNewBlocksWithoutChangingTheWorldAndHashesAllInputs(GameTestHelper helper) {
        Registry<Block> blocks = helper.getLevel().registryAccess().registryOrThrow(Registries.BLOCK);
        SchematicDocument document = document(
                new SchematicTransform.Size(1, 1, 1),
                List.of(entry("minecraft:stone")),
                new int[]{0},
                new BitSet(),
                0,
                0
        );
        TestWorld world = new TestWorld();
        SchematicTransform.Position origin = new SchematicTransform.Position(10, 64, -5);

        SchematicBuildPlan plan = SchematicBuildPlanner.create(
                document, blocks, world, origin,
                SchematicTransform.Rotation.NONE, SchematicTransform.Mirror.NONE, false
        );
        SchematicBuildPlan repeated = SchematicBuildPlanner.create(
                document, blocks, world, origin,
                SchematicTransform.Rotation.NONE, SchematicTransform.Mirror.NONE, false
        );
        SchematicBuildPlan differentPolicy = SchematicBuildPlanner.create(
                document, blocks, world, origin,
                SchematicTransform.Rotation.NONE, SchematicTransform.Mirror.NONE, true
        );
        SchematicBuildPlan differentOrigin = SchematicBuildPlanner.create(
                document, blocks, world, new SchematicTransform.Position(11, 64, -5),
                SchematicTransform.Rotation.NONE, SchematicTransform.Mirror.NONE, false
        );
        SchematicBuildPlan differentRotation = SchematicBuildPlanner.create(
                document, blocks, world, origin,
                SchematicTransform.Rotation.CLOCKWISE_90, SchematicTransform.Mirror.NONE, false
        );
        SchematicBuildPlan differentMirror = SchematicBuildPlanner.create(
                document, blocks, world, origin,
                SchematicTransform.Rotation.NONE, SchematicTransform.Mirror.X, false
        );
        SchematicDocument changedContent = document(
                new SchematicTransform.Size(1, 1, 1),
                List.of(entry("minecraft:stone")),
                new int[]{0},
                new BitSet(),
                0,
                0,
                "b".repeat(64)
        );
        SchematicBuildPlan differentContentPlan = SchematicBuildPlanner.create(
                changedContent, blocks, world, origin,
                SchematicTransform.Rotation.NONE, SchematicTransform.Mirror.NONE, false
        );

        helper.assertTrue(plan.preflightPassed(), "An air destination should pass preflight.");
        helper.assertTrue(plan.hash().equals(repeated.hash()), "The same inputs must produce a stable hash.");
        helper.assertTrue(!plan.hash().equals(differentPolicy.hash()), "The policy must be included in the hash.");
        helper.assertTrue(!plan.hash().equals(differentOrigin.hash()), "The origin must be included in the hash.");
        helper.assertTrue(!plan.hash().equals(differentRotation.hash()), "The rotation must be included in the hash.");
        helper.assertTrue(!plan.hash().equals(differentMirror.hash()), "The mirror must be included in the hash.");
        helper.assertTrue(!plan.hash().equals(differentContentPlan.hash()), "The file content must be included in the hash.");
        helper.assertTrue(plan.newBlocks().get("minecraft:stone") == 1, "The plan must count the new stone block.");
        helper.assertTrue(plan.changes().size() == 1, "The plan must retain the proposed change.");
        helper.assertTrue(plan.previewBlocks().size() == 1
                        && plan.previewBlocks().getFirst().kind() == SchematicBuildPlan.PreviewKind.PLACE,
                "The client ghost must identify safe placements.");
        helper.assertTrue(world.stateReads == 7, "Planning may read the destination but must not write it.");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void conflictsByDefaultAndPreviewsExplicitReplacement(GameTestHelper helper) {
        Registry<Block> blocks = helper.getLevel().registryAccess().registryOrThrow(Registries.BLOCK);
        SchematicDocument document = document(
                new SchematicTransform.Size(1, 1, 1),
                List.of(entry("minecraft:stone")),
                new int[]{0},
                new BitSet(),
                0,
                0
        );
        TestWorld world = new TestWorld();
        BlockPos target = new BlockPos(10, 64, -5);
        world.states.put(target, Blocks.DIRT.defaultBlockState());
        SchematicTransform.Position origin = new SchematicTransform.Position(10, 64, -5);

        SchematicBuildPlan blocked = SchematicBuildPlanner.create(
                document, blocks, world, origin,
                SchematicTransform.Rotation.NONE, SchematicTransform.Mirror.NONE, false
        );
        SchematicBuildPlan replacement = SchematicBuildPlanner.create(
                document, blocks, world, origin,
                SchematicTransform.Rotation.NONE, SchematicTransform.Mirror.NONE, true
        );

        helper.assertTrue(!blocked.preflightPassed(), "Non-air destinations must conflict by default.");
        helper.assertTrue(blocked.conflictingBlocks().get("minecraft:dirt") == 1,
                "The default conflict must identify the block that would remain untouched.");
        helper.assertTrue(blocked.previewBlocks().getFirst().kind() == SchematicBuildPlan.PreviewKind.CONFLICT,
                "Conflicting ghost blocks must be distinguishable for red rendering.");
        helper.assertTrue(replacement.preflightPassed(), "Explicit replacement may pass preflight.");
        helper.assertTrue(replacement.replacedBlocks().get("minecraft:dirt") == 1,
                "The replacement preview must count the block that will be destroyed.");
        helper.assertTrue(replacement.previewBlocks().getFirst().kind() == SchematicBuildPlan.PreviewKind.REPLACE,
                "Blocks that will be destroyed must be distinguishable for red rendering.");
        helper.assertTrue(replacement.replacementDetails().getFirst().contains("Will destroy minecraft:dirt"),
                "The replacement preview must name the destroyed block.");
        helper.assertTrue(replacement.changes().size() == 1, "The replacement must be retained for later phases.");

        world.states.put(target, Blocks.CHEST.defaultBlockState());
        SchematicBuildPlan blockEntityTarget = SchematicBuildPlanner.create(
                document, blocks, world, origin,
                SchematicTransform.Rotation.NONE, SchematicTransform.Mirror.NONE, true
        );
        world.states.put(target, Blocks.WATER.defaultBlockState());
        SchematicBuildPlan liquidTarget = SchematicBuildPlanner.create(
                document, blocks, world, origin,
                SchematicTransform.Rotation.NONE, SchematicTransform.Mirror.NONE, true
        );
        helper.assertTrue(blockEntityTarget.needsAttentionCount() == 1,
                "A destination block entity must be refused even with replacement enabled.");
        helper.assertTrue(blockEntityTarget.previewBlocks().getFirst().kind()
                        == SchematicBuildPlan.PreviewKind.NEEDS_ATTENTION,
                "Destination block entities must be distinguishable in the ghost.");
        helper.assertTrue(liquidTarget.needsAttentionCount() == 1,
                "A destination liquid must be refused even with replacement enabled.");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void refusesUnloadedChunksHeightAndWorldBorderWithoutReadingThem(GameTestHelper helper) {
        Registry<Block> blocks = helper.getLevel().registryAccess().registryOrThrow(Registries.BLOCK);
        SchematicDocument document = document(
                new SchematicTransform.Size(1, 1, 1),
                List.of(entry("minecraft:stone")),
                new int[]{0},
                new BitSet(),
                0,
                0
        );
        SchematicTransform.Position origin = new SchematicTransform.Position(10, 64, -5);

        TestWorld unloaded = new TestWorld();
        unloaded.unloaded.add(new BlockPos(10, 64, -5));
        SchematicBuildPlan unloadedPlan = SchematicBuildPlanner.create(
                document, blocks, unloaded, origin,
                SchematicTransform.Rotation.NONE, SchematicTransform.Mirror.NONE, false
        );
        TestWorld tooHigh = new TestWorld();
        tooHigh.maxHeight = 64;
        SchematicBuildPlan heightPlan = SchematicBuildPlanner.create(
                document, blocks, tooHigh, origin,
                SchematicTransform.Rotation.NONE, SchematicTransform.Mirror.NONE, false
        );
        TestWorld outsideBorder = new TestWorld();
        outsideBorder.outsideBorder = true;
        SchematicBuildPlan borderPlan = SchematicBuildPlanner.create(
                document, blocks, outsideBorder, origin,
                SchematicTransform.Rotation.NONE, SchematicTransform.Mirror.NONE, false
        );

        helper.assertTrue(!unloadedPlan.preflightPassed() && unloaded.stateReads == 0,
                "An unloaded destination must be refused without reading or loading its chunk.");
        helper.assertTrue(!heightPlan.preflightPassed() && tooHigh.stateReads == 0,
                "Out-of-height destinations must be refused before reading blocks.");
        helper.assertTrue(!borderPlan.preflightPassed() && outsideBorder.stateReads == 0,
                "Outside-border destinations must be refused before reading blocks.");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void marksUnknownLiquidBlockEntityAndEntityContentForAttention(GameTestHelper helper) {
        Registry<Block> blocks = helper.getLevel().registryAccess().registryOrThrow(Registries.BLOCK);
        BitSet blockEntities = new BitSet();
        blockEntities.set(2);
        SchematicDocument document = document(
                new SchematicTransform.Size(4, 1, 1),
                List.of(
                        entry("minecraft:stone"),
                        entry("minecraft:water"),
                        entry("minecraft:chest"),
                        entry("missingmod:not_real_block")
                ),
                new int[]{0, 1, 2, 3},
                blockEntities,
                1,
                1
        );
        TestWorld world = new TestWorld();

        SchematicBuildPlan plan = SchematicBuildPlanner.create(
                document,
                blocks,
                world,
                new SchematicTransform.Position(10, 64, -5),
                SchematicTransform.Rotation.NONE,
                SchematicTransform.Mirror.NONE,
                false
        );

        helper.assertTrue(!plan.preflightPassed(), "Unsupported schematic content must block preflight.");
        helper.assertTrue(plan.needsAttention().stream().anyMatch(line -> line.contains("unknown_block")),
                "Unknown registered blocks must be diagnosed.");
        helper.assertTrue(plan.needsAttention().stream().anyMatch(line -> line.contains("liquid")),
                "Liquids must be diagnosed.");
        helper.assertTrue(plan.needsAttention().stream().anyMatch(line -> line.contains("block_entity")),
                "Block entities must be diagnosed.");
        helper.assertTrue(plan.needsAttention().stream().anyMatch(line -> line.contains("entity record")),
                "Entities must be diagnosed.");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void plansLargeVolumeAndIgnoresSchematicAir(GameTestHelper helper) {
        Registry<Block> blocks = helper.getLevel().registryAccess().registryOrThrow(Registries.BLOCK);
        TestWorld world = new TestWorld();
        BlockPos target = new BlockPos(10, 64, -5);
        world.states.put(target, Blocks.DIRT.defaultBlockState());
        SchematicDocument air = document(
                new SchematicTransform.Size(1, 1, 1),
                List.of(entry("minecraft:air")),
                new int[]{0},
                new BitSet(),
                0,
                0
        );
        SchematicBuildPlan airPlan = SchematicBuildPlanner.create(
                air, blocks, world, new SchematicTransform.Position(10, 64, -5),
                SchematicTransform.Rotation.NONE, SchematicTransform.Mirror.NONE, false
        );
        int volume = 80 * 60 * 38;
        int[] paletteIndices = new int[volume];
        Arrays.fill(paletteIndices, 1);
        paletteIndices[0] = 0;
        SchematicDocument large = document(
                new SchematicTransform.Size(80, 60, 38),
                List.of(entry("minecraft:stone"), entry("minecraft:air")),
                paletteIndices,
                new BitSet(),
                0,
                0
        );
        world.states.remove(target);
        SchematicBuildPlan largePlan = SchematicBuildPlanner.create(
                large, blocks, world, new SchematicTransform.Position(10, 64, -5),
                SchematicTransform.Rotation.NONE, SchematicTransform.Mirror.NONE, false
        );

        helper.assertTrue(airPlan.preflightPassed() && airPlan.changes().isEmpty(),
                "Schematic air must not clear an occupied destination.");
        helper.assertTrue(largePlan.preflightPassed() && largePlan.volume() == 182400
                        && largePlan.changes().size() == 1,
                "A 182,400-block schematic volume must be planned without a fixed volume refusal.");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void resolvesMaterialsAgainstTheServerRegistryAndRefusesUnknownBlocks(GameTestHelper helper) {
        Registry<Block> blocks = helper.getLevel().registryAccess().registryOrThrow(Registries.BLOCK);
        Registry<Item> items = helper.getLevel().registryAccess().registryOrThrow(Registries.ITEM);
        SchematicDocument known = document(
                new SchematicTransform.Size(2, 1, 1),
                List.of(
                        entry("minecraft:stone"),
                        entry("minecraft:water"),
                        entry("minecraft:air"),
                        entry("missingmod:unused_palette_entry")
                ),
                new int[]{0, 1},
                new BitSet(),
                0,
                0
        );
        SchematicMaterials.Preparation prepared = SchematicMaterials.prepare(known, blocks, items);
        SchematicMaterials.Report report = SchematicMaterials.analyze(known, prepared, Map.of(), false);
        helper.assertTrue(prepared.unknownBlocks().isEmpty(),
                "Known server blocks must be resolved for materials.");
        helper.assertTrue(report.materials().stream().anyMatch(material ->
                        material.itemId().equals("minecraft:stone") && material.required() == 1),
                "Materials must use the active server's placement item registry.");
        helper.assertTrue(report.attentionCount() == 1 && !report.inventoryAvailable(),
                "A liquid must be marked Needs attention without reading player inventory.");

        SchematicDocument unknown = document(
                new SchematicTransform.Size(1, 1, 1),
                List.of(entry("missingmod:not_real_block")),
                new int[]{0},
                new BitSet(),
                0,
                0
        );
        SchematicMaterials.Preparation unknownPreparation =
                SchematicMaterials.prepare(unknown, blocks, items);
        helper.assertTrue(unknownPreparation.unknownBlocks().size() == 1
                        && unknownPreparation.assessments().isEmpty(),
                "An unknown server block must refuse materials calculation.");
        helper.succeed();
    }

    private static SchematicDocument.PaletteEntry entry(String blockId) {
        return new SchematicDocument.PaletteEntry(blockId, Map.of());
    }

    private static SchematicDocument document(
            SchematicTransform.Size size,
            List<SchematicDocument.PaletteEntry> palette,
            int[] paletteIndices,
            BitSet blockEntities,
            int blockEntityCount,
            int entityCount
    ) {
        return document(size, palette, paletteIndices, blockEntities, blockEntityCount, entityCount, "a".repeat(64));
    }

    private static SchematicDocument document(
            SchematicTransform.Size size,
            List<SchematicDocument.PaletteEntry> palette,
            int[] paletteIndices,
            BitSet blockEntities,
            int blockEntityCount,
            int entityCount,
            String contentSha256
    ) {
        int[] paletteCounts = new int[palette.size()];
        Map<String, Integer> blockCounts = new HashMap<>();
        int nonAirCount = 0;
        for (int paletteIndex : paletteIndices) {
            paletteCounts[paletteIndex]++;
            String blockId = palette.get(paletteIndex).blockId();
            if (!blockId.endsWith(":air") && !blockId.equals("minecraft:cave_air")
                    && !blockId.equals("minecraft:void_air")) {
                blockCounts.merge(blockId, 1, Integer::sum);
                nonAirCount++;
            }
        }
        return new SchematicDocument(
                "planner-test.schem",
                2,
                3953,
                new SchematicDocument.Dimensions(size.x(), size.y(), size.z()),
                palette,
                paletteIndices,
                paletteCounts,
                blockEntities,
                blockEntityCount,
                0,
                entityCount,
                nonAirCount,
                "Planner test",
                "Minecraft AI Bridge",
                blockCounts,
                contentSha256
        );
    }

    private static final class TestWorld implements SchematicBuildPlanner.WorldView {
        private final Map<BlockPos, BlockState> states = new HashMap<>();
        private final Set<BlockPos> unloaded = new HashSet<>();
        private int minHeight = 0;
        private int maxHeight = 320;
        private boolean outsideBorder;
        private int stateReads;

        @Override
        public String dimension() {
            return "minecraft:overworld";
        }

        @Override
        public int minBuildHeight() {
            return minHeight;
        }

        @Override
        public int maxBuildHeight() {
            return maxHeight;
        }

        @Override
        public boolean insideWorldBorder(BlockPos position) {
            return !outsideBorder;
        }

        @Override
        public boolean isChunkLoaded(BlockPos position) {
            return !unloaded.contains(position);
        }

        @Override
        public BlockState getBlockState(BlockPos position) {
            if (unloaded.contains(position)) {
                throw new AssertionError("The planner must not read an unloaded chunk.");
            }
            stateReads++;
            return states.getOrDefault(position, Blocks.AIR.defaultBlockState());
        }
    }
}
