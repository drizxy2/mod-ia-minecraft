package com.minecraftaibridge;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.minecraftaibridge.bridge.MinecraftBridgeClient;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(MinecraftAIBridge.MOD_ID)
public final class MinecraftAIBridge {
    public static final String MOD_ID = "minecraftaibridge";
    public static final String MOD_VERSION = "0.1.0";
    public static final String MINECRAFT_VERSION = "1.21.1";
    public static final String NEOFORGE_VERSION = "21.1.215";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private MinecraftBridgeClient bridgeClient;

    public MinecraftAIBridge(IEventBus modEventBus) {
        NeoForge.EVENT_BUS.addListener(this::onServerStarted);
        NeoForge.EVENT_BUS.addListener(this::onServerTick);
        NeoForge.EVENT_BUS.addListener(this::onServerStopping);
        NeoForge.EVENT_BUS.addListener(this::onRegisterCommands);
    }

    private void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("minecraftaibridge")
                        .requires(source -> source.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .then(Commands.literal("writes")
                                .then(Commands.literal("enable").executes(context -> {
                                    if (bridgeClient == null) {
                                        context.getSource().sendFailure(
                                                Component.literal("Minecraft AI Bridge is not running.")
                                        );
                                        return 0;
                                    }
                                    bridgeClient.setWritesEnabled(true);
                                    context.getSource().sendSuccess(
                                            () -> Component.literal("AI block changes enabled for this server session."),
                                            false
                                    );
                                    return 1;
                                }))
                                .then(Commands.literal("disable").executes(context -> {
                                    if (bridgeClient == null) {
                                        context.getSource().sendFailure(
                                                Component.literal("Minecraft AI Bridge is not running.")
                                        );
                                        return 0;
                                    }
                                    bridgeClient.setWritesEnabled(false);
                                    context.getSource().sendSuccess(
                                            () -> Component.literal("AI block changes disabled."),
                                            false
                                    );
                                    return 1;
                                })))
                        .then(Commands.literal("approve")
                                .then(Commands.argument("batchId", StringArgumentType.word())
                                        .executes(context -> {
                                            if (bridgeClient == null) {
                                                context.getSource().sendFailure(
                                                        Component.literal("Minecraft AI Bridge is not running.")
                                                );
                                                return 0;
                                            }
                                            String batchId = StringArgumentType.getString(context, "batchId");
                                            if (!bridgeClient.approveBlockBatch(batchId)) {
                                                context.getSource().sendFailure(
                                                        Component.literal("Block batch was not applied; inspect its MCP status for the reason.")
                                                );
                                                return 0;
                                            }
                                            context.getSource().sendSuccess(
                                                    () -> Component.literal("Approved block batch applied."),
                                                    false
                                            );
                                            return 1;
                                        })))
        );
    }

    private void onServerStarted(ServerStartedEvent event) {
        bridgeClient = new MinecraftBridgeClient();
        bridgeClient.start(event.getServer());
    }

    private void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (bridgeClient != null && server.getTickCount() % 20 == 0) {
            bridgeClient.updateStatus(server);
        }
    }

    private void onServerStopping(ServerStoppingEvent event) {
        if (bridgeClient != null) {
            bridgeClient.close();
            bridgeClient = null;
        }
    }
}
