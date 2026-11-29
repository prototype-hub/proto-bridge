package com.gaiys.proto.prototypehub.web.response;

import com.gaiys.proto.prototypehub.web.info.RevisionVideoPoint;
import java.util.List;

/** 已授权固定修订视频的完整配置；只返回安全下载名称与摘要，不暴露私有存储路径或作者身份。 */
public record RevisionVideoResponse(
        String id,
        String projectId,
        String versionId,
        String revisionId,
        String title,
        String description,
        String fileName,
        long fileSize,
        String sha256,
        long durationMs,
        List<RevisionVideoPoint> points,
        Caption caption,
        long configVersion,
        long createdAt,
        long updatedAt) {
    public record Caption(
            String fileName, long fileSize, String sha256, String language, String label) {}
}
