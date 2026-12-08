package com.gaiys.proto.prototypehub.web.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** 续期只使用已有短期凭据；不得记录请求正文或把平台令牌放入原型。 */
public record PreviewSessionRenewRequest(
        @NotBlank @Pattern(regexp = "[a-f0-9]{64}") @Schema(description = "当前运行文件基础地址末段的短期凭据")
                String token) {}
