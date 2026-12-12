package com.gaiys.proto.prototypehub.storage.paths;

import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

/** 每次解析均校验存储根内的路径及符号链接；不缓存校验结果，实际磁盘读写仍由调用方负责。 */
public final class SafePaths {
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,128}");

    private SafePaths() {}

    public static String id(String value) {
        if (value == null || !ID.matcher(value).matches())
            throw PrototypeHubException.invalidPath();
        return value;
    }

    public static Path within(Path root, String relative) {
        Path base = root.toAbsolutePath().normalize();
        if (relative == null
                || relative.isBlank()
                || relative.indexOf('\\') >= 0
                || relative.indexOf('\0') >= 0
                || Path.of(relative).isAbsolute()) throw PrototypeHubException.invalidPath();
        Path result = base.resolve(relative).normalize();
        if (!result.startsWith(base)) throw PrototypeHubException.invalidPath();
        Path current = base;
        if (Files.isSymbolicLink(current)) throw PrototypeHubException.invalidPath();
        for (Path segment : base.relativize(result)) {
            current = current.resolve(segment);
            if (Files.isSymbolicLink(current)) throw PrototypeHubException.invalidPath();
        }
        return result;
    }

    public static Path project(Path root, String projectId) {
        return within(root, "projects/" + id(projectId));
    }

    public static Path version(Path root, String projectId, String storageId) {
        return within(root, "projects/" + id(projectId) + "/versions/" + id(storageId));
    }

    public static Path storedVersion(Path root, String projectId, String sitePath) {
        // within随后完整检查所有路径段；预期父目录只需词法计算，避免重复探测同一父目录。
        Path versions =
                root.toAbsolutePath()
                        .normalize()
                        .resolve("projects")
                        .resolve(id(projectId))
                        .resolve("versions");
        Path site = within(root, sitePath);
        Path version = site.getParent();
        if (!"site".equals(site.getFileName().toString())
                || version == null
                || !versions.equals(version.getParent())) throw PrototypeHubException.invalidPath();
        id(version.getFileName().toString());
        return version;
    }

    /** 图片独占目录与不可变原型快照分离，文件名固定且不接受上传名称。 */
    public static Path reviewImage(Path root, String projectId, String imagePath) {
        canonicalReviewImagePath(projectId, imagePath);
        return within(root, imagePath);
    }

    public static String canonicalReviewImagePath(String projectId, String imagePath) {
        String prefix = "projects/" + id(projectId) + "/review-images/";
        if (imagePath == null || !imagePath.startsWith(prefix) || !imagePath.endsWith("/image"))
            throw PrototypeHubException.invalidPath();
        String storage = imagePath.substring(prefix.length(), imagePath.length() - 6);
        String canonical = prefix + id(storage) + "/image";
        if (!canonical.equals(imagePath)) throw PrototypeHubException.invalidPath();
        return canonical;
    }

    /** 私有资料文件名固定；客户端文件名从不参与路径解析。 */
    public static Path material(Path root, String projectId, String materialPath) {
        canonicalMaterialPath(projectId, materialPath);
        return within(root, materialPath);
    }

    public static String canonicalMaterialPath(String projectId, String materialPath) {
        String prefix = "projects/" + id(projectId) + "/materials/";
        if (materialPath == null
                || !materialPath.startsWith(prefix)
                || !materialPath.endsWith("/content")) throw PrototypeHubException.invalidPath();
        String storage = materialPath.substring(prefix.length(), materialPath.length() - 8);
        String canonical = prefix + id(storage) + "/content";
        if (!canonical.equals(materialPath)) throw PrototypeHubException.invalidPath();
        return canonical;
    }

    /** 视频和字幕共用不可变视频文件命名空间；原始名称仅用于下载。 */
    public static Path videoFile(Path root, String projectId, String storagePath) {
        canonicalVideoFilePath(projectId, storagePath);
        return within(root, storagePath);
    }

    public static String canonicalVideoFilePath(String projectId, String storagePath) {
        String prefix = "projects/" + id(projectId) + "/videos/";
        if (storagePath == null
                || !storagePath.startsWith(prefix)
                || !storagePath.endsWith("/content")) throw PrototypeHubException.invalidPath();
        String storage = storagePath.substring(prefix.length(), storagePath.length() - 8);
        String canonical = prefix + id(storage) + "/content";
        if (!canonical.equals(storagePath)) throw PrototypeHubException.invalidPath();
        return canonical;
    }

    /** 规范包独立于资料目录，只有服务端随机目录和固定 content 文件。 */
    public static Path designTokenPackage(Path root, String projectId, String storagePath) {
        canonicalDesignTokenPackagePath(projectId, storagePath);
        return within(root, storagePath);
    }

    public static String canonicalDesignTokenPackagePath(String projectId, String storagePath) {
        String prefix = "projects/" + id(projectId) + "/design-token-packages/";
        if (storagePath == null
                || !storagePath.startsWith(prefix)
                || !storagePath.endsWith("/content")) throw PrototypeHubException.invalidPath();
        String storage = storagePath.substring(prefix.length(), storagePath.length() - 8);
        String canonical = prefix + id(storage) + "/content";
        if (!canonical.equals(storagePath)) throw PrototypeHubException.invalidPath();
        return canonical;
    }

    /** 队列只保存规范快照路径；历史别名先按词法归一，实际删除仍须经过 within 的符号链接检查。 */
    public static String canonicalSitePath(String projectId, String sitePath) {
        id(projectId);
        if (sitePath == null
                || sitePath.isBlank()
                || sitePath.indexOf('\\') >= 0
                || sitePath.indexOf('\0') >= 0) throw PrototypeHubException.invalidPath();
        Path site = Path.of(sitePath).normalize();
        if (site.isAbsolute() || site.getNameCount() != 5)
            throw PrototypeHubException.invalidPath();
        String storage = id(site.getName(3).toString());
        String canonical = "projects/" + projectId + "/versions/" + storage + "/site";
        if (!site.equals(Path.of(canonical))) throw PrototypeHubException.invalidPath();
        return canonical;
    }
}
