package com.gaiys.proto.prototypehub.service.content;

import java.nio.file.Path;
import org.springframework.http.codec.multipart.FilePart;

/**
 * Optional content importer. Called only on FileWork after project EDIT authorization. Providers
 * own parsing, output validation and a bounded, non-sensitive directory summary.
 *
 * @since 1.0.0
 */
public interface PrototypeContentProvider {
    String projectType();

    String labelKey();

    String extension();

    /** Restrict the source before any bytes are read, e.g. to server-produced snapshots. */
    default boolean acceptsUpload(FilePart file) {
        return true;
    }

    /** Optional menu contributing separate project, version and share permissions for this type. */
    default Menu menu() {
        return null;
    }

    record Menu(String component, String name, String nameEn) {}

    Imported importFiles(Path source, Path site) throws Exception;

    record Imported(String entryFile, String metadataJson) {}
}
