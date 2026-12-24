package com.example.cowmjucraft.domain.item.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "옵션 값 재고 조정 응답")
public record AdminItemOptionValueStockResponseDto(

        @Schema(description = "옵션 값 ID", example = "1")
        Long valueId,

        @Schema(description = "조정 후 재고 수량 (null이면 무제한)", example = "15")
        Integer stockQty
) {
}
