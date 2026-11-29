package com.landy.admin.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminMaintenancePhotoViewResponse;
import com.landy.admin.domain.entity.AdminMaintenancePhoto;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.s3.AdminMaintenancePhotoViewUrlSigner;

/**
 * 열람 가능 여부를 확인한 사진의 고정 버전 열람 URL을 발급한다. DB 트랜잭션 밖에서 호출해 외부 서명 지연이 연결을 붙잡지 않게 한다.
 */
@Component
@RequiredArgsConstructor
public class AdminMaintenancePhotoViewLinkIssuer {

    private final AdminMaintenancePhotoViewUrlSigner adminMaintenancePhotoViewUrlSigner;

    /** 저장소 미설정과 서명 실패를 모두 일시적인 저장소 오류(503)로 바꾼다. 접근 확인은 호출자가 마친 사진만 전달한다. */
    public AdminMaintenancePhotoViewResponse signedView(AdminMaintenancePhoto photo) {
        try {
            return adminMaintenancePhotoViewUrlSigner.sign(photo.getStorageKey(), photo.getObjectVersionId());
        } catch (RuntimeException exception) {
            throw AdminException.of(AdminErrorCode.MAINTENANCE_STORAGE_UNAVAILABLE);
        }
    }
}
