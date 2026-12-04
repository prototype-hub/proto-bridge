package com.gaiys.proto.prototypehub.service.content;

import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import java.util.List;
import java.util.Locale;

/** Installed importer catalog. Prototype remains available without optional modules. */
public final class PrototypeContentCatalog {
    private List<PrototypeContentProvider> providers = List.of();

    public void register(List<PrototypeContentProvider> values) {
        providers = List.copyOf(values);
    }

    public static String canonical(String type) {
        String value = type == null ? "prototype" : type;
        if (!value.equals("prototype") && !value.equals("ui_design")) throw invalid();
        return value;
    }

    public PrototypeContentProvider require(String type) {
        String value = canonical(type);
        if (value.equals("prototype")) return null;
        return providers.stream()
                .filter(p -> p.projectType().equals(value))
                .findFirst()
                .orElseThrow(
                        () ->
                                new PrototypeHubException(
                                        "error.prototype-hub.content_unavailable",
                                        "PROTOTYPE_HUB_CONTENT_UNAVAILABLE",
                                        409));
    }

    public void validate(String type, String filename) {
        var provider = require(type);
        String extension = provider == null ? ".zip" : provider.extension();
        if (filename == null || !filename.toLowerCase(Locale.ROOT).endsWith(extension)) {
            if (provider == null)
                throw PrototypeHubException.badRequest(
                        "error.prototype-hub.zip_required", "PROTOTYPE_HUB_ZIP_REQUIRED");
            throw PrototypeHubException.badRequest(
                    "error.prototype-hub.content_file_required",
                    "PROTOTYPE_HUB_CONTENT_FILE_REQUIRED");
        }
    }

    public List<Type> types() {
        return List.of(
                new Type("prototype", "proto.projectTypePrototype", true),
                new Type(
                        "ui_design",
                        "design.projectType",
                        providers.stream().anyMatch(p -> p.projectType().equals("ui_design"))));
    }

    public record Type(String value, String labelKey, boolean available) {}

    public static PrototypeHubException invalid() {
        return PrototypeHubException.badRequest(
                "error.prototype-hub.project_type_invalid", "PROTOTYPE_HUB_PROJECT_TYPE_INVALID");
    }
}
