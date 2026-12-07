package com.example.cowmjucraft.domain.recruit.dto.admin.request;

import jakarta.validation.constraints.NotBlank;

public record ApplicationAccessUnlockRequestDto(
        @NotBlank
        String pin
) {
    @Override
    public String toString() {
        return "ApplicationAccessUnlockRequestDto[pin=REDACTED]";
    }
}
