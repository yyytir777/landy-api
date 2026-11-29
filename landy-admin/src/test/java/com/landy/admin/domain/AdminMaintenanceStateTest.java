package com.landy.admin.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landy.admin.domain.entity.AdminMaintenanceQuoteOperation;
import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;
import com.landy.admin.domain.type.AdminMaintenanceCloseReason;
import com.landy.admin.domain.type.AdminMaintenanceQuoteStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteType;
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;
import com.landy.admin.domain.type.MaintenanceDeliveryChannel;
import com.landy.admin.domain.vo.MaintenanceQuoteResponse;
import com.landy.admin.fixture.AdminMaintenanceOperationFixture;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/** 운영자의 첫 전달·회신 기록 전이와 회신 입력 검증을 확인한다. 임대인 작성·마감 전이는 core가 검증한다. */
class AdminMaintenanceStateTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 17, 14, 0);

    @Test
    void firstActualDeliverySetsCommonCutoffAndDeadlineClosesAtPlannedTime() {
        var request = submitted();
        request.startCollection(NOW.plusHours(1), NOW.plusHours(2));
        request.startCollection(NOW.plusHours(3), NOW.plusHours(3));
        assertThat(request.getClosesAt()).isEqualTo(NOW.plusHours(49));
        request.closeAtDeadline(NOW.plusHours(50));
        assertThat(request.getClosedAt()).isEqualTo(NOW.plusHours(49));
        assertThat(request.getStatus()).isEqualTo(AdminMaintenanceRequestStatus.CLOSED);
    }

    @Test
    void firstDeliveryCannotStartAnAlreadyExpiredCollection() {
        var request = submitted();
        assertThatThrownBy(() -> request.startCollection(NOW, NOW.plusHours(48)))
                .isInstanceOf(AdminException.class);
        assertThat(request.getStatus()).isEqualTo(AdminMaintenanceRequestStatus.SUBMITTED);
    }

    @Test
    void manualCloseIsEarlierEffectiveDeadline() {
        var request = submitted();
        request.startCollection(NOW, NOW);
        AdminMaintenanceOperationFixture.closedByUser(request, AdminMaintenanceCloseReason.MANUAL, NOW.plusHours(2));
        assertThat(request.effectiveDeadline()).isEqualTo(NOW.plusHours(2));
    }

    @Test
    void responseBeforeDeliveryIsRejectedAndDeliveryRetryPreservesActor() {
        var quote = AdminMaintenanceOperationFixture.pendingQuote(1L, 1L);
        assertThatThrownBy(() -> quote.recordResponse(range(10L, 20L), 3L, NOW.plusHours(48), NOW.plusHours(2)))
                .isInstanceOf(AdminException.class);
        quote.recordDelivery(NOW, MaintenanceDeliveryChannel.PHONE, 3L, NOW, NOW);
        quote.recordDelivery(NOW, MaintenanceDeliveryChannel.PHONE, 4L, NOW, NOW.plusHours(1));
        assertThat(quote.getSentByUserId()).isEqualTo(3L);
        assertThatThrownBy(() -> quote.recordDelivery(NOW, MaintenanceDeliveryChannel.SMS, 3L, NOW, NOW))
                .isInstanceOf(AdminException.class);
    }

    @Test
    void lateEntryAcceptsActualReplyWithinDeadlineAndDoesNotOverwriteExistingResponse() {
        var quote = delivered();
        quote.closeUnanswered(AdminMaintenanceCloseReason.DEADLINE);
        quote.recordResponse(range(10L, 20L), 3L, NOW.plusHours(48), NOW.plusHours(50));
        assertThat(quote.getStatus()).isEqualTo(AdminMaintenanceQuoteStatus.RECEIVED);
        assertThat(quote.getAvailableDates()).containsExactly(LocalDate.of(2026, 9, 20), LocalDate.of(2026, 9, 21));
        quote.recordResponse(range(10L, 20L), 4L, NOW.plusHours(48), NOW.plusHours(51));
        assertThat(quote.getRecordedAt()).isEqualTo(NOW.plusHours(50));
        assertThat(quote.getRecordedByUserId()).isEqualTo(3L);
        assertThatThrownBy(() -> quote.recordResponse(range(11L, 20L), 3L, NOW.plusHours(48), NOW.plusHours(51)))
                .isInstanceOfSatisfying(
                        AdminException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AdminErrorCode.MAINTENANCE_STATE_CONFLICT));
    }

    @Test
    void replyAfterDeadlineOrFutureReplyIsRejected() {
        var quote = delivered();
        assertThatThrownBy(() -> quote.recordResponse(range(10L, 20L), 3L, NOW.plusMinutes(59), NOW.plusHours(2)))
                .isInstanceOf(AdminException.class);
        assertThatThrownBy(() -> quote.recordResponse(range(10L, 20L), 3L, NOW.plusHours(48), NOW))
                .isInstanceOf(AdminException.class);
    }

    @Test
    void rangeRejectsMissingReversedAndOverflowingAmounts() {
        for (Long min : new Long[] {null, -1L, 21L, 1_000_000_000_001L}) {
            assertThatThrownBy(() -> range(min, 20L)).isInstanceOf(AdminException.class);
        }
        assertThatThrownBy(() -> range(10L, null)).isInstanceOf(AdminException.class);
    }

    @Test
    void responseNormalizesTimeAndDatesAndKeepsExplicitZeroAndUnknownFees() {
        var response = new MaintenanceQuoteResponse(
                AdminMaintenanceQuoteStatus.RECEIVED,
                AdminMaintenanceQuoteType.RANGE,
                NOW.withNano(123456789),
                0L,
                10000L,
                false,
                0L,
                0L,
                null,
                null,
                null,
                List.of(LocalDate.of(2026, 9, 21), LocalDate.of(2026, 9, 20), LocalDate.of(2026, 9, 21)),
                null,
                null,
                null);
        assertThat(response.respondedAt()).isEqualTo(NOW.withNano(123456000));
        assertThat(response.availableDates()).containsExactly(LocalDate.of(2026, 9, 20), LocalDate.of(2026, 9, 21));
        assertThat(response.minAmount()).isZero();
        assertThat(response.travelFeeIncluded()).isFalse();
        assertThat(response.travelFeeMin()).isZero();
        assertThat(response.materialsFeeIncluded()).isNull();
    }

    @Test
    void declineClearsFinancialFieldsAndDates() {
        var quote = delivered();
        var response = new MaintenanceQuoteResponse(
                AdminMaintenanceQuoteStatus.DECLINED,
                null,
                NOW.plusHours(1),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of(),
                null,
                "일정 불가",
                "통화");
        quote.recordResponse(response, 3L, NOW.plusHours(48), NOW.plusHours(2));
        assertThat(quote.getMinAmount()).isNull();
        assertThat(quote.getAvailableDates()).isEmpty();
        assertThat(quote.getDeclineReason()).isEqualTo("일정 불가");
    }

    @Test
    void laterDeliveryCannotPrecedeThePublishedCollectionAnchor() {
        var request = submitted();
        request.startCollection(NOW.plusHours(1), NOW.plusHours(2));
        assertThatThrownBy(() -> request.startCollection(NOW, NOW.plusHours(3)))
                .isInstanceOfSatisfying(
                        AdminException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AdminErrorCode.MAINTENANCE_VALIDATION_FAILED));
        assertThat(request.getClosesAt()).isEqualTo(NOW.plusHours(49));
    }

    private AdminMaintenanceRequestOperation submitted() {
        return AdminMaintenanceOperationFixture.submittedRequest(1L, 1L, NOW);
    }

    private AdminMaintenanceQuoteOperation delivered() {
        var q = AdminMaintenanceOperationFixture.pendingQuote(1L, 1L);
        q.recordDelivery(NOW, MaintenanceDeliveryChannel.PHONE, 3L, NOW, NOW);
        return q;
    }

    private MaintenanceQuoteResponse range(Long min, Long max) {
        return new MaintenanceQuoteResponse(
                AdminMaintenanceQuoteStatus.RECEIVED,
                AdminMaintenanceQuoteType.RANGE,
                NOW.plusHours(1),
                min,
                max,
                true,
                null,
                null,
                null,
                null,
                null,
                List.of(LocalDate.of(2026, 9, 21), LocalDate.of(2026, 9, 20), LocalDate.of(2026, 9, 21)),
                "조건",
                null,
                "통화");
    }
}
