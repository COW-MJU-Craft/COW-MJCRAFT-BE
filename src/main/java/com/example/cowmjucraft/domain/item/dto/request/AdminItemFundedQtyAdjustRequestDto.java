package com.example.cowmjucraft.domain.item.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

@Schema(description = "공동구매 달성 수량 조정 요청")
public record AdminItemFundedQtyAdjustRequestDto(

        @NotNull
        @Schema(description = "달성 수량 증감량. 양수면 늘리고 음수면 줄인다 (0 불가)", example = "10")
        Integer delta
) {
}
