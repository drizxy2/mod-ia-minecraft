package com.minecraftaibridge.schematics;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class SchematicCatalog {
    private static final Set<String> SCHEMATIC_EXTENSIONS =
            Set.of(".schem", ".schematic", ".litematic", ".nbt");
    private static final int MAX_FILE_NAME_LENGTH = 255;
    private static final int MAX_SEARCH_TERM_LENGTH = 128;
    private final Path directory;

    public SchematicCatalog(Path directory) {
        this.directory = directory;
    }

    public List<SchematicManifest> list() throws SchematicException {
        return entries().stream().map(CatalogEntry::manifest).toList();
    }

    public List<SchematicManifest> search(String term) throws SchematicException {
        if (term == null || term.isBlank() || term.length() > MAX_SEARCH_TERM_LENGTH) {
            throw new SchematicException(SchematicException.Code.INVALID_SEARCH_TERM);
        }
        String query = term.strip().toLowerCase(Locale.ROOT);
        List<String> keywords = List.of(query.split("\\s+"));
        return entries().stream()
                .filter(entry -> keywords.stream().allMatch(keyword ->
                        entry.searchTerms().stream().anyMatch(value -> value.contains(keyword))))
                .map(CatalogEntry::manifest)
                .toList();
    }

    public SchematicManifest info(String fileName) throws SchematicException {
        return inspect(fileName).manifest();
    }

    public SchematicDocument readDocument(String fileName) throws SchematicException {
        validateFileName(fileName);
        if (!extensionOf(fileName).equals(".schem")) {
            throw new SchematicException(SchematicException.Code.UNSUPPORTED_FORMAT);
        }
        FileBytes file = readFile(fileName);
        return SchematicParser.parse(fileName, file.bytes());
    }

    private List<CatalogEntry> entries() throws SchematicException {
        Path root = rootDirectory();
        List<CatalogEntry> result = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(root)) {
            for (Path file : files) {
                String fileName = file.getFileName().toString();
                if (!SCHEMATIC_EXTENSIONS.contains(extensionOf(fileName))) {
                    continue;
                }
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                        && !Files.isSymbolicLink(file)) {
                    continue;
                }
                result.add(inspect(root, fileName));
            }
        } catch (IOException exception) {
            throw new SchematicException(SchematicException.Code.SCHEMATICS_DIRECTORY_UNAVAILABLE, exception);
        }
        result.sort((left, right) -> left.manifest().fileName().compareToIgnoreCase(right.manifest().fileName()));
        return List.copyOf(result);
    }

    private CatalogEntry inspect(String fileName) throws SchematicException {
        validateFileName(fileName);
        return inspect(rootDirectory(), fileName);
    }

    private CatalogEntry inspect(Path root, String fileName) throws SchematicException {
        String format = formatOf(fileName);
        Path file = root.resolve(fileName).normalize();
        if (!root.equals(file.getParent())) {
            throw new SchematicException(SchematicException.Code.PATH_OUTSIDE_DIRECTORY);
        }
        if (Files.isSymbolicLink(file)) {
            return blockedEntry(fileName, format, SchematicException.Code.PATH_OUTSIDE_DIRECTORY);
        }
        if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new SchematicException(SchematicException.Code.FILE_NOT_FOUND);
        }
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            return blockedEntry(fileName, format, SchematicException.Code.FILE_NOT_REGULAR);
        }

        try {
            Path realFile = file.toRealPath();
            if (!root.equals(realFile.getParent())) {
                return blockedEntry(fileName, format, SchematicException.Code.PATH_OUTSIDE_DIRECTORY);
            }
            long sizeBytes = Files.size(realFile);
            if (sizeBytes > SchematicParser.MAX_FILE_BYTES) {
                return failedEntry(fileName, format, sizeBytes, null,
                        SchematicException.Code.FILE_TOO_LARGE, Set.of(fileName.toLowerCase(Locale.ROOT)));
            }
            FileBytes fileBytes = readFile(realFile);
            String sha256 = sha256(fileBytes.bytes());
            if (!extensionOf(fileName).equals(".schem")) {
                return unsupportedEntry(fileName, format, fileBytes.sizeBytes(), sha256);
            }
            try {
                SchematicDocument document = SchematicParser.parse(fileName, fileBytes.bytes());
                return readyEntry(fileName, fileBytes, sha256, document);
            } catch (SchematicException exception) {
                return failedEntry(
                        fileName,
                        format,
                        fileBytes.sizeBytes(),
                        sha256,
                        exception.code(),
                        Set.of(fileName.toLowerCase(Locale.ROOT))
                );
            }
        } catch (SchematicException exception) {
            throw exception;
        } catch (IOException exception) {
            throw new SchematicException(SchematicException.Code.FILE_NOT_REGULAR, exception);
        }
    }

    private FileBytes readFile(String fileName) throws SchematicException {
        Path root = rootDirectory();
        Path file = root.resolve(fileName).normalize();
        if (!root.equals(file.getParent())) {
            throw new SchematicException(SchematicException.Code.PATH_OUTSIDE_DIRECTORY);
        }
        return readFile(file);
    }

    private static FileBytes readFile(Path file) throws SchematicException {
        try {
            if (Files.isSymbolicLink(file)) {
                throw new SchematicException(SchematicException.Code.PATH_OUTSIDE_DIRECTORY);
            }
            long size = Files.size(file);
            if (size > SchematicParser.MAX_FILE_BYTES) {
                throw new SchematicException(SchematicException.Code.FILE_TOO_LARGE);
            }
            try (InputStream input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS);
                 ByteArrayOutputStream output = new ByteArrayOutputStream((int) size)) {
                byte[] buffer = new byte[8192];
                int total = 0;
                int read;
                while ((read = input.read(buffer)) != -1) {
                    total += read;
                    if (total > SchematicParser.MAX_FILE_BYTES) {
                        throw new SchematicException(SchematicException.Code.FILE_TOO_LARGE);
                    }
                    output.write(buffer, 0, read);
                }
                return new FileBytes(output.toByteArray(), total);
            }
        } catch (SchematicException exception) {
            throw exception;
        } catch (IOException exception) {
            throw new SchematicException(SchematicException.Code.FILE_NOT_REGULAR, exception);
        }
    }

    private Path rootDirectory() throws SchematicException {
        if (directory == null) {
            throw new SchematicException(SchematicException.Code.SCHEMATICS_DIRECTORY_UNAVAILABLE);
        }
        if (Files.isSymbolicLink(directory)) {
            throw new SchematicException(SchematicException.Code.PATH_OUTSIDE_DIRECTORY);
        }
        try {
            Path root = directory.toRealPath();
            if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
                throw new SchematicException(SchematicException.Code.SCHEMATICS_DIRECTORY_UNAVAILABLE);
            }
            return root;
        } catch (SchematicException exception) {
            throw exception;
        } catch (IOException exception) {
            throw new SchematicException(SchematicException.Code.SCHEMATICS_DIRECTORY_UNAVAILABLE, exception);
        }
    }

    private static void validateFileName(String fileName) throws SchematicException {
        if (fileName == null
                || fileName.isBlank()
                || fileName.length() > MAX_FILE_NAME_LENGTH
                || fileName.equals(".")
                || fileName.equals("..")
                || fileName.contains("/")
                || fileName.contains("\\")
                || fileName.contains(":")
                || fileName.matches(".*[<>\"|?*].*")
                || fileName.matches(".*[ .]$")
                || fileName.chars().anyMatch(character -> character < 0x20 || character == 0x7f)) {
            throw new SchematicException(SchematicException.Code.INVALID_FILE_NAME);
        }
        String stem = fileName.split("\\.", 2)[0];
        if (stem.matches("(?i)CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]")) {
            throw new SchematicException(SchematicException.Code.INVALID_FILE_NAME);
        }
        if (!SCHEMATIC_EXTENSIONS.contains(extensionOf(fileName))) {
            throw new SchematicException(SchematicException.Code.UNSUPPORTED_FORMAT);
        }
    }

    private static String extensionOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot).toLowerCase(Locale.ROOT);
    }

    private static String formatOf(String fileName) {
        return switch (extensionOf(fileName)) {
            case ".schem" -> "sponge_schematic";
            case ".schematic" -> "legacy_schematic";
            case ".litematic" -> "litematic";
            case ".nbt" -> "vanilla_structure";
            default -> "unsupported";
        };
    }

    private static CatalogEntry readyEntry(
            String fileName,
            FileBytes file,
            String sha256,
            SchematicDocument document
    ) {
        Set<String> terms = new LinkedHashSet<>();
        terms.add(fileName.toLowerCase(Locale.ROOT));
        terms.add(document.metadataName().toLowerCase(Locale.ROOT));
        terms.add(document.metadataAuthor().toLowerCase(Locale.ROOT));
        for (SchematicDocument.PaletteEntry entry : document.palette()) {
            terms.add(entry.blockId().toLowerCase(Locale.ROOT));
            terms.add(entry.stateName().toLowerCase(Locale.ROOT));
        }
        SchematicManifest manifest = new SchematicManifest(
                fileName,
                "sponge_schematic_v" + document.formatVersion(),
                file.sizeBytes(),
                sha256,
                document.dimensions(),
                document.blockCount(),
                document.nonAirBlockCount(),
                document.uniqueBlockTypes(),
                document.formatVersion(),
                document.dataVersion(),
                document.metadataName(),
                document.metadataAuthor(),
                document.blockEntityCount(),
                document.unlocatedBlockEntityCount(),
                document.entityCount(),
                "ready"
        );
        return new CatalogEntry(manifest, Set.copyOf(terms));
    }

    private static CatalogEntry unsupportedEntry(String fileName, String format, long sizeBytes, String sha256) {
        return new CatalogEntry(
                new SchematicManifest(
                        fileName, format, sizeBytes, sha256, null, null, null, null,
                        null, null, "", "", null, null, null, "unsupported_format"
                ),
                Set.of(fileName.toLowerCase(Locale.ROOT))
        );
    }

    private static CatalogEntry failedEntry(
            String fileName,
            String format,
            Long sizeBytes,
            String sha256,
            SchematicException.Code code,
            Set<String> terms
    ) {
        return new CatalogEntry(
                new SchematicManifest(
                        fileName, format, sizeBytes, sha256, null, null, null, null,
                        null, null, "", "", null, null, null, code.name().toLowerCase(Locale.ROOT)
                ),
                terms
        );
    }

    private static CatalogEntry blockedEntry(
            String fileName,
            String format,
            SchematicException.Code code
    ) {
        return failedEntry(
                fileName,
                format,
                null,
                null,
                code,
                Set.of(fileName.toLowerCase(Locale.ROOT))
        );
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime.", exception);
        }
    }

    private record FileBytes(byte[] bytes, long sizeBytes) {
    }

    private record CatalogEntry(SchematicManifest manifest, Set<String> searchTerms) {
    }
}
