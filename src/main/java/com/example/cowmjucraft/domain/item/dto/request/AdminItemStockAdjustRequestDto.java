package com.example.cowmjucraft.domain.item.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

@Schema(description = "상품 재고 조정 요청")
public record AdminItemStockAdjustRequestDto(

        @NotNull
        @Schema(description = "재고 증감량. 양수면 늘리고 음수면 줄인다 (0 불가)", example = "-2")
        Integer delta
) {
}
