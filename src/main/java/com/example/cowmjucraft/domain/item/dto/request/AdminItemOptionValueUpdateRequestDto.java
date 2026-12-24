package com.example.cowmjucraft.domain.item.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

@Schema(description = "상품 옵션 값 수정 요청. 재고는 받지 않는다 — 옵션 값 재고 조정 API를 사용한다.")
public record AdminItemOptionValueUpdateRequestDto(

        @NotBlank
        @Schema(description = "옵션 값 이름", example = "블랙")
        String name,

        @Min(0)
        @Schema(description = "추가 금액", example = "500")
        int additionalPrice,

        @Min(0)
        @Schema(description = "정렬 순서", example = "0")
        int sortOrder
) {
}
