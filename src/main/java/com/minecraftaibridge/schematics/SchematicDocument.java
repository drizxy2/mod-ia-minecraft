package com.minecraftaibridge.schematics;

import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class SchematicDocument {
    public record Dimensions(int x, int y, int z) {
        public Dimensions {
            if (x <= 0 || y <= 0 || z <= 0) {
                throw new IllegalArgumentException("Schematic dimensions must be positive.");
            }
        }

        public int volume() {
            return Math.multiplyExact(Math.multiplyExact(x, y), z);
        }
    }

    public record PaletteEntry(String blockId, Map<String, String> properties) {
        public PaletteEntry {
            properties = Collections.unmodifiableMap(new TreeMap<>(properties));
        }

        public String stateName() {
            if (properties.isEmpty()) {
                return blockId;
            }
            StringBuilder result = new StringBuilder(blockId).append('[');
            properties.forEach((key, value) -> {
                if (result.charAt(result.length() - 1) != '[') {
                    result.append(',');
                }
                result.append(key).append('=').append(value);
            });
            return result.append(']').toString();
        }
    }

    private final String fileName;
    private final int formatVersion;
    private final int dataVersion;
    private final Dimensions dimensions;
    private final List<PaletteEntry> palette;
    private final int[] paletteIndices;
    private final int[] paletteCounts;
    private final BitSet blockEntityPositions;
    private final int blockEntityCount;
    private final int unlocatedBlockEntityCount;
    private final int entityCount;
    private final int nonAirBlockCount;
    private final String metadataName;
    private final String metadataAuthor;
    private final Map<String, Integer> blockCounts;
    private final String contentSha256;

    SchematicDocument(
            String fileName,
            int formatVersion,
            int dataVersion,
            Dimensions dimensions,
            List<PaletteEntry> palette,
            int[] paletteIndices,
            int[] paletteCounts,
            BitSet blockEntityPositions,
            int blockEntityCount,
            int unlocatedBlockEntityCount,
            int entityCount,
            int nonAirBlockCount,
            String metadataName,
            String metadataAuthor,
            Map<String, Integer> blockCounts,
            String contentSha256
    ) {
        this.fileName = fileName;
        this.formatVersion = formatVersion;
        this.dataVersion = dataVersion;
        this.dimensions = dimensions;
        this.palette = List.copyOf(palette);
        this.paletteIndices = paletteIndices.clone();
        this.paletteCounts = paletteCounts.clone();
        this.blockEntityPositions = (BitSet) blockEntityPositions.clone();
        this.blockEntityCount = blockEntityCount;
        this.unlocatedBlockEntityCount = unlocatedBlockEntityCount;
        this.entityCount = entityCount;
        this.nonAirBlockCount = nonAirBlockCount;
        this.metadataName = metadataName;
        this.metadataAuthor = metadataAuthor;
        this.blockCounts = Collections.unmodifiableMap(new TreeMap<>(blockCounts));
        this.contentSha256 = contentSha256;
    }

    public String fileName() {
        return fileName;
    }

    public int formatVersion() {
        return formatVersion;
    }

    public int dataVersion() {
        return dataVersion;
    }

    public Dimensions dimensions() {
        return dimensions;
    }

    public List<PaletteEntry> palette() {
        return palette;
    }

    public int paletteIndexAt(int linearIndex) {
        return paletteIndices[linearIndex];
    }

    public int paletteUsage(int paletteIndex) {
        return paletteCounts[paletteIndex];
    }

    public boolean hasBlockEntityAt(int linearIndex) {
        return blockEntityPositions.get(linearIndex);
    }

    public int blockEntityCount() {
        return blockEntityCount;
    }

    public int unlocatedBlockEntityCount() {
        return unlocatedBlockEntityCount;
    }

    public int entityCount() {
        return entityCount;
    }

    public int blockCount() {
        return paletteIndices.length;
    }

    public int nonAirBlockCount() {
        return nonAirBlockCount;
    }

    public int uniqueBlockTypes() {
        return blockCounts.size();
    }

    public String metadataName() {
        return metadataName;
    }

    public String metadataAuthor() {
        return metadataAuthor;
    }

    public Map<String, Integer> blockCounts() {
        return blockCounts;
    }

    public String contentSha256() {
        return contentSha256;
    }

    public static int linearIndex(int x, int y, int z, Dimensions dimensions) {
        if (x < 0 || x >= dimensions.x() || y < 0 || y >= dimensions.y()
                || z < 0 || z >= dimensions.z()) {
            throw new IndexOutOfBoundsException("Position is outside schematic bounds.");
        }
        return (y * dimensions.z() + z) * dimensions.x() + x;
    }
}
