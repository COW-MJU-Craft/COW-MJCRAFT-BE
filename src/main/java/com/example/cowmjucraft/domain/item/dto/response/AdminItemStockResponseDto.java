package com.example.cowmjucraft.domain.item.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "상품 재고 조정 응답")
public record AdminItemStockResponseDto(

        @Schema(description = "물품 ID", example = "1")
        Long itemId,

        @Schema(description = "조정 후 재고 수량", example = "48")
        Integer stockQty
) {
}
