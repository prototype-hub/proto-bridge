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
    private String id;

    @Column(name = "project_id", length = 64, nullable = false)
    private String projectId;

    @Column(name = "version_id", length = 64, nullable = false)
    private String versionId;

    @Column(name = "revision_id", length = 64, nullable = false)
    private String revisionId;

    @Column(name = "title", length = 120, nullable = false)
    private String title;

    @Column(name = "description", nullable = false)
    @ColumnType(jdbcType = JDBCType.LONGVARCHAR, javaType = String.class)
    private String description;

    @Column(name = "points_json", nullable = false)
    @ColumnType(jdbcType = JDBCType.LONGVARCHAR, javaType = String.class)
    private String pointsJson;

    @Column(name = "storage_path", length = 512, nullable = false)
    private String storagePath;

    @Column(name = "file_name", length = 255, nullable = false)
    private String fileName;

    @Column(name = "file_size", nullable = false)
    private Long fileSize;

    @Column(name = "sha256", length = 64, nullable = false)
    private String sha256;

    @Column(name = "duration_ms", nullable = false)
    private Long durationMs;

    @Column(name = "caption_storage_path", length = 512)
    private String captionStoragePath;

    @Column(name = "caption_file_name", length = 255)
    private String captionFileName;

    @Column(name = "caption_size")
    private Long captionSize;

    @Column(name = "caption_sha256", length = 64)
    private String captionSha256;

    @Column(name = "caption_language", length = 80)
    private String captionLanguage;

    @Column(name = "caption_label", length = 80)
    private String captionLabel;

    @Column(name = "config_version", nullable = false)
    private Long configVersion;

    @Column(name = "creator_id", length = 64, nullable = false)
    private String creatorId;

    @Column(name = "updater_id", length = 64, nullable = false)
    private String updaterId;

    @Column(name = "created_at", nullable = false)
    private Long createdAt;

    @Column(name = "updated_at", nullable = false)
    private Long updatedAt;
}
