package com.landy.core.maintenance.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.core.maintenance.application.MaintenancePhotoStorage;
import com.landy.core.maintenance.domain.entity.MaintenanceRequestPhoto;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoViewResponse;

/** 본인 사진의 접근 권한을 확인하고 고정 버전의 조회 URL을 발급한다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class MaintenancePhotoViewLinkIssuer {

    private final MaintenancePhotoManager maintenancePhotoManager;
    private final MaintenancePhotoStorage maintenancePhotoStorage;

    /**
     * 본인 요청의 첨부 완료 사진인지 확인한 후 저장된 버전의 조회 URL을 발급한다.
     */
    public MaintenancePhotoViewResponse viewUrl(Long userId, Long requestId, Long photoId) {
        MaintenanceRequestPhoto photo = maintenancePhotoManager.findForView(userId, requestId, photoId);
        return signedView(photo);
    }

    /**
     * 첨부에 확정된 객체 버전으로 조회 URL을 요청하고 외부 실패를 저장소 오류로 변환한다. 접근 확인은 호출자가 마친 사진만 전달한다.
     */
    private MaintenancePhotoViewResponse signedView(MaintenanceRequestPhoto photo) {
        try {
            return maintenancePhotoStorage.view(photo.getStorageKey(), photo.getObjectVersionId());
        } catch (RuntimeException exception) {
            throw error(ErrorCode.MAINTENANCE_STORAGE_UNAVAILABLE);
        }
    }

    /**
     * 외부 조회 URL 발급 실패를 공통 업무 예외로 전달한다.
     */
    private BusinessException error(ErrorCode code) {
        return BusinessException.of(code);
    }
}
