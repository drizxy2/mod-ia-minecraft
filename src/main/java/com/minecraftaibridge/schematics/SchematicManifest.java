package com.minecraftaibridge.schematics;

public record SchematicManifest(
        String fileName,
        String format,
        Long sizeBytes,
        String sha256,
        SchematicDocument.Dimensions dimensions,
        Integer blockCount,
        Integer nonAirBlockCount,
        Integer uniqueBlockTypes,
        Integer formatVersion,
        Integer dataVersion,
        String metadataName,
        String metadataAuthor,
        Integer blockEntityCount,
        Integer unlocatedBlockEntityCount,
        Integer entityCount,
        String status
) {
}
