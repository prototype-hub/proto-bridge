package com.gaiys.proto.prototypehub.service.content;

import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.http.codec.multipart.FilePart;

/** Installed importer catalog. Prototype remains available without optional modules. */
public final class PrototypeContentCatalog {
    private static final Pattern TYPE = Pattern.compile("[a-z][a-z0-9_]{0,31}");
    private List<PrototypeContentProvider> providers = List.of();

    public void register(List<PrototypeContentProvider> values) {
        var names = new HashSet<String>();
        names.add("prototype");
        // ui_design occupies the design permission namespace even if its importer is absent.
        names.add("design");
        for (var provider : values) {
            if (!names.add(canonical(provider.projectType()))
                    || !provider.extension().matches("\\.[a-z0-9_-]{1,32}"))
                throw new IllegalStateException("Invalid or duplicate content provider");
        }
        providers = List.copyOf(values);
    }

    /** Stored projects must remain readable when their importer is temporarily absent. */
    public static String canonical(String type) {
        String value = type == null ? "prototype" : type;
        if (!TYPE.matcher(value).matches()) throw invalid();
        return value;
    }

    public static boolean isLegacyPackage(String type) {
        return type == null || "prototype".equals(type) || "ui_design".equals(type);
    }

    public PrototypeContentProvider require(String type) {
        String value = canonical(type);
        if (value.equals("prototype")) return null;
        return providers.stream()
                .filter(p -> p.projectType().equals(value))
                .findFirst()
                .orElseThrow(
                        () ->
                                value.equals("ui_design")
                                        ? new PrototypeHubException(
                                                "error.prototype-hub.content_unavailable",
                                                "PROTOTYPE_HUB_CONTENT_UNAVAILABLE",
                                                409)
                                        : invalid());
    }

    public PrototypeContentProvider validateUpload(String type, FilePart file) {
        var provider = validate(type, file.filename());
        if (provider != null && !provider.acceptsUpload(file))
            throw PrototypeHubException.badRequest(
                    "error.prototype-hub.content_file_required",
                    "PROTOTYPE_HUB_CONTENT_FILE_REQUIRED");
        return provider;
    }

    public PrototypeContentProvider validate(String type, String filename) {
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
        return provider;
    }

    public List<Type> types() {
        var types = new ArrayList<Type>();
        types.add(new Type("prototype", "proto.projectTypePrototype", true));
        boolean design = providers.stream().anyMatch(p -> "ui_design".equals(p.projectType()));
        types.add(new Type("ui_design", "design.projectType", design));
        for (var provider : providers) {
            if (!provider.projectType().equals("ui_design"))
                types.add(new Type(provider.projectType(), provider.labelKey(), true));
        }
        return List.copyOf(types);
    }

    public record Type(String value, String labelKey, boolean available) {}

    public static PrototypeHubException invalid() {
        return PrototypeHubException.badRequest(
                "error.prototype-hub.project_type_invalid", "PROTOTYPE_HUB_PROJECT_TYPE_INVALID");
    }
}
