package com.landy.core.maintenance.application;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.core.maintenance.implementation.MaintenancePhotoManager;
import com.landy.core.maintenance.implementation.MaintenancePhotoUploadProcessor;
import com.landy.core.maintenance.implementation.MaintenancePhotoViewLinkIssuer;
import com.landy.usecases.maintenance.application.MaintenancePhotoUseCase;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoResponse;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoUploadCommand;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoUploadResponse;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoViewResponse;

/** 사진의 업로드·조회·사용자 삭제를 연결한다. 저장소 호출을 포함하므로 전체 트랜잭션을 열지 않는다. */
@Service
@RequiredArgsConstructor
public class MaintenancePhotoService implements MaintenancePhotoUseCase {

    private final MaintenancePhotoManager maintenancePhotoManager;
    private final MaintenancePhotoUploadProcessor maintenancePhotoUploadProcessor;
    private final MaintenancePhotoViewLinkIssuer maintenancePhotoViewLinkIssuer;

    @Override
    public MaintenancePhotoUploadResponse issueUpload(
            Long userId, Long requestId, MaintenancePhotoUploadCommand command) {
        return maintenancePhotoUploadProcessor.issueUpload(userId, requestId, command);
    }

    @Override
    public MaintenancePhotoResponse complete(Long userId, Long requestId, Long photoId) {
        return maintenancePhotoUploadProcessor.complete(userId, requestId, photoId);
    }

    @Override
    public void delete(Long userId, Long requestId, Long photoId) {
        maintenancePhotoManager.delete(userId, requestId, photoId);
    }

    @Override
    public MaintenancePhotoViewResponse viewUrl(Long userId, Long requestId, Long photoId) {
        return maintenancePhotoViewLinkIssuer.viewUrl(userId, requestId, photoId);
    }
}
