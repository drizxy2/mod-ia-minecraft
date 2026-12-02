package com.minecraftaibridge.schematics;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.minecraftaibridge.MinecraftAIBridge;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

public final class SchematicCommands {
    private static final int MAX_DIAGNOSTIC_ENTRIES = 100;
    private static final ThreadPoolExecutor FILE_WORKER = new ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(4),
            runnable -> {
                Thread thread = new Thread(runnable, "minecraft-ai-bridge-schematic-io");
                thread.setDaemon(true);
                return thread;
            }
    );

    private SchematicCommands() {
    }

    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal(MinecraftAIBridge.MOD_ID)
                        .requires(source -> source.hasPermission(2))
                        .then(Commands.literal("schem")
                                .then(Commands.literal("list")
                                        .executes(context -> runCatalog(context, SchematicCatalog::list, SchematicCommands::sendManifests)))
                                .then(Commands.literal("search")
                                        .then(Commands.argument("term", StringArgumentType.greedyString())
                                                .executes(context -> {
                                                    String term = StringArgumentType.getString(context, "term");
                                                    return runCatalog(
                                                            context,
                                                            catalog -> catalog.search(term),
                                                            SchematicCommands::sendManifests
                                                    );
                                                })))
                                .then(Commands.literal("info")
                                        .then(Commands.argument("file", StringArgumentType.string())
                                                .executes(context -> {
                                                    String file = StringArgumentType.getString(context, "file");
                                                    return runCatalog(
                                                            context,
                                                            catalog -> List.of(catalog.info(file)),
                                                            SchematicCommands::sendManifests
                                                    );
                                                })))
                                .then(Commands.literal("materials")
                                        .then(Commands.argument("file", StringArgumentType.string())
                                                .executes(context -> {
                                                    String file = StringArgumentType.getString(context, "file");
                                                    return runDocument(context, file, SchematicCommands::sendMaterials);
                                                }))
                                        .then(Commands.literal("page")
                                                .then(Commands.argument("page", IntegerArgumentType.integer(0, 9999))
                                                        .then(Commands.argument("file", StringArgumentType.string())
                                                                .executes(context -> {
                                                                    String file = StringArgumentType.getString(context, "file");
                                                                    int page = IntegerArgumentType.getInteger(context, "page");
                                                                    return runDocument(
                                                                            context,
                                                                            file,
                                                                            (source, document) -> sendMaterials(source, document, page)
                                                                    );
                                                                })))))
                        )
                        .then(Commands.literal("build")
                                .then(Commands.literal("plan").then(buildArguments(false)))
                                .then(Commands.literal("propose").then(buildArguments(true)))
                                .then(Commands.literal("approve")
                                        .then(Commands.argument("id", StringArgumentType.word())
                                                .then(Commands.argument(
                                                        "volume", IntegerArgumentType.integer(1)
                                                ).executes(SchematicCommands::approveBuild))))
                                .then(Commands.literal("cancel")
                                        .then(Commands.argument("id", StringArgumentType.word())
                                                .executes(SchematicCommands::cancelBuild)))
                                .then(Commands.literal("status")
                                        .then(Commands.argument("id", StringArgumentType.word())
                                                .executes(SchematicCommands::buildStatus)))
                                .then(Commands.literal("undo")
                                        .then(Commands.argument("id", StringArgumentType.word())
                                                .executes(SchematicCommands::undoBuild)))
                        )
        );
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> buildArguments(boolean proposal) {
        return Commands.argument("file", StringArgumentType.string())
                .then(Commands.argument("x", IntegerArgumentType.integer())
                        .then(Commands.argument("y", IntegerArgumentType.integer())
                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                .then(Commands.argument("rotation", StringArgumentType.word())
                                        .then(Commands.argument("mirror", StringArgumentType.word())
                                                .executes(context -> runBuildPlan(context, false, proposal))
                                                .then(Commands.literal("--replace")
                                                        .executes(context ->
                                                                runBuildPlan(context, true, proposal))
                                                )
                                        )
                                )
                        )
                        )
                );
    }

    private static int runCatalog(
            CommandContext<CommandSourceStack> context,
            CatalogQuery operation,
            ConsumerWithSource<List<SchematicManifest>> response
    ) {
        CommandSourceStack source = context.getSource();
        SchematicCatalog catalog = new SchematicCatalog(FMLPaths.GAMEDIR.get().resolve("schematics"));
        return submit(source, () -> operation.run(catalog), result -> response.accept(source, result));
    }

    private static int runDocument(
            CommandContext<CommandSourceStack> context,
            String fileName,
            ConsumerWithSource<SchematicDocument> response
    ) {
        CommandSourceStack source = context.getSource();
        SchematicCatalog catalog = new SchematicCatalog(FMLPaths.GAMEDIR.get().resolve("schematics"));
        return submit(source, () -> catalog.readDocument(fileName), result -> response.accept(source, result));
    }

    private static int runBuildPlan(CommandContext<CommandSourceStack> context, boolean replace, boolean proposal) {
        CommandSourceStack source = context.getSource();
        String fileName = StringArgumentType.getString(context, "file");
        int x = IntegerArgumentType.getInteger(context, "x");
        int y = IntegerArgumentType.getInteger(context, "y");
        int z = IntegerArgumentType.getInteger(context, "z");
        SchematicTransform.Rotation rotation;
        SchematicTransform.Mirror mirror;
        try {
            rotation = parseRotation(StringArgumentType.getString(context, "rotation"));
            mirror = parseMirror(StringArgumentType.getString(context, "mirror"));
        } catch (IllegalArgumentException exception) {
            source.sendFailure(Component.literal("Build plan refused: " + exception.getMessage()));
            return 0;
        }

        SchematicTransform.Position origin = new SchematicTransform.Position(x, y, z);
        return runDocument(context, fileName, (commandSource, document) -> {
            SchematicBuildPlan plan;
            try {
                plan = SchematicBuildPlanner.create(
                        document,
                        commandSource.getServer().registryAccess().registryOrThrow(Registries.BLOCK),
                        SchematicBuildPlanner.worldView(commandSource.getLevel()),
                        origin,
                        rotation,
                        mirror,
                        replace
                );
            } catch (IllegalArgumentException exception) {
                commandSource.sendFailure(Component.literal("Build plan refused: " + exception.getMessage()));
                return;
            }
            sendBuildPlan(commandSource, plan);
            if (proposal) {
                if (!plan.proposalReady()) {
                    commandSource.sendFailure(Component.literal(
                            "Build proposal refused: plan has conflicts or no supported changes."
                    ));
                    return;
                }
                SchematicBuildService.Result result =
                        SchematicBuildService.forServer(commandSource.getServer()).propose(plan);
                sendBuildServiceResult(commandSource, result);
            }
        });
    }

    private static int approveBuild(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("Build approval must be issued by an operator in-game."));
            return 0;
        }
        String id = StringArgumentType.getString(context, "id");
        int volume = IntegerArgumentType.getInteger(context, "volume");
        return sendBuildServiceResult(
                source,
                SchematicBuildService.forServer(source.getServer()).approve(player, id, volume)
        );
    }

    private static int cancelBuild(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("Build cancellation must be issued by an operator in-game."));
            return 0;
        }
        String id = StringArgumentType.getString(context, "id");
        return sendBuildServiceResult(
                source,
                SchematicBuildService.forServer(source.getServer()).cancel(player, id)
        );
    }

    private static int buildStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        String id = StringArgumentType.getString(context, "id");
        Optional<SchematicBuildService.Status> status =
                SchematicBuildService.forServer(source.getServer()).status(id);
        if (status.isEmpty()) {
            source.sendFailure(Component.literal("Build status not found."));
            return 0;
        }
        SchematicBuildService.Status value = status.get();
        source.sendSuccess(() -> Component.literal(
                "Build id=" + value.id()
                        + " state=" + value.state()
                        + " hash=sha256:" + value.hash()
                        + " applied=" + value.applied() + "/" + value.total()
                        + " undo_restored=" + value.undoRestored()
                        + " undo_skipped=" + value.undoSkipped()
                        + (value.expiresAtTick() > 0 ? " expires_at_tick=" + value.expiresAtTick() : "")
                        + (value.detail().isEmpty() ? "" : " detail=" + value.detail())
        ), false);
        return 1;
    }

    private static int undoBuild(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("Build undo must be issued by an operator in-game."));
            return 0;
        }
        String id = StringArgumentType.getString(context, "id");
        return sendBuildServiceResult(
                source,
                SchematicBuildService.forServer(source.getServer()).undo(player, id)
        );
    }

    private static int sendBuildServiceResult(CommandSourceStack source, SchematicBuildService.Result result) {
        if (result.success()) {
            source.sendSuccess(() -> Component.literal(result.message()), false);
            return 1;
        }
        source.sendFailure(Component.literal("Schematic build refused: " + result.message()));
        return 0;
    }

    private static SchematicTransform.Rotation parseRotation(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "none" -> SchematicTransform.Rotation.NONE;
            case "cw90" -> SchematicTransform.Rotation.CLOCKWISE_90;
            case "cw180" -> SchematicTransform.Rotation.CLOCKWISE_180;
            case "ccw90" -> SchematicTransform.Rotation.COUNTERCLOCKWISE_90;
            default -> throw new IllegalArgumentException("rotation must be none, cw90, cw180, or ccw90.");
        };
    }

    private static SchematicTransform.Mirror parseMirror(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "none" -> SchematicTransform.Mirror.NONE;
            case "x" -> SchematicTransform.Mirror.X;
            case "z" -> SchematicTransform.Mirror.Z;
            default -> throw new IllegalArgumentException("mirror must be none, x, or z.");
        };
    }

    private static <T> int submit(
            CommandSourceStack source,
            SchematicOperation<T> operation,
            Consumer<T> response
    ) {
        MinecraftServer server = source.getServer();
        source.sendSuccess(() -> Component.literal("Schematic request accepted; results will follow."), false);
        try {
            FILE_WORKER.execute(() -> {
                try {
                    T result = operation.run();
                    server.execute(() -> {
                        if (!server.isStopped()) {
                            response.accept(result);
                        }
                    });
                } catch (SchematicException exception) {
                    server.execute(() -> {
                        if (!server.isStopped()) {
                            source.sendFailure(Component.literal(
                                    "Schematic request refused: " + exception.getMessage()
                            ));
                        }
                    });
                } catch (RuntimeException exception) {
                    MinecraftAIBridge.LOGGER.error(
                            "Schematic command failed ({})",
                            exception.getClass().getSimpleName()
                    );
                    server.execute(() -> {
                        if (!server.isStopped()) {
                            source.sendFailure(Component.literal("Schematic operation failed: internal_error."));
                        }
                    });
                }
            });
        } catch (RejectedExecutionException exception) {
            source.sendFailure(Component.literal("Schematic worker is busy; retry after a queued request finishes."));
            return 0;
        }
        return 1;
    }

    private static void sendManifests(CommandSourceStack source, List<SchematicManifest> manifests) {
        if (manifests.isEmpty()) {
            source.sendSuccess(() -> Component.literal("No matching schematic files found."), false);
            return;
        }
        for (SchematicManifest manifest : manifests) {
            source.sendSuccess(() -> Component.literal(manifestLine(manifest)), false);
        }
        source.sendSuccess(() -> Component.literal("Schematic files: " + manifests.size()), false);
    }

    private static String manifestLine(SchematicManifest manifest) {
        String dimensions = manifest.dimensions() == null
                ? "dimensions=unavailable"
                : "dimensions=" + manifest.dimensions().x() + "x"
                        + manifest.dimensions().y() + "x" + manifest.dimensions().z();
        String blocks = manifest.blockCount() == null
                ? "blocks=unavailable"
                : "blocks=" + manifest.blockCount() + " non_air=" + manifest.nonAirBlockCount()
                        + " types=" + manifest.uniqueBlockTypes();
        return manifest.fileName()
                + " format=" + manifest.format()
                + " size_bytes=" + manifest.sizeBytes()
                + " sha256=" + (manifest.sha256() == null ? "unavailable" : manifest.sha256())
                + " " + dimensions
                + " " + blocks
                + " status=" + manifest.status();
    }

    private static void sendBuildPlan(CommandSourceStack source, SchematicBuildPlan plan) {
        source.sendSuccess(() -> Component.literal("Schematic build plan preview; no blocks were changed."), false);
        source.sendSuccess(() -> Component.literal(
                "Plan hash=sha256:" + plan.hash()
                        + " file=" + plan.sourceFile()
                        + " dimension=" + plan.dimension()
                        + " origin=" + plan.origin().x() + "," + plan.origin().y() + "," + plan.origin().z()
        ), false);
        source.sendSuccess(() -> Component.literal(
                "Transform rotation=" + plan.rotation().name().toLowerCase(Locale.ROOT)
                        + " mirror=" + plan.mirror().name().toLowerCase(Locale.ROOT)
                        + " policy=" + (plan.replace() ? "replace_non_air" : "air_only")
                        + " size=" + plan.size().x() + "x" + plan.size().y() + "x" + plan.size().z()
                        + " volume=" + plan.volume()
        ), false);
        source.sendSuccess(() -> Component.literal(
                "Preflight=" + (plan.preflightPassed()
                        ? "ready"
                        : plan.proposalReady() ? "ready_with_attention" : "blocked")
                        + " changes=" + plan.changes().size()
                        + " unchanged=" + plan.unchangedCount()
                        + " conflicts=" + plan.conflictCount()
                        + " needs_attention=" + plan.needsAttentionCount()
        ), false);
        source.sendSuccess(() -> Component.literal("New blocks: " + blockCounts(plan.newBlocks())), false);
        source.sendSuccess(() -> Component.literal(
                "Blocks to destroy: " + blockCounts(plan.replacedBlocks())
        ), false);
        if (!plan.conflictingBlocks().isEmpty()) {
            source.sendFailure(Component.literal(
                    "Conflicting non-air blocks: " + blockCounts(plan.conflictingBlocks())
            ));
        }
        plan.conflicts().forEach(message -> source.sendFailure(Component.literal(message)));
        if (plan.conflictDetailsOmitted() > 0) {
            source.sendFailure(Component.literal(
                    "Conflict list truncated: displayed " + plan.conflicts().size()
                            + "; " + plan.conflictDetailsOmitted() + " omitted."
            ));
        }
        plan.needsAttention().forEach(message -> source.sendFailure(Component.literal(message)));
        if (plan.needsAttentionOmitted() > 0) {
            source.sendFailure(Component.literal(
                    "Needs attention list truncated: displayed " + plan.needsAttention().size()
                            + "; " + plan.needsAttentionOmitted() + " omitted."
            ));
        }
        plan.replacementDetails().forEach(message -> source.sendFailure(Component.literal(message)));
        if (plan.replacementDetailsOmitted() > 0) {
            source.sendFailure(Component.literal(
                    "Destruction position list truncated: displayed " + plan.replacementDetails().size()
                            + "; " + plan.replacementDetailsOmitted() + " omitted. Type totals are complete."
            ));
        }
        if (plan.needsAttentionCount() == 0) {
            source.sendSuccess(() -> Component.literal("Needs attention: none."), false);
        }
        if (plan.preflightPassed() && plan.changes().isEmpty()) {
            source.sendSuccess(() -> Component.literal("No changes are required at the destination."), false);
        }
    }

    private static String blockCounts(Map<String, Integer> counts) {
        if (counts.isEmpty()) {
            return "none";
        }
        return counts.entrySet().stream()
                .map(entry -> entry.getKey() + " x" + entry.getValue())
                .collect(java.util.stream.Collectors.joining(", "));
    }

    private static void sendMaterials(CommandSourceStack source, SchematicDocument document) {
        sendMaterials(source, document, 0);
    }

    private static void sendMaterials(CommandSourceStack source, SchematicDocument document, int page) {
        Registry<Block> blockRegistry = source.getServer().registryAccess().registryOrThrow(Registries.BLOCK);
        Registry<Item> itemRegistry = source.getServer().registryAccess().registryOrThrow(Registries.ITEM);
        SchematicMaterials.Preparation preparation =
                SchematicMaterials.prepare(document, blockRegistry, itemRegistry);
        List<SchematicMaterials.UnknownBlock> unknown = preparation.unknownBlocks();
        if (!unknown.isEmpty()) {
            int pageCount = (unknown.size() + MAX_DIAGNOSTIC_ENTRIES - 1) / MAX_DIAGNOSTIC_ENTRIES;
            if (page >= pageCount) {
                source.sendFailure(Component.literal(
                        "Unknown block page out of range; valid pages are 0 to " + (pageCount - 1) + "."
                ));
                return;
            }
            source.sendFailure(Component.literal(
                    "Needs attention: materials refused because the server registry is missing " + unknown.size()
                            + " block type(s). No materials were calculated. Unknown block page "
                            + (page + 1) + " of " + pageCount + ":"
            ));
            int start = page * MAX_DIAGNOSTIC_ENTRIES;
            int end = Math.min(start + MAX_DIAGNOSTIC_ENTRIES, unknown.size());
            for (int i = start; i < end; i++) {
                SchematicMaterials.UnknownBlock entry = unknown.get(i);
                source.sendFailure(Component.literal(
                        "Needs attention: unknown block " + entry.blockId() + " x" + entry.count() + "."
                ));
            }
            if (end < unknown.size()) {
                source.sendFailure(Component.literal("Next page: /" + MinecraftAIBridge.MOD_ID
                        + " schem materials page " + (page + 1) + " " + document.fileName()));
            }
            return;
        }

        ServerPlayer player = source.getPlayer();
        Map<String, Integer> inventory = Map.copyOf(inventoryCounts(player, itemRegistry));
        boolean inventoryAvailable = player != null;
        MinecraftServer server = source.getServer();
        try {
            FILE_WORKER.execute(() -> {
                try {
                    SchematicMaterials.Report report = SchematicMaterials.analyze(
                            document, preparation, inventory, inventoryAvailable);
                    server.execute(() -> {
                        if (!server.isStopped()) {
                            sendMaterialsReport(source, document, report);
                        }
                    });
                } catch (RuntimeException exception) {
                    MinecraftAIBridge.LOGGER.error(
                            "Schematic materials analysis failed ({})",
                            exception.getClass().getSimpleName()
                    );
                    server.execute(() -> {
                        if (!server.isStopped()) {
                            source.sendFailure(Component.literal("Schematic materials analysis failed: internal_error."));
                        }
                    });
                }
            });
        } catch (RejectedExecutionException exception) {
            source.sendFailure(Component.literal("Schematic worker is busy; retry after a queued request finishes."));
        }
    }

    private static void sendMaterialsReport(
            CommandSourceStack source,
            SchematicDocument document,
            SchematicMaterials.Report report
    ) {
        source.sendSuccess(() -> Component.literal(
                "Materials for " + document.fileName()
                        + " (inventory subtraction " + (report.inventoryAvailable() ? "informational" : "unavailable: console source")
                        + "):"
        ), false);
        if (report.materials().isEmpty()) {
            source.sendSuccess(() -> Component.literal("No placeable item requirements were found."), false);
        }
        for (SchematicMaterials.MaterialLine material : report.materials()) {
            int missing = report.inventoryAvailable()
                    ? Math.max(0, material.required() - material.inventoryCount())
                    : -1;
            source.sendSuccess(() -> Component.literal(
                    "Item " + material.itemId() + " required=" + material.required()
                            + " in_inventory=" + (report.inventoryAvailable() ? material.inventoryCount() : "unavailable")
                            + " missing=" + (report.inventoryAvailable() ? missing : "unavailable")
                            + " blocks=" + material.blocks()
            ), false);
        }
        if (report.materialsOmitted() > 0) {
            source.sendSuccess(() -> Component.literal(
                    "Material list truncated: " + report.materialsOmitted() + " additional item type(s) omitted."
            ), false);
        }
        report.attention().forEach(message -> source.sendSuccess(() -> Component.literal(message), false));
        if (report.attentionCount() == 0
                && document.unlocatedBlockEntityCount() == 0
                && document.entityCount() == 0) {
            source.sendSuccess(() -> Component.literal("Needs attention: none."), false);
        } else {
            source.sendSuccess(() -> Component.literal(
                    "Attention entries=" + report.attentionCount() + " block_entities_without_position="
                            + document.unlocatedBlockEntityCount() + " entities=" + document.entityCount()
            ), false);
            if (report.attentionOmitted() > 0) {
                source.sendSuccess(() -> Component.literal(
                        "Attention list truncated: displayed " + report.attention().size() + " of "
                                + report.attentionCount() + " block entries; " + report.attentionOmitted() + " omitted."
                ), false);
            }
        }
        if (document.unlocatedBlockEntityCount() > 0) {
            source.sendSuccess(() -> Component.literal(
                    "Needs attention: " + document.unlocatedBlockEntityCount()
                            + " block entity record(s) had no usable position."
            ), false);
        }
        if (document.entityCount() > 0) {
            source.sendSuccess(() -> Component.literal(
                    "Needs attention: " + document.entityCount()
                            + " entity record(s) are not represented in block materials."
            ), false);
        }
    }

    private static Map<String, Integer> inventoryCounts(ServerPlayer player, Registry<Item> itemRegistry) {
        Map<String, Integer> result = new HashMap<>();
        if (player == null) {
            return result;
        }
        for (int slot = 0; slot <= 40; slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (!stack.isEmpty()) {
                String itemId = itemRegistry.getKey(stack.getItem()).toString();
                result.merge(itemId, stack.getCount(), Integer::sum);
            }
        }
        return result;
    }

    @FunctionalInterface
    private interface SchematicOperation<T> {
        T run() throws SchematicException;
    }

    @FunctionalInterface
    private interface CatalogQuery {
        List<SchematicManifest> run(SchematicCatalog catalog) throws SchematicException;
    }

    @FunctionalInterface
    private interface ConsumerWithSource<T> {
        void accept(CommandSourceStack source, T value);
    }

}
