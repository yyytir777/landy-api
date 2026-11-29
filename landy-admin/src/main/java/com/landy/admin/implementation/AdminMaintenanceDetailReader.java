package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminMaintenanceDeliveryContent;
import com.landy.admin.application.dto.AdminMaintenanceDetail;
import com.landy.admin.application.dto.AdminMaintenancePhotoResponse;
import com.landy.admin.application.dto.AdminMaintenanceQuote;
import com.landy.admin.domain.entity.AdminMaintenanceQuoteOperation;
import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;
import com.landy.admin.domain.entity.AdminMaintenanceVendorContact;
import com.landy.admin.domain.type.AdminMaintenancePhotoStatus;
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminMaintenanceOwnerQueryRepository;
import com.landy.admin.infra.persistence.AdminMaintenancePhotoRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceQuoteOperationRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceRequestOperationRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceVendorContactQueryRepository;

@Component
@RequiredArgsConstructor
public class AdminMaintenanceDetailReader {

    private final AdminMaintenanceRequestOperationRepository adminMaintenanceRequestOperationRepository;
    private final AdminMaintenanceQuoteOperationRepository adminMaintenanceQuoteOperationRepository;
    private final AdminMaintenanceVendorContactQueryRepository adminMaintenanceVendorContactQueryRepository;
    private final AdminMaintenanceOwnerQueryRepository adminMaintenanceOwnerQueryRepository;
    private final AdminMaintenancePhotoRepository adminMaintenancePhotoRepository;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /**
     * 제출된 요청과 삭제되지 않은 소유자만 조회하고, 견적 공개 값에 업체 연락처·운영자 기록과 준비된 사진을 더한다. 현재 시각을 한
     * 번 정해 기한 관련 상태를 일관되게 계산한다. 요청·견적·사진은 호출 트랜잭션의 같은 스냅샷에서 읽는다.
     */
    public AdminMaintenanceDetail detail(Long requestId) {
        AdminMaintenanceRequestOperation request = adminMaintenanceRequestOperationRepository
                .findByRequestIdAndDeletedAtIsNull(requestId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.MAINTENANCE_REQUEST_NOT_FOUND));
        if (request.getStatus() == AdminMaintenanceRequestStatus.DRAFT
                || !adminMaintenanceOwnerQueryRepository.existsByUserIdAndDeletedAtIsNull(request.getUserId()))
            throw AdminException.of(AdminErrorCode.MAINTENANCE_REQUEST_NOT_FOUND);
        LocalDateTime now = LocalDateTime.now(clock);
        List<AdminMaintenanceQuoteOperation> quotes = AdminMaintenanceResponseAssembler.sortedQuotes(
                adminMaintenanceQuoteOperationRepository.findByRequestIdAndDeletedAtIsNullOrderByQuoteIdAsc(requestId));
        List<Long> vendorIds = quotes.stream()
                .map(AdminMaintenanceQuoteOperation::getVendorId)
                .distinct()
                .toList();
        // 이미 전달한 견적은 이후 업체가 비활성·삭제되어도 연락처를 보여 준다.
        Map<Long, String> phoneByVendorId = vendorIds.isEmpty()
                ? Map.of()
                : adminMaintenanceVendorContactQueryRepository.findByVendorIdIn(vendorIds).stream()
                        .filter(contact -> contact.getPhone() != null)
                        .collect(Collectors.toMap(
                                AdminMaintenanceVendorContact::getVendorId, AdminMaintenanceVendorContact::getPhone));
        List<AdminMaintenanceQuote> items = quotes.stream()
                .map(quote -> new AdminMaintenanceQuote(
                        AdminMaintenanceResponseAssembler.quote(request, quote, now),
                        phoneByVendorId.get(quote.getVendorId()),
                        quote.getSentByUserId(),
                        quote.getDeliveryChannel(),
                        quote.getRecordedByUserId(),
                        quote.getEntrySource(),
                        quote.getOperatorNote()))
                .toList();
        Long landlordId = request.getUserId();
        AdminMaintenanceDeliveryContent deliveryContent = new AdminMaintenanceDeliveryContent(
                request.getCategory(), request.getDescription(), request.getPreferredTiming());
        return new AdminMaintenanceDetail(
                AdminMaintenanceResponseAssembler.request(request, now),
                landlordId,
                label(landlordId),
                AdminMaintenanceResponseAssembler.counts(
                        items.stream().map(AdminMaintenanceQuote::quote).toList()),
                readyPhotos(requestId),
                items,
                deliveryContent);
    }

    /** 삭제되지 않은 첨부 완료 사진만 첨부 순서로 보여 준다. 업로드 중이거나 정리 대기인 사진은 숨긴다. */
    private List<AdminMaintenancePhotoResponse> readyPhotos(Long requestId) {
        return adminMaintenancePhotoRepository.findByRequestIdOrderByPhotoIdAsc(requestId).stream()
                .filter(photo -> !photo.isDeleted() && photo.getStatus() == AdminMaintenancePhotoStatus.READY)
                .map(AdminMaintenanceResponseAssembler::photo)
                .toList();
    }

    /** 관리자 화면에서 임대인을 이름이나 연락처 대신 사용자 ID로 식별하는 표기를 만든다. */
    private String label(Long id) {
        return "임대인 #" + id;
    }
}
