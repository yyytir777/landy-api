package com.landy.admin.presentation.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 선택한 grant만 회수한다. 스토어 결제나 다른 grant를 취소하지 않는다. */
public record AdminSubscriptionRevokeRequest(
        @NotBlank @Size(max = 500) String reason) {}
