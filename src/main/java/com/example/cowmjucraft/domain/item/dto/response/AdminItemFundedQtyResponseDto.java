package com.example.cowmjucraft.domain.item.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "공동구매 달성 수량 조정 응답")
public record AdminItemFundedQtyResponseDto(

        @Schema(description = "물품 ID", example = "1")
        Long itemId,

        @Schema(description = "조정 후 달성 수량", example = "40")
        Integer fundedQty
) {
}
