package com.gaiys.proto.prototypehub.entity;

import com.gaiys.proto.prototypehub.web.info.UsabilityStudyContent.Answer;
import com.gaiys.proto.prototypehub.web.info.UsabilityStudyContent.TaskAnswer;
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

/** 分享访客的同意及本人答卷；不存邮箱/Cookie，撤回保留最小身份标记且清空内容。 */
@Getter
@Setter
@Table(
        name = "p_usability_response",
        indexes = {
            @Index(
                    name = "idx_usability_response_study",
                    columnList = "study_id,status,updated_at,id"),
            @Index(name = "idx_usability_response_version", columnList = "version_id"),
            @Index(name = "idx_usability_response_project", columnList = "project_id"),
            @Index(
                    name = "idx_usability_response_identity",
                    columnList = "share_id,guest_id,verification_level")
        })
@Schema(description = "分享访客的研究同意及本人答卷")
public class PrototypeUsabilityResponseEntity extends GenericEntity<String> {
    @Column(name = "project_id", length = 64, nullable = false)
    @Schema(description = "所属项目标识")
    private String projectId;

    @Column(name = "version_id", length = 64, nullable = false)
    @Schema(description = "所属逻辑版本标识")
    private String versionId;

    @Column(name = "revision_id", length = 64, nullable = false)
    @Schema(description = "所属固定修订标识")
    private String revisionId;

    @Column(name = "study_id", length = 64, nullable = false)
    @Schema(description = "所属研究标识")
    private String studyId;

    @Column(name = "share_id", length = 64, nullable = false)
    @Schema(description = "参与研究所用的分享标识")
    private String shareId;

    @Column(name = "guest_id", length = 64, nullable = false)
    @Schema(description = "分享访客标识，不保存邮箱或Cookie")
    private String guestId;

    @Column(name = "verification_level", length = 16, nullable = false)
    @Schema(description = "访客验证级别，与访客标识共同确定答卷归属")
    private String verificationLevel;

    @Column(name = "content_version", nullable = false)
    @Schema(description = "答卷绑定的研究内容版本")
    private Long contentVersion;

    @Column(name = "status", length = 16, nullable = false)
    @Schema(description = "答卷状态：draft、submitted或withdrawn")
    private String status;

    @Column(name = "consented_at", nullable = false)
    @Schema(description = "同意参与研究的时间（Unix毫秒）")
    private Long consentedAt;

    @Column(name = "task_answers", nullable = false)
    @JsonCodec
    @ColumnType(jdbcType = JDBCType.LONGVARCHAR, javaType = String.class)
    @Schema(description = "研究任务作答记录JSON")
    private List<TaskAnswer> taskAnswers;

    @Column(name = "answers", nullable = false)
    @JsonCodec
    @ColumnType(jdbcType = JDBCType.LONGVARCHAR, javaType = String.class)
    @Schema(description = "研究问题作答记录JSON")
    private List<Answer> answers;

    @Column(name = "feedback", length = 2000, nullable = false)
    @Schema(description = "参与者补充反馈，撤回时清空")
    private String feedback;

    @Column(name = "config_version", nullable = false)
    @Schema(description = "并发更新的CAS版本")
    private Long configVersion;

    @Column(name = "submitted_at")
    @Schema(description = "答卷提交时间（Unix毫秒），未提交或已撤回时为空")
    private Long submittedAt;

    @Column(name = "created_at", nullable = false)
    @Schema(description = "创建时间（Unix毫秒）")
    private Long createdAt;

    @Column(name = "updated_at", nullable = false)
    @Schema(description = "更新时间（Unix毫秒）")
    private Long updatedAt;
}
