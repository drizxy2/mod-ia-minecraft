package com.minecraftaibridge.schematics;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

public final class SchematicMaterials {
    private static final int MAX_DIAGNOSTICS = 100;
    private static final int MAX_MATERIALS = 100;

    public record UnknownBlock(String blockId, int count) {
    }

    public record PaletteAssessment(
            String stateName,
            String itemId,
            boolean liquid,
            boolean blockEntity,
            boolean noPlacementItem,
            boolean invalidProperties
    ) {
    }

    public record Preparation(List<UnknownBlock> unknownBlocks, List<PaletteAssessment> assessments) {
        public Preparation {
            unknownBlocks = List.copyOf(unknownBlocks);
            assessments = List.copyOf(assessments);
        }
    }

    public record MaterialLine(String itemId, int required, int inventoryCount, String blocks) {
    }

    public record Report(
            List<MaterialLine> materials,
            int materialsOmitted,
            List<String> attention,
            int attentionCount,
            int attentionOmitted,
            boolean inventoryAvailable
    ) {
        public Report {
            materials = List.copyOf(materials);
            attention = List.copyOf(attention);
        }
    }

    private static final class MaterialRequirement {
        private int required;
        private final Map<String, Integer> blocks = new TreeMap<>();

        private void add(String blockState, int count) {
            required += count;
            blocks.merge(blockState, count, Integer::sum);
        }

        private String blockSummary() {
            return blocks.entrySet().stream()
                    .map(entry -> entry.getKey() + " x" + entry.getValue())
                    .reduce((left, right) -> left + ", " + right)
                    .orElse("");
        }
    }

    private SchematicMaterials() {
    }

    public static Preparation prepare(
            SchematicDocument document,
            Registry<Block> blockRegistry,
            Registry<Item> itemRegistry
    ) {
        Map<String, Block> blocks = new TreeMap<>();
        List<UnknownBlock> unknownBlocks = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : document.blockCounts().entrySet()) {
            ResourceLocation id = ResourceLocation.tryParse(entry.getKey());
            Optional<Block> block = id == null ? Optional.empty() : blockRegistry.getOptional(id);
            if (block.isEmpty()) {
                unknownBlocks.add(new UnknownBlock(entry.getKey(), entry.getValue()));
            } else {
                blocks.put(entry.getKey(), block.get());
            }
        }
        if (!unknownBlocks.isEmpty()) {
            return new Preparation(unknownBlocks, List.of());
        }

        List<PaletteAssessment> assessments = new ArrayList<>(document.palette().size());
        for (int paletteIndex = 0; paletteIndex < document.palette().size(); paletteIndex++) {
            SchematicDocument.PaletteEntry entry = document.palette().get(paletteIndex);
            if (document.paletteUsage(paletteIndex) == 0 || isAir(entry.blockId())) {
                assessments.add(new PaletteAssessment(entry.stateName(), "minecraft:air", false, false, true, false));
                continue;
            }
            Block block = blocks.get(entry.blockId());
            BlockState state = block.defaultBlockState();
            boolean invalidProperties = false;
            for (Map.Entry<String, String> propertyValue : entry.properties().entrySet()) {
                Property<?> property = block.getStateDefinition().getProperty(propertyValue.getKey());
                if (property == null) {
                    invalidProperties = true;
                    continue;
                }
                BlockState updated = setProperty(state, property, propertyValue.getValue());
                if (updated == null) {
                    invalidProperties = true;
                } else {
                    state = updated;
                }
            }
            assessments.add(new PaletteAssessment(
                    entry.stateName(),
                    itemRegistry.getKey(block.asItem()).toString(),
                    !state.getFluidState().isEmpty(),
                    state.hasBlockEntity(),
                    block.asItem() == Items.AIR,
                    invalidProperties
            ));
        }
        return new Preparation(List.of(), assessments);
    }

    public static Report analyze(
            SchematicDocument document,
            Preparation preparation,
            Map<String, Integer> inventory,
            boolean inventoryAvailable
    ) {
        if (!preparation.unknownBlocks().isEmpty()
                || preparation.assessments().size() != document.palette().size()) {
            throw new IllegalArgumentException("Materials cannot be calculated for an unresolved schematic palette.");
        }

        Map<String, MaterialRequirement> materials = new TreeMap<>();
        for (int paletteIndex = 0; paletteIndex < preparation.assessments().size(); paletteIndex++) {
            int count = document.paletteUsage(paletteIndex);
            PaletteAssessment assessment = preparation.assessments().get(paletteIndex);
            if (count == 0 || isAir(document.palette().get(paletteIndex).blockId())) {
                continue;
            }
            if (!assessment.noPlacementItem()) {
                materials.computeIfAbsent(assessment.itemId(), ignored -> new MaterialRequirement())
                        .add(assessment.stateName(), count);
            }
        }

        List<String> attention = new ArrayList<>();
        int attentionCount = 0;
        int width = document.dimensions().x();
        int length = document.dimensions().z();
        for (int index = 0; index < document.blockCount(); index++) {
            int paletteIndex = document.paletteIndexAt(index);
            PaletteAssessment assessment = preparation.assessments().get(paletteIndex);
            if (isAir(document.palette().get(paletteIndex).blockId())) {
                continue;
            }
            List<String> reasons = new ArrayList<>(4);
            if (assessment.invalidProperties()) {
                reasons.add("invalid_state_properties");
            }
            if (assessment.liquid()) {
                reasons.add("liquid");
            }
            if (assessment.blockEntity() || document.hasBlockEntityAt(index)) {
                reasons.add("block_entity");
            }
            if (assessment.noPlacementItem()) {
                reasons.add("no_placement_item");
            }
            if (reasons.isEmpty()) {
                continue;
            }
            attentionCount++;
            if (attention.size() < MAX_DIAGNOSTICS) {
                int x = index % width;
                int z = (index / width) % length;
                int y = index / (width * length);
                attention.add(
                        "Needs attention: " + assessment.stateName() + " at "
                                + x + "," + y + "," + z + " (" + String.join(", ", reasons) + ")."
                );
            }
        }

        List<MaterialLine> materialLines = materials.entrySet().stream()
                .limit(MAX_MATERIALS)
                .map(entry -> new MaterialLine(
                        entry.getKey(),
                        entry.getValue().required,
                        inventory.getOrDefault(entry.getKey(), 0),
                        entry.getValue().blockSummary()
                ))
                .toList();
        return new Report(
                materialLines,
                materials.size() - materialLines.size(),
                attention,
                attentionCount,
                attentionCount - attention.size(),
                inventoryAvailable
        );
    }

    private static <T extends Comparable<T>> BlockState setProperty(
            BlockState state,
            Property<T> property,
            String value
    ) {
        return property.getValue(value).map(parsed -> state.setValue(property, parsed)).orElse(null);
    }

    private static boolean isAir(String blockId) {
        return blockId.equals("minecraft:air")
                || blockId.equals("minecraft:cave_air")
                || blockId.equals("minecraft:void_air");
    }
}
