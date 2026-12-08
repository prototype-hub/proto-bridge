package com.gaiys.proto.prototypehub.web.request;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.Getter;
import lombok.Setter;
import org.hswebframework.ezorm.core.param.Term;

/** 权限范围内的单源搜索；仅接受该来源的白名单分组字段，固定范围与排序由服务端拥有。 */
@Getter
@Setter
@Schema(description = "权限范围内的基础搜索")
public class PrototypeSearchRequest {
    /** 完整用户分组；固定权限与上下文由服务端持有。 */
    private List<Term> terms;

    public enum Type {
        COPY,
        MATERIAL,
        FEEDBACK
    }

    @NotNull
    @Schema(description = "已收录文案、资料元数据或正文、评审消息")
    private Type type;

    @Size(max = 100)
    @Pattern(regexp = "[^\\x00\\p{Cs}]*")
    @Schema(description = "去除首尾空白后的1到100字符字面关键词，不作为SQL或通配符")
    private String keyword;

    @Pattern(regexp = "[A-Za-z0-9_-]{1,64}")
    @Schema(description = "可选项目标识，仅收窄当前授权范围")
    private String projectId;

    @Pattern(regexp = "[A-Za-z0-9_-]{1,64}")
    @Schema(description = "可选逻辑版本标识")
    private String versionId;

    @Pattern(regexp = "[A-Za-z0-9_-]{1,64}")
    @Schema(description = "可选固定修订标识")
    private String revisionId;

    @NotNull
    @Min(0)
    @Max(10000)
    @JsonDeserialize(using = ViewportCheckRequests.IntegerValue.class)
    @Schema(description = "从零计页，默认0")
    private Integer pageIndex = 0;

    @NotNull
    @Min(1)
    @Max(50)
    @JsonDeserialize(using = ViewportCheckRequests.IntegerValue.class)
    @Schema(description = "每页1到50项，默认20")
    private Integer pageSize = 20;

    @JsonIgnore
    @AssertTrue(message = "{error.prototype-hub.query_invalid}")
    public boolean isSearchPresent() {
        return keyword != null && !keyword.isBlank() || terms != null && !terms.isEmpty();
    }

    public void setKeyword(String keyword) {
        this.keyword = keyword == null ? null : keyword.strip();
    }
}
