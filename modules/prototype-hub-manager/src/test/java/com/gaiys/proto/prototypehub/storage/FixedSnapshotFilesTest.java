package com.gaiys.proto.prototypehub.storage;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gaiys.proto.prototypehub.configuration.properties.PrototypeHubStorageProperties;
import com.gaiys.proto.prototypehub.entity.PrototypeRevisionEntity;
import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import com.gaiys.proto.prototypehub.service.PrototypeStorageService.UploadPaths;
import com.gaiys.proto.prototypehub.storage.copy.FixedSnapshotFiles;
import com.gaiys.proto.prototypehub.storage.manifest.PrototypeManifest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FixedSnapshotFilesTest {
    @TempDir Path root;
    private final ObjectMapper json = new ObjectMapper();
    private final PrototypeHubStorageProperties properties = new PrototypeHubStorageProperties();
    private static final byte[] HTML =
            "<body>原始 snapshot<script data-prototype-hub-inspector src='/fixed.js'></script></body>"
                    .getBytes(StandardCharsets.UTF_8);

    private String sha(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private PrototypeRevisionEntity source(String path) throws Exception {
        properties.setRoot(root);
        Path site = root.resolve("projects/project/versions/source/site");
        Files.createDirectories(site.resolve("nested"));
        Files.write(site.resolve("nested/entry.html"), HTML);
        var file = new PrototypeManifest.FileEntry(path, HTML.length, sha(HTML), "text/html");
        String manifest =
                json.writeValueAsString(new PrototypeManifest(1, path, List.of(file), List.of()));
        var row = new PrototypeRevisionEntity();
        row.setProjectId("project");
        row.setVersionId("source");
        row.setId("source-rid");
        row.setStoragePath("projects/project/versions/source/site");
        row.setEntryFile(path);
        row.setManifestJson(manifest);
        row.setManifestSha256(sha(manifest.getBytes(StandardCharsets.UTF_8)));
        row.setFileCount(1);
        row.setTotalBytes((long) HTML.length);
        return row;
    }

    private UploadPaths target(String name) throws Exception {
        var directory = Files.createDirectory(root.resolve(name));
        return new UploadPaths(
                directory, directory.resolve("original.zip"), directory.resolve("site"));
    }

    @Test
    void preservesManifestEntryAndEveryByteWithoutReinjectingOrSharing() throws Exception {
        var source = source("nested/entry.html");
        var target = target("candidate");
        var copied = new FixedSnapshotFiles(properties).copy(source, target);
        assertEquals(source.getManifestJson(), copied.json());
        assertEquals(source.getManifestSha256(), copied.sha256());
        assertArrayEquals(HTML, Files.readAllBytes(target.site().resolve("nested/entry.html")));
        Files.writeString(
                root.resolve(source.getStoragePath()).resolve("nested/entry.html"),
                "changed source");
        assertArrayEquals(HTML, Files.readAllBytes(target.site().resolve("nested/entry.html")));
        assertFalse(Files.exists(target.zip()));
    }

    @Test
    void refusesDiskBytesThatNoLongerMatchPublishedManifest() throws Exception {
        var source = source("nested/entry.html");
        byte[] changed = HTML.clone();
        changed[0] = '!';
        Files.write(root.resolve(source.getStoragePath()).resolve("nested/entry.html"), changed);
        assertThrows(
                PrototypeHubException.class,
                () -> new FixedSnapshotFiles(properties).copy(source, target("candidate")));
    }

    @Test
    void refusesSymlinkEvenWhenSizeAndHashWouldMatch() throws Exception {
        var source = source("nested/entry.html");
        var file = root.resolve(source.getStoragePath()).resolve("nested/entry.html");
        Path outside = root.resolve("outside.html");
        Files.write(outside, HTML);
        Files.delete(file);
        Files.createSymbolicLink(file, outside);
        assertThrows(
                PrototypeHubException.class,
                () -> new FixedSnapshotFiles(properties).copy(source, target("candidate")));
    }

    @Test
    void rejectsManifestPathEscapeAndCorruptManifestHash() throws Exception {
        var source = source("../escape.html");
        assertThrows(
                PrototypeHubException.class,
                () -> new FixedSnapshotFiles(properties).copy(source, target("escape")));
        source.setManifestSha256("a".repeat(64));
        assertThrows(
                PrototypeHubException.class,
                () -> new FixedSnapshotFiles(properties).copy(source, target("corrupt")));
        assertFalse(Files.exists(root.resolve("escape.html")));
    }

    @Test
    void enforcesCurrentResourceBudgetAndNeverOverwritesExistingCandidate() throws Exception {
        var source = source("nested/entry.html");
        properties.setMaxExtractedSizeMb(0);
        assertThrows(
                PrototypeHubException.class,
                () -> new FixedSnapshotFiles(properties).copy(source, target("too-big")));
        properties.setMaxExtractedSizeMb(100);
        var target = target("existing");
        Files.createDirectory(target.site());
        Files.writeString(target.site().resolve("owned.txt"), "keep");
        assertThrows(
                java.nio.file.FileAlreadyExistsException.class,
                () -> new FixedSnapshotFiles(properties).copy(source, target));
        assertEquals("keep", Files.readString(target.site().resolve("owned.txt")));
    }
}
