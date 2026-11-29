package com.landy.admin.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landy.admin.domain.entity.AdminMaintenanceQuoteOperation;
import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;
import com.landy.admin.domain.type.AdminMaintenanceCloseReason;
import com.landy.admin.domain.type.AdminMaintenanceProcessingStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteStatus;
import com.landy.admin.domain.type.AdminMaintenanceQuoteType;
import com.landy.admin.domain.type.AdminMaintenanceRequestStatus;
import com.landy.admin.domain.type.MaintenanceDeliveryChannel;
import com.landy.admin.domain.vo.MaintenanceProcessingUpdate;
import com.landy.admin.domain.vo.MaintenanceQuoteResponse;
import com.landy.admin.fixture.AdminMaintenanceOperationFixture;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/** 운영자의 요청·업체 처리 상태와 공통 기한 연장, 반려 전이를 검증한다. 제출 기본값과 사용자 마감은 core가 검증한다. */
class AdminMaintenanceProcessingStateTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 17, 14, 0);

    @Test
    void processingInputNormalizesReasonsAndMicrosecondDeadline() {
        var input = new MaintenanceProcessingUpdate(
                AdminMaintenanceProcessingStatus.DELAYED,
                "  일정 조율 중  ",
                NOW.plusDays(3).withNano(123456789));
        assertThat(input.reason()).isEqualTo("일정 조율 중");
        assertThat(input.closesAt()).isEqualTo(NOW.plusDays(3).withNano(123456000));
        assertThat(new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.DELAYED, "  ", NOW.plusDays(3))
                        .reason())
                .isNull();
    }

    @Test
    void processingInputRejectsMissingStatusInvalidReasonAndMisplacedDeadline() {
        List<Runnable> invalid = List.of(
                () -> new MaintenanceProcessingUpdate(null, null, null),
                () -> new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.REJECTED, null, null),
                () -> new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.REJECTED, " \t\n ", null),
                () -> new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.REJECTED, "사유", NOW),
                () -> new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.WAITING, "사유", null),
                () -> new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.WAITING, null, NOW),
                () -> new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.DELAYED, null, null),
                () -> new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.DELAYED, "가".repeat(1001), NOW));
        invalid.forEach(action -> invalid(action));
    }

    @Test
    void requestDelayExtendsDeadlineAndIdenticalRetryPreservesAudit() {
        var request = collecting();
        var input = new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.DELAYED, "답변 대기", NOW.plusDays(3));
        request.changeProcessing(input, 10L, NOW.plusHours(1).withNano(123456789));
        request.changeProcessing(input, 20L, NOW.plusHours(2));
        assertThat(request.getStatus()).isEqualTo(AdminMaintenanceRequestStatus.COLLECTING);
        assertThat(request.getClosesAt()).isEqualTo(NOW.plusDays(3));
        assertThat(request.getProcessingUpdatedAt()).isEqualTo(NOW.plusHours(1).withNano(123456000));
        assertThat(request.getProcessingUpdatedByUserId()).isEqualTo(10L);
        request.changeProcessing(waiting(), 20L, NOW.plusHours(3));
        assertThat(request.getProcessingStatus()).isEqualTo(AdminMaintenanceProcessingStatus.WAITING);
        assertThat(request.getProcessingReason()).isNull();
        assertThat(request.getClosesAt()).isEqualTo(NOW.plusDays(3));
        assertThat(request.getProcessingUpdatedByUserId()).isEqualTo(20L);
    }

    @Test
    void extendingBeforeFirstDeliveryPreservesTheLaterOfOverrideAndNormalWindow() {
        var longer = submitted();
        longer.extendDeadline(NOW.plusDays(4), NOW);
        longer.startCollection(NOW.plusHours(1), NOW.plusHours(1));
        assertThat(longer.getClosesAt()).isEqualTo(NOW.plusDays(4));
        var shorter = submitted();
        shorter.extendDeadline(NOW.plusHours(2), NOW);
        shorter.startCollection(NOW.plusHours(1), NOW.plusHours(1));
        assertThat(shorter.getClosesAt()).isEqualTo(NOW.plusHours(49));
    }

    @Test
    void historicalFirstDeliveryNeedsAnExistingFutureOverride() {
        var request = submitted();
        invalid(() -> request.startCollection(NOW, NOW.plusDays(3)));
        request.extendDeadline(NOW.plusDays(4), NOW.plusDays(3));
        request.startCollection(NOW, NOW.plusDays(3));
        assertThat(request.getCollectionStartedAt()).isEqualTo(NOW);
        assertThat(request.getClosesAt()).isEqualTo(NOW.plusDays(4));
    }

    @Test
    void deadlineCannotBeShortenedOrReviveEffectivelyExpiredRequests() {
        var request = collecting();
        invalid(() -> request.extendDeadline(NOW.plusHours(47), NOW));
        invalid(() -> request.extendDeadline(NOW, NOW));
        request.extendDeadline(NOW.plusHours(48), NOW.plusHours(1));
        conflict(() -> request.extendDeadline(NOW.plusDays(4), NOW.plusHours(48)));
        conflict(() -> request.changeProcessing(waiting(), 10L, NOW.plusHours(48)));
        conflict(() -> request.changeProcessing(rejected("접수 불가"), 10L, NOW.plusHours(48)));
        conflict(() -> AdminMaintenanceOperationFixture.draftRequest(1L, 1L).extendDeadline(NOW.plusDays(4), NOW));
    }

    @Test
    void requestRejectionIsTerminalButIdenticalRetryKeepsOriginalReasonAndAudit() {
        var request = collecting();
        request.changeProcessing(rejected("  대상 지역 아님  "), 10L, NOW.plusHours(1));
        request.changeProcessing(rejected("대상 지역 아님"), 20L, NOW.plusHours(2));
        assertThat(request.isRejected()).isTrue();
        assertThat(request.getStatus()).isEqualTo(AdminMaintenanceRequestStatus.CLOSED);
        assertThat(request.getCloseReason()).isEqualTo(AdminMaintenanceCloseReason.REJECTED);
        assertThat(request.getClosedAt()).isEqualTo(NOW.plusHours(1));
        assertThat(request.getProcessingUpdatedByUserId()).isEqualTo(10L);
        assertThat(request.getProcessingUpdatedAt()).isEqualTo(NOW.plusHours(1));
        assertThat(request.getProcessingReason()).isEqualTo("대상 지역 아님");
        conflict(() -> request.changeProcessing(rejected("다른 사유"), 20L, NOW.plusHours(2)));
        conflict(() -> request.changeProcessing(waiting(), 20L, NOW.plusHours(2)));
        conflict(() -> request.startCollection(NOW.plusHours(2), NOW.plusHours(2)));
        conflict(() -> request.extendDeadline(NOW.plusDays(4), NOW.plusHours(2)));
        request.closeAtDeadline(NOW.plusDays(3));
        assertThat(request.getCloseReason()).isEqualTo(AdminMaintenanceCloseReason.REJECTED);
    }

    @Test
    void userClosedRequestCannotChangeProcessingAndResidualInputIsNotConsulted() {
        var request = collecting();
        request.changeProcessing(
                new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.DELAYED, "조율", NOW.plusDays(3)),
                10L,
                NOW);
        AdminMaintenanceOperationFixture.closedByUser(request, AdminMaintenanceCloseReason.MANUAL, NOW.plusHours(1));
        // 사용자 마감은 공개 처리 정보만 지운다. 남은 입력 기한·기록자는 처리 상태가 없으면 판정에 쓰지 않는다.
        assertThat(request.getProcessingStatus()).isNull();
        assertThat(request.getProcessingUpdatedByUserId()).isEqualTo(10L);
        conflict(() -> request.changeProcessing(waiting(), 10L, NOW.plusHours(2)));
        conflict(() -> request.changeProcessing(
                new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.DELAYED, "조율", NOW.plusDays(3)),
                10L,
                NOW.plusHours(2)));
    }

    @Test
    void quoteProcessingDoesNotInventDeliveryAndRetriesPreserveAudit() {
        var quote = pending();
        var delayed =
                new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.DELAYED, "일정 확인", NOW.plusDays(3));
        quote.changeProcessing(delayed, 10L, NOW.withNano(123456789));
        quote.changeProcessing(delayed, 20L, NOW.plusHours(1));
        assertThat(quote.getStatus()).isEqualTo(AdminMaintenanceQuoteStatus.PENDING_DISPATCH);
        assertThat(quote.getSentAt()).isNull();
        assertThat(quote.getProcessingUpdatedAt()).isEqualTo(NOW.withNano(123456000));
        assertThat(quote.getProcessingUpdatedByUserId()).isEqualTo(10L);
        quote.changeProcessing(waiting(), 20L, NOW.plusHours(2));
        assertThat(quote.getProcessingReason()).isNull();
        assertThat(quote.getProcessingUpdatedByUserId()).isEqualTo(20L);
    }

    @Test
    void unsentQuoteCanBeRejectedAndCannotBeDeliveredAfterward() {
        var quote = pending();
        quote.changeProcessing(rejected("취급 분야 아님"), 10L, NOW);
        quote.changeProcessing(rejected("취급 분야 아님"), 20L, NOW.plusHours(1));
        assertThat(quote.getStatus()).isEqualTo(AdminMaintenanceQuoteStatus.CLOSED);
        assertThat(quote.isRejected()).isTrue();
        assertThat(quote.getSentAt()).isNull();
        assertThat(quote.getProcessingUpdatedByUserId()).isEqualTo(10L);
        conflict(() -> quote.recordDelivery(NOW, MaintenanceDeliveryChannel.PHONE, 20L, NOW, NOW));
        conflict(() -> quote.changeProcessing(waiting(), 20L, NOW.plusHours(1)));
        conflict(() -> quote.changeProcessing(rejected("다른 사유"), 20L, NOW.plusHours(1)));
    }

    @Test
    void rejectedDeliveredQuoteRejectsLateReplyAndDeliveryReplayAndSurvivesClosure() {
        var quote = delivered();
        quote.changeProcessing(rejected("업체 접수 제외"), 10L, NOW.plusHours(1));
        conflict(() -> quote.recordDelivery(NOW, MaintenanceDeliveryChannel.PHONE, 20L, NOW, NOW.plusHours(2)));
        conflict(() -> quote.recordResponse(
                response(AdminMaintenanceQuoteStatus.RECEIVED), 20L, NOW.plusDays(2), NOW.plusHours(2)));
        quote.closeUnanswered(AdminMaintenanceCloseReason.DEADLINE);
        assertThat(quote.getProcessingReason()).isEqualTo("업체 접수 제외");
        assertThat(quote.getProcessingUpdatedByUserId()).isEqualTo(10L);
    }

    @Test
    void actualResponseClearsProcessingMetadataAndCannotBeAdministrativelyRewritten() {
        for (var status : List.of(AdminMaintenanceQuoteStatus.RECEIVED, AdminMaintenanceQuoteStatus.DECLINED)) {
            var quote = delivered();
            quote.changeProcessing(
                    new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.DELAYED, "답변 지연", NOW.plusDays(3)),
                    10L,
                    NOW);
            quote.recordResponse(response(status), 20L, NOW.plusDays(3), NOW.plusHours(1));
            assertThat(quote.getProcessingStatus()).isNull();
            assertThat(quote.getProcessingReason()).isNull();
            assertThat(quote.getProcessingUpdatedAt()).isNull();
            assertThat(quote.getProcessingUpdatedByUserId()).isNull();
            conflict(() -> quote.changeProcessing(rejected("변경"), 30L, NOW.plusHours(2)));
        }
    }

    @Test
    void ordinaryClosedQuoteKeepsExistingTimelyLateResponseBehavior() {
        var quote = delivered();
        quote.changeProcessing(
                new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.DELAYED, "조율", NOW.plusDays(3)),
                10L,
                NOW);
        quote.closeUnanswered(AdminMaintenanceCloseReason.MANUAL);
        assertThat(quote.getProcessingStatus()).isNull();
        assertThat(quote.getProcessingReason()).isNull();
        assertThat(quote.getProcessingUpdatedAt()).isNull();
        assertThat(quote.getProcessingUpdatedByUserId()).isNull();
        quote.recordResponse(response(AdminMaintenanceQuoteStatus.RECEIVED), 20L, NOW.plusHours(1), NOW.plusDays(4));
        assertThat(quote.getStatus()).isEqualTo(AdminMaintenanceQuoteStatus.RECEIVED);
    }

    @Test
    void processingRequiresValidActorAndTimeAndDoesNotChangeDeletedRecords() {
        var request = submitted();
        invalid(() -> request.changeProcessing(rejected("사유"), null, NOW));
        invalid(() -> request.changeProcessing(rejected("사유"), 0L, NOW));
        invalid(() -> request.changeProcessing(rejected("사유"), 10L, null));
        invalid(() -> request.changeProcessing(rejected("사유"), 10L, NOW.minusHours(1)));
        request.markDeleted(NOW);
        conflict(() -> request.changeProcessing(rejected("사유"), 10L, NOW));
        var quote = pending();
        invalid(() -> quote.changeProcessing(rejected("사유"), null, NOW));
        invalid(() -> quote.changeProcessing(rejected("사유"), 10L, null));
        quote.markDeleted(NOW);
        conflict(() -> quote.changeProcessing(rejected("사유"), 10L, NOW));
    }

    private AdminMaintenanceRequestOperation submitted() {
        return AdminMaintenanceOperationFixture.submittedRequest(1L, 1L, NOW);
    }

    private AdminMaintenanceRequestOperation collecting() {
        var request = submitted();
        request.startCollection(NOW, NOW);
        return request;
    }

    private AdminMaintenanceQuoteOperation pending() {
        return AdminMaintenanceOperationFixture.pendingQuote(1L, 1L);
    }

    private AdminMaintenanceQuoteOperation delivered() {
        var quote = pending();
        quote.recordDelivery(NOW, MaintenanceDeliveryChannel.PHONE, 10L, NOW, NOW);
        return quote;
    }

    private MaintenanceProcessingUpdate waiting() {
        return new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.WAITING, null, null);
    }

    private MaintenanceProcessingUpdate rejected(String reason) {
        return new MaintenanceProcessingUpdate(AdminMaintenanceProcessingStatus.REJECTED, reason, null);
    }

    private MaintenanceQuoteResponse response(AdminMaintenanceQuoteStatus status) {
        return new MaintenanceQuoteResponse(
                status,
                status == AdminMaintenanceQuoteStatus.RECEIVED ? AdminMaintenanceQuoteType.RANGE : null,
                NOW.plusMinutes(30),
                status == AdminMaintenanceQuoteStatus.RECEIVED ? 100L : null,
                status == AdminMaintenanceQuoteStatus.RECEIVED ? 200L : null,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of(),
                null,
                status == AdminMaintenanceQuoteStatus.DECLINED ? "일정 불가" : null,
                null);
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
