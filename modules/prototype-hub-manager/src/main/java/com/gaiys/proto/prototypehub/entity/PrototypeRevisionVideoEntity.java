package com.gaiys.proto.prototypehub.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import java.sql.JDBCType;
import javax.persistence.Column;
import javax.persistence.GeneratedValue;
import javax.persistence.Id;
import javax.persistence.Index;
import javax.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hswebframework.ezorm.rdb.mapping.annotation.ColumnType;
import org.hswebframework.web.api.crud.entity.Entity;

/** 固定修订的私有视频；原视频字节不可变，时间点与可选字幕共用一个CAS版本。 */
@Getter
@Setter
@Table(
        name = "p_revision_video",
        indexes = {
            @Index(name = "idx_revision_video_revision", columnList = "revision_id,created_at,id"),
            @Index(name = "idx_revision_video_version", columnList = "version_id"),
            @Index(name = "idx_revision_video_project", columnList = "project_id")
        })
@Schema(description = "固定修订私有视频与时间点")
public class PrototypeRevisionVideoEntity implements Entity {
    @Id
    @GeneratedValue(generator = "default_id")
    @Column(name = "id", length = 64, updatable = false)
    @Schema(description = "视频标识")
    private String id;

    @Column(name = "project_id", length = 64, nullable = false)
    @Schema(description = "所属项目标识")
    private String projectId;

    @Column(name = "version_id", length = 64, nullable = false)
    @Schema(description = "所属逻辑版本标识")
    private String versionId;

    @Column(name = "revision_id", length = 64, nullable = false)
    @Schema(description = "所属固定修订标识")
    private String revisionId;

    @Column(name = "title", length = 120, nullable = false)
    @Schema(description = "视频说明标题")
    private String title;

    @Column(name = "description", nullable = false)
    @ColumnType(jdbcType = JDBCType.LONGVARCHAR, javaType = String.class)
    @Schema(description = "视频总体说明")
    private String description;

    @Column(name = "points_json", nullable = false)
    @ColumnType(jdbcType = JDBCType.LONGVARCHAR, javaType = String.class)
    @Schema(description = "按时间排序的视频说明点JSON")
    private String pointsJson;

    @Column(name = "storage_path", length = 512, nullable = false)
    @Schema(description = "原视频在存储根内的相对路径")
    private String storagePath;

    @Column(name = "file_name", length = 255, nullable = false)
    @Schema(description = "原视频文件名，仅用于显示和下载")
    private String fileName;

    @Column(name = "file_size", nullable = false)
    @Schema(description = "原视频文件字节数")
    private Long fileSize;

    @Column(name = "sha256", length = 64, nullable = false)
    @Schema(description = "原视频文件的SHA-256摘要")
    private String sha256;

    @Column(name = "duration_ms", nullable = false)
    @Schema(description = "从原视频容器元数据读取的时长（毫秒）")
    private Long durationMs;

    @Column(name = "caption_storage_path", length = 512)
    @Schema(description = "可选WebVTT字幕在存储根内的相对路径")
    private String captionStoragePath;

    @Column(name = "caption_file_name", length = 255)
    @Schema(description = "可选字幕原始文件名")
    private String captionFileName;

    @Column(name = "caption_size")
    @Schema(description = "可选字幕文件字节数")
    private Long captionSize;

    @Column(name = "caption_sha256", length = 64)
    @Schema(description = "可选字幕文件的SHA-256摘要")
    private String captionSha256;

    @Column(name = "caption_language", length = 80)
    @Schema(description = "可选字幕的语言标签")
    private String captionLanguage;

    @Column(name = "caption_label", length = 80)
    @Schema(description = "可选字幕轨道的显示名称")
    private String captionLabel;

    @Column(name = "config_version", nullable = false)
    @Schema(description = "并发更新的CAS版本")
    private Long configVersion;

    @Column(name = "creator_id", length = 64, nullable = false)
    @Schema(description = "上传视频的内部用户标识")
    private String creatorId;

    @Column(name = "updater_id", length = 64, nullable = false)
    @Schema(description = "最近更新视频说明或字幕的内部用户标识")
    private String updaterId;

    @Column(name = "created_at", nullable = false)
    @Schema(description = "创建时间（Unix毫秒）")
    private Long createdAt;

    @Column(name = "updated_at", nullable = false)
    @Schema(description = "更新时间（Unix毫秒）")
    private Long updatedAt;
}
