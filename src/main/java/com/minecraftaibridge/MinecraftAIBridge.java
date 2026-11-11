package com.minecraftaibridge;

import com.minecraftaibridge.bridge.MinecraftBridgeClient;
import com.minecraftaibridge.schematics.SchematicCommands;
import com.minecraftaibridge.schematics.SchematicBuildService;
import net.minecraft.server.MinecraftServer;
import net.neoforged.fml.ModContainer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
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

    public MinecraftAIBridge(IEventBus modEventBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.SERVER, BridgeConfig.SPEC);
        NeoForge.EVENT_BUS.addListener(SchematicCommands::register);
        NeoForge.EVENT_BUS.addListener(this::onServerStarted);
        NeoForge.EVENT_BUS.addListener(this::onServerTick);
        NeoForge.EVENT_BUS.addListener(this::onServerStopping);
    }

    private void onServerStarted(ServerStartedEvent event) {
        bridgeClient = new MinecraftBridgeClient();
        bridgeClient.start(event.getServer());
    }

    private void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        SchematicBuildService.tickServer(server);
        if (bridgeClient != null && server.getTickCount() % 20 == 0) {
            bridgeClient.updateStatus(server);
        }
    }

    private void onServerStopping(ServerStoppingEvent event) {
        SchematicBuildService.stopServer(event.getServer());
        if (bridgeClient != null) {
            bridgeClient.close();
            bridgeClient = null;
        }
    }
}
