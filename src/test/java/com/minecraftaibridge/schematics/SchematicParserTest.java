package com.minecraftaibridge.schematics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SchematicParserTest {
    private static final String FIXTURE_RESOURCE = "/schematics/sponge-v2.schem.b64";

    @TempDir
    Path temporaryDirectory;

    @Test
    void parsesSpongeVersionTwoFixtureAndRetainsBlockEntityPositions() throws Exception {
        byte[] fixture = fixtureBytes();
        SchematicDocument document = SchematicParser.parse("runtime.schem", fixture);

        assertEquals(2, document.formatVersion());
        assertEquals(3953, document.dataVersion());
        assertEquals(new SchematicDocument.Dimensions(2, 1, 2), document.dimensions());
        assertEquals(4, document.blockCount());
        assertEquals(3, document.nonAirBlockCount());
        assertEquals(3, document.uniqueBlockTypes());
        assertEquals("Runtime Test Fixture", document.metadataName());
        assertEquals("Minecraft AI Bridge", document.metadataAuthor());
        assertEquals(sha256(fixture), document.contentSha256());
        assertEquals(1, document.blockEntityCount());
        assertEquals(0, document.unlocatedBlockEntityCount());
        assertTrue(document.hasBlockEntityAt(3));
        assertEquals(1, document.blockCounts().get("minecraft:stone"));
        assertEquals(1, document.blockCounts().get("minecraft:water"));
        assertEquals(1, document.blockCounts().get("minecraft:chest"));
        assertTrue(document.palette().stream()
                .anyMatch(entry -> entry.stateName().equals("minecraft:water[level=0]")));

        SchematicDocument unknown = SchematicParser.parse("unknown.schem", unknownFixtureBytes());
        assertEquals(1, unknown.blockCounts().get("missingmod:not_real_block"));
    }

    @Test
    void parsesSpongeVersionThreeFixture() throws Exception {
        SchematicDocument document = SchematicParser.parse("runtime-v3.schem", fixtureBytes(
                "/schematics/sponge-v3.schem.b64"
        ));

        assertEquals(3, document.formatVersion());
        assertEquals(3953, document.dataVersion());
        assertEquals(new SchematicDocument.Dimensions(2, 1, 2), document.dimensions());
        assertEquals(3, document.nonAirBlockCount());
        assertEquals(1, document.blockEntityCount());
        assertTrue(document.hasBlockEntityAt(3));
        assertEquals("Runtime Test Fixture v3", document.metadataName());
        assertEquals(sha256(fixtureBytes("/schematics/sponge-v3.schem.b64")), document.contentSha256());
        assertEquals(1, document.blockCounts().get("minecraft:chest"));
    }

    @Test
    void catalogsHashesAndSearchesFilesWithoutParsingUnsupportedFormats() throws Exception {
        byte[] fixture = fixtureBytes();
        Path schematic = temporaryDirectory.resolve("runtime.schem");
        Files.write(schematic, fixture);
        Files.write(temporaryDirectory.resolve("unknown.schem"), unknownFixtureBytes());
        Files.write(temporaryDirectory.resolve("future.litematic"), new byte[]{1, 2, 3});
        SchematicCatalog catalog = new SchematicCatalog(temporaryDirectory);

        SchematicManifest manifest = catalog.info("runtime.schem");
        assertEquals("sponge_schematic_v2", manifest.format());
        assertEquals((long) fixture.length, manifest.sizeBytes());
        assertEquals(sha256(fixture), manifest.sha256());
        assertEquals(new SchematicDocument.Dimensions(2, 1, 2), manifest.dimensions());
        assertEquals(4, manifest.blockCount());
        assertEquals(3, manifest.nonAirBlockCount());
        assertEquals("ready", manifest.status());

        List<SchematicManifest> byMetadata = catalog.search("runtime test");
        assertEquals(List.of("runtime.schem"), byMetadata.stream().map(SchematicManifest::fileName).toList());
        List<SchematicManifest> byMetadataPhrase = catalog.search("Runtime Test Fixture");
        assertEquals(List.of("runtime.schem"), byMetadataPhrase.stream().map(SchematicManifest::fileName).toList());
        List<SchematicManifest> byUnorderedKeywords = catalog.search("fixture runtime");
        assertEquals(List.of("runtime.schem"), byUnorderedKeywords.stream().map(SchematicManifest::fileName).toList());
        List<SchematicManifest> byBlockId = catalog.search("minecraft:chest");
        assertEquals(List.of("runtime.schem"), byBlockId.stream().map(SchematicManifest::fileName).toList());
        assertEquals(
                List.of("unknown.schem"),
                catalog.search("missingmod").stream().map(SchematicManifest::fileName).toList()
        );

        SchematicManifest unsupported = catalog.info("future.litematic");
        assertEquals("unsupported_format", unsupported.status());
        assertEquals("litematic", unsupported.format());
        assertNull(unsupported.dimensions());
        assertNotNull(unsupported.sha256());
        assertEquals(3, catalog.list().size());
    }

    @Test
    void rejectsPathTraversalInvalidFilesAndFilesAboveTheExistingLimit() throws Exception {
        SchematicCatalog catalog = new SchematicCatalog(temporaryDirectory);
        assertThrows(SchematicException.class, () -> catalog.info("..\\outside.schem"));
        assertThrows(SchematicException.class, () -> catalog.readDocument("../outside.schem"));

        Path broken = temporaryDirectory.resolve("broken.schem");
        Files.write(broken, new byte[]{1, 2, 3});
        assertEquals("invalid_schematic", catalog.info("broken.schem").status());
        assertThrows(SchematicException.class, () -> catalog.readDocument("broken.schem"));

        assertThrows(
                SchematicException.class,
                () -> SchematicParser.parse(
                        "large.schem",
                        new byte[SchematicParser.MAX_FILE_BYTES + 1]
                )
        );
        assertFalse(Files.exists(temporaryDirectory.resolve("outside.schem")));
    }

    @Test
    void rejectsASchematicDirectoryThatIsASymbolicLink() throws Exception {
        Path target = temporaryDirectory.resolve("target");
        Files.createDirectory(target);
        Path link = temporaryDirectory.resolve("schematics-link");
        try {
            Files.createSymbolicLink(link, target);
        } catch (IOException | UnsupportedOperationException exception) {
            Assumptions.assumeTrue(false, "Symbolic links are unavailable in this test environment.");
        }

        assertThrows(SchematicException.class, () -> new SchematicCatalog(link).list());
    }

    private static byte[] fixtureBytes() throws IOException {
        return fixtureBytes(FIXTURE_RESOURCE);
    }

    private static byte[] unknownFixtureBytes() throws IOException {
        return fixtureBytes("/schematics/unknown-block.schem.b64");
    }

    private static byte[] fixtureBytes(String resource) throws IOException {
        try (InputStream input = SchematicParserTest.class.getResourceAsStream(resource)) {
            if (input == null) {
                throw new IOException("Schematic test fixture is missing.");
            }
            return Base64.getDecoder().decode(new String(input.readAllBytes()).trim());
        }
    }

    private static String sha256(byte[] bytes) throws NoSuchAlgorithmException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
