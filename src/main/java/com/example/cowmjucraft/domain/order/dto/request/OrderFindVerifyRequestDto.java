package com.example.cowmjucraft.domain.order.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

@Schema(description = "주문번호 찾기 — 인증 코드 확인 요청 DTO")
public record OrderFindVerifyRequestDto(

        @NotBlank(message = "email은 필수입니다.")
        @Schema(description = "주문할 때 입력한 이메일", example = "hong@example.com", requiredMode = Schema.RequiredMode.REQUIRED)
        String email,

        @NotBlank(message = "code는 필수입니다.")
        @Schema(description = "메일로 받은 6자리 인증 코드", example = "123456", requiredMode = Schema.RequiredMode.REQUIRED)
        String code
) {
}
