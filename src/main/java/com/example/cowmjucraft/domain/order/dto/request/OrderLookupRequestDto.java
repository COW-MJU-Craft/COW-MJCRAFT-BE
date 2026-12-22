package com.example.cowmjucraft.domain.order.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "비회원 주문 조회 요청 DTO")
public record OrderLookupRequestDto(

        @NotBlank(message = "buyerName은 필수입니다.")
        @Size(max = 100, message = "buyerName은 100자 이하여야 합니다.")
        @Schema(description = "주문자 이름", example = "홍길동", requiredMode = Schema.RequiredMode.REQUIRED)
        String buyerName,

        @NotBlank(message = "orderNo는 필수입니다.")
        @Size(max = 50, message = "orderNo는 50자 이하여야 합니다.")
        @Schema(description = "주문번호 (대소문자 구분 없음)", example = "20261222a7k3q9", requiredMode = Schema.RequiredMode.REQUIRED)
        String orderNo,

        @NotBlank(message = "phoneLast4는 필수입니다.")
        @Pattern(regexp = "\\d{4}", message = "phoneLast4는 숫자 4자리여야 합니다.")
        @Schema(description = "주문자 전화번호 뒷 4자리", example = "5678", requiredMode = Schema.RequiredMode.REQUIRED)
        String phoneLast4
) {
}
