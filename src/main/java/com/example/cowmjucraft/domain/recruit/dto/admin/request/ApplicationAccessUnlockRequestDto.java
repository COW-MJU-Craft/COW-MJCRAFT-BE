package com.example.cowmjucraft.domain.recruit.dto.admin.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record ApplicationAccessUnlockRequestDto(
        @NotBlank
        @Pattern(regexp = "[0-9]{6}", message = "6자리 숫자를 입력해 주세요.")
        String pin
) {
    @Override
    public String toString() {
        return "ApplicationAccessUnlockRequestDto[pin=REDACTED]";
    }
}
