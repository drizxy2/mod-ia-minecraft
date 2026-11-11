package com.minecraftaibridge.schematics;

import com.minecraftaibridge.MinecraftAIBridge;
import java.util.Objects;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

public interface SchematicBuildProtection {
    record Result(boolean allowed, String reason) {
        public static Result allow() {
            return new Result(true, "");
        }

        public static Result deny(String reason) {
            return new Result(false, reason);
        }
    }

    @FunctionalInterface
    interface ClaimsProvider {
        boolean mayBuild(ServerPlayer player, ServerLevel level, BlockPos position);
    }

    Result check(ServerPlayer player, ServerLevel level, BlockPos position, boolean allowWithoutClaims);

    static void registerClaimsProvider(ClaimsProvider provider) {
        Default.CLAIMS_PROVIDER = Objects.requireNonNull(provider);
    }

    static boolean hasClaimsProvider() {
        return Default.CLAIMS_PROVIDER != null;
    }

    static SchematicBuildProtection createDefault() {
        return Default.INSTANCE;
    }

    final class Default {
        private static final SchematicBuildProtection INSTANCE = Default::checkPosition;
        private static volatile ClaimsProvider CLAIMS_PROVIDER;

        private Default() {
        }

        private static Result checkPosition(
                ServerPlayer player,
                ServerLevel level,
                BlockPos position,
                boolean allowWithoutClaims
        ) {
            if (player == null || player.isRemoved()) {
                return Result.deny("operator_unavailable");
            }
            if (!player.mayBuild() || !player.mayInteract(level, position)) {
                return Result.deny("player_permission_denied");
            }
            if (position.getY() < level.getMinBuildHeight() || position.getY() >= level.getMaxBuildHeight()) {
                return Result.deny("outside_build_height");
            }
            if (!level.getWorldBorder().isWithinBounds(position)) {
                return Result.deny("outside_world_border");
            }
            if (isInSpawnProtection(level, position)) {
                return Result.deny("spawn_protection");
            }

            ClaimsProvider claimsProvider = CLAIMS_PROVIDER;
            if (claimsProvider == null) {
                return allowWithoutClaims ? Result.allow() : Result.deny("claims_integration_unavailable");
            }
            try {
                return claimsProvider.mayBuild(player, level, position)
                        ? Result.allow()
                        : Result.deny("claims_permission_denied");
            } catch (RuntimeException exception) {
                MinecraftAIBridge.LOGGER.error(
                        "Schematic claims protection check failed ({})",
                        exception.getClass().getSimpleName()
                );
                return Result.deny("claims_check_failed");
            }
        }

        private static boolean isInSpawnProtection(ServerLevel level, BlockPos position) {
            if (level.dimension() != Level.OVERWORLD) {
                return false;
            }
            int radius = level.getServer().getSpawnProtectionRadius();
            if (radius <= 0) {
                return false;
            }
            BlockPos spawn = level.getSharedSpawnPos();
            return Math.abs((long) position.getX() - spawn.getX()) <= radius
                    && Math.abs((long) position.getZ() - spawn.getZ()) <= radius;
        }
    }
}
