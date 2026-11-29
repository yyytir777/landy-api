package com.landy.admin.presentation.dto;

import java.time.Instant;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 영구 여부를 명시하며 기간제만 절대 종료 시각을 받는다. 시작 시각과 행위자는 서버가 결정한다. */
public record AdminSubscriptionGrantRequest(
        @NotNull Boolean permanent,
        Instant expiresAt,
        @NotBlank @Size(max = 500) String reason) {}
