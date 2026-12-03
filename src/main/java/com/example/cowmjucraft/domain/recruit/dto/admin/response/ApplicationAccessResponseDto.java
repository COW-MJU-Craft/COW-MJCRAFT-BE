package com.example.cowmjucraft.domain.recruit.dto.admin.response;

import java.time.Instant;

public record ApplicationAccessResponseDto(String token, Instant expiresAt) {
}
