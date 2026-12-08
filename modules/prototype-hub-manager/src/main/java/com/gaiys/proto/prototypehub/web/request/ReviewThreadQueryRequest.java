package com.gaiys.proto.prototypehub.web.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import lombok.Getter;
import lombok.Setter;
import org.hswebframework.ezorm.core.param.Term;

/** 页面线程有界分页；仅允许精确状态。 */
@Getter
@Setter
@Schema(description = "页面线程有界分页；仅允许精确状态。")
public class ReviewThreadQueryRequest extends ReviewPageRequest {
    /** 完整用户分组；固定权限与上下文由服务端持有。 */
    private List<Term> terms;

    @Min(0)
    @Max(10000)
    @Schema(description = "零起始页号")
    private int pageIndex = 0;

    @Min(1)
    @Max(100)
    @Schema(description = "每页数量")
    private int pageSize = 20;

    @Pattern(regexp = "open|resolved")
    @Schema(description = "可选精确线程状态")
    private String state;
}
