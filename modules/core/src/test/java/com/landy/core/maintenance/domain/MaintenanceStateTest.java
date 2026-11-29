package com.landy.core.maintenance.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landy.core.fixture.MaintenanceEntityFixtures;
import com.landy.core.maintenance.domain.entity.MaintenanceQuote;
import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.domain.type.MaintenanceCategory;
import com.landy.core.maintenance.domain.type.MaintenanceCloseReason;
import com.landy.core.maintenance.domain.type.MaintenanceQuoteStatus;
import com.landy.core.maintenance.domain.type.MaintenanceRequestStatus;
import com.landy.core.maintenance.domain.type.MaintenanceTiming;
import com.landy.core.maintenance.domain.vo.MaintenanceDraftData;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** 임대인 작성·제출·마감 전이를 검증한다. 운영자 전달·회신 전이는 landy-admin의 AdminMaintenanceStateTest가 검증한다. */
class MaintenanceStateTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 17, 14, 0);

    @Test
    void incompleteDraftCannotSubmitAndSubmittedContentIsFrozen() {
        var request = MaintenanceRequest.createDraft(
                1L, new MaintenanceDraftData(null, null, null, null, null, null, null, null, List.of()));
        assertThatThrownBy(() -> request.submit(NOW)).isInstanceOf(BusinessException.class);
        request.replaceDraft(draft());
        request.submit(NOW);
        assertThat(request.getDraftVendorIds()).isEmpty();
        assertThat(request.getSubmittedAt()).isEqualTo(NOW);
        request.submit(NOW.plusHours(1));
        assertThat(request.getSubmittedAt()).isEqualTo(NOW);
        assertThatThrownBy(() -> request.replaceDraft(draft())).isInstanceOf(BusinessException.class);
    }

    @Test
    void deadlineCloseUsesPlannedCutoffEvenWhenRecordedLater() {
        var request = MaintenanceEntityFixtures.collecting(submitted(), NOW.plusHours(1));
        assertThatThrownBy(() -> request.close(MaintenanceCloseReason.DEADLINE, NOW.plusHours(48)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MAINTENANCE_STATE_CONFLICT));
        request.close(MaintenanceCloseReason.DEADLINE, NOW.plusHours(50));
        assertThat(request.getClosedAt()).isEqualTo(NOW.plusHours(49));
        assertThat(request.getCloseReason()).isEqualTo(MaintenanceCloseReason.DEADLINE);
        assertThat(request.getStatus()).isEqualTo(MaintenanceRequestStatus.CLOSED);
    }

    @Test
    void manualCloseAfterPlannedDeadlineKeepsAutomaticDeadlineMeaning() {
        var request = MaintenanceEntityFixtures.collecting(submitted(), NOW);
        request.close(MaintenanceCloseReason.MANUAL, NOW.plusHours(50));
        assertThat(request.getCloseReason()).isEqualTo(MaintenanceCloseReason.DEADLINE);
        assertThat(request.getClosedAt()).isEqualTo(NOW.plusHours(48));
        var early = MaintenanceEntityFixtures.collecting(submitted(), NOW);
        early.close(MaintenanceCloseReason.MANUAL, NOW.plusHours(2));
        assertThat(early.getCloseReason()).isEqualTo(MaintenanceCloseReason.MANUAL);
        assertThat(early.getClosedAt()).isEqualTo(NOW.plusHours(2));
    }

    @Test
    void closingUnansweredQuotesKeepsRecordedReplies() {
        var waiting = MaintenanceEntityFixtures.delivered(MaintenanceQuote.createPending(1L, 2L, "업체"), NOW);
        var declined = MaintenanceEntityFixtures.declined(
                MaintenanceEntityFixtures.delivered(MaintenanceQuote.createPending(1L, 3L, "업체"), NOW),
                NOW.plusHours(1),
                "일정 불가");
        waiting.closeUnanswered(MaintenanceCloseReason.DEADLINE);
        declined.closeUnanswered(MaintenanceCloseReason.DEADLINE);
        assertThat(waiting.getStatus()).isEqualTo(MaintenanceQuoteStatus.EXPIRED);
        assertThat(declined.getStatus()).isEqualTo(MaintenanceQuoteStatus.DECLINED);
        var manual = MaintenanceQuote.createPending(1L, 4L, "업체");
        manual.closeUnanswered(MaintenanceCloseReason.MANUAL);
        assertThat(manual.getStatus()).isEqualTo(MaintenanceQuoteStatus.CLOSED);
    }

    @Test
    void nullVendorIdIsAValidationFailure() {
        assertThatThrownBy(() -> new MaintenanceDraftData(
                        null, null, null, null, null, null, null, null, java.util.Arrays.asList(1L, null)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MAINTENANCE_VALIDATION_FAILED));
    }

    private MaintenanceRequest submitted() {
        var r = MaintenanceRequest.createDraft(1L, draft());
        r.submit(NOW);
        return r;
    }

    private MaintenanceDraftData draft() {
        return new MaintenanceDraftData(
                null,
                "서울시 주소",
                37.0,
                127.0,
                "2층",
                MaintenanceCategory.CLEANING,
                "입주 전 전체 청소 부탁합니다",
                MaintenanceTiming.ASAP,
                List.of(2L));
    }
}
