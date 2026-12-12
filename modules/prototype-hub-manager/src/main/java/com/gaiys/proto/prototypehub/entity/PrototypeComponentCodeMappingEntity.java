package com.gaiys.proto.prototypehub.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import javax.persistence.Column;
import javax.persistence.Index;
import javax.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hswebframework.web.api.crud.entity.GenericEntity;

/** 成员维护的固定页面组件代码卡；仓库路径和片段仅是文本，不触发磁盘、网络或代码执行。 */
@Getter
@Setter
@Table(
        name = "p_component_code_mapping",
        indexes = {
            @Index(
                    name = "idx_code_mapping_page",
                    columnList = "revision_id,page_id,created_at,id"),
            @Index(name = "idx_code_mapping_version", columnList = "version_id")
        })
@Schema(description = "固定页面组件代码映射卡")
public class PrototypeComponentCodeMappingEntity extends GenericEntity<String> {
    @Column(name = "project_id", length = 64, nullable = false)
    @Schema(description = "所属项目标识")
    private String projectId;

    @Column(name = "version_id", length = 64, nullable = false)
    @Schema(description = "所属逻辑版本标识")
    private String versionId;

    @Column(name = "revision_id", length = 64, nullable = false)
    @Schema(description = "所属不可变修订标识")
    private String revisionId;

    @Column(name = "page_id", length = 64, nullable = false)
    @Schema(description = "固定修订中的页面标识")
    private String pageId;

    @Column(name = "alias", length = 120, nullable = false)
    @Schema(description = "组件代码映射别名")
    private String alias;

    @Column(name = "repository_path", length = 2048, nullable = false)
    @Schema(description = "成员填写的代码仓库路径，仅保存文本")
    private String repositoryPath;

    @Column(name = "repository_url", length = 2048, nullable = false)
    @Schema(description = "成员填写的代码仓库链接，不主动访问")
    private String repositoryUrl;

    @Column(name = "documentation_url", length = 2048, nullable = false)
    @Schema(description = "成员填写的文档链接，不主动访问")
    private String documentationUrl;

    @Column(name = "snippet", length = 16000, nullable = false)
    @Schema(description = "示例代码片段，仅作文本展示")
    private String snippet;

    @Column(name = "framework", length = 120, nullable = false)
    @Schema(description = "框架名称或标识")
    private String framework;

    @Column(name = "framework_version", length = 120, nullable = false)
    @Schema(description = "框架版本文本")
    private String frameworkVersion;

    @Column(name = "description_id", length = 128, nullable = true)
    @Schema(description = "关联的页面元素说明标识，可为空")
    private String descriptionId;

    @Column(name = "description_version", nullable = true)
    @Schema(description = "关联时页面元素说明的并发版本快照")
    private Long descriptionVersion;

    @Column(name = "config_version", nullable = false)
    @Schema(description = "首次创建为零，更新时递增的并发校验版本")
    private Long configVersion;

    @Column(name = "created_at", nullable = false)
    @Schema(description = "映射卡创建时间，Unix毫秒")
    private Long createdAt;

    @Column(name = "updated_at", nullable = false)
    @Schema(description = "映射卡最后更新时间，Unix毫秒")
    private Long updatedAt;
}
