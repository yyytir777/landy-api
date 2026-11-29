package com.landy.core.maintenance.implementation;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.domain.entity.MaintenanceRequestPhoto;
import com.landy.core.maintenance.domain.type.MaintenancePhotoStatus;
import com.landy.core.maintenance.domain.type.MaintenanceRequestStatus;
import com.landy.core.maintenance.implementation.assembler.MaintenanceResponseAssembler;
import com.landy.core.maintenance.infra.persistence.MaintenancePhotoRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoResponse;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoUploadCommand;

/** 사진의 첨부 정보와 상태를 DB에 저장한다. S3 호출은 이 서비스 밖에서 수행한다. */
@Component
@RequiredArgsConstructor
@Transactional
public class MaintenancePhotoManager {

    private final MaintenancePhotoRepository maintenancePhotoRepository;
    private final Clock clock;

    /**
     * 소유한 초안을 잠그고 활성 첨부 10개 제한을 확인한 뒤 업로드 자리를 예약한다.
     */
    public MaintenanceRequestPhoto reserveUpload(Long userId, Long requestId, MaintenancePhotoUploadCommand command) {
        MaintenanceRequest lockedRequest = lockedRequest(requestId);
        MaintenanceRequest ownedRequest = requireOwner(lockedRequest, userId);
        requireDraft(ownedRequest);
        List<MaintenanceRequestPhoto> photos = maintenancePhotoRepository.findByRequestIdOrderByPhotoIdAsc(requestId);
        long activePhotoCount = photos.stream()
                .filter(photo -> !photo.isDeleted()
                        && (photo.getStatus() == MaintenancePhotoStatus.UPLOADING
                                || photo.getStatus() == MaintenancePhotoStatus.READY))
                .count();
        if (activePhotoCount >= 10) throw error(ErrorCode.MAINTENANCE_PHOTO_LIMIT_EXCEEDED);
        MaintenanceRequestPhoto newPhoto = MaintenanceRequestPhoto.start(
                requestId,
                userId,
                "maintenance/requests/" + requestId + "/" + UUID.randomUUID(),
                command.contentType(),
                command.sizeBytes());
        return maintenancePhotoRepository.save(newPhoto);
    }

    /**
     * 외부 URL 발급 뒤에도 초안에 쓸 수 있는지 다시 확인하고 만료 시각을 저장한다. 상태가 바뀌었으면 삭제 대기를 기록하고 false를 반환한다.
     */
    public boolean recordUploadUrl(Long userId, Long requestId, Long photoId, Instant expiresAt) {
        MaintenanceRequest request =
                maintenancePhotoRepository.lockParent(requestId).orElse(null);
        MaintenanceRequestPhoto photo =
                maintenancePhotoRepository.findById(photoId).orElseThrow();
        if (!writable(request, userId) || photo.isDeleted() || photo.getStatus() != MaintenancePhotoStatus.UPLOADING) {
            photo.requestPurge(now());
            return false;
        }
        photo.uploadIssued(LocalDateTime.ofInstant(expiresAt, clock.getZone()));
        return true;
    }

    /**
     * 소유권과 업로드 상태를 확인해 저장소 검증 대상을 반환한다. 완료된 사진은 제출 후 재요청도 같은 결과를 받을 수 있게 허용한다.
     */
    @Transactional(readOnly = true)
    public MaintenanceRequestPhoto findForCompletion(Long userId, Long requestId, Long photoId) {
        MaintenanceRequest storedRequest = request(requestId);
        MaintenanceRequest request = requireOwner(storedRequest, userId);
        MaintenanceRequestPhoto photo = requirePhoto(requestId, photoId);
        if (photo.getStatus() == MaintenancePhotoStatus.READY) return photo;
        requireDraft(request);
        if (photo.getStatus() != MaintenancePhotoStatus.UPLOADING || photo.getUploadExpiresAt() == null)
            throw error(ErrorCode.MAINTENANCE_STATE_CONFLICT);
        return photo;
    }

    /** S3 확인 중 요청이 삭제·제출될 수 있으므로 저장 직전에 상태를 다시 확인한다. */
    public MaintenancePhotoResponse completeUpload(Long userId, Long requestId, Long photoId, String versionId) {
        MaintenanceRequest request =
                maintenancePhotoRepository.lockParent(requestId).orElse(null);
        MaintenanceRequestPhoto photo =
                maintenancePhotoRepository.findById(photoId).orElseThrow();
        if (request != null
                && !request.isDeleted()
                && request.getUserId().equals(userId)
                && !photo.isDeleted()
                && photo.getStatus() == MaintenancePhotoStatus.READY) return MaintenanceResponseAssembler.photo(photo);
        if (!writable(request, userId) || photo.isDeleted() || photo.getStatus() != MaintenancePhotoStatus.UPLOADING) {
            photo.requestPurge(now());
            // 삭제 대기 상태를 커밋한 뒤 호출 서비스에서 충돌 오류를 반환한다.
            return null;
        }
        photo.ready(versionId, now());
        return MaintenanceResponseAssembler.photo(photo);
    }

    /**
     * 예약된 업로드의 실패를 부모 잠금 아래 기록한다. 이미 다른 상태로 전환된 사진은 바꾸지 않는다.
     */
    public void rejectUpload(MaintenanceRequestPhoto photo) {
        maintenancePhotoRepository.lockParent(photo.getRequestId());
        Optional<MaintenanceRequestPhoto> rejectionCandidate = maintenancePhotoRepository.findById(photo.getPhotoId());
        rejectionCandidate.ifPresent(storedPhoto -> {
            if (storedPhoto.getStatus() == MaintenancePhotoStatus.UPLOADING) storedPhoto.uploadRejected(now());
        });
    }

    /**
     * 본인 초안의 사진만 첨부에서 제외하고 실제 저장소 삭제를 위한 대기 상태로 남긴다.
     */
    public void delete(Long userId, Long requestId, Long photoId) {
        MaintenanceRequest lockedRequest = lockedRequest(requestId);
        MaintenanceRequest ownedRequest = requireOwner(lockedRequest, userId);
        requireDraft(ownedRequest);
        MaintenanceRequestPhoto photo = requirePhoto(requestId, photoId);
        photo.requestPurge(now());
    }

    /**
     * 요청 소유권을 확인하고 해당 요청의 첨부 완료 사진만 조회 대상으로 반환한다.
     */
    @Transactional(readOnly = true)
    public MaintenanceRequestPhoto findForView(Long userId, Long requestId, Long photoId) {
        MaintenanceRequest request = request(requestId);
        requireOwner(request, userId);
        return requireReady(requestId, photoId);
    }

    /**
     * 삭제되지 않은 첨부 완료 사진을 조회해 상세 화면에 필요한 메타데이터를 반환한다.
     */
    @Transactional(readOnly = true)
    public List<MaintenancePhotoResponse> listReady(Long requestId) {
        List<MaintenanceRequestPhoto> photos = maintenancePhotoRepository.findByRequestIdOrderByPhotoIdAsc(requestId);
        return photos.stream()
                .filter(photo -> !photo.isDeleted() && photo.getStatus() == MaintenancePhotoStatus.READY)
                .map(MaintenanceResponseAssembler::photo)
                .toList();
    }

    /**
     * 완료되지 않은 활성 업로드가 남아 있으면 요청 제출을 막는다. 사진이 없는 초안은 허용한다.
     */
    @Transactional(readOnly = true)
    public void assertReadyForSubmission(Long requestId) {
        List<MaintenanceRequestPhoto> photos = maintenancePhotoRepository.findByRequestIdOrderByPhotoIdAsc(requestId);
        if (photos.stream()
                .anyMatch(photo -> !photo.isDeleted() && photo.getStatus() == MaintenancePhotoStatus.UPLOADING))
            throw error(ErrorCode.MAINTENANCE_PHOTO_UPLOAD_PENDING);
    }

    /**
     * 초안 삭제와 함께 모든 첨부에 동일한 삭제 시각을 남겨 저장소 정리를 이어갈 수 있게 한다.
     */
    public void markForDeletion(Long requestId, LocalDateTime deletedAt) {
        List<MaintenanceRequestPhoto> photos = maintenancePhotoRepository.findByRequestIdOrderByPhotoIdAsc(requestId);
        photos.forEach(photo -> photo.requestPurge(deletedAt));
    }

    /**
     * 사진 접근의 기준이 되는 활성 요청을 조회하고 삭제되었거나 없는 요청은 거절한다.
     */
    private MaintenanceRequest request(Long requestId) {
        return maintenancePhotoRepository
                .findParent(requestId)
                .filter(request -> !request.isDeleted())
                .orElseThrow(() -> error(ErrorCode.MAINTENANCE_REQUEST_NOT_FOUND));
    }

    /**
     * 사진 수량·첨부 상태를 바꾸기 전에 활성 부모 요청을 잠가 요청 변경과 순서를 맞춘다.
     */
    private MaintenanceRequest lockedRequest(Long requestId) {
        return maintenancePhotoRepository
                .lockParent(requestId)
                .filter(request -> !request.isDeleted())
                .orElseThrow(() -> error(ErrorCode.MAINTENANCE_REQUEST_NOT_FOUND));
    }

    /**
     * 요청자의 소유권을 확인해 다른 임대인의 첨부에 접근하지 못하게 한다.
     */
    private MaintenanceRequest requireOwner(MaintenanceRequest request, Long userId) {
        if (!request.getUserId().equals(userId)) throw error(ErrorCode.MAINTENANCE_FORBIDDEN);
        return request;
    }

    /**
     * 사진 첨부 변경은 제출 전 초안에서만 허용한다.
     */
    private void requireDraft(MaintenanceRequest request) {
        if (request.getStatus() != MaintenanceRequestStatus.DRAFT) throw error(ErrorCode.MAINTENANCE_STATE_CONFLICT);
    }

    /**
     * 외부 저장소 호출 중에도 요청이 활성인 본인 초안으로 유지되었는지 확인한다.
     */
    private boolean writable(MaintenanceRequest request, Long userId) {
        return request != null
                && !request.isDeleted()
                && request.getUserId().equals(userId)
                && request.getStatus() == MaintenanceRequestStatus.DRAFT;
    }

    /**
     * 사진이 지정한 요청 소속이고 삭제되지 않았는지 확인해 다른 요청의 사진 ID 사용을 막는다.
     */
    private MaintenanceRequestPhoto requirePhoto(Long requestId, Long photoId) {
        return maintenancePhotoRepository
                .findById(photoId)
                .filter(photo -> photo.getRequestId().equals(requestId) && !photo.isDeleted())
                .orElseThrow(() -> error(ErrorCode.MAINTENANCE_PHOTO_NOT_FOUND));
    }

    /**
     * 조회 가능한 첨부 완료 사진만 반환하고 미완료 사진은 사진 없음으로 처리한다.
     */
    private MaintenanceRequestPhoto requireReady(Long requestId, Long photoId) {
        MaintenanceRequestPhoto photo = requirePhoto(requestId, photoId);
        if (photo.getStatus() != MaintenancePhotoStatus.READY) throw error(ErrorCode.MAINTENANCE_PHOTO_NOT_FOUND);
        return photo;
    }

    /**
     * 사진 상태 변경과 정리 판정에 사용할 현재 시각을 주입된 Clock으로 읽는다.
     */
    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    /**
     * 사진 상태·권한 검사에서 결정한 오류 코드를 공통 업무 예외로 전달한다.
     */
    private BusinessException error(ErrorCode code) {
        return BusinessException.of(code);
    }
}
