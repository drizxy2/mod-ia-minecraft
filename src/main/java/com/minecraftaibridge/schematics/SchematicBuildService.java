package com.minecraftaibridge.schematics;

import com.minecraftaibridge.BridgeConfig;
import com.minecraftaibridge.MinecraftAIBridge;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Supplier;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

public final class SchematicBuildService {
    private static final long PROPOSAL_TTL_TICKS = 20L * 60L * 5L;
    private static final int MAX_PENDING_PROPOSALS = 100;
    private static final int MAX_JOURNAL_RECORDS = 50;
    private static final Map<MinecraftServer, SchematicBuildService> SERVICES = new WeakHashMap<>();

    public record Settings(
            boolean enabled,
            int maxVolume,
            int blocksPerTick,
            boolean allowWithoutClaims
    ) {
        static Settings configured() {
            return new Settings(
                    BridgeConfig.ALLOW_SCHEMATIC_BUILD.get(),
                    BridgeConfig.MAX_SCHEMATIC_BUILD_VOLUME.get(),
                    BridgeConfig.SCHEMATIC_BUILD_BLOCKS_PER_TICK.get(),
                    BridgeConfig.ALLOW_SCHEMATIC_BUILD_WITHOUT_CLAIMS.get()
            );
        }
    }

    public record Result(boolean success, String message, String proposalId) {
        static Result ok(String message) {
            return new Result(true, message, null);
        }

        static Result proposed(String message, String proposalId) {
            return new Result(true, message, proposalId);
        }

        static Result refused(String message) {
            return new Result(false, message, null);
        }
    }

    public record Status(
            String id,
            String hash,
            String state,
            int total,
            int applied,
            int undoRestored,
            int undoSkipped,
            long expiresAtTick,
            String detail
    ) {
    }

    private record Proposal(SchematicBuildPlan plan, long expiresAtTick) {
    }

    private final MinecraftServer server;
    private final Supplier<Settings> settings;
    private final SchematicBuildProtection protection;
    private final SchematicBuildJournal journal;
    private final Map<String, Proposal> proposals = new HashMap<>();
    private final Map<String, Status> terminalProposals = new HashMap<>();
    private final Map<String, ServerPlayer> buildOperators = new HashMap<>();
    private final Map<String, ServerPlayer> undoOperators = new HashMap<>();

    static synchronized SchematicBuildService forServer(MinecraftServer server) {
        return SERVICES.computeIfAbsent(server, SchematicBuildService::new);
    }

    public static void tickServer(MinecraftServer server) {
        forServer(server).tick();
    }

    public static synchronized void stopServer(MinecraftServer server) {
        SchematicBuildService service = SERVICES.remove(server);
        if (service != null) {
            service.stop();
        }
    }

    private SchematicBuildService(MinecraftServer server) {
        this(server, Settings::configured, SchematicBuildProtection.createDefault(), SchematicBuildJournal.get(server));
    }

    SchematicBuildService(
            MinecraftServer server,
            Supplier<Settings> settings,
            SchematicBuildProtection protection,
            SchematicBuildJournal journal
    ) {
        this.server = server;
        this.settings = settings;
        this.protection = protection;
        this.journal = journal;
        recoverInterruptedOperations();
    }

    public Result propose(SchematicBuildPlan plan) {
        Settings current = settings.get();
        if (!current.enabled()) {
            return Result.refused("schematic_build_disabled");
        }
        if (plan == null || !plan.preflightPassed() || plan.changes().isEmpty()) {
            return Result.refused("plan_not_ready");
        }
        if (plan.volume() > current.maxVolume()) {
            return Result.refused("volume_exceeds_configured_limit");
        }
        if (journal.records().size() >= MAX_JOURNAL_RECORDS) {
            return Result.refused("build_history_full");
        }
        if (proposals.size() >= MAX_PENDING_PROPOSALS) {
            return Result.refused("too_many_pending_proposals");
        }

        long expiresAt = (long) server.getTickCount() + PROPOSAL_TTL_TICKS;
        String id;
        do {
            id = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        } while (proposals.containsKey(id) || journal.records().containsKey(id));
        proposals.put(id, new Proposal(plan, expiresAt));
        terminalProposals.remove(id);
        return Result.proposed(
                "id=" + id + " hash=sha256:" + plan.hash() + " expires_at_tick=" + expiresAt,
                id
        );
    }

    Result approve(ServerPlayer player, String id) {
        if (player == null || player.isRemoved()) {
            return Result.refused("operator_unavailable");
        }
        Proposal proposal = proposals.get(id);
        if (proposal == null) {
            return Result.refused("proposal_not_found_or_expired");
        }
        if (server.getTickCount() >= proposal.expiresAtTick()) {
            proposals.remove(id);
            terminalProposals.put(id, new Status(
                    id, proposal.plan().hash(), "EXPIRED", proposal.plan().changes().size(),
                    0, 0, 0, proposal.expiresAtTick(), ""
            ));
            return Result.refused("proposal_expired");
        }

        Settings current = settings.get();
        if (!current.enabled()) {
            return Result.refused("schematic_build_disabled");
        }
        SchematicBuildPlan plan = proposal.plan();
        if (plan.volume() > current.maxVolume()) {
            return Result.refused("volume_exceeds_configured_limit");
        }
        if (journal.records().size() >= MAX_JOURNAL_RECORDS) {
            return Result.refused("build_history_full");
        }
        ServerLevel level = player.serverLevel();
        if (!level.dimension().location().toString().equals(plan.dimension())) {
            return Result.refused("approval_dimension_mismatch");
        }
        String validationFailure = validateChanges(level, player, plan.changes(), 0, 0, current);
        if (validationFailure != null) {
            return Result.refused("preflight_revalidation_failed:" + validationFailure);
        }

        List<SchematicBuildJournal.Entry> entries = plan.changes().stream()
                .map(change -> new SchematicBuildJournal.Entry(
                        change.position(),
                        change.previousState(),
                        change.desiredState()
                ))
                .toList();
        SchematicBuildJournal.Record record = new SchematicBuildJournal.Record(
                id,
                plan.hash(),
                plan.sourceFile(),
                plan.dimension(),
                plan.volume(),
                entries
        );
        record.approvedHash = plan.hash();
        journal.add(record);
        journal.saveNow(server);
        proposals.remove(id);
        buildOperators.put(id, player);
        if (current.allowWithoutClaims() && !SchematicBuildProtection.hasClaimsProvider()) {
            MinecraftAIBridge.LOGGER.warn(
                    "Schematic build {} was approved without a claims protection integration.",
                    id
            );
        }
        return Result.ok("approved id=" + id + " hash=sha256:" + record.approvedHash
                + " blocks=" + record.entries.size());
    }

    Result cancel(ServerPlayer player, String id) {
        if (player == null || player.isRemoved()) {
            return Result.refused("operator_unavailable");
        }
        Proposal proposal = proposals.remove(id);
        if (proposal != null) {
            terminalProposals.put(id, new Status(
                    id, proposal.plan().hash(), "CANCELLED", proposal.plan().changes().size(),
                    0, 0, 0, proposal.expiresAtTick(), ""
            ));
            return Result.ok("proposal_cancelled id=" + id);
        }

        SchematicBuildJournal.Record record = journal.records().get(id);
        if (record == null || !record.status.equals("RUNNING")) {
            return Result.refused("active_build_not_found");
        }
        if (!player.serverLevel().dimension().location().toString().equals(record.dimension)) {
            return Result.refused("operator_unavailable_or_dimension_mismatch");
        }
        record.cancelRequested = true;
        journal.saveNow(server);
        return Result.ok("cancellation_requested id=" + id + " stops_at_next_tick");
    }

    Result undo(ServerPlayer player, String id) {
        if (player == null || player.isRemoved()) {
            return Result.refused("operator_unavailable");
        }
        Settings current = settings.get();
        if (!current.enabled()) {
            return Result.refused("schematic_build_disabled");
        }
        SchematicBuildJournal.Record record = journal.records().get(id);
        if (record == null) {
            return Result.refused("build_not_found");
        }
        if (!record.status.equals("COMPLETE") && !record.status.equals("PARTIAL")
                && !record.status.equals("FAILED") && !record.status.equals("INTERRUPTED")) {
            return Result.refused("build_is_not_undoable:" + record.status.toLowerCase(java.util.Locale.ROOT));
        }
        if (!player.serverLevel().dimension().location().toString().equals(record.dimension)) {
            return Result.refused("operator_unavailable_or_dimension_mismatch");
        }
        boolean resumingUndo = record.status.equals("INTERRUPTED")
                && (record.undoCursor >= 0 || record.undoInFlightIndex >= 0);
        int lastPossibleIndex = Math.max(record.appliedCount - 1, record.inFlightIndex);
        if (lastPossibleIndex < 0) {
            return Result.refused("build_has_no_applied_blocks");
        }
        record.status = "UNDOING";
        if (resumingUndo) {
            record.undoCursor = Math.max(record.undoCursor, record.undoInFlightIndex);
        } else {
            record.undoCursor = lastPossibleIndex;
            record.undoInFlightIndex = -1;
            record.undoRestored = 0;
            record.undoSkipped = 0;
        }
        record.failure = "";
        undoOperators.put(id, player);
        journal.saveNow(server);
        return Result.ok("undo_started id=" + id + " hash=sha256:" + record.hash
                + " candidates=" + (lastPossibleIndex + 1));
    }

    public Optional<Status> status(String id) {
        Proposal proposal = proposals.get(id);
        if (proposal != null) {
            return Optional.of(new Status(
                    id, proposal.plan().hash(), "PROPOSED", proposal.plan().changes().size(),
                    0, 0, 0, proposal.expiresAtTick(), ""
            ));
        }
        Status terminal = terminalProposals.get(id);
        if (terminal != null) {
            return Optional.of(terminal);
        }
        SchematicBuildJournal.Record record = journal.records().get(id);
        if (record == null) {
            return Optional.empty();
        }
        return Optional.of(new Status(
                record.id,
                record.hash,
                record.status,
                record.entries.size(),
                record.appliedCount,
                record.undoRestored,
                record.undoSkipped,
                0,
                record.failure
        ));
    }

    public void tick() {
        expireProposals();
        for (SchematicBuildJournal.Record record : List.copyOf(journal.records().values())) {
            if (record.status.equals("RUNNING")) {
                tickBuild(record);
            } else if (record.status.equals("UNDOING")) {
                tickUndo(record);
            }
        }
    }

    private void tickBuild(SchematicBuildJournal.Record record) {
        ServerPlayer operator = buildOperators.get(record.id);
        if (record.cancelRequested) {
            finishBuild(record, record.appliedCount > 0 ? "PARTIAL" : "CANCELLED", "cancelled_by_operator");
            buildOperators.remove(record.id);
            return;
        }
        if (operator == null || operator.isRemoved()) {
            finishBuild(record, record.appliedCount > 0 ? "PARTIAL" : "FAILED", "operator_unavailable");
            buildOperators.remove(record.id);
            return;
        }
        Settings current = settings.get();
        if (!current.enabled()) {
            finishBuild(record, record.appliedCount > 0 ? "PARTIAL" : "FAILED", "schematic_build_disabled");
            buildOperators.remove(record.id);
            return;
        }
        if (record.volume > current.maxVolume()) {
            finishBuild(record, record.appliedCount > 0 ? "PARTIAL" : "FAILED", "volume_exceeds_configured_limit");
            buildOperators.remove(record.id);
            return;
        }
        if (!record.approvedHash.equals(record.hash)) {
            finishBuild(record, record.appliedCount > 0 ? "PARTIAL" : "FAILED", "approved_hash_mismatch");
            buildOperators.remove(record.id);
            return;
        }
        ServerLevel level = findLevel(record.dimension);
        if (level == null) {
            finishBuild(record, record.appliedCount > 0 ? "PARTIAL" : "FAILED", "dimension_unavailable");
            buildOperators.remove(record.id);
            return;
        }
        String failure = validateJournalEntries(level, operator, record, current);
        if (failure != null) {
            finishBuild(record, record.appliedCount > 0 ? "PARTIAL" : "FAILED", failure);
            buildOperators.remove(record.id);
            return;
        }

        int end = Math.min(record.appliedCount + current.blocksPerTick(), record.entries.size());
        record.inFlightIndex = end - 1;
        journal.saveNow(server);
        for (int index = record.appliedCount; index < end; index++) {
            SchematicBuildJournal.Entry entry = record.entries.get(index);
            if (!level.hasChunkAt(entry.position)) {
                finishBuild(record, record.appliedCount > 0 ? "PARTIAL" : "FAILED", "chunk_unloaded");
                buildOperators.remove(record.id);
                return;
            }
            if (!level.getBlockState(entry.position).equals(entry.previousState)) {
                finishBuild(record, record.appliedCount > 0 ? "PARTIAL" : "FAILED", "destination_changed");
                buildOperators.remove(record.id);
                return;
            }
            SchematicBuildProtection.Result protectionResult =
                    protection.check(operator, level, entry.position, current.allowWithoutClaims());
            if (!protectionResult.allowed()) {
                finishBuild(record, record.appliedCount > 0 ? "PARTIAL" : "FAILED",
                        "protection_denied:" + protectionResult.reason());
                buildOperators.remove(record.id);
                return;
            }

            if (!level.setBlock(entry.position, entry.desiredState, 3)) {
                record.inFlightIndex = -1;
                finishBuild(record, record.appliedCount > 0 ? "PARTIAL" : "FAILED", "set_block_failed");
                buildOperators.remove(record.id);
                return;
            }
            record.appliedCount = index + 1;
        }
        record.inFlightIndex = -1;
        if (record.appliedCount == record.entries.size()) {
            record.status = "COMPLETE";
            buildOperators.remove(record.id);
        }
        journal.saveNow(server);
    }

    private void tickUndo(SchematicBuildJournal.Record record) {
        ServerPlayer operator = undoOperators.get(record.id);
        Settings current = settings.get();
        if (operator == null || operator.isRemoved() || !current.enabled()) {
            finishUndo(record, record.undoRestored > 0 ? "UNDO_PARTIAL" : "UNDO_FAILED",
                    operator == null || operator.isRemoved() ? "operator_unavailable" : "schematic_build_disabled");
            undoOperators.remove(record.id);
            return;
        }
        ServerLevel level = findLevel(record.dimension);
        if (level == null) {
            finishUndo(record, record.undoRestored > 0 ? "UNDO_PARTIAL" : "UNDO_FAILED", "dimension_unavailable");
            undoOperators.remove(record.id);
            return;
        }

        int sliceStart = record.undoCursor;
        record.undoInFlightIndex = sliceStart;
        journal.saveNow(server);
        int processedThisTick = 0;
        while (record.undoCursor >= 0 && processedThisTick < current.blocksPerTick()) {
            int index = record.undoCursor;
            SchematicBuildJournal.Entry entry = record.entries.get(index);
            record.undoCursor--;
            processedThisTick++;

            if (entry.undoProcessed) {
                continue;
            }
            if (!level.hasChunkAt(entry.position)) {
                skipUndoEntry(record, entry);
                continue;
            }
            SchematicBuildProtection.Result protectionResult =
                    protection.check(operator, level, entry.position, current.allowWithoutClaims());
            if (!protectionResult.allowed()) {
                skipUndoEntry(record, entry);
                continue;
            }
            var currentState = level.getBlockState(entry.position);
            if (currentState.equals(entry.previousState)) {
                entry.undoProcessed = true;
                record.undoRestored++;
                continue;
            }
            if (!currentState.equals(entry.desiredState)) {
                skipUndoEntry(record, entry);
                continue;
            }

            if (!level.setBlock(entry.position, entry.previousState, 3)) {
                skipUndoEntry(record, entry);
                continue;
            }
            entry.undone = true;
            entry.undoProcessed = true;
            record.undoRestored++;
        }

        record.undoInFlightIndex = -1;
        if (record.undoCursor < 0) {
            record.status = record.undoSkipped == 0 ? "UNDONE" : "UNDO_PARTIAL";
            record.failure = record.undoSkipped == 0 ? "" : "some_positions_were_not_restored";
            undoOperators.remove(record.id);
        }
        journal.saveNow(server);
    }

    private void skipUndoEntry(SchematicBuildJournal.Record record, SchematicBuildJournal.Entry entry) {
        entry.undoProcessed = true;
        record.undoSkipped++;
    }

    private String validateJournalEntries(
            ServerLevel level,
            ServerPlayer operator,
            SchematicBuildJournal.Record record,
            Settings current
    ) {
        if (!level.dimension().location().toString().equals(record.dimension)) {
            return "dimension_mismatch";
        }
        for (int index = 0; index < record.entries.size(); index++) {
            SchematicBuildJournal.Entry entry = record.entries.get(index);
            if (!level.hasChunkAt(entry.position)) {
                return "chunk_unloaded";
            }
            var expected = index < record.appliedCount ? entry.desiredState : entry.previousState;
            if (!level.getBlockState(entry.position).equals(expected)) {
                return "destination_changed";
            }
            SchematicBuildProtection.Result protectionResult =
                    protection.check(operator, level, entry.position, current.allowWithoutClaims());
            if (!protectionResult.allowed()) {
                return "protection_denied:" + protectionResult.reason();
            }
        }
        return null;
    }

    private String validateChanges(
            ServerLevel level,
            ServerPlayer operator,
            List<SchematicBuildPlan.Change> changes,
            int appliedCount,
            int fromIndex,
            Settings current
    ) {
        for (int index = fromIndex; index < changes.size(); index++) {
            SchematicBuildPlan.Change change = changes.get(index);
            BlockPos position = change.position();
            if (!level.hasChunkAt(position)) {
                return "chunk_unloaded";
            }
            if (!level.getBlockState(position).equals(
                    index < appliedCount ? change.desiredState() : change.previousState()
            )) {
                return "destination_changed";
            }
            SchematicBuildProtection.Result protectionResult =
                    protection.check(operator, level, position, current.allowWithoutClaims());
            if (!protectionResult.allowed()) {
                return "protection_denied:" + protectionResult.reason();
            }
        }
        return null;
    }

    private void finishBuild(SchematicBuildJournal.Record record, String state, String reason) {
        record.status = state;
        record.failure = reason;
        record.cancelRequested = false;
        record.inFlightIndex = -1;
        journal.saveNow(server);
    }

    private void finishUndo(SchematicBuildJournal.Record record, String state, String reason) {
        record.status = state;
        record.failure = reason;
        record.undoInFlightIndex = -1;
        journal.saveNow(server);
    }

    private void expireProposals() {
        long tick = server.getTickCount();
        Iterator<Map.Entry<String, Proposal>> iterator = proposals.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, Proposal> entry = iterator.next();
            Proposal proposal = entry.getValue();
            if (tick >= proposal.expiresAtTick()) {
                iterator.remove();
                terminalProposals.put(entry.getKey(), new Status(
                        entry.getKey(), proposal.plan().hash(), "EXPIRED", proposal.plan().changes().size(),
                        0, 0, 0, proposal.expiresAtTick(), ""
                ));
            }
        }
    }

    private ServerLevel findLevel(String dimension) {
        ResourceLocation location = ResourceLocation.tryParse(dimension);
        if (location == null) {
            return null;
        }
        ResourceKey<Level> key = ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, location);
        return server.getLevel(key);
    }

    private void recoverInterruptedOperations() {
        boolean changed = false;
        for (SchematicBuildJournal.Record record : journal.records().values()) {
            if (record.status.equals("RUNNING") || record.status.equals("UNDOING")) {
                record.status = "INTERRUPTED";
                record.failure = "server_stopped_during_operation";
                changed = true;
            }
        }
        if (changed) {
            journal.saveNow(server);
        }
    }

    private void stop() {
        boolean changed = false;
        for (SchematicBuildJournal.Record record : journal.records().values()) {
            if (record.status.equals("RUNNING") || record.status.equals("UNDOING")) {
                record.status = "INTERRUPTED";
                record.failure = "server_stopping";
                changed = true;
            }
        }
        if (changed) {
            journal.saveNow(server);
        }
        buildOperators.clear();
        undoOperators.clear();
        proposals.clear();
    }
}
