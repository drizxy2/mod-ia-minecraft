package com.minecraftaibridge;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class SchematicHudConfig {
    public static final ModConfigSpec.BooleanValue ENABLED;
    public static final ModConfigSpec.DoubleValue OPACITY;
    public static final ModConfigSpec SPEC;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        ENABLED = builder
                .comment("Enable the client-side schematic placement HUD.")
                .translation("config.minecraftaibridge.client.enableSchematicHud")
                .define("enableSchematicHud", true);
        OPACITY = builder
                .comment("Opacity for the schematic ghost and placement HUD.")
                .translation("config.minecraftaibridge.client.schematicHudOpacity")
                .defineInRange("schematicHudOpacity", 0.45, 0.1, 1.0);
        SPEC = builder.build();
    }

    private SchematicHudConfig() {
    }
}
