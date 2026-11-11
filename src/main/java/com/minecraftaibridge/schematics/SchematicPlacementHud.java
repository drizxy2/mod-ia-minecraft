package com.minecraftaibridge.schematics;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.minecraftaibridge.MinecraftAIBridge;
import com.minecraftaibridge.SchematicHudConfig;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.MultiBufferSource.BufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

public final class SchematicPlacementHud {
    private static final ResourceLocation LAYER_ID =
            ResourceLocation.fromNamespaceAndPath(MinecraftAIBridge.MOD_ID, "schematic_placement_hud");
    private static final ExecutorService FILE_WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "minecraft-ai-bridge-schematic-preview");
        thread.setDaemon(true);
        return thread;
    });

    private static final String CATEGORY = "key.categories.minecraftaibridge";
    private static final KeyMapping TOGGLE = mapping("key.minecraftaibridge.schematic_hud.toggle", GLFW.GLFW_KEY_B);
    private static final KeyMapping NEXT_FILE = mapping("key.minecraftaibridge.schematic_hud.next", GLFW.GLFW_KEY_N);
    private static final KeyMapping MOVE_X_NEGATIVE = mapping("key.minecraftaibridge.schematic_hud.move_x_negative", GLFW.GLFW_KEY_KP_4);
    private static final KeyMapping MOVE_X_POSITIVE = mapping("key.minecraftaibridge.schematic_hud.move_x_positive", GLFW.GLFW_KEY_KP_6);
    private static final KeyMapping MOVE_Z_NEGATIVE = mapping("key.minecraftaibridge.schematic_hud.move_z_negative", GLFW.GLFW_KEY_KP_8);
    private static final KeyMapping MOVE_Z_POSITIVE = mapping("key.minecraftaibridge.schematic_hud.move_z_positive", GLFW.GLFW_KEY_KP_2);
    private static final KeyMapping MOVE_Y_POSITIVE = mapping("key.minecraftaibridge.schematic_hud.move_y_positive", GLFW.GLFW_KEY_PAGE_UP);
    private static final KeyMapping MOVE_Y_NEGATIVE = mapping("key.minecraftaibridge.schematic_hud.move_y_negative", GLFW.GLFW_KEY_PAGE_DOWN);
    private static final KeyMapping ROTATE = mapping("key.minecraftaibridge.schematic_hud.rotate", GLFW.GLFW_KEY_R);
    private static final KeyMapping MIRROR = mapping("key.minecraftaibridge.schematic_hud.mirror", GLFW.GLFW_KEY_M);
    private static final KeyMapping TOGGLE_REPLACE = mapping("key.minecraftaibridge.schematic_hud.replace", GLFW.GLFW_KEY_T);
    private static final KeyMapping PROPOSE = mapping("key.minecraftaibridge.schematic_hud.propose", GLFW.GLFW_KEY_ENTER);

    private static boolean active;
    private static SchematicPlacementState placement = SchematicPlacementState.initial();
    private static SchematicTransform.Position anchor;
    private static SchematicDocument document;
    private static SchematicBuildPlan plan;
    private static List<String> fileNames = List.of();
    private static int fileIndex;
    private static String loadError = "";
    private static boolean proposalRequested;
    private static int planRefreshTicks;
    private static CompletableFuture<LoadResult> pendingLoad;

    private record LoadResult(List<String> fileNames, int fileIndex, SchematicDocument document, String error) {
    }

    private record HudLine(String text, int color) {
    }

    private SchematicPlacementHud() {
    }

    private static KeyMapping mapping(String name, int key) {
        return new KeyMapping(name, KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, key, CATEGORY);
    }

    public static void registerKeyMappings(RegisterKeyMappingsEvent event) {
        event.register(TOGGLE);
        event.register(NEXT_FILE);
        event.register(MOVE_X_NEGATIVE);
        event.register(MOVE_X_POSITIVE);
        event.register(MOVE_Z_NEGATIVE);
        event.register(MOVE_Z_POSITIVE);
        event.register(MOVE_Y_POSITIVE);
        event.register(MOVE_Y_NEGATIVE);
        event.register(ROTATE);
        event.register(MIRROR);
        event.register(TOGGLE_REPLACE);
        event.register(PROPOSE);
    }

    public static void registerGuiLayer(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.CROSSHAIR, LAYER_ID, SchematicPlacementHud::renderHud);
    }

    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!SchematicHudConfig.ENABLED.get()) {
            active = false;
            return;
        }

        pollFileLoad();
        while (TOGGLE.consumeClick()) {
            boolean wasActive = active;
            active = !active;
            if (!wasActive && active) {
                placement = SchematicPlacementState.initial();
                anchor = null;
                proposalRequested = false;
            }
            if (active && document == null && pendingLoad == null) {
                loadCatalog();
            }
        }
        if (!active || minecraft.player == null || minecraft.level == null || minecraft.screen != null) {
            return;
        }

        boolean transformChanged = applyTransformKeys();
        if (NEXT_FILE.consumeClick()) {
            selectNextFile();
        }
        if (updateAnchor(minecraft)) {
            transformChanged = true;
        }

        if (transformChanged) {
            proposalRequested = false;
            planRefreshTicks = 0;
        } else {
            planRefreshTicks++;
        }
        if (planRefreshTicks >= 10) {
            planRefreshTicks = 0;
            transformChanged = true;
        }
        if (transformChanged) {
            updatePlan(minecraft.level);
        }
        if (PROPOSE.consumeClick()) {
            requestProposal(minecraft);
        }
    }

    private static boolean applyTransformKeys() {
        boolean changed = false;
        while (MOVE_X_NEGATIVE.consumeClick()) {
            placement = placement.move(-1, 0, 0);
            changed = true;
        }
        while (MOVE_X_POSITIVE.consumeClick()) {
            placement = placement.move(1, 0, 0);
            changed = true;
        }
        while (MOVE_Y_NEGATIVE.consumeClick()) {
            placement = placement.move(0, -1, 0);
            changed = true;
        }
        while (MOVE_Y_POSITIVE.consumeClick()) {
            placement = placement.move(0, 1, 0);
            changed = true;
        }
        while (MOVE_Z_NEGATIVE.consumeClick()) {
            placement = placement.move(0, 0, -1);
            changed = true;
        }
        while (MOVE_Z_POSITIVE.consumeClick()) {
            placement = placement.move(0, 0, 1);
            changed = true;
        }
        while (ROTATE.consumeClick()) {
            placement = placement.rotateClockwise();
            changed = true;
        }
        while (MIRROR.consumeClick()) {
            placement = placement.cycleMirror();
            changed = true;
        }
        while (TOGGLE_REPLACE.consumeClick()) {
            placement = placement.toggleReplace();
            changed = true;
        }
        return changed;
    }

    private static boolean updateAnchor(Minecraft minecraft) {
        if (minecraft.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            BlockPos adjacent = hit.getBlockPos().relative(hit.getDirection()).immutable();
            SchematicTransform.Position next =
                    new SchematicTransform.Position(adjacent.getX(), adjacent.getY(), adjacent.getZ());
            if (!next.equals(anchor)) {
                anchor = next;
                return true;
            }
        }
        return false;
    }

    private static void loadCatalog() {
        Path directory = FMLPaths.GAMEDIR.get().resolve("schematics");
        pendingLoad = CompletableFuture.supplyAsync(() -> {
            try (Stream<Path> files = Files.list(directory)) {
                List<String> names = files
                        .filter(path -> !Files.isSymbolicLink(path))
                        .filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                        .map(path -> path.getFileName().toString())
                        .filter(name -> name.toLowerCase(Locale.ROOT).endsWith(".schem"))
                        .sorted((left, right) -> left.compareToIgnoreCase(right))
                        .toList();
                if (names.isEmpty()) {
                    return new LoadResult(List.of(), 0, null, "no_schem_files");
                }
                return readFile(directory, names, 0);
            } catch (IOException exception) {
                return new LoadResult(List.of(), 0, null, "schematics_directory_unavailable");
            }
        }, FILE_WORKER);
        loadError = "loading";
    }

    private static void selectNextFile() {
        if (pendingLoad != null || fileNames.isEmpty()) {
            return;
        }
        int nextIndex = (fileIndex + 1) % fileNames.size();
        pendingLoad = CompletableFuture.supplyAsync(
                () -> readFile(FMLPaths.GAMEDIR.get().resolve("schematics"), fileNames, nextIndex),
                FILE_WORKER
        );
        loadError = "loading";
        document = null;
        plan = null;
    }

    private static LoadResult readFile(Path directory, List<String> names, int index) {
        try {
            SchematicDocument loaded = new SchematicCatalog(directory).readDocument(names.get(index));
            return new LoadResult(names, index, loaded, "");
        } catch (SchematicException exception) {
            return new LoadResult(names, index, null, exception.code().name().toLowerCase(Locale.ROOT));
        }
    }

    private static void pollFileLoad() {
        if (pendingLoad == null || !pendingLoad.isDone()) {
            return;
        }
        try {
            LoadResult result = pendingLoad.join();
            fileNames = result.fileNames();
            fileIndex = result.fileIndex();
            document = result.document();
            loadError = result.error();
            plan = null;
            proposalRequested = false;
        } catch (CompletionException exception) {
            MinecraftAIBridge.LOGGER.error(
                    "Schematic preview loading failed ({})",
                    exception.getCause() == null ? exception.getClass().getSimpleName()
                            : exception.getCause().getClass().getSimpleName()
            );
            loadError = "schematic_load_failed";
        } finally {
            pendingLoad = null;
        }
    }

    private static void updatePlan(ClientLevel level) {
        if (document == null || anchor == null) {
            plan = null;
            return;
        }
        try {
            SchematicTransform.Position origin = placement.originAt(anchor);
            plan = SchematicBuildPlanner.create(
                    document,
                    level.registryAccess().registryOrThrow(Registries.BLOCK),
                    worldView(level),
                    origin,
                    placement.rotation(),
                    placement.mirror(),
                    placement.replace()
            );
            loadError = "";
        } catch (ArithmeticException | IllegalArgumentException exception) {
            plan = null;
            loadError = "invalid_placement";
        }
    }

    private static SchematicBuildPlanner.WorldView worldView(ClientLevel level) {
        return new SchematicBuildPlanner.WorldView() {
            @Override
            public String dimension() {
                return level.dimension().location().toString();
            }

            @Override
            public int minBuildHeight() {
                return level.getMinBuildHeight();
            }

            @Override
            public int maxBuildHeight() {
                return level.getMaxBuildHeight();
            }

            @Override
            public boolean insideWorldBorder(BlockPos position) {
                return level.getWorldBorder().isWithinBounds(position);
            }

            @Override
            public boolean isChunkLoaded(BlockPos position) {
                return level.hasChunkAt(position);
            }

            @Override
            public BlockState getBlockState(BlockPos position) {
                return level.getBlockState(position);
            }
        };
    }

    private static void requestProposal(Minecraft minecraft) {
        if (minecraft.player == null || document == null || plan == null
                || !plan.preflightPassed() || plan.changes().isEmpty() || proposalRequested) {
            return;
        }
        String file = "\"" + document.fileName() + "\"";
        String command = "minecraftaibridge build propose " + file + " "
                + plan.origin().x() + " " + plan.origin().y() + " " + plan.origin().z() + " "
                + rotationName(placement.rotation()) + " "
                + mirrorName(placement.mirror())
                + (placement.replace() ? " --replace" : "");
        minecraft.getConnection().sendCommand(command);
        proposalRequested = true;
    }

    private static String rotationName(SchematicTransform.Rotation rotation) {
        return switch (rotation) {
            case NONE -> "none";
            case CLOCKWISE_90 -> "cw90";
            case CLOCKWISE_180 -> "cw180";
            case COUNTERCLOCKWISE_90 -> "ccw90";
        };
    }

    private static String mirrorName(SchematicTransform.Mirror mirror) {
        return mirror.name().toLowerCase(Locale.ROOT);
    }

    private static void renderHud(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!active || !SchematicHudConfig.ENABLED.get() || minecraft.screen != null) {
            return;
        }

        int panelWidth = Math.max(1, Math.min(280, minecraft.getWindow().getGuiScaledWidth() - 16));
        int hashCharacters = Math.max(8, (panelWidth - 70) / 6);
        List<HudLine> lines = hudLines(hashCharacters);
        int lineHeight = 10;
        int panelHeight = lines.size() * lineHeight + 10;
        int alpha = (int) Math.round(SchematicHudConfig.OPACITY.get() * 255.0);
        int x = 8;
        int y = 8;

        graphics.fill(x, y, x + panelWidth, y + panelHeight, color(alpha, 0x141820));
        int border = color(Math.min(255, alpha + 50), 0xA8AEB7);
        graphics.fill(x, y, x + panelWidth, y + 1, border);
        graphics.fill(x, y + panelHeight - 1, x + panelWidth, y + panelHeight, border);
        graphics.fill(x, y, x + 1, y + panelHeight, border);
        graphics.fill(x + panelWidth - 1, y, x + panelWidth, y + panelHeight, border);

        int textY = y + 5;
        for (HudLine line : lines) {
            String visible = trimToWidth(line.text(), panelWidth - 12, minecraft);
            graphics.drawString(minecraft.font, visible, x + 6, textY, line.color(), false);
            textY += lineHeight;
        }
    }

    private static List<HudLine> hudLines(int hashChars) {
        List<HudLine> lines = new ArrayList<>();
        lines.add(new HudLine(Component.translatable("hud.minecraftaibridge.schematic.title").getString(), 0xFFFFFFFF));
        if (document == null) {
            String status = loadError.isBlank() ? "aim_at_block" : loadError;
            lines.add(new HudLine(Component.translatable("hud.minecraftaibridge.schematic." + status).getString(),
                    status.equals("loading") ? 0xFFFFCC55 : 0xFFFF7777));
            if (!fileNames.isEmpty()) {
                lines.add(new HudLine(fileNames.get(fileIndex), 0xFFDDDDDD));
            }
            addControlLines(lines);
            return lines;
        }

        lines.add(new HudLine(document.fileName(), 0xFFDDDDDD));
        if (anchor == null || plan == null) {
            lines.add(new HudLine(Component.translatable("hud.minecraftaibridge.schematic.aim_at_block").getString(),
                    0xFFFFCC55));
        } else {
            lines.add(new HudLine(Component.translatable(
                    "hud.minecraftaibridge.schematic.origin",
                    plan.origin().x(), plan.origin().y(), plan.origin().z()
            ).getString(), 0xFFFFFFFF));
            lines.add(new HudLine(Component.translatable(
                    "hud.minecraftaibridge.schematic.transform",
                    rotationName(placement.rotation()), mirrorName(placement.mirror()),
                    placement.replace() ? "replace" : "air_only"
            ).getString(), 0xFFDDDDDD));
            if (proposalRequested) {
                lines.add(new HudLine(Component.translatable(
                        "hud.minecraftaibridge.schematic.proposal_sent"
                ).getString(), 0xFFFFCC55));
            } else if (plan.preflightPassed() && !plan.changes().isEmpty()) {
                lines.add(new HudLine(Component.translatable(
                        "hud.minecraftaibridge.schematic.ready"
                ).getString(), 0xFF80E080));
            } else if (plan.changes().isEmpty() && plan.preflightPassed()) {
                lines.add(new HudLine(Component.translatable(
                        "hud.minecraftaibridge.schematic.no_changes"
                ).getString(), 0xFFFFCC55));
            } else {
                lines.add(new HudLine(Component.translatable(
                        "hud.minecraftaibridge.schematic.blocked"
                ).getString(), 0xFFFF7777));
            }
            lines.add(new HudLine(Component.translatable(
                    "hud.minecraftaibridge.schematic.counts",
                    plan.changes().size(), plan.conflictCount(), plan.needsAttentionCount()
            ).getString(), plan.conflictCount() + plan.needsAttentionCount() > 0
                    ? 0xFFFF7777 : 0xFFDDDDDD));
            if (plan.hash() != null) {
                String prefix = Component.translatable("hud.minecraftaibridge.schematic.hash").getString();
                for (String part : split(plan.hash(), hashChars)) {
                    lines.add(new HudLine(prefix + part, 0xFFB8C0CC));
                    prefix = "  ";
                }
            }
        }
        addControlLines(lines);
        return lines;
    }

    private static void addControlLines(List<HudLine> lines) {
        lines.add(new HudLine(Component.translatable("hud.minecraftaibridge.schematic.controls_1").getString(),
                0xFFB8C0CC));
        lines.add(new HudLine(Component.translatable("hud.minecraftaibridge.schematic.controls_2").getString(),
                0xFFB8C0CC));
        lines.add(new HudLine(Component.translatable("hud.minecraftaibridge.schematic.controls_3").getString(),
                0xFFB8C0CC));
    }

    private static List<String> split(String value, int width) {
        List<String> parts = new ArrayList<>();
        for (int start = 0; start < value.length(); start += width) {
            parts.add(value.substring(start, Math.min(value.length(), start + width)));
        }
        return parts;
    }

    private static String trimToWidth(String value, int maxWidth, Minecraft minecraft) {
        if (minecraft.font.width(value) <= maxWidth) {
            return value;
        }
        String ellipsis = "...";
        int end = value.length();
        while (end > 0 && minecraft.font.width(value.substring(0, end) + ellipsis) > maxWidth) {
            end--;
        }
        return value.substring(0, end) + ellipsis;
    }

    private static int color(int alpha, int rgb) {
        return (alpha << 24) | (rgb & 0x00FFFFFF);
    }

    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS
                || !active || !SchematicHudConfig.ENABLED.get()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.screen != null || plan == null) {
            return;
        }

        float opacity = SchematicHudConfig.OPACITY.get().floatValue();
        BufferSource buffers = minecraft.renderBuffers().bufferSource();
        PoseStack pose = event.getPoseStack();
        Vec3 camera = event.getCamera().getPosition();
        VertexConsumer lines = buffers.getBuffer(RenderType.lines());
        for (SchematicBuildPlan.PreviewBlock block : plan.previewBlocks()) {
            if (block.desiredState().getRenderShape() != RenderShape.MODEL
                    || !event.getFrustum().isVisible(new AABB(block.position()))) {
                continue;
            }
            boolean conflict = block.kind() == SchematicBuildPlan.PreviewKind.REPLACE
                    || block.kind() == SchematicBuildPlan.PreviewKind.CONFLICT
                    || block.kind() == SchematicBuildPlan.PreviewKind.NEEDS_ATTENTION;
            pose.pushPose();
            try {
                pose.translate(
                        block.position().getX() - camera.x,
                        block.position().getY() - camera.y,
                        block.position().getZ() - camera.z
                );
                MultiBufferSource translucentBuffers = renderType ->
                        new AlphaVertexConsumer(buffers.getBuffer(renderType), opacity, conflict);
                minecraft.getBlockRenderer().renderSingleBlock(
                        block.desiredState(),
                        pose,
                        translucentBuffers,
                        LightTexture.FULL_BRIGHT,
                        OverlayTexture.NO_OVERLAY,
                        ModelData.EMPTY,
                        RenderType.translucent()
                );
                float red = conflict ? 1.0F : 0.25F;
                float green = conflict ? 0.2F : 1.0F;
                float blue = conflict ? 0.2F : 0.65F;
                LevelRenderer.renderLineBox(
                        pose, lines, 0, 0, 0, 1, 1, 1, red, green, blue, opacity
                );
            } finally {
                pose.popPose();
            }
        }
        buffers.endBatch(RenderType.translucent());
        buffers.endBatch(RenderType.lines());
    }

    private static final class AlphaVertexConsumer implements VertexConsumer {
        private final VertexConsumer delegate;
        private final float opacity;
        private final boolean conflict;

        private AlphaVertexConsumer(VertexConsumer delegate, float opacity, boolean conflict) {
            this.delegate = delegate;
            this.opacity = opacity;
            this.conflict = conflict;
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            delegate.addVertex(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            if (conflict) {
                green = green / 4;
                blue = blue / 4;
            }
            delegate.setColor(red, green, blue, Math.round(alpha * opacity));
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            delegate.setUv(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            delegate.setUv1(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            delegate.setUv2(u, v);
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            delegate.setNormal(x, y, z);
            return this;
        }
    }
}
