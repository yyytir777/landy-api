package com.landy.core.maintenance.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.maintenance.domain.entity.MaintenanceQuote;
import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.domain.entity.MaintenanceVendor;
import com.landy.core.maintenance.domain.type.MaintenanceCloseReason;
import com.landy.core.maintenance.domain.type.MaintenanceRequestStatus;
import com.landy.core.maintenance.domain.type.MaintenanceVendorStatus;
import com.landy.core.maintenance.domain.vo.MaintenanceDraftData;
import com.landy.core.maintenance.domain.vo.MaintenanceValidation;
import com.landy.core.maintenance.infra.persistence.MaintenanceQuoteRepository;
import com.landy.core.maintenance.infra.persistence.MaintenanceRequestRepository;
import com.landy.core.maintenance.infra.persistence.MaintenanceVendorRepository;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.maintenance.application.dto.MaintenanceDraftCommand;

/** 견적 요청을 잠근 상태에서 임대인의 초안 수정과 제출 상태 변경을 처리한다. */
@Component
@RequiredArgsConstructor
@Transactional
public class MaintenanceRequestManager {

    private final MaintenanceRequestRepository maintenanceRequestRepository;
    private final MaintenanceQuoteRepository maintenanceQuoteRepository;
    private final MaintenanceVendorRepository maintenanceVendorRepository;
    private final PropertyRepository propertyRepository;
    private final MaintenancePhotoManager maintenancePhotoManager;
    private final Clock clock;
    private final UserRepository userRepository;

    /**
     * 활성 사용자 잠금으로 탈퇴와 순서를 맞추고 연결 건물의 소유권을 확인한 뒤 새 초안을 저장한다.
     */
    public Long create(Long userId, MaintenanceDraftCommand command) {
        MaintenanceDraftData draftData = MaintenanceCommandMapper.toDomain(command);
        // 회원 탈퇴도 데이터 일괄 삭제 전에 사용자를 잠그므로, 초안 생성과 탈퇴가 동시에 진행되지 않게 한다.
        userRepository
                .findActiveByUserIdForUpdate(userId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.USER_NOT_FOUND));
        validateProperty(userId, draftData.propertyId());
        MaintenanceRequest draftRequest = MaintenanceRequest.createDraft(userId, draftData);
        MaintenanceRequest savedRequest = maintenanceRequestRepository.save(draftRequest);
        return savedRequest.getRequestId();
    }

    /**
     * 본인 초안을 잠근 뒤 새로 연결할 건물의 소유권을 확인하고 초안 내용을 교체한다.
     */
    public void replace(Long userId, Long requestId, MaintenanceDraftCommand command) {
        MaintenanceDraftData draftData = MaintenanceCommandMapper.toDomain(command);
        MaintenanceRequest request = owned(userId, requestId);
        validateProperty(userId, draftData.propertyId());
        request.replaceDraft(draftData);
    }
    /** 제출 시 요청 내용을 확정하고, 동시에 재시도해도 업체별 견적은 한 번만 생성한다. */
    public void submit(Long userId, Long requestId) {
        MaintenanceRequest request = owned(userId, requestId);
        if (request.getStatus() != MaintenanceRequestStatus.DRAFT) {
            expireIfOverdue(request, LocalDateTime.now(clock));
            return;
        }
        validateProperty(userId, request.getPropertyId());
        maintenancePhotoManager.assertReadyForSubmission(requestId);
        List<MaintenanceVendor> selectedVendors =
                maintenanceVendorRepository.findByVendorIdInAndStatusAndDeletedAtIsNull(
                        request.getDraftVendorIds(), MaintenanceVendorStatus.ACTIVE);
        MaintenanceValidation.require(request.getCategory() != null
                && selectedVendors.size() == request.getDraftVendorIds().size()
                && selectedVendors.stream()
                        .allMatch(vendor -> vendor.getCategories().contains(request.getCategory())));
        List<MaintenanceQuote> pendingQuotes = selectedVendors.stream()
                .sorted(Comparator.comparing(MaintenanceVendor::getVendorId))
                .map(vendor -> MaintenanceQuote.createPending(requestId, vendor.getVendorId(), vendor.getName()))
                .toList();
        maintenanceQuoteRepository.saveAll(pendingQuotes);
        request.submit(LocalDateTime.now(clock));
    }

    /**
     * 본인 초안을 삭제하고 첨부도 같은 삭제 시각으로 정리 대기 상태에 둔다.
     */
    public void delete(Long userId, Long requestId) {
        MaintenanceRequest request = owned(userId, requestId);
        LocalDateTime now = LocalDateTime.now(clock);
        request.deleteDraft(now);
        maintenancePhotoManager.markForDeletion(requestId, now);
    }
    /** 마감과 견적 응답 등록은 같은 요청을 잠그므로, 마감 이후 응답이 등록되지 않게 한다. */
    public void close(Long userId, Long requestId) {
        MaintenanceRequest request = owned(userId, requestId);
        request.close(MaintenanceCloseReason.MANUAL, LocalDateTime.now(clock));
        closeQuotes(request);
    }

    /**
     * 아직 닫히지 않은 요청의 기한이 지났으면 요청과 미응답 견적을 함께 종료한다. 제출 재시도와 정기 만료가 같은 전이를 쓰며,
     * 호출자는 요청 행을 먼저 잠그고 잠금 뒤의 상태를 넘긴다.
     */
    public void expireIfOverdue(MaintenanceRequest request, LocalDateTime now) {
        if (request.getStatus() != MaintenanceRequestStatus.CLOSED && request.isDeadlineReached(now)) {
            request.close(MaintenanceCloseReason.DEADLINE, now);
            closeQuotes(request);
        }
    }

    /**
     * 요청의 마감 사유를 미응답 견적에 반영하고 이미 받은 회신은 유지한다.
     */
    private void closeQuotes(MaintenanceRequest request) {
        List<MaintenanceQuote> quotes =
                maintenanceQuoteRepository.findByRequestIdAndDeletedAtIsNullOrderByQuoteIdAsc(request.getRequestId());
        quotes.forEach(quote -> quote.closeUnanswered(request.getCloseReason()));
    }

    /**
     * 변경 대상인 활성 요청을 잠근 뒤 소유권을 확인해 다른 임대인의 요청 수정을 막는다.
     */
    private MaintenanceRequest owned(Long userId, Long requestId) {
        MaintenanceRequest request = maintenanceRequestRepository
                .findActiveByRequestIdForUpdate(requestId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.MAINTENANCE_REQUEST_NOT_FOUND));
        if (!request.getUserId().equals(userId)) throw BusinessException.of(ErrorCode.MAINTENANCE_FORBIDDEN);
        return request;
    }

    /**
     * 건물 연결이 있으면 활성 상태와 소유권을 확인한다. 건물 없이 작성하는 초안도 허용한다.
     */
    private void validateProperty(Long userId, Long propertyId) {
        if (propertyId == null) return;
        Property property = propertyRepository
                .findByPropertyIdAndDeletedAtIsNull(propertyId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND));
        if (!property.getUserId().equals(userId)) throw BusinessException.of(ErrorCode.MAINTENANCE_FORBIDDEN);
    }
}
