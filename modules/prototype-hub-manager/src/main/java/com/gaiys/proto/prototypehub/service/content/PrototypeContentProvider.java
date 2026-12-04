package com.gaiys.proto.prototypehub.service.content;

import java.nio.file.Path;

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

    Imported importFiles(Path source, Path site) throws Exception;

    record Imported(String entryFile, String metadataJson) {}
}
