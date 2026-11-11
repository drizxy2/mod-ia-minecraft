package com.minecraftaibridge.schematics;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;

final class SchematicBuildJournal extends SavedData {
    private static final String DATA_NAME = "minecraftaibridge_schematic_builds";
    private static final Factory<SchematicBuildJournal> FACTORY =
            new Factory<>(SchematicBuildJournal::new, SchematicBuildJournal::load);

    static final class Entry {
        final BlockPos position;
        final BlockState previousState;
        final BlockState desiredState;
        boolean undoProcessed;
        boolean undone;

        Entry(BlockPos position, BlockState previousState, BlockState desiredState) {
            this.position = position.immutable();
            this.previousState = previousState;
            this.desiredState = desiredState;
        }
    }

    static final class Record {
        final String id;
        final String hash;
        final String sourceFile;
        final String dimension;
        final int volume;
        final List<Entry> entries;
        String status;
        String failure = "";
        String approvedHash = "";
        boolean cancelRequested;
        int appliedCount;
        int inFlightIndex = -1;
        int undoCursor = -1;
        int undoInFlightIndex = -1;
        int undoRestored;
        int undoSkipped;

        Record(
                String id,
                String hash,
                String sourceFile,
                String dimension,
                int volume,
                List<Entry> entries
        ) {
            this.id = id;
            this.hash = hash;
            this.sourceFile = sourceFile;
            this.dimension = dimension;
            this.volume = volume;
            this.entries = new ArrayList<>(entries);
            this.status = "RUNNING";
        }
    }

    private final Map<String, Record> records = new LinkedHashMap<>();

    static SchematicBuildJournal get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    Map<String, Record> records() {
        return records;
    }

    void add(Record record) {
        records.put(record.id, record);
        setDirty();
    }

    void saveNow(MinecraftServer server) {
        setDirty();
        server.overworld().getDataStorage().save();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag savedRecords = new ListTag();
        for (Record record : records.values()) {
            CompoundTag savedRecord = new CompoundTag();
            savedRecord.putString("id", record.id);
            savedRecord.putString("hash", record.hash);
            savedRecord.putString("sourceFile", record.sourceFile);
            savedRecord.putString("dimension", record.dimension);
            savedRecord.putInt("volume", record.volume);
            savedRecord.putString("status", record.status);
            savedRecord.putString("failure", record.failure);
            savedRecord.putString("approvedHash", record.approvedHash);
            savedRecord.putBoolean("cancelRequested", record.cancelRequested);
            savedRecord.putInt("appliedCount", record.appliedCount);
            savedRecord.putInt("inFlightIndex", record.inFlightIndex);
            savedRecord.putInt("undoCursor", record.undoCursor);
            savedRecord.putInt("undoInFlightIndex", record.undoInFlightIndex);
            savedRecord.putInt("undoRestored", record.undoRestored);
            savedRecord.putInt("undoSkipped", record.undoSkipped);

            ListTag savedEntries = new ListTag();
            for (Entry entry : record.entries) {
                CompoundTag savedEntry = new CompoundTag();
                savedEntry.putLong("position", entry.position.asLong());
                savedEntry.put("previous", NbtUtils.writeBlockState(entry.previousState));
                savedEntry.put("desired", NbtUtils.writeBlockState(entry.desiredState));
                savedEntry.putBoolean("undoProcessed", entry.undoProcessed);
                savedEntry.putBoolean("undone", entry.undone);
                savedEntries.add(savedEntry);
            }
            savedRecord.put("entries", savedEntries);
            savedRecords.add(savedRecord);
        }
        tag.put("records", savedRecords);
        return tag;
    }

    private static SchematicBuildJournal load(CompoundTag tag, HolderLookup.Provider registries) {
        SchematicBuildJournal journal = new SchematicBuildJournal();
        if (!tag.contains("records", Tag.TAG_LIST)) {
            return journal;
        }

        HolderLookup<Block> blocks = registries.lookupOrThrow(Registries.BLOCK);
        ListTag savedRecords = tag.getList("records", Tag.TAG_COMPOUND);
        for (int recordIndex = 0; recordIndex < savedRecords.size(); recordIndex++) {
            CompoundTag savedRecord = savedRecords.getCompound(recordIndex);
            List<Entry> entries = new ArrayList<>();
            ListTag savedEntries = savedRecord.getList("entries", Tag.TAG_COMPOUND);
            for (int entryIndex = 0; entryIndex < savedEntries.size(); entryIndex++) {
                CompoundTag savedEntry = savedEntries.getCompound(entryIndex);
                entries.add(new Entry(
                        BlockPos.of(savedEntry.getLong("position")),
                        NbtUtils.readBlockState(blocks, savedEntry.getCompound("previous")),
                        NbtUtils.readBlockState(blocks, savedEntry.getCompound("desired"))
                ));
            }

            Record record = new Record(
                    savedRecord.getString("id"),
                    savedRecord.getString("hash"),
                    savedRecord.getString("sourceFile"),
                    savedRecord.getString("dimension"),
                    savedRecord.getInt("volume"),
                    entries
            );
            record.status = savedRecord.getString("status");
            record.failure = savedRecord.getString("failure");
            record.approvedHash = savedRecord.getString("approvedHash");
            record.cancelRequested = savedRecord.getBoolean("cancelRequested");
            record.appliedCount = savedRecord.getInt("appliedCount");
            record.inFlightIndex = savedRecord.getInt("inFlightIndex");
            record.undoCursor = savedRecord.getInt("undoCursor");
            record.undoInFlightIndex = savedRecord.getInt("undoInFlightIndex");
            record.undoRestored = savedRecord.getInt("undoRestored");
            record.undoSkipped = savedRecord.getInt("undoSkipped");
            for (int entryIndex = 0; entryIndex < entries.size(); entryIndex++) {
                CompoundTag savedEntry = savedEntries.getCompound(entryIndex);
                entries.get(entryIndex).undoProcessed = savedEntry.getBoolean("undoProcessed");
                entries.get(entryIndex).undone = savedEntry.getBoolean("undone");
            }
            journal.records.put(record.id, record);
        }
        return journal;
    }
}
