package com.minecraftaibridge.schematics;

import com.minecraftaibridge.MinecraftAIBridge;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(MinecraftAIBridge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SchematicBuildServiceGameTests {
    private SchematicBuildServiceGameTests() {
    }

    @GameTest(template = "empty")
    public static void cancelsUnapprovedProposalWithoutWriting(GameTestHelper helper) {
        ServerPlayer operator = operator(helper);
        BlockPos origin = targetOrigin(helper);
        SchematicBuildPlan plan = createPlan(helper, origin, 1);
        SchematicBuildService service = service(helper, 4);

        SchematicBuildService.Result proposed = service.propose(plan);
        String id = proposalId(proposed.message());
        SchematicBuildService.Result cancelled = service.cancel(operator, id);
        service.tick();

        helper.assertTrue(proposed.success(), "The safe test plan should be proposed.");
        helper.assertTrue(id.equals(proposed.proposalId()),
                "The proposal result must expose the ID without parsing its display message.");
        helper.assertTrue(cancelled.success(), "An operator should cancel a pending proposal.");
        helper.assertTrue(helper.getLevel().getBlockState(origin).isAir(),
                "Canceling a proposal must not modify the destination.");
        helper.assertTrue(service.status(id).orElseThrow().state().equals("CANCELLED"),
                "The canceled proposal must remain visible in status.");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void japaneseTreeSizedProposalWaitsForExplicitVolumeConfirmation(GameTestHelper helper) {
        ServerPlayer operator = operator(helper);
        BlockPos origin = targetOrigin(helper);
        SchematicBuildPlan plan = createJapaneseTreePlan(helper, origin);
        SchematicBuildService service = service(helper, 4);

        SchematicBuildService.Result proposed = service.propose(plan);
        String id = proposalId(proposed.message());
        service.tick();

        helper.assertTrue(proposed.success()
                        && proposed.message().contains("volume=182400")
                        && proposed.message().contains("changes=1")
                        && proposed.message().contains("confirm_volume=182400"),
                "The JapaneseTree-sized proposal must show its volume and exact confirmation count.");
        helper.assertTrue(plan.needsAttentionCount() == 26 && plan.proposalReady(),
                "Unsupported block entities must be reported while supported changes remain proposable.");
        helper.assertTrue(service.status(id).orElseThrow().state().equals("PROPOSED")
                        && helper.getLevel().getBlockState(origin).isAir(),
                "Without matching chat confirmation, a large proposal must remain pending and write nothing.");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void rejectsWrongVolumeConfirmationWithoutWriting(GameTestHelper helper) {
        ServerPlayer operator = operator(helper);
        BlockPos origin = targetOrigin(helper);
        SchematicBuildPlan plan = createJapaneseTreePlan(helper, origin);
        SchematicBuildService service = service(helper, 4);
        SchematicBuildService.Result proposed = service.propose(plan);
        String id = proposalId(proposed.message());

        SchematicBuildService.Result confirmation = service.approve(operator, id, 182399);

        helper.assertTrue(!confirmation.success()
                        && confirmation.message().contains("confirmation_count_mismatch"),
                "A different count must not approve the proposal.");
        helper.assertTrue(service.status(id).orElseThrow().state().equals("PROPOSED")
                        && helper.getLevel().getBlockState(origin).isAir(),
                "A mismatched confirmation must leave the proposal pending without writing.");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void matchingExplicitVolumeConfirmationStartsTheBuild(GameTestHelper helper) {
        ServerPlayer operator = operator(helper);
        BlockPos origin = targetOrigin(helper);
        SchematicBuildPlan plan = createJapaneseTreePlan(helper, origin);
        SchematicBuildService service = service(helper, 4);
        SchematicBuildService.Result proposed = service.propose(plan);
        String id = proposalId(proposed.message());

        SchematicBuildService.Result approved = service.approve(operator, id, 182400);
        service.tick();

        helper.assertTrue(approved.success(), "The displayed volume should explicitly approve the proposal.");
        helper.assertTrue(service.status(id).orElseThrow().state().equals("COMPLETE")
                        && helper.getLevel().getBlockState(origin).is(Blocks.STONE),
                "A matching explicit confirmation should start the server-thread build.");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void undoesBuildLargerThanPreviousVolumeLimit(GameTestHelper helper) {
        ServerPlayer operator = operator(helper);
        BlockPos origin = helper.absolutePos(new BlockPos(0, 8, 0));
        SchematicBuildPlan plan = createLargePlan(helper, origin, 4097);
        SchematicBuildService service = service(helper, 128);
        String id = approve(service, operator, plan, plan.volume());

        for (int tick = 0; tick < 100 && !service.status(id).orElseThrow().state().equals("COMPLETE"); tick++) {
            service.tick();
        }
        SchematicBuildService.Result undo = service.undo(operator, id);
        for (int tick = 0; tick < 100 && !service.status(id).orElseThrow().state().startsWith("UNDONE"); tick++) {
            service.tick();
        }

        SchematicBuildService.Status status = service.status(id).orElseThrow();
        helper.assertTrue(undo.success(), "A large completed build should be eligible for undo.");
        helper.assertTrue(status.state().equals("UNDONE") && status.undoRestored() == 4097,
                "Undo should restore every block in a build above the former 4,096 volume limit.");
        helper.assertTrue(helper.getLevel().getBlockState(origin).isAir()
                        && helper.getLevel().getBlockState(origin.offset(0, 16, 0)).isAir(),
                "Undo should restore blocks from both ends of a multi-layer build.");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void cancelsActiveBuildAtTheNextTickBoundary(GameTestHelper helper) {
        ServerPlayer operator = operator(helper);
        BlockPos origin = targetOrigin(helper);
        SchematicBuildPlan plan = createPlan(helper, origin, 2);
        SchematicBuildService service = service(helper, 1);
        String id = approve(service, operator, plan);

        service.tick();
        SchematicBuildService.Result cancelled = service.cancel(operator, id);
        service.tick();

        helper.assertTrue(cancelled.success(), "An operator should be able to cancel a running build.");
        helper.assertTrue(helper.getLevel().getBlockState(origin).is(Blocks.STONE),
                "The first tick slice should remain recorded after cancellation.");
        helper.assertTrue(helper.getLevel().getBlockState(origin.offset(1, 0, 0)).isAir(),
                "Cancellation must stop later slices.");
        SchematicBuildService.Status status = service.status(id).orElseThrow();
        helper.assertTrue(status.state().equals("PARTIAL") && status.applied() == 1,
                "Active cancellation must report its exact partial result.");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void refusesMissingClaimsIntegrationUnlessExplicitlyAllowed(GameTestHelper helper) {
        ServerPlayer operator = operator(helper);
        BlockPos position = helper.absolutePos(new BlockPos(1, 8, 1));
        SchematicBuildProtection protection = SchematicBuildProtection.createDefault();

        SchematicBuildProtection.Result denied = protection.check(operator, helper.getLevel(), position, false);
        SchematicBuildProtection.Result explicitlyAllowed =
                protection.check(operator, helper.getLevel(), position, true);

        helper.assertTrue(!denied.allowed() && denied.reason().equals("claims_integration_unavailable"),
                "The default policy must deny writes when no claims integration is available.");
        helper.assertTrue(explicitlyAllowed.allowed(),
                "The explicit allow-without-claims setting must be honored.");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void stopsAfterMidExecutionStateChange(GameTestHelper helper) {
        ServerPlayer operator = helper.makeMockServerPlayerInLevel();
        BlockPos origin = targetOrigin(helper);
        SchematicBuildPlan plan = createPlan(helper, origin, 2);
        SchematicBuildService service = service(helper, 1);
        String id = approve(service, operator, plan);

        service.tick();
        helper.getLevel().setBlock(origin.offset(1, 0, 0), Blocks.DIRT.defaultBlockState(), 3);
        service.tick();

        helper.assertTrue(helper.getLevel().getBlockState(origin).is(Blocks.STONE),
                "The first slice should have applied before the injected mid-run conflict.");
        helper.assertTrue(helper.getLevel().getBlockState(origin.offset(1, 0, 0)).is(Blocks.DIRT),
                "The conflicting second position must remain untouched.");
        SchematicBuildService.Status status = service.status(id).orElseThrow();
        helper.assertTrue(status.state().equals("PARTIAL") && status.applied() == 1,
                "A state change must stop later slices and report the exact partial count.");

        SchematicBuildService.Result undo = service.undo(operator, id);
        service.tick();
        helper.assertTrue(undo.success(), "A partially applied build should be undoable.");
        helper.assertTrue(helper.getLevel().getBlockState(origin).isAir(),
                "Undo should restore the block applied before the failure.");
        helper.assertTrue(helper.getLevel().getBlockState(origin.offset(1, 0, 0)).is(Blocks.DIRT),
                "Undo must preserve the conflicting foreign state.");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void undoRestoresOnlyPositionsStillInTheAppliedState(GameTestHelper helper) {
        ServerPlayer operator = helper.makeMockServerPlayerInLevel();
        BlockPos origin = targetOrigin(helper);
        SchematicBuildPlan plan = createPlan(helper, origin, 2);
        SchematicBuildService service = service(helper, 2);
        String id = approve(service, operator, plan);

        service.tick();
        helper.getLevel().setBlock(origin, Blocks.DIRT.defaultBlockState(), 3);
        SchematicBuildService.Result undo = service.undo(operator, id);
        service.tick();

        helper.assertTrue(undo.success(), "Undo should start for a completed build.");
        helper.assertTrue(helper.getLevel().getBlockState(origin).is(Blocks.DIRT),
                "Undo must preserve a position changed by another actor.");
        helper.assertTrue(helper.getLevel().getBlockState(origin.offset(1, 0, 0)).isAir(),
                "Undo must restore an unchanged position to air.");
        SchematicBuildService.Status status = service.status(id).orElseThrow();
        helper.assertTrue(status.state().equals("UNDO_PARTIAL")
                        && status.undoRestored() == 1 && status.undoSkipped() == 1,
                "Undo must restore the unchanged position and preserve the foreign change.");
        helper.succeed();
    }

    private static SchematicBuildService service(GameTestHelper helper, int blocksPerTick) {
        MinecraftServer server = helper.getLevel().getServer();
        Supplier<SchematicBuildService.Settings> settings =
                () -> new SchematicBuildService.Settings(true, blocksPerTick, false);
        SchematicBuildProtection protection = (player, level, position, allowWithoutClaims) ->
                SchematicBuildProtection.Result.allow();
        return new SchematicBuildService(server, settings, protection, new SchematicBuildJournal());
    }

    private static ServerPlayer operator(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        helper.getLevel().getServer().getPlayerList().op(player.getGameProfile());
        return player;
    }

    private static String approve(
            SchematicBuildService service,
            ServerPlayer operator,
            SchematicBuildPlan plan
    ) {
        return approve(service, operator, plan, plan.volume());
    }

    private static String approve(
            SchematicBuildService service,
            ServerPlayer operator,
            SchematicBuildPlan plan,
            int confirmedVolume
    ) {
        SchematicBuildService.Result proposed = service.propose(plan);
        if (!proposed.success()) {
            throw new IllegalStateException("Test proposal failed: " + proposed.message());
        }
        String id = proposalId(proposed.message());
        SchematicBuildService.Result approved = service.approve(operator, id, confirmedVolume);
        if (!approved.success()) {
            throw new IllegalStateException("Test approval failed: " + approved.message());
        }
        return id;
    }

    private static SchematicBuildPlan createPlan(GameTestHelper helper, BlockPos origin, int width) {
        Registry<Block> blocks = helper.getLevel().registryAccess().registryOrThrow(Registries.BLOCK);
        List<SchematicDocument.PaletteEntry> palette = List.of(
                new SchematicDocument.PaletteEntry("minecraft:stone", Map.of())
        );
        int[] paletteIndices = new int[width];
        SchematicDocument document = new SchematicDocument(
                "build-service-test.schem",
                3,
                3955,
                new SchematicDocument.Dimensions(width, 1, 1),
                palette,
                paletteIndices,
                new int[]{width},
                new BitSet(),
                0,
                0,
                0,
                width,
                "build-service-test",
                null,
                Map.of("minecraft:stone", width),
                "a".repeat(64)
        );
        return SchematicBuildPlanner.create(
                document,
                blocks,
                SchematicBuildPlanner.worldView(helper.getLevel()),
                new SchematicTransform.Position(origin.getX(), origin.getY(), origin.getZ()),
                SchematicTransform.Rotation.NONE,
                SchematicTransform.Mirror.NONE,
                false
        );
    }

    private static SchematicBuildPlan createJapaneseTreePlan(GameTestHelper helper, BlockPos origin) {
        int[] paletteIndices = new int[80 * 60 * 38];
        Arrays.fill(paletteIndices, 1);
        Arrays.fill(paletteIndices, 0, 27, 0);
        BitSet blockEntities = new BitSet();
        blockEntities.set(1, 27);
        return createPlan(helper, origin, "JapaneseTreeNP60.schem", 80, 60, 38, paletteIndices, blockEntities,
                List.of(
                        new SchematicDocument.PaletteEntry("minecraft:stone", Map.of()),
                        new SchematicDocument.PaletteEntry("minecraft:air", Map.of())
                ));
    }

    private static SchematicBuildPlan createLargePlan(GameTestHelper helper, BlockPos origin, int blockCount) {
        int volume = 16 * 17 * 16;
        int[] paletteIndices = new int[volume];
        Arrays.fill(paletteIndices, 1);
        Arrays.fill(paletteIndices, 0, blockCount, 0);
        return createPlan(helper, origin, "large-build-service-test.schem",
                16, 17, 16, paletteIndices, new BitSet(),
                List.of(
                        new SchematicDocument.PaletteEntry("minecraft:stone", Map.of()),
                        new SchematicDocument.PaletteEntry("minecraft:air", Map.of())
                ));
    }

    private static SchematicBuildPlan createPlan(
            GameTestHelper helper,
            BlockPos origin,
            String fileName,
            int width,
            int height,
            int length,
            int[] paletteIndices,
            BitSet blockEntities,
            List<SchematicDocument.PaletteEntry> palette
    ) {
        Registry<Block> blocks = helper.getLevel().registryAccess().registryOrThrow(Registries.BLOCK);
        int[] paletteCounts = new int[palette.size()];
        int stoneCount = 0;
        for (int paletteIndex : paletteIndices) {
            paletteCounts[paletteIndex]++;
            if (paletteIndex == 0) {
                stoneCount++;
            }
        }
        SchematicDocument document = new SchematicDocument(
                fileName,
                3,
                3955,
                new SchematicDocument.Dimensions(width, height, length),
                palette,
                paletteIndices,
                paletteCounts,
                blockEntities,
                blockEntities.cardinality(),
                0,
                0,
                stoneCount,
                "large-build-service-test",
                null,
                Map.of("minecraft:stone", stoneCount),
                "b".repeat(64)
        );
        return SchematicBuildPlanner.create(
                document,
                blocks,
                SchematicBuildPlanner.worldView(helper.getLevel()),
                new SchematicTransform.Position(origin.getX(), origin.getY(), origin.getZ()),
                SchematicTransform.Rotation.NONE,
                SchematicTransform.Mirror.NONE,
                false
        );
    }

    private static BlockPos targetOrigin(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(1, 8, 1));
        helper.getLevel().setBlock(origin, Blocks.AIR.defaultBlockState(), 3);
        helper.getLevel().setBlock(origin.offset(1, 0, 0), Blocks.AIR.defaultBlockState(), 3);
        return origin;
    }

    private static String proposalId(String message) {
        int idStart = message.indexOf("id=") + 3;
        int idEnd = message.indexOf(' ', idStart);
        if (idStart < 3 || idEnd < 0) {
            throw new IllegalStateException("Proposal response did not contain an operation ID.");
        }
        return message.substring(idStart, idEnd);
    }
}
