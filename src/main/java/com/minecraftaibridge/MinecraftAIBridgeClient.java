package com.minecraftaibridge;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;

@Mod(value = MinecraftAIBridge.MOD_ID, dist = Dist.CLIENT)
public final class MinecraftAIBridgeClient {
    public MinecraftAIBridgeClient(IEventBus modEventBus) {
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
