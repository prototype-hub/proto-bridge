package com.gaiys.proto.prototypehub.storage.copy;

import com.gaiys.proto.prototypehub.configuration.properties.PrototypeHubStorageProperties;
import com.gaiys.proto.prototypehub.entity.PrototypeRevisionEntity;
import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import com.gaiys.proto.prototypehub.service.PrototypeStorageService.UploadPaths;
import com.gaiys.proto.prototypehub.storage.builder.PrototypeManifestBuilder;
import com.gaiys.proto.prototypehub.storage.paths.SafePaths;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.HexFormat;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 在 FileWork 复制已授权的固定清单；不重新解析入口、注入HTML或共享源目录。 */
@Component
@RequiredArgsConstructor
public class FixedSnapshotFiles {
    private final PrototypeHubStorageProperties properties;

    public PrototypeManifestBuilder.Built copy(PrototypeRevisionEntity source, UploadPaths target)
            throws Exception {
        String json = source.getManifestJson();
        String hash =
                HexFormat.of()
                        .formatHex(
                                MessageDigest.getInstance("SHA-256")
                                        .digest(json.getBytes(StandardCharsets.UTF_8)));
        var manifest = PrototypeManifestBuilder.parse(json);
        if (!hash.equals(source.getManifestSha256())
                || manifest.formatVersion() != 1
                || !manifest.entryFile().equals(source.getEntryFile())
                || manifest.files().size() != source.getFileCount()
                || manifest.files().size() > properties.getMaxZipFiles()) throw invalid();
        var from =
                SafePaths.storedVersion(
                                properties.getRoot(),
                                source.getProjectId(),
                                source.getStoragePath())
                        .resolve("site");
        Files.createDirectory(target.site());
        var seen = new HashSet<String>();
        long total = 0;
        for (var file : manifest.files()) {
            if (!seen.add(file.path())
                    || file.path().length() > 1024
                    || file.size() < 0
                    || file.sha256() == null
                    || !file.sha256().matches("[a-f0-9]{64}")) throw invalid();
            total = Math.addExact(total, file.size());
            if (total > properties.getMaxExtractedSizeBytes()) throw invalid();
            var input = SafePaths.within(from, file.path());
            var output = SafePaths.within(target.site(), file.path());
            if (!Files.isRegularFile(input, LinkOption.NOFOLLOW_LINKS)
                    || Files.size(input) != file.size()) throw invalid();
            Files.createDirectories(output.getParent());
            var digest = MessageDigest.getInstance("SHA-256");
            long copied = 0;
            try (var bytes = Files.newInputStream(input);
                    var destination =
                            Files.newOutputStream(output, StandardOpenOption.CREATE_NEW)) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = bytes.read(buffer)) != -1) {
                    copied = Math.addExact(copied, count);
                    if (copied > file.size()) throw invalid();
                    digest.update(buffer, 0, count);
                    destination.write(buffer, 0, count);
                }
            }
            if (copied != file.size()
                    || !HexFormat.of().formatHex(digest.digest()).equals(file.sha256()))
                throw invalid();
        }
        if (!seen.contains(manifest.entryFile()) || total != source.getTotalBytes())
            throw invalid();
        // Optional content exporters may need the immutable source outside the public site.
        Path original = SafePaths.within(from.getParent(), "original.zip");
        if (Files.exists(original, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(original, LinkOption.NOFOLLOW_LINKS)
                    || Files.size(original) > properties.getMaxUploadSizeBytes()) throw invalid();
            Files.copy(original, target.zip());
        }
        return new PrototypeManifestBuilder.Built(json, hash, manifest.files().size(), total);
    }

    private static PrototypeHubException invalid() {
        return PrototypeHubException.badRequest(
                "error.prototype-hub.manifest_invalid", "PROTOTYPE_HUB_MANIFEST_INVALID");
    }
}
