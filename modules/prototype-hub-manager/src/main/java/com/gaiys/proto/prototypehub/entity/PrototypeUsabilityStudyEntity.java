package com.gaiys.proto.prototypehub.entity;

import com.gaiys.proto.prototypehub.web.info.UsabilityStudyContent.Question;
import com.gaiys.proto.prototypehub.web.info.UsabilityStudyContent.Task;
import io.swagger.v3.oas.annotations.media.Schema;
import java.sql.JDBCType;
import java.util.List;
import javax.persistence.Column;
import javax.persistence.Index;
import javax.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hswebframework.ezorm.rdb.mapping.annotation.ColumnType;
import org.hswebframework.ezorm.rdb.mapping.annotation.JsonCodec;
import org.hswebframework.web.api.crud.entity.GenericEntity;

/** 固定修订的人工研究定义；首次开放后冻结题目，状态与CAS独立于内容版本。 */
@Getter
@Setter
@Table(
        name = "p_usability_study",
        indexes = {
            @Index(name = "idx_usability_study_revision", columnList = "revision_id,updated_at,id"),
            @Index(name = "idx_usability_study_version", columnList = "version_id"),
            @Index(name = "idx_usability_study_project", columnList = "project_id")
        })
@Schema(description = "固定修订的人工可用性研究定义")
public class PrototypeUsabilityStudyEntity extends GenericEntity<String> {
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
    @Schema(description = "研究标题")
    private String title;

    @Column(name = "introduction", length = 4000, nullable = false)
    @Schema(description = "研究介绍")
    private String introduction;

    @Column(name = "consent_text", length = 4000, nullable = false)
    @Schema(description = "向参与者展示的同意声明")
    private String consentText;

    @Column(name = "tasks", nullable = false)
    @JsonCodec
    @ColumnType(jdbcType = JDBCType.LONGVARCHAR, javaType = String.class)
    @Schema(description = "研究任务定义JSON")
    private List<Task> tasks;

    @Column(name = "questions", nullable = false)
    @JsonCodec
    @ColumnType(jdbcType = JDBCType.LONGVARCHAR, javaType = String.class)
    @Schema(description = "研究问题定义JSON")
    private List<Question> questions;

    @Column(name = "state", length = 16, nullable = false)
    @Schema(description = "研究状态：draft、open或closed")
    private String state;

    @Column(name = "content_version")
    @Schema(description = "首次开放时冻结的研究内容版本，草稿阶段为空")
    private Long contentVersion;

    @Column(name = "config_version", nullable = false)
    @Schema(description = "并发更新的CAS版本")
    private Long configVersion;

    @Column(name = "created_by", length = 64, nullable = false)
    @Schema(description = "创建研究的内部用户标识")
    private String createdBy;

    @Column(name = "updated_by", length = 64, nullable = false)
    @Schema(description = "最近更新研究的内部用户标识")
    private String updatedBy;

    @Column(name = "created_at", nullable = false)
    @Schema(description = "创建时间（Unix毫秒）")
    private Long createdAt;

    @Column(name = "updated_at", nullable = false)
    @Schema(description = "更新时间（Unix毫秒）")
    private Long updatedAt;
}
