package com.gaiys.proto.prototypehub.web.response;

/** 所有视频写入的非空回执包络；原键重放返回当前状态或missing，永不复活已删除视频。 */
public record RevisionVideoMutationResponse(
        String id, String outcome, RevisionVideoResponse current) {}
