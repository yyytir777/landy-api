package com.landy.admin.application.dto;

import java.time.LocalDateTime;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 관리자 상세에 보이는 첨부 완료 사진의 메타데이터다. 저장소 키나 접근 URL은 담지 않으며 열람 URL은 별도로 발급한다.
 *
 * <p>OpenAPI schema 이름은 관리자가 공개 응답 타입을 함께 쓰던 때의 이름을 유지한다.
 */
@Schema(name = "MaintenancePhotoResponse")
public record AdminMaintenancePhotoResponse(
        Long photoId, String contentType, long sizeBytes, LocalDateTime createdAt) {}
