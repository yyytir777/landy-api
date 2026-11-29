package com.landy.admin.fixture;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.admin.domain.entity.AdminMaintenanceQuoteOperation;
import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;
import com.landy.admin.domain.type.AdminMaintenanceCategory;
import com.landy.admin.domain.type.AdminMaintenanceCloseReason;
import com.landy.admin.domain.type.AdminMaintenanceProcessingStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteStatus;
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;
import com.landy.admin.domain.type.AdminMaintenanceTiming;

/**
 * 관리자는 견적 요청·견적 행을 만들지 않으므로 관리자 매핑에는 생성 API가 없다. 단위 테스트는 사용자 제출 뒤의 행을 반사로
 * 채우고, 화면 표시는 관리자 응답 조립으로 같은 엔티티에서 확인한다.
 */
public final class AdminMaintenanceOperationFixture {

    private AdminMaintenanceOperationFixture() {}

    /** 임대인이 제출해 첫 전달을 기다리는 요청 행이다. 제출은 초안의 업체 선택을 견적 행으로 옮기고 비운다. */
    public static AdminMaintenanceRequestOperation submittedRequest(
            Long requestId, Long userId, LocalDateTime submittedAt) {
        AdminMaintenanceRequestOperation request = BeanUtils.instantiateClass(AdminMaintenanceRequestOperation.class);
        ReflectionTestUtils.setField(request, "requestId", requestId);
        ReflectionTestUtils.setField(request, "userId", userId);
        ReflectionTestUtils.setField(request, "category", AdminMaintenanceCategory.CLEANING);
        ReflectionTestUtils.setField(request, "description", "이사 전 전체 청소가 필요합니다");
        ReflectionTestUtils.setField(request, "preferredTiming", AdminMaintenanceTiming.ASAP);
        ReflectionTestUtils.setField(request, "draftVendorIds", List.of());
        ReflectionTestUtils.setField(request, "status", AdminMaintenanceRequestStatus.SUBMITTED);
        ReflectionTestUtils.setField(request, "processingStatus", AdminMaintenanceProcessingStatus.WAITING);
        ReflectionTestUtils.setField(request, "submittedAt", submittedAt);
        return request;
    }

    /** 아직 초안인 요청 행이다. 운영 기록 대상에서 제외되는지 확인할 때 쓴다. */
    public static AdminMaintenanceRequestOperation draftRequest(Long requestId, Long userId) {
        AdminMaintenanceRequestOperation request = BeanUtils.instantiateClass(AdminMaintenanceRequestOperation.class);
        ReflectionTestUtils.setField(request, "requestId", requestId);
        ReflectionTestUtils.setField(request, "userId", userId);
        ReflectionTestUtils.setField(request, "draftVendorIds", List.of());
        ReflectionTestUtils.setField(request, "status", AdminMaintenanceRequestStatus.DRAFT);
        return request;
    }

    /** 제출로 만들어져 업체 전달을 기다리는 견적 행이다. 업체는 견적 ID로 구별한다. */
    public static AdminMaintenanceQuoteOperation pendingQuote(Long quoteId, Long requestId) {
        AdminMaintenanceQuoteOperation quote = BeanUtils.instantiateClass(AdminMaintenanceQuoteOperation.class);
        ReflectionTestUtils.setField(quote, "quoteId", quoteId);
        ReflectionTestUtils.setField(quote, "requestId", requestId);
        ReflectionTestUtils.setField(quote, "vendorId", quoteId);
        ReflectionTestUtils.setField(quote, "vendorNameSnapshot", "업체 " + quoteId);
        ReflectionTestUtils.setField(quote, "status", AdminMaintenanceQuoteStatus.PENDING_DISPATCH);
        ReflectionTestUtils.setField(quote, "processingStatus", AdminMaintenanceProcessingStatus.WAITING);
        ReflectionTestUtils.setField(quote, "availableDates", List.of());
        return quote;
    }

    /**
     * 사용자 경로가 같은 행을 마감한 결과를 둔다. 사용자 마감은 공개 처리 정보만 지우고 관리자 처리 입력 기한·기록자는 남긴다.
     */
    public static AdminMaintenanceRequestOperation closedByUser(
            AdminMaintenanceRequestOperation request, AdminMaintenanceCloseReason reason, LocalDateTime closedAt) {
        ReflectionTestUtils.setField(request, "status", AdminMaintenanceRequestStatus.CLOSED);
        ReflectionTestUtils.setField(request, "closeReason", reason);
        ReflectionTestUtils.setField(request, "closedAt", closedAt);
        ReflectionTestUtils.setField(request, "processingStatus", null);
        ReflectionTestUtils.setField(request, "processingReason", null);
        ReflectionTestUtils.setField(request, "processingUpdatedAt", null);
        return request;
    }
}
