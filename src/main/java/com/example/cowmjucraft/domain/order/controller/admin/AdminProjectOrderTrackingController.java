package com.example.cowmjucraft.domain.order.controller.admin;

import com.example.cowmjucraft.domain.order.dto.request.AdminOrderTrackingInformationUpdateRequestDto;
import com.example.cowmjucraft.domain.order.dto.response.AdminOrderTrackingInformationResponseDto;
import com.example.cowmjucraft.domain.order.dto.response.AdminOrderTrackingUploadResponseDto;
import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.service.AdminOrderTrackingInformationService;
import com.example.cowmjucraft.domain.order.service.AdminOrderTrackingUploadService;
import com.example.cowmjucraft.global.response.ApiResponse;
import com.example.cowmjucraft.global.response.ApiResult;
import com.example.cowmjucraft.global.response.type.SuccessType;
import jakarta.validation.Valid;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/projects/{projectId}/orders")
public class AdminProjectOrderTrackingController implements AdminProjectOrderTrackingControllerDocs {

    private final AdminOrderTrackingInformationService adminOrderTrackingInformationService;
    private final AdminOrderTrackingUploadService adminOrderTrackingUploadService;

    @PutMapping("/{orderId}/tracking-information")
    @Override
    public ResponseEntity<ApiResult<AdminOrderTrackingInformationResponseDto>> updateTrackingInformation(
            @PathVariable Long projectId,
            @PathVariable Long orderId,
            @Valid @RequestBody AdminOrderTrackingInformationUpdateRequestDto request
    ) {
        return ApiResponse.of(
                SuccessType.SUCCESS,
                adminOrderTrackingInformationService.updateTrackingInformation(
                        projectId,
                        orderId,
                        request.trackingInformation()
                )
        );
    }

    @PostMapping(value = "/tracking-information/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Override
    public ResponseEntity<ApiResult<AdminOrderTrackingUploadResponseDto>> uploadTrackingInformation(
            @PathVariable Long projectId,
            @RequestPart(name = "file", required = false) MultipartFile file
    ) {
        return ApiResponse.of(
                SuccessType.SUCCESS,
                adminOrderTrackingUploadService.upload(projectId, readBytes(file))
        );
    }

    private byte[] readBytes(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new OrderException(OrderErrorType.TRACKING_FILE_INVALID, "file part missing");
        }
        try {
            return file.getBytes();
        } catch (IOException exception) {
            throw new OrderException(OrderErrorType.TRACKING_FILE_INVALID, exception.getMessage());
        }
    }
}
