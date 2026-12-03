package com.example.cowmjucraft.domain.recruit.controller.admin;

import com.example.cowmjucraft.domain.recruit.dto.admin.request.ApplicationAccessUnlockRequestDto;
import com.example.cowmjucraft.domain.recruit.dto.admin.response.ApplicationAccessResponseDto;
import com.example.cowmjucraft.domain.recruit.service.admin.ApplicationAccessService;
import com.example.cowmjucraft.global.response.ApiResponse;
import com.example.cowmjucraft.global.response.ApiResult;
import com.example.cowmjucraft.global.response.type.SuccessType;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/application-access")
public class ApplicationAccessController implements ApplicationAccessControllerDocs {

    private final ApplicationAccessService applicationAccessService;

    @Override
    @PostMapping
    public ResponseEntity<ApiResult<ApplicationAccessResponseDto>> unlock(
            @Valid @RequestBody ApplicationAccessUnlockRequestDto request,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization
    ) {
        return ApiResponse.of(SuccessType.SUCCESS, applicationAccessService.unlock(request.pin(), authorization));
    }
}
