package com.gaiys.proto.prototypehub.web.info;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;
import com.gaiys.proto.prototypehub.service.validation.RevisionVideoConfiguration;
import java.util.Set;

/** 视频中的稳定人工时间点；只保存普通文字及显式页面ID，不推断页面或执行内容。 */
public record RevisionVideoPoint(
        String id, long timeMs, String title, String notes, String pageId) {
    private static final Set<String> FIELDS = Set.of("id", "timeMs", "title", "notes", "pageId");

    public RevisionVideoPoint {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,64}") || timeMs < 0)
            throw RevisionVideoConfiguration.invalid();
        RevisionVideoConfiguration.text(title, 120, true);
        notes = RevisionVideoConfiguration.text(notes, 4000, false);
        if (pageId != null
                && (pageId.isBlank() || pageId.length() > 128 || pageId.indexOf('\0') >= 0))
            throw RevisionVideoConfiguration.invalid();
    }

    /** 拒绝未知字段与隐式标量转换，保证持久JSON及HTTP输入使用同一精确形状。 */
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static RevisionVideoPoint from(JsonNode value) {
        if (!value.isObject()) throw RevisionVideoConfiguration.invalid();
        var names = value.fieldNames();
        while (names.hasNext())
            if (!FIELDS.contains(names.next())) throw RevisionVideoConfiguration.invalid();
        JsonNode time = value.get("timeMs");
        if (time == null || !time.isIntegralNumber() || !time.canConvertToLong())
            throw RevisionVideoConfiguration.invalid();
        return new RevisionVideoPoint(
                string(value, "id", false),
                time.longValue(),
                string(value, "title", false),
                string(value, "notes", true),
                string(value, "pageId", true));
    }

    private static String string(JsonNode value, String name, boolean optional) {
        JsonNode node = value.get(name);
        if (optional && (node == null || node.isNull())) return null;
        if (node == null || !node.isTextual()) throw RevisionVideoConfiguration.invalid();
        return node.textValue();
    }
}
