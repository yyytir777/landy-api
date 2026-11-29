package com.landy.usecases.maintenance.application.dto;

/** 사진 업로드 의도. HTTP 검증과 별개로 저장소 정책은 application에서 검증한다. */
public record MaintenancePhotoUploadCommand(String contentType, Long sizeBytes) {}
