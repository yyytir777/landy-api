package com.landy.admin.application.dto;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 사진 한 장의 짧은 열람 URL과 그 만료 시각(UTC)이다. 만료 시각은 서명 결과가 아니라 발급 시각에 유효 기간을 더한 값이다.
 *
 * <p>OpenAPI schema 이름은 관리자가 공개 응답 타입을 함께 쓰던 때의 이름을 유지한다.
 */
@Schema(name = "MaintenancePhotoViewResponse")
public record AdminMaintenancePhotoViewResponse(String url, Instant expiresAt) {}
