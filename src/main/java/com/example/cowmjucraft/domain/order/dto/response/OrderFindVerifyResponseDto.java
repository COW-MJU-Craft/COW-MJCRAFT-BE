package com.example.cowmjucraft.domain.order.dto.response;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "주문번호 찾기 — 인증 코드 확인 응답 DTO")
public record OrderFindVerifyResponseDto(
        @Schema(description = "주문 상세를 열 때 X-Order-Find-Token 헤더에 넣는 임시 토큰")
        String accessToken,

        @Schema(description = "임시 토큰 유효 시간(초)", example = "600")
        long expiresInSeconds,

        @ArraySchema(arraySchema = @Schema(description = "이 이메일로 주문한 내역. 최신 주문이 먼저 온다. 없으면 빈 배열"))
        List<OrderSummary> orders
) {

    public record OrderSummary(
            @Schema(description = "주문번호", example = "20261222a7k3q9")
            String orderNo,

            @Schema(description = "주문 시각", example = "2026-12-22T10:00:00")
            LocalDateTime orderedAt,

            @Schema(description = "주문 상태", example = "PENDING_DEPOSIT")
            String status,

            @Schema(description = "대표 상품명 요약", example = "머그컵 외 1건")
            String itemSummary
    ) {
    }
}
