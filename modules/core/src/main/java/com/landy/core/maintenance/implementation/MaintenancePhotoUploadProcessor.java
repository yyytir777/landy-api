package com.landy.core.maintenance.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.core.maintenance.application.MaintenancePhotoStorage;
import com.landy.core.maintenance.domain.entity.MaintenanceRequestPhoto;
import com.landy.core.maintenance.domain.type.MaintenancePhotoStatus;
import com.landy.core.maintenance.implementation.assembler.MaintenanceResponseAssembler;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoResponse;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoUploadCommand;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoUploadResponse;

/** 사진 예약·저장소 확인·완료 처리를 연결한다. 외부 호출은 metadata의 독립된 DB 작업이 끝난 뒤 수행한다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class MaintenancePhotoUploadProcessor {

    private final MaintenancePhotoManager maintenancePhotoManager;
    private final MaintenancePhotoStorage maintenancePhotoStorage;
    private final MaintenanceImageValidator maintenanceImageValidator;

    /**
     * 형식 검증과 DB 예약을 마친 뒤 외부 업로드 URL을 발급한다. 발급 실패는 예약 실패로 기록하고 저장소 오류로 전달한다.
     */
    public MaintenancePhotoUploadResponse issueUpload(
            Long userId, Long requestId, MaintenancePhotoUploadCommand command) {
        maintenanceImageValidator.validateIntent(command.contentType(), command.sizeBytes());
        MaintenanceRequestPhoto photo = maintenancePhotoManager.reserveUpload(userId, requestId, command);
        final MaintenancePhotoStorage.UploadDescriptor uploadDescriptor;
        try {
            uploadDescriptor = maintenancePhotoStorage.issueUpload(
                    photo.getStorageKey(), photo.getContentType(), photo.getSizeBytes());
        } catch (RuntimeException exception) {
            maintenancePhotoManager.rejectUpload(photo);
            throw error(ErrorCode.MAINTENANCE_STORAGE_UNAVAILABLE);
        }
        if (!maintenancePhotoManager.recordUploadUrl(
                userId, requestId, photo.getPhotoId(), uploadDescriptor.expiresAt()))
            throw error(ErrorCode.MAINTENANCE_STATE_CONFLICT);
        return new MaintenancePhotoUploadResponse(
                photo.getPhotoId(),
                "PUT",
                uploadDescriptor.url(),
                uploadDescriptor.headers(),
                uploadDescriptor.expiresAt());
    }

    /**
     * 첨부 권한을 확인한 뒤 저장소의 실제 파일을 검증하고 완료 상태를 저장한다. 파일 부재·형식 위반·저장소 장애를 구분해 처리한다.
     */
    public MaintenancePhotoResponse complete(Long userId, Long requestId, Long photoId) {
        MaintenanceRequestPhoto photo = maintenancePhotoManager.findForCompletion(userId, requestId, photoId);
        if (photo.getStatus() == MaintenancePhotoStatus.READY) return MaintenanceResponseAssembler.photo(photo);
        final MaintenancePhotoStorage.VerifiedPhoto verifiedPhoto;
        try {
            verifiedPhoto =
                    maintenancePhotoStorage.verify(photo.getStorageKey(), photo.getContentType(), photo.getSizeBytes());
        } catch (MaintenancePhotoStorage.MissingPhotoException exception) {
            throw error(ErrorCode.MAINTENANCE_PHOTO_INVALID);
        } catch (MaintenancePhotoStorage.InvalidPhotoException exception) {
            maintenancePhotoManager.rejectUpload(photo);
            throw error(ErrorCode.MAINTENANCE_PHOTO_INVALID);
        } catch (RuntimeException exception) {
            throw error(ErrorCode.MAINTENANCE_STORAGE_UNAVAILABLE);
        }
        MaintenancePhotoResponse completedPhoto =
                maintenancePhotoManager.completeUpload(userId, requestId, photoId, verifiedPhoto.versionId());
        if (completedPhoto == null) throw error(ErrorCode.MAINTENANCE_STATE_CONFLICT);
        return completedPhoto;
    }

    /**
     * 업로드 실패나 상태 충돌을 호출자가 처리할 공통 업무 오류로 전달한다.
     */
    private BusinessException error(ErrorCode code) {
        return BusinessException.of(code);
    }
}
