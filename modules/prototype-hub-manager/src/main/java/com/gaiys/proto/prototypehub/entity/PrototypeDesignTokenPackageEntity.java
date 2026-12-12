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

/** 固定修订DTCG包；原字节不可变，来源声明独立CAS维护。 */
@Getter
@Setter
@Table(
        name = "p_design_token_package",
        indexes = {
            @Index(name = "idx_token_package_revision", columnList = "revision_id,created_at,id"),
            @Index(name = "idx_token_package_version", columnList = "version_id"),
            @Index(name = "idx_token_package_project", columnList = "project_id")
        })
@Schema(description = "固定修订私有DTCG规范包")
public class PrototypeDesignTokenPackageEntity implements Entity {
    @Id
    @GeneratedValue(generator = "default_id")
    @Column(name = "id", length = 64, updatable = false)
    @Schema(description = "规范包标识")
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

    @Column(name = "file_name", length = 255, nullable = false)
    @Schema(description = "上传时的原始文件名，仅用于显示和下载")
    private String fileName;

    @Column(name = "file_size", nullable = false)
    @Schema(description = "原始规范包文件字节数")
    private Long fileSize;

    @Column(name = "sha256", length = 64, nullable = false)
    @Schema(description = "原始规范包文件的SHA-256摘要")
    private String sha256;

    @Column(name = "storage_path", length = 512, nullable = false)
    @Schema(description = "规范包在存储根内的相对路径")
    private String storagePath;

    @Column(name = "standard_version", length = 32, nullable = false)
    @Schema(description = "DTCG规范版本")
    private String standardVersion;

    @Column(name = "validator_version", length = 64, nullable = false)
    @Schema(description = "规范包校验器规则版本")
    private String validatorVersion;

    @Column(name = "valid", nullable = false)
    @Schema(description = "DTCG校验是否通过")
    private Boolean valid;

    @Column(name = "token_count", nullable = false)
    @Schema(description = "规范包Token条目数量")
    private Integer tokenCount;

    @Column(name = "group_count", nullable = false)
    @Schema(description = "规范包分组数量")
    private Integer groupCount;

    @Column(name = "issue_count", nullable = false)
    @Schema(description = "规范包校验问题数量")
    private Integer issueCount;

    @Column(name = "report", nullable = false)
    @ColumnType(jdbcType = JDBCType.LONGVARCHAR, javaType = String.class)
    @Schema(description = "结构化校验报告JSON")
    private String report;

    @Column(name = "source_tool", length = 80)
    @Schema(description = "成员填写的来源工具")
    private String sourceTool;

    @Column(name = "source_name", length = 200)
    @Schema(description = "成员填写的来源名称")
    private String sourceName;

    @Column(name = "source_url", length = 2048)
    @Schema(description = "成员填写的来源地址，不作为来源认证")
    private String sourceUrl;

    @Column(name = "source_notes", length = 2000)
    @Schema(description = "成员填写的来源备注")
    private String sourceNotes;

    @Column(name = "config_version", nullable = false)
    @Schema(description = "并发更新的CAS版本")
    private Long configVersion;

    @Column(name = "created_by", length = 64, nullable = false)
    @Schema(description = "创建规范包的内部用户标识")
    private String createdBy;

    @Column(name = "updated_by", length = 64, nullable = false)
    @Schema(description = "最近更新来源声明的内部用户标识")
    private String updatedBy;

    @Column(name = "created_at", nullable = false)
    @Schema(description = "创建时间（Unix毫秒）")
    private Long createdAt;

    @Column(name = "updated_at", nullable = false)
    @Schema(description = "更新时间（Unix毫秒）")
    private Long updatedAt;
}
