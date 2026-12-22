package com.example.cowmjucraft.domain.order.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "관리자 운송장 엑셀 업로드 결과")
public record AdminOrderTrackingUploadResponseDto(

        @Schema(description = "운송장이 저장된 주문 수", example = "12")
        int successCount,

        @Schema(description = "운송장 칸이 비어 있어 건너뛴 행 수", example = "3")
        int skippedCount,

        @Schema(description = "처리하지 못한 행 수", example = "1")
        int failureCount,

        @Schema(description = "처리하지 못한 행 목록")
        List<Failure> failures
) {

    @Schema(description = "처리하지 못한 행")
    public record Failure(

            @Schema(description = "엑셀 행 번호 (제목 줄이 1)", example = "5")
            int rowNumber,

            @Schema(description = "그 행의 주문번호", example = "20261222a7k3q9", nullable = true)
            String orderNo,

            @Schema(description = "실패 사유 코드", example = "INVALID_STATUS")
            AdminOrderTrackingUploadFailureReason reason,

            @Schema(description = "실패 사유 설명", example = "배송 준비 완료 상태의 주문만 발송 처리할 수 있습니다.")
            String message
    ) {
    }
}
