package com.landy.admin.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landy.admin.domain.entity.AdminMaintenanceQuoteCorrectionHistory;
import com.landy.admin.domain.entity.AdminMaintenanceQuoteOperation;
import com.landy.admin.domain.type.AdminMaintenanceCloseReason;
import com.landy.admin.domain.type.AdminMaintenanceProcessingStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteType;
import com.landy.admin.domain.type.MaintenanceDeliveryChannel;
import com.landy.admin.domain.type.MaintenanceEntrySource;
import com.landy.admin.domain.vo.MaintenanceProcessingUpdate;
import com.landy.admin.domain.vo.MaintenanceQuoteCorrectionData;
import com.landy.admin.domain.vo.MaintenanceQuoteResponse;
import com.landy.admin.fixture.AdminMaintenanceOperationFixture;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

class AdminMaintenanceQuoteCorrectionStateTest {

    private static final LocalDateTime SENT = LocalDateTime.of(2026, 9, 17, 10, 0);
    private static final LocalDateTime RESPONDED = SENT.plusHours(1);
    private static final LocalDateTime RECORDED = SENT.plusHours(2);
    private static final LocalDateTime DEADLINE = SENT.plusDays(2);

    @Test
    void amountCorrectionIncrementsRevisionAndKeepsOriginalDeliveryAndRegistration() {
        var quote = received();
        assertThat(quote.getRevision()).isZero();
        assertThat(quote.getCorrectedAt()).isNull();
        var corrected = range(300L, RESPONDED);
        quote.correctResponse(corrected, 0, DEADLINE, RECORDED.plusHours(1).withNano(123456789));

        assertThat(quote.responseData()).isEqualTo(corrected);
        assertThat(quote.getRevision()).isEqualTo(1);
        assertThat(quote.getCorrectedAt()).isEqualTo(RECORDED.plusHours(1).withNano(123456000));
        assertThat(quote.getSentAt()).isEqualTo(SENT);
        assertThat(quote.getSentByUserId()).isEqualTo(10L);
        assertThat(quote.getDeliveryChannel()).isEqualTo(MaintenanceDeliveryChannel.PHONE);
        assertThat(quote.getRecordedAt()).isEqualTo(RECORDED);
        assertThat(quote.getRecordedByUserId()).isEqualTo(20L);
        assertThat(quote.getEntrySource()).isEqualTo(MaintenanceEntrySource.OPERATOR);
        assertThat(quote.getProcessingStatus()).isNull();
    }

    @Test
    void correctionCanChangeQuoteTypeAndReplaceAnIncorrectDecline() {
        var quote = received();
        var visit = response(
                AdminMaintenanceQuoteStatus.RECEIVED, AdminMaintenanceQuoteType.SITE_VISIT_REQUIRED, null, RESPONDED);
        quote.correctResponse(visit, 0, DEADLINE, RECORDED.plusHours(1));
        assertThat(quote.getQuoteType()).isEqualTo(AdminMaintenanceQuoteType.SITE_VISIT_REQUIRED);
        assertThat(quote.getMinAmount()).isNull();
        quote.correctResponse(declined(), 1, DEADLINE, RECORDED.plusHours(2));
        assertThat(quote.getStatus()).isEqualTo(AdminMaintenanceQuoteStatus.DECLINED);
        assertThat(quote.getQuoteType()).isNull();
        assertThat(quote.getDeclineReason()).isEqualTo("일정 불가");
        quote.correctResponse(range(500L, RESPONDED), 2, DEADLINE, RECORDED.plusHours(3));
        assertThat(quote.getRevision()).isEqualTo(3);
        assertThat(quote.getStatus()).isEqualTo(AdminMaintenanceQuoteStatus.RECEIVED);
        assertThat(quote.getDeclineReason()).isNull();
    }

    @Test
    void correctionAllowsPastCutoffButKeepsActualResponseWithinOriginalRegistration() {
        var quote = received();
        quote.correctResponse(range(300L, RECORDED), 0, DEADLINE, DEADLINE.plusDays(3));
        assertThat(quote.getRespondedAt()).isEqualTo(RECORDED);
        assertThat(quote.getCorrectedAt()).isEqualTo(DEADLINE.plusDays(3));
        invalid(() -> quote.correctResponse(range(400L, RECORDED.plusMinutes(1)), 1, DEADLINE, DEADLINE.plusDays(4)));
        invalid(() -> quote.correctResponse(range(400L, SENT.minusMinutes(1)), 1, DEADLINE, DEADLINE.plusDays(4)));
    }

    @Test
    void correctedResponseMustStillBeInsideEffectiveRequestCutoff() {
        var quote = received();
        invalid(() ->
                quote.correctResponse(range(300L, RESPONDED.plusMinutes(1)), 0, RESPONDED, RECORDED.plusHours(1)));
        quote.correctResponse(range(300L, RESPONDED), 0, RESPONDED, RECORDED.plusHours(1));
        assertThat(quote.getRevision()).isEqualTo(1);
    }

    @Test
    void staleRevisionAndUnchangedPayloadDoNotCreateCorrections() {
        var quote = received();
        conflict(() -> quote.correctResponse(range(100L, RESPONDED), 0, DEADLINE, RECORDED.plusHours(1)));
        conflict(() -> quote.correctResponse(range(300L, RESPONDED), -1, DEADLINE, RECORDED.plusHours(1)));
        conflict(() -> quote.correctResponse(range(300L, RESPONDED), 1, DEADLINE, RECORDED.plusHours(1)));
        assertThat(quote.getRevision()).isZero();
        quote.correctResponse(range(300L, RESPONDED), 0, DEADLINE, RECORDED.plusHours(1));
        conflict(() -> quote.correctResponse(range(400L, RESPONDED), 0, DEADLINE, RECORDED.plusHours(2)));
        assertThat(quote.getMinAmount()).isEqualTo(300L);
        assertThat(quote.getRevision()).isEqualTo(1);
    }

    @Test
    void correctionTimeCannotPrecedeRegistrationOrPreviousCorrection() {
        var quote = received();
        invalid(() -> quote.correctResponse(range(300L, RESPONDED), 0, DEADLINE, RECORDED.minusMinutes(1)));
        invalid(() -> quote.correctResponse(range(300L, RESPONDED), 0, null, RECORDED));
        invalid(() -> quote.correctResponse(range(300L, RESPONDED), 0, DEADLINE, null));
        invalid(() -> quote.correctResponse(null, 0, DEADLINE, RECORDED));
        quote.correctResponse(range(300L, RESPONDED), 0, DEADLINE, RECORDED.plusHours(1));
        invalid(() -> quote.correctResponse(range(400L, RESPONDED), 1, DEADLINE, RECORDED.plusMinutes(30)));
        assertThat(quote.getRevision()).isEqualTo(1);
    }

    @Test
    void unansweredRejectedAndDeletedQuotesCannotBeCorrected() {
        var pending = AdminMaintenanceOperationFixture.pendingQuote(1L, 2L);
        var waiting = delivered();
        var closed = delivered();
        closed.closeUnanswered(AdminMaintenanceCloseReason.MANUAL);
        var expired = delivered();
        expired.closeUnanswered(AdminMaintenanceCloseReason.DEADLINE);
        var rejected = delivered();
        rejected.changeProcessing(
                new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.REJECTED, "대상 제외", null),
                10L,
                RECORDED);
        var deleted = received();
        deleted.markDeleted(RECORDED);
        for (var quote : List.of(pending, waiting, closed, expired, rejected, deleted)) {
            conflict(() -> quote.correctResponse(range(300L, RESPONDED), 0, DEADLINE, RECORDED.plusHours(1)));
        }
    }

    @Test
    void ordinaryResponseRegistrationCannotOverwriteCorrectedPayload() {
        var quote = received();
        var corrected = range(300L, RESPONDED);
        quote.correctResponse(corrected, 0, DEADLINE, RECORDED.plusHours(1));
        conflict(() -> quote.recordResponse(range(100L, RESPONDED), 30L, DEADLINE, RECORDED.plusHours(2)));
        quote.recordResponse(corrected, 30L, DEADLINE, RECORDED.plusHours(2));
        assertThat(quote.getRevision()).isEqualTo(1);
        assertThat(quote.getRecordedByUserId()).isEqualTo(20L);
        assertThat(quote.getCorrectedAt()).isEqualTo(RECORDED.plusHours(1));
    }

    @Test
    void correctionHistoryRetainsTypedBeforeAndAfterAndNormalizesAuditFields() {
        var before = range(100L, RESPONDED);
        var after = range(300L, RESPONDED);
        var history = AdminMaintenanceQuoteCorrectionHistory.record(
                1L, 2L, 1, "  금액 오입력  ", before, after, 30L, RECORDED.withNano(123456789));
        assertThat(history.getRequestId()).isEqualTo(1L);
        assertThat(history.getQuoteId()).isEqualTo(2L);
        assertThat(history.getRevision()).isEqualTo(1);
        assertThat(history.getReason()).isEqualTo("금액 오입력");
        assertThat(history.getBeforeResponse()).isEqualTo(before);
        assertThat(history.getAfterResponse()).isEqualTo(after);
        assertThat(history.getCorrectedByUserId()).isEqualTo(30L);
        assertThat(history.getCorrectedAt()).isEqualTo(RECORDED.withNano(123456000));
    }

    @Test
    void correctionHistoryRequiresReasonChangedPayloadAndValidAudit() {
        var before = range(100L, RESPONDED);
        var after = range(300L, RESPONDED);
        List<Runnable> cases = List.of(
                () -> AdminMaintenanceQuoteCorrectionHistory.record(null, 2L, 1, "사유", before, after, 30L, RECORDED),
                () -> AdminMaintenanceQuoteCorrectionHistory.record(1L, 0L, 1, "사유", before, after, 30L, RECORDED),
                () -> AdminMaintenanceQuoteCorrectionHistory.record(1L, 2L, 0, "사유", before, after, 30L, RECORDED),
                () -> AdminMaintenanceQuoteCorrectionHistory.record(1L, 2L, 1, " \t\n ", before, after, 30L, RECORDED),
                () -> AdminMaintenanceQuoteCorrectionHistory.record(
                        1L, 2L, 1, "가".repeat(1001), before, after, 30L, RECORDED),
                () -> AdminMaintenanceQuoteCorrectionHistory.record(1L, 2L, 1, "사유", before, before, 30L, RECORDED),
                () -> AdminMaintenanceQuoteCorrectionHistory.record(1L, 2L, 1, "사유", null, after, 30L, RECORDED),
                () -> AdminMaintenanceQuoteCorrectionHistory.record(1L, 2L, 1, "사유", before, null, 30L, RECORDED),
                () -> AdminMaintenanceQuoteCorrectionHistory.record(1L, 2L, 1, "사유", before, after, 0L, RECORDED),
                () -> AdminMaintenanceQuoteCorrectionHistory.record(1L, 2L, 1, "사유", before, after, 30L, null));
        cases.forEach(this::invalid);
    }

    @Test
    void correctionInputRequiresReadRevisionReasonAndFullResponse() {
        var response = range(300L, RESPONDED);
        assertThat(new MaintenanceQuoteCorrectionData(7, "  정정 사유  ", response).reason())
                .isEqualTo("정정 사유");
        List<Runnable> cases = List.of(
                () -> new MaintenanceQuoteCorrectionData(-1, "정정 사유", response),
                () -> new MaintenanceQuoteCorrectionData(0, null, response),
                () -> new MaintenanceQuoteCorrectionData(0, "  ", response),
                () -> new MaintenanceQuoteCorrectionData(0, "가".repeat(1001), response),
                () -> new MaintenanceQuoteCorrectionData(0, "정정 사유", null));
        cases.forEach(this::invalid);
    }

    private AdminMaintenanceQuoteOperation delivered() {
        var quote = AdminMaintenanceOperationFixture.pendingQuote(1L, 2L);
        quote.recordDelivery(SENT, MaintenanceDeliveryChannel.PHONE, 10L, SENT, SENT);
        return quote;
    }

    private AdminMaintenanceQuoteOperation received() {
        var quote = delivered();
        quote.recordResponse(range(100L, RESPONDED), 20L, DEADLINE, RECORDED);
        return quote;
    }

    private MaintenanceQuoteResponse range(Long amount, LocalDateTime respondedAt) {
        return response(AdminMaintenanceQuoteStatus.RECEIVED, AdminMaintenanceQuoteType.RANGE, amount, respondedAt);
    }

    private MaintenanceQuoteResponse declined() {
        return response(AdminMaintenanceQuoteStatus.DECLINED, null, null, RESPONDED);
    }

    private MaintenanceQuoteResponse response(
            AdminMaintenanceQuoteStatus status,
            AdminMaintenanceQuoteType type,
            Long amount,
            LocalDateTime respondedAt) {
        return new MaintenanceQuoteResponse(
                status,
                type,
                respondedAt,
                amount,
                amount,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of(),
                null,
                status == AdminMaintenanceQuoteStatus.DECLINED ? "일정 불가" : null,
                "운영 메모");
    }

    private void invalid(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        AdminException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AdminErrorCode.MAINTENANCE_VALIDATION_FAILED));
    }

    private void conflict(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        AdminException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AdminErrorCode.MAINTENANCE_STATE_CONFLICT));
    }
}
