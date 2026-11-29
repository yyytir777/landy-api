package com.landy.core.maintenance.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.core.fixture.MaintenanceEntityFixtures;
import com.landy.core.maintenance.domain.entity.MaintenanceQuote;
import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.domain.type.MaintenanceCategory;
import com.landy.core.maintenance.domain.type.MaintenanceCloseReason;
import com.landy.core.maintenance.domain.type.MaintenanceProcessingStatus;
import com.landy.core.maintenance.domain.type.MaintenanceQuoteStatus;
import com.landy.core.maintenance.domain.type.MaintenanceRequestStatus;
import com.landy.core.maintenance.domain.type.MaintenanceTiming;
import com.landy.core.maintenance.domain.vo.MaintenanceDraftData;

/** 제출의 기본 처리 상태와 사용자 마감의 처리 정보 정리를 검증한다. 운영자 처리 전이는 landy-admin이 검증한다. */
class MaintenanceProcessingStateTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 17, 14, 0);

    @Test
    void submissionAndPendingQuoteStartWaitingWithoutInventingAdminAudit() {
        var request = draft();
        assertThat(request.getProcessingStatus()).isNull();
        request.submit(NOW);
        var quote = MaintenanceQuote.createPending(1L, 1L, "업체");
        assertThat(request.getProcessingStatus()).isEqualTo(MaintenanceProcessingStatus.WAITING);
        assertThat(quote.getProcessingStatus()).isEqualTo(MaintenanceProcessingStatus.WAITING);
        assertThat(request.getProcessingReason()).isNull();
        assertThat(request.getProcessingUpdatedAt()).isNull();
        assertThat(quote.getProcessingReason()).isNull();
        assertThat(quote.getProcessingUpdatedAt()).isNull();
        assertThat(quote.getRevision()).isZero();
        assertThat(quote.getAvailableDates()).isEmpty();
    }

    @Test
    void ordinaryRequestClosureClearsPublicProcessingMetadata() {
        var request = MaintenanceEntityFixtures.collecting(submitted(), NOW);
        delayed(request);
        request.close(MaintenanceCloseReason.MANUAL, NOW.plusHours(1));
        assertThat(request.getStatus()).isEqualTo(MaintenanceRequestStatus.CLOSED);
        assertThat(request.getProcessingStatus()).isNull();
        assertThat(request.getProcessingReason()).isNull();
        assertThat(request.getProcessingUpdatedAt()).isNull();
    }

    @Test
    void userCloseAfterOperatorRejectionKeepsRejectionReasonAndTime() {
        var request = MaintenanceEntityFixtures.collecting(submitted(), NOW);
        ReflectionTestUtils.setField(request, "status", MaintenanceRequestStatus.CLOSED);
        ReflectionTestUtils.setField(request, "closeReason", MaintenanceCloseReason.REJECTED);
        ReflectionTestUtils.setField(request, "closedAt", NOW.plusHours(1));
        ReflectionTestUtils.setField(request, "processingStatus", MaintenanceProcessingStatus.REJECTED);
        request.close(MaintenanceCloseReason.MANUAL, NOW.plusHours(2));
        assertThat(request.isRejected()).isTrue();
        assertThat(request.getClosedAt()).isEqualTo(NOW.plusHours(1));
        assertThat(request.getProcessingStatus()).isEqualTo(MaintenanceProcessingStatus.REJECTED);
    }

    @Test
    void ordinaryClosedQuoteClearsPublicProcessingMetadataButRejectedQuoteKeepsDecision() {
        var quote = MaintenanceEntityFixtures.delivered(MaintenanceQuote.createPending(1L, 1L, "업체"), NOW);
        delayed(quote);
        quote.closeUnanswered(MaintenanceCloseReason.MANUAL);
        assertThat(quote.getStatus()).isEqualTo(MaintenanceQuoteStatus.CLOSED);
        assertThat(quote.getProcessingStatus()).isNull();
        assertThat(quote.getProcessingReason()).isNull();
        assertThat(quote.getProcessingUpdatedAt()).isNull();
        var rejected = MaintenanceQuote.createPending(1L, 2L, "업체");
        ReflectionTestUtils.setField(rejected, "status", MaintenanceQuoteStatus.CLOSED);
        ReflectionTestUtils.setField(rejected, "processingStatus", MaintenanceProcessingStatus.REJECTED);
        ReflectionTestUtils.setField(rejected, "processingReason", "업체 접수 제외");
        rejected.closeUnanswered(MaintenanceCloseReason.DEADLINE);
        assertThat(rejected.isRejected()).isTrue();
        assertThat(rejected.getProcessingReason()).isEqualTo("업체 접수 제외");
    }

    private void delayed(Object row) {
        ReflectionTestUtils.setField(row, "processingStatus", MaintenanceProcessingStatus.DELAYED);
        ReflectionTestUtils.setField(row, "processingReason", "조율");
        ReflectionTestUtils.setField(row, "processingUpdatedAt", NOW);
    }

    private MaintenanceRequest draft() {
        return MaintenanceRequest.createDraft(
                1L,
                new MaintenanceDraftData(
                        null,
                        "서울시",
                        null,
                        null,
                        null,
                        MaintenanceCategory.CLEANING,
                        "이사 전 전체 청소 요청입니다",
                        MaintenanceTiming.ASAP,
                        List.of(1L)));
    }

    private MaintenanceRequest submitted() {
        var request = draft();
        request.submit(NOW);
        return request;
    }
}
