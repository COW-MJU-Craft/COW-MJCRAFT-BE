package com.example.cowmjucraft.domain.order.controller.admin;

import com.example.cowmjucraft.domain.order.dto.request.AdminOrderTrackingInformationUpdateRequestDto;
import com.example.cowmjucraft.domain.order.dto.response.AdminOrderTrackingInformationResponseDto;
import com.example.cowmjucraft.domain.order.dto.response.AdminOrderTrackingUploadResponseDto;
import com.example.cowmjucraft.global.response.ApiResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;

@Tag(name = "Order - Admin", description = "주문 관리자 API")
public interface AdminProjectOrderTrackingControllerDocs {

    @Operation(summary = "주문 운송장 정보 수정", description = "주문 상태와 독립적으로 운송장 정보를 입력, 수정 또는 삭제합니다.")
    ResponseEntity<ApiResult<AdminOrderTrackingInformationResponseDto>> updateTrackingInformation(
            @Parameter(description = "프로젝트 ID", example = "1") Long projectId,
            @Parameter(description = "주문 ID", example = "10") Long orderId,
            @Valid AdminOrderTrackingInformationUpdateRequestDto request
    );

    @Operation(
            summary = "운송장 엑셀 업로드",
            description = """
                    주문 XLSX 다운로드 파일에 운송장만 채워 다시 올리면 운송장을 한꺼번에 등록합니다.
                    첫 줄에서 '주문번호'와 '운송장' 칸을 찾아 그 두 칸만 읽습니다.
                    운송장이 채워진 행은 운송장을 저장하고, 배송 준비 완료(READY_TO_SHIP) 주문을 DELIVERED로 넘깁니다.
                    이미 DELIVERED인 주문은 운송장만 고칩니다. 운송장이 빈 행은 건너뜁니다.
                    처리하지 못한 행은 failures로 돌려주고 나머지 행은 그대로 처리합니다.
                    """
    )
    ResponseEntity<ApiResult<AdminOrderTrackingUploadResponseDto>> uploadTrackingInformation(
            @Parameter(description = "프로젝트 ID", example = "1") Long projectId,
            @Parameter(description = "운송장을 채운 XLSX 파일") MultipartFile file
    );
}
