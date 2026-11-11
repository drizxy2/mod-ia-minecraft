package com.minecraftaibridge;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class BridgeConfig {
    public static final ModConfigSpec.ConfigValue<Boolean> ALLOW_BREAK_BLOCK;
    public static final ModConfigSpec SPEC;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        ALLOW_BREAK_BLOCK = builder.define("allowBreakBlock", false);
        SPEC = builder.build();
    }

    private BridgeConfig() {
    }
}
