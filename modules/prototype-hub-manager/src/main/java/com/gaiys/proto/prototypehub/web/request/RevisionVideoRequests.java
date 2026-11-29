package com.gaiys.proto.prototypehub.web.request;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.gaiys.proto.prototypehub.web.info.RevisionVideoPoint;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.Getter;
import lombok.Setter;

/** 成员视频操作的精确输入；路径拥有修订范围，客户端不能提交身份、文件路径或权威时长。 */
public final class RevisionVideoRequests {
    private RevisionVideoRequests() {}

    public abstract static class Exact {
        @JsonAnySetter
        public void unknown(String field, Object value) {
            throw new IllegalArgumentException("Unknown video request field");
        }
    }

    @Getter
    @Setter
    public static class Query extends Exact {
        @Min(0)
        @Max(10000)
        @JsonDeserialize(using = PageDeliveryRequests.IntegerValue.class)
        private int pageIndex;

        @Min(1)
        @Max(100)
        @JsonDeserialize(using = PageDeliveryRequests.IntegerValue.class)
        private int pageSize = 20;
    }

    @Getter
    @Setter
    public static class Delete extends Exact {
        @NotNull
        @Min(0)
        @Max(9007199254740991L)
        @JsonDeserialize(using = PageDeliveryRequests.LongValue.class)
        private Long expectedVersion;

        @NotBlank
        @Pattern(regexp = "[!-~]{1,128}")
        @JsonDeserialize(using = ApprovalRequests.Text.class)
        private String clientRequestId;
    }

    @Getter
    @Setter
    public static class Update extends Delete {
        @NotNull
        @JsonDeserialize(using = ApprovalRequests.Text.class)
        private String title;

        @JsonDeserialize(using = ApprovalRequests.Text.class)
        private String description;

        @NotNull
        @Size(max = 100)
        @Valid
        private List<@NotNull RevisionVideoPoint> points;
    }
}
