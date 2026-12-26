package com.example.cowmjucraft.domain.item.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "옵션 값 재고 조정 요청. delta와 unlimited 중 하나만 보낸다.")
public record AdminItemOptionValueStockAdjustRequestDto(

        @Schema(description = "재고 증감량 (0 불가). 수량이 지정된 옵션 값에만 쓸 수 있다", example = "5")
        Integer delta,

        @Schema(description = "true면 무제한으로, false면 수량 지정(0에서 시작)으로 전환한다", example = "true")
        Boolean unlimited
) {
}
