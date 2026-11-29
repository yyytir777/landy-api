package com.landy.admin.presentation.dto;

import jakarta.validation.constraints.NotNull;

import com.landy.admin.domain.type.AdminSubscriptionEnvironment;

/** 외부 결제를 다시 확인할 환경이다. 실제 확인은 DB queue를 읽는 worker가 맡는다. */
public record AdminSubscriptionReconcileRequest(@NotNull AdminSubscriptionEnvironment environment) {}
