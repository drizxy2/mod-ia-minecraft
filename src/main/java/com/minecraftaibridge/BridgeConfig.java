package com.minecraftaibridge;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class BridgeConfig {
    public static final ModConfigSpec.ConfigValue<Boolean> ALLOW_BREAK_BLOCK;
    public static final ModConfigSpec.ConfigValue<Boolean> ALLOW_SCHEMATIC_BUILD;
    public static final ModConfigSpec.IntValue MAX_SCHEMATIC_BUILD_VOLUME;
    public static final ModConfigSpec.IntValue SCHEMATIC_BUILD_BLOCKS_PER_TICK;
    public static final ModConfigSpec.ConfigValue<Boolean> ALLOW_SCHEMATIC_BUILD_WITHOUT_CLAIMS;
    public static final ModConfigSpec SPEC;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        ALLOW_BREAK_BLOCK = builder.define("allowBreakBlock", false);
        ALLOW_SCHEMATIC_BUILD = builder.define("allowSchematicBuild", false);
        MAX_SCHEMATIC_BUILD_VOLUME = builder.defineInRange("maxSchematicBuildVolume", 4096, 1, 4096);
        SCHEMATIC_BUILD_BLOCKS_PER_TICK = builder.defineInRange("schematicBuildBlocksPerTick", 16, 1, 128);
        ALLOW_SCHEMATIC_BUILD_WITHOUT_CLAIMS = builder.define("allowSchematicBuildWithoutClaims", false);
        SPEC = builder.build();
    }

    private BridgeConfig() {
    }
}
