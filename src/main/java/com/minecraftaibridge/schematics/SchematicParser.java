package com.minecraftaibridge.schematics;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

public final class SchematicParser {
    static final int MAX_FILE_BYTES = 16 * 1024 * 1024;
    static final int MAX_NBT_BYTES = 64 * 1024 * 1024;
    static final int MAX_NBT_NODES = 1_000_000;
    static final int MAX_NBT_DEPTH = 64;
    static final int MAX_VOLUME = 1_000_000;
    static final int MAX_PALETTE_SIZE = 65_536;
    private static final int MAX_PROPERTIES = 32;
    private static final int MAX_PROPERTY_LENGTH = 128;
    private static final String[] AIR_BLOCKS = {"minecraft:air", "minecraft:cave_air", "minecraft:void_air"};

    private SchematicParser() {
    }

    public static SchematicDocument parse(String fileName, byte[] fileBytes) throws SchematicException {
        if (fileBytes.length > MAX_FILE_BYTES) {
            throw new SchematicException(SchematicException.Code.FILE_TOO_LARGE);
        }
        if (!fileName.toLowerCase(java.util.Locale.ROOT).endsWith(".schem")) {
            throw new SchematicException(SchematicException.Code.UNSUPPORTED_FORMAT);
        }

        try {
            byte[] nbtBytes = decompress(fileBytes);
            CompoundTag root;
            try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(nbtBytes))) {
                root = NbtIo.read(input, new NbtAccounter(MAX_NBT_BYTES, MAX_NBT_DEPTH));
                if (input.available() != 0) {
                    throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC);
                }
            }
            validateNbtTree(root);
            return parseSponge(fileName, root, sha256(fileBytes));
        } catch (SchematicException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC, exception);
        }
    }

    private static byte[] decompress(byte[] fileBytes) throws IOException, SchematicException {
        if (fileBytes.length < 2 || (fileBytes[0] & 0xff) != 0x1f || (fileBytes[1] & 0xff) != 0x8b) {
            if (fileBytes.length > MAX_NBT_BYTES) {
                throw new SchematicException(SchematicException.Code.LIMITS_EXCEEDED);
            }
            return fileBytes;
        }
        try (GZIPInputStream input = new GZIPInputStream(new ByteArrayInputStream(fileBytes));
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int total = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > MAX_NBT_BYTES) {
                    throw new SchematicException(SchematicException.Code.LIMITS_EXCEEDED);
                }
                output.write(buffer, 0, read);
            }
            return output.toByteArray();
        }
    }

    private static void validateNbtTree(Tag root) throws SchematicException {
        record Pending(Tag tag, int depth) {
        }
        ArrayDeque<Pending> pending = new ArrayDeque<>();
        pending.push(new Pending(root, 0));
        int nodes = 0;
        while (!pending.isEmpty()) {
            Pending current = pending.pop();
            if (++nodes > MAX_NBT_NODES || current.depth() > MAX_NBT_DEPTH) {
                throw new SchematicException(SchematicException.Code.LIMITS_EXCEEDED);
            }
            if (current.tag() instanceof CompoundTag compound) {
                for (String key : compound.getAllKeys()) {
                    pending.push(new Pending(compound.get(key), current.depth() + 1));
                }
            } else if (current.tag() instanceof ListTag list) {
                for (Tag child : list) {
                    pending.push(new Pending(child, current.depth() + 1));
                }
            }
        }
    }

    private static SchematicDocument parseSponge(String fileName, CompoundTag root, String contentSha256)
            throws SchematicException {
        CompoundTag schematic = root.contains("Schematic", Tag.TAG_COMPOUND)
                ? root.getCompound("Schematic")
                : root;
        int version = requiredInt(schematic, "Version");
        if (version != 2 && version != 3) {
            throw new SchematicException(SchematicException.Code.UNSUPPORTED_FORMAT);
        }
        SchematicDocument.Dimensions dimensions = new SchematicDocument.Dimensions(
                requiredDimension(schematic, "Width"),
                requiredDimension(schematic, "Height"),
                requiredDimension(schematic, "Length")
        );
        int volume;
        try {
            volume = dimensions.volume();
        } catch (ArithmeticException exception) {
            throw new SchematicException(SchematicException.Code.LIMITS_EXCEEDED, exception);
        }
        if (volume > MAX_VOLUME) {
            throw new SchematicException(SchematicException.Code.LIMITS_EXCEEDED);
        }

        CompoundTag blocks = schematic.contains("Blocks", Tag.TAG_COMPOUND)
                ? schematic.getCompound("Blocks")
                : schematic;
        CompoundTag paletteTag = blocks.contains("Palette", Tag.TAG_COMPOUND)
                ? blocks.getCompound("Palette")
                : schematic.getCompound("Palette");
        if (!blocks.contains("Palette", Tag.TAG_COMPOUND)
                && !schematic.contains("Palette", Tag.TAG_COMPOUND)) {
            throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC);
        }
        List<SchematicDocument.PaletteEntry> palette = parsePalette(paletteTag);
        String dataKey = blocks.contains("Data", Tag.TAG_BYTE_ARRAY) ? "Data" : "BlockData";
        CompoundTag dataRoot = blocks.contains(dataKey, Tag.TAG_BYTE_ARRAY) ? blocks : schematic;
        if (!dataRoot.contains(dataKey, Tag.TAG_BYTE_ARRAY)) {
            throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC);
        }
        byte[] blockData = dataRoot.getByteArray(dataKey);

        int[] paletteIndices = new int[volume];
        int[] paletteCounts = new int[palette.size()];
        Map<String, Integer> blockCounts = new TreeMap<>();
        int nonAirBlocks = 0;
        int offset = 0;
        for (int index = 0; index < volume; index++) {
            int paletteIndex = 0;
            int shift = 0;
            boolean complete;
            do {
                if (offset >= blockData.length || shift > 28) {
                    throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC);
                }
                int next = blockData[offset++] & 0xff;
                paletteIndex |= (next & 0x7f) << shift;
                complete = (next & 0x80) == 0;
                shift += 7;
            } while (!complete);
            if (paletteIndex < 0 || paletteIndex >= palette.size()) {
                throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC);
            }
            paletteIndices[index] = paletteIndex;
            paletteCounts[paletteIndex]++;
            String blockId = palette.get(paletteIndex).blockId();
            if (!isAir(blockId)) {
                blockCounts.merge(blockId, 1, Integer::sum);
                nonAirBlocks++;
            }
        }
        if (offset != blockData.length) {
            throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC);
        }

        BitSet blockEntityPositions = new BitSet(volume);
        int blockEntityCount = 0;
        int unlocatedBlockEntityCount = 0;
        for (CompoundTag blockEntity : blockEntityTags(blocks, schematic)) {
            blockEntityCount++;
            int[] position = blockEntity.contains("Pos", Tag.TAG_INT_ARRAY)
                    ? blockEntity.getIntArray("Pos")
                    : blockEntity.contains("Position", Tag.TAG_INT_ARRAY)
                            ? blockEntity.getIntArray("Position")
                            : new int[0];
            if (position.length != 3
                    || position[0] < 0 || position[0] >= dimensions.x()
                    || position[1] < 0 || position[1] >= dimensions.y()
                    || position[2] < 0 || position[2] >= dimensions.z()) {
                unlocatedBlockEntityCount++;
                continue;
            }
            blockEntityPositions.set(SchematicDocument.linearIndex(
                    position[0], position[1], position[2], dimensions
            ));
        }
        int entityCount = entityCount(schematic);

        return new SchematicDocument(
                fileName,
                version,
                optionalInt(schematic, "DataVersion"),
                dimensions,
                palette,
                paletteIndices,
                paletteCounts,
                blockEntityPositions,
                blockEntityCount,
                unlocatedBlockEntityCount,
                entityCount,
                nonAirBlocks,
                metadata(schematic, "Name"),
                metadata(schematic, "Author"),
                blockCounts,
                contentSha256
        );
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    private static List<SchematicDocument.PaletteEntry> parsePalette(CompoundTag paletteTag)
            throws SchematicException {
        if (paletteTag.isEmpty() || paletteTag.size() > MAX_PALETTE_SIZE) {
            throw new SchematicException(SchematicException.Code.LIMITS_EXCEEDED);
        }
        List<SchematicDocument.PaletteEntry> palette = new ArrayList<>(paletteTag.size());
        for (int i = 0; i < paletteTag.size(); i++) {
            palette.add(null);
        }
        for (String encodedState : paletteTag.getAllKeys()) {
            Tag value = paletteTag.get(encodedState);
            if (!(value instanceof NumericTag number) || value.getId() != Tag.TAG_INT) {
                throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC);
            }
            int index = number.getAsInt();
            if (index < 0 || index >= palette.size() || palette.get(index) != null) {
                throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC);
            }
            palette.set(index, parsePaletteEntry(encodedState));
        }
        if (palette.contains(null)) {
            throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC);
        }
        return List.copyOf(palette);
    }

    private static SchematicDocument.PaletteEntry parsePaletteEntry(String encodedState)
            throws SchematicException {
        int openingBracket = encodedState.indexOf('[');
        String rawId = openingBracket < 0 ? encodedState : encodedState.substring(0, openingBracket);
        if (rawId.length() > 255) {
            throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC);
        }
        if (!rawId.contains(":")) {
            rawId = "minecraft:" + rawId;
        }
        ResourceLocation id = ResourceLocation.tryParse(rawId);
        if (id == null) {
            throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC);
        }
        Map<String, String> properties = new LinkedHashMap<>();
        if (openingBracket >= 0) {
            if (!encodedState.endsWith("]") || openingBracket == encodedState.length() - 2) {
                throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC);
            }
            String propertyText = encodedState.substring(openingBracket + 1, encodedState.length() - 1);
            for (String assignment : propertyText.split(",", -1)) {
                int equals = assignment.indexOf('=');
                if (equals <= 0 || equals == assignment.length() - 1
                        || assignment.indexOf('=', equals + 1) >= 0) {
                    throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC);
                }
                String key = assignment.substring(0, equals);
                String value = assignment.substring(equals + 1);
                if (key.length() > MAX_PROPERTY_LENGTH || value.length() > MAX_PROPERTY_LENGTH
                        || !key.matches("[a-z0-9_.-]+") || !value.matches("[a-z0-9_.:-]+")
                        || properties.putIfAbsent(key, value) != null
                        || properties.size() > MAX_PROPERTIES) {
                    throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC);
                }
            }
        }
        return new SchematicDocument.PaletteEntry(id.toString(), properties);
    }

    private static List<CompoundTag> blockEntityTags(CompoundTag blocks, CompoundTag schematic)
            throws SchematicException {
        Tag tag = blocks.get("BlockEntities");
        if (tag == null) {
            tag = schematic.get("BlockEntities");
        }
        if (tag == null) {
            tag = blocks.get("TileEntities");
        }
        if (tag == null) {
            return List.of();
        }
        if (!(tag instanceof ListTag list)
                || (list.getElementType() != Tag.TAG_COMPOUND && !list.isEmpty())) {
            throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC);
        }
        List<CompoundTag> result = new ArrayList<>(list.size());
        for (Tag element : list) {
            if (!(element instanceof CompoundTag compound)) {
                throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC);
            }
            result.add(compound);
        }
        return result;
    }

    private static int entityCount(CompoundTag schematic) throws SchematicException {
        Tag tag = schematic.get("Entities");
        if (tag == null) {
            return 0;
        }
        if (!(tag instanceof ListTag list)
                || (list.getElementType() != Tag.TAG_COMPOUND && !list.isEmpty())) {
            throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC);
        }
        return list.size();
    }

    private static int requiredInt(CompoundTag tag, String key) throws SchematicException {
        Tag value = tag.get(key);
        if (!(value instanceof NumericTag numeric) || value.getId() != Tag.TAG_INT) {
            throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC);
        }
        return numeric.getAsInt();
    }

    private static int requiredDimension(CompoundTag tag, String key) throws SchematicException {
        Tag value = tag.get(key);
        if (!(value instanceof NumericTag numeric)
                || (value.getId() != Tag.TAG_SHORT && value.getId() != Tag.TAG_INT)) {
            throw new SchematicException(SchematicException.Code.INVALID_SCHEMATIC);
        }
        int dimension = numeric.getAsInt();
        if (dimension <= 0 || dimension > MAX_VOLUME) {
            throw new SchematicException(SchematicException.Code.LIMITS_EXCEEDED);
        }
        return dimension;
    }

    private static int optionalInt(CompoundTag tag, String key) {
        Tag value = tag.get(key);
        return value instanceof NumericTag numeric ? numeric.getAsInt() : 0;
    }

    private static String metadata(CompoundTag schematic, String key) {
        if (!schematic.contains("Metadata", Tag.TAG_COMPOUND)) {
            return "";
        }
        Tag value = schematic.getCompound("Metadata").get(key);
        if (!(value instanceof StringTag stringTag)) {
            return "";
        }
        String result = stringTag.getAsString();
        return result.length() <= 256 ? result : result.substring(0, 256);
    }

    private static boolean isAir(String blockId) {
        for (String airBlock : AIR_BLOCKS) {
            if (airBlock.equals(blockId)) {
                return true;
            }
        }
        return false;
    }
}
