package com.landy.core.maintenance.implementation;

import org.springframework.stereotype.Component;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** 업로드 요청의 허용 형식과 최대 크기만 확인한다. */
@Component
public class MaintenanceImageValidator {

    private static final int MAX_BYTES = 10 * 1024 * 1024;

    /**
     * 업로드 예약 전에 JPEG·PNG·WebP 형식과 0 초과 10MB 이하의 크기인지 확인한다.
     */
    public void validateIntent(String type, Long size) {
        if (size == null
                || size <= 0
                || size > MAX_BYTES
                || !("image/jpeg".equals(type) || "image/png".equals(type) || "image/webp".equals(type)))
            throw invalid();
    }

    /**
     * 사진 업로드 형식·크기 위반을 공통 사진 입력 오류로 전달한다.
     */
    private BusinessException invalid() {
        return BusinessException.of(ErrorCode.MAINTENANCE_PHOTO_INVALID);
    }
}
