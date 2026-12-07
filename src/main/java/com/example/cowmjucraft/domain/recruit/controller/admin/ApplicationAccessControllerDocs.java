package com.example.cowmjucraft.domain.recruit.controller.admin;

import com.example.cowmjucraft.domain.recruit.dto.admin.request.ApplicationAccessUnlockRequestDto;
import com.example.cowmjucraft.domain.recruit.dto.admin.response.ApplicationAccessResponseDto;
import com.example.cowmjucraft.global.response.ApiResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;

@Tag(name = "Recruit - Application access (Admin)", description = "지원서 전용 비밀번호 잠금")
public interface ApplicationAccessControllerDocs {

    @Operation(summary = "지원서 잠금 해제", description = "관리자 로그인 후 지원서 전용 비밀번호를 확인합니다. 비밀번호의 앞뒤 공백은 무시합니다. 응답 token을 X-Application-Access 헤더로 전달하면 현재 로그인 토큰으로 10분간 열람할 수 있습니다. 실패 5회 시 최대 10분 차단됩니다.")
    ResponseEntity<ApiResult<ApplicationAccessResponseDto>> unlock(ApplicationAccessUnlockRequestDto request, String authorization);
}
