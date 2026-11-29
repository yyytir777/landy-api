package com.landy.admin.implementation;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminMaintenancePhoto;
import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;
import com.landy.admin.domain.type.AdminMaintenancePhotoStatus;
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminMaintenancePhotoRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceRequestOperationRepository;

/** 운영 화면이 조회할 수 있는 사진을 고른다. 조회 URL 발급은 이 트랜잭션이 끝난 뒤 별도 단계가 수행한다. */
@Component
@RequiredArgsConstructor
public class AdminMaintenancePhotoReader {

    private final AdminMaintenanceRequestOperationRepository adminMaintenanceRequestOperationRepository;
    private final AdminMaintenancePhotoRepository adminMaintenancePhotoRepository;

    /**
     * 운영 조회에는 초안을 노출하지 않고 삭제되지 않은 제출 요청의 첨부 완료 사진만 반환한다. 소유자 탈퇴는 요청 행을 삭제 표시하므로
     * 따로 확인하지 않는다.
     */
    @Transactional(readOnly = true)
    public AdminMaintenancePhoto findViewable(Long requestId, Long photoId) {
        AdminMaintenanceRequestOperation request = adminMaintenanceRequestOperationRepository
                .findByRequestIdAndDeletedAtIsNull(requestId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.MAINTENANCE_REQUEST_NOT_FOUND));
        if (request.getStatus() == AdminMaintenanceRequestStatus.DRAFT)
            throw AdminException.of(AdminErrorCode.MAINTENANCE_REQUEST_NOT_FOUND);
        return adminMaintenancePhotoRepository
                .findById(photoId)
                .filter(photo -> photo.getRequestId().equals(requestId)
                        && !photo.isDeleted()
                        && photo.getStatus() == AdminMaintenancePhotoStatus.READY)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.MAINTENANCE_PHOTO_NOT_FOUND));
    }
}
