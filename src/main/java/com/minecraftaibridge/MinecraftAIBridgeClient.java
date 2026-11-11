package com.minecraftaibridge;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.minecraftaibridge.schematics.SchematicPlacementHud;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = MinecraftAIBridge.MOD_ID, dist = Dist.CLIENT)
public final class MinecraftAIBridgeClient {
    public MinecraftAIBridgeClient(IEventBus modEventBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, SchematicHudConfig.SPEC);
        modEventBus.addListener(SchematicPlacementHud::registerKeyMappings);
        modEventBus.addListener(SchematicPlacementHud::registerGuiLayer);
        NeoForge.EVENT_BUS.addListener(SchematicPlacementHud::onClientTick);
        NeoForge.EVENT_BUS.addListener(SchematicPlacementHud::onRenderLevelStage);

        Path schematicsDirectory = FMLPaths.GAMEDIR.get().resolve("schematics");
        try {
            Files.createDirectories(schematicsDirectory);
            MinecraftAIBridge.LOGGER.info("Client schematics directory is ready.");
        } catch (IOException | SecurityException exception) {
            MinecraftAIBridge.LOGGER.error(
                    "Could not create the client schematics directory ({}). Check filesystem permissions.",
                    exception.getClass().getSimpleName()
            );
        }
    }
}
