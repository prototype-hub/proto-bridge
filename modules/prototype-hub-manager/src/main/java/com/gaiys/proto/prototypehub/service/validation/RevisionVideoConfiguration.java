package com.gaiys.proto.prototypehub.service.validation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import com.gaiys.proto.prototypehub.web.info.PrototypePageInfo;
import com.gaiys.proto.prototypehub.web.info.RevisionVideoPoint;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 视频配置唯一规范化边界；纯计算不执行文件或数据库I/O，权威时长由事务内记录提供。 */
public record RevisionVideoConfiguration(
        String title, String description, List<RevisionVideoPoint> points, String pointsJson) {
    public static final int MAX_CONFIG_BYTES = 128 * 1024;

    public static RevisionVideoConfiguration of(
            String title, String description, List<RevisionVideoPoint> points, ObjectMapper json) {
        text(title, 120, true);
        description = text(description, 4000, false);
        if (points == null || points.size() > 100 || points.stream().anyMatch(p -> p == null))
            throw invalid();
        Set<String> ids = new HashSet<>();
        for (var point : points) if (!ids.add(point.id())) throw invalid();
        points =
                points.stream()
                        .sorted(
                                Comparator.comparingLong(RevisionVideoPoint::timeMs)
                                        .thenComparing(RevisionVideoPoint::id))
                        .toList();
        try {
            String encoded = json.writeValueAsString(points);
            int bytes =
                    json.writeValueAsBytes(
                                    Map.of(
                                            "title",
                                            title,
                                            "description",
                                            description,
                                            "points",
                                            points))
                            .length;
            if (bytes > MAX_CONFIG_BYTES) throw invalid();
            return new RevisionVideoConfiguration(title, description, points, encoded);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Unable to encode video configuration", error);
        }
    }

    public void requireDuration(long durationMs) {
        for (var point : points) if (point.timeMs() >= durationMs) throw invalid();
    }

    public void requirePages(List<PrototypePageInfo> pages) {
        Set<String> real = new HashSet<>();
        leafPages(pages, real);
        for (var point : points)
            if (point.pageId() != null && !real.contains(point.pageId()))
                throw PrototypeHubException.missing("page");
    }

    private static void leafPages(List<PrototypePageInfo> pages, Set<String> real) {
        for (var page : pages) {
            // 可打开的HTML父页也有页面身份，只有目录节点不能关联。
            if (!page.folder()) real.add(page.pageId());
            leafPages(page.children(), real);
        }
    }

    public static String text(String value, int maximum, boolean required) {
        if (value == null) {
            if (required) throw invalid();
            return "";
        }
        if (value.length() > maximum || value.indexOf('\0') >= 0) throw invalid();
        if (required
                && value.codePoints()
                        .allMatch(
                                c ->
                                        Character.isWhitespace(c)
                                                || Character.isSpaceChar(c)
                                                || c == 0xfeff)) throw invalid();
        return value;
    }

    public static long expected(String value) {
        if (value == null || !value.matches("0|[1-9][0-9]{0,15}")) throw invalid();
        long expected = Long.parseLong(value);
        if (expected > 9007199254740991L) throw invalid();
        return expected;
    }

    public static String language(String value) {
        if (value == null
                || value.length() > 80
                || !value.matches("[A-Za-z]{2,8}(?:-[A-Za-z0-9]{1,8}){0,8}")) throw invalid();
        return value;
    }

    public static PrototypeHubException invalid() {
        return PrototypeHubException.badRequest(
                "error.prototype-hub.video_invalid", "PROTOTYPE_HUB_VIDEO_INVALID");
    }
}
