package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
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
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminMaintenanceOwnerQueryRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceQuoteOperationRepository;
import com.landy.admin.infra.persistence.AdminMaintenanceRequestOperationRepository;

/**
 * 운영자의 전달·회신 기록과 처리 상태 변경을 부모 잠금 대상과 함께 검증한다. 기록 결과의 화면 표시는 같은 엔티티를 관리자 응답
 * 조립에 넘겨 확인한다.
 */
class AdminMaintenanceOperationWorkflowTest {

    final LocalDateTime now = LocalDateTime.of(2026, 9, 17, 14, 0);
    final Clock clock = Clock.fixed(now.atZone(ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul"));
    final AdminMaintenanceRequestOperationRepository requests = mock(AdminMaintenanceRequestOperationRepository.class);
    final AdminMaintenanceQuoteOperationRepository quotes = mock(AdminMaintenanceQuoteOperationRepository.class);
    final AdminMaintenanceOwnerQueryRepository owners = mock(AdminMaintenanceOwnerQueryRepository.class);
    final List<AdminMaintenanceQuoteOperation> rows = new ArrayList<>();
    AdminMaintenanceRequestOperation request;
    AdminMaintenanceProcessingUpdater processing;
    AdminMaintenanceQuoteRecorder replies;

    @BeforeEach
    void setup() {
        request = AdminMaintenanceOperationFixture.submittedRequest(10L, 1L, now.minusHours(2));
        when(requests.lockActiveRequest(10L)).thenAnswer(i -> Optional.of(request));
        when(owners.existsByUserIdAndDeletedAtIsNull(1L)).thenReturn(true);
        when(quotes.findByRequestIdAndDeletedAtIsNullOrderByQuoteIdAsc(10L)).thenAnswer(i -> List.copyOf(rows));
        when(quotes.findRequestIdForQuoteId(anyLong()))
                .thenAnswer(i -> rows.stream()
                        .filter(q -> q.getQuoteId().equals(i.getArgument(0)))
                        .map(q -> q.getRequestId())
                        .findFirst());
        when(quotes.findByQuoteIdAndDeletedAtIsNull(anyLong()))
                .thenAnswer(i -> rows.stream()
                        .filter(q -> q.getQuoteId().equals(i.getArgument(0)))
                        .findFirst());
        processing = new AdminMaintenanceProcessingUpdater(loader(), quotes, clock);
        replies = new AdminMaintenanceQuoteRecorder(loader(), quotes, clock);
    }

    @Test
    void requestDelayBeforeDeliveryPersistsACommonExtendedDeadline() {
        var quote = pending();
        processing.changeRequest(
                70L, 10L, update(AdminMaintenanceProcessingStatus.DELAYED, "추가 확인", now.plusHours(72)));
        assertThat(request.getProcessingStatus()).isEqualTo(AdminMaintenanceProcessingStatus.DELAYED);
        assertThat(request.getClosesAt()).isEqualTo(now.plusHours(72));
        assertThat(request.getCollectionStartedAt()).isNull();
        replies.recordDelivery(71L, quote.getQuoteId(), now, MaintenanceDeliveryChannel.PHONE);
        assertThat(request.getClosesAt()).isEqualTo(now.plusHours(72));
        assertThat(request.getCollectionStartedAt()).isEqualTo(now);
        assertThat(AdminMaintenanceResponseAssembler.request(request, now).processingStatus())
                .isEqualTo(AdminMaintenanceProcessingStatus.DELAYED);
    }

    @Test
    void firstDeliveryStillGetsFortyEightHoursWhenPriorExtensionWasShorter() {
        var quote = pending();
        processing.changeRequest(70L, 10L, update(AdminMaintenanceProcessingStatus.DELAYED, "담당 확인", now.plusHours(1)));
        replies.recordDelivery(71L, quote.getQuoteId(), now, MaintenanceDeliveryChannel.PHONE);
        assertThat(request.getClosesAt()).isEqualTo(now.plusHours(48));
    }

    @Test
    void quoteDelayExtendsCommonDeadlineAndCountsPendingByActualDelivery() {
        var unsent = pending();
        var sent = delivered();
        var deadline = now.plusHours(72);
        processing.changeQuote(
                70L, unsent.getQuoteId(), update(AdminMaintenanceProcessingStatus.DELAYED, "연락 일정", deadline));
        processing.changeQuote(
                71L, sent.getQuoteId(), update(AdminMaintenanceProcessingStatus.DELAYED, "회신 일정", deadline));
        var counts =
                AdminMaintenanceResponseAssembler.counts(AdminMaintenanceResponseAssembler.quotes(request, rows, now));
        assertThat(request.getClosesAt()).isEqualTo(deadline);
        assertThat(counts.pendingCount()).isEqualTo(2);
        assertThat(counts.delayedCount()).isEqualTo(2);
        assertThat(counts.pendingDispatchCount()).isEqualTo(1);
        assertThat(counts.waitingCount()).isEqualTo(1);
        processing.changeQuote(72L, sent.getQuoteId(), update(AdminMaintenanceProcessingStatus.WAITING, null, null));
        assertThat(request.getClosesAt()).isEqualTo(deadline);
        var restored = AdminMaintenanceResponseAssembler.quote(request, sent, now);
        assertThat(restored.processingStatus()).isEqualTo(AdminMaintenanceProcessingStatus.WAITING);
        assertThat(restored.processingReason()).isNull();
        assertThat(AdminMaintenanceResponseAssembler.counts(
                                AdminMaintenanceResponseAssembler.quotes(request, rows, now))
                        .delayedCount())
                .isEqualTo(1);
    }

    @Test
    void requestRejectionCascadesOnlyPendingAndPreservesPublishedAndIndividualDecisions() {
        var unsent = pending();
        var sent = delivered();
        var received = delivered();
        received.recordResponse(response(), 60L, request.effectiveDeadline(), now);
        var declined = delivered();
        declined.recordResponse(declined(), 61L, request.effectiveDeadline(), now);
        var individual = pending();
        processing.changeQuote(
                62L, individual.getQuoteId(), update(AdminMaintenanceProcessingStatus.REJECTED, "업체 개별 사유", null));
        var receivedBefore = received.responseData();
        processing.changeRequest(70L, 10L, update(AdminMaintenanceProcessingStatus.REJECTED, "요청 전체 사유", null));
        assertThat(request.getStatus()).isEqualTo(AdminMaintenanceRequestStatus.CLOSED);
        assertThat(request.getCloseReason()).isEqualTo(AdminMaintenanceCloseReason.REJECTED);
        for (var quote : List.of(unsent, sent)) {
            assertThat(quote.getStatus()).isEqualTo(AdminMaintenanceQuoteStatus.CLOSED);
            assertThat(quote.getProcessingStatus()).isEqualTo(AdminMaintenanceProcessingStatus.REJECTED);
            assertThat(quote.getProcessingReason()).isEqualTo("요청 전체 사유");
            assertThat(quote.getRespondedAt()).isNull();
        }
        assertThat(received.responseData()).isEqualTo(receivedBefore);
        assertThat(declined.getStatus()).isEqualTo(AdminMaintenanceQuoteStatus.DECLINED);
        assertThat(declined.getDeclineReason()).isEqualTo("업체 작업 불가");
        assertThat(individual.getProcessingReason()).isEqualTo("업체 개별 사유");
        assertThat(individual.getProcessingUpdatedByUserId()).isEqualTo(62L);
        var counts =
                AdminMaintenanceResponseAssembler.counts(AdminMaintenanceResponseAssembler.quotes(request, rows, now));
        assertThat(counts.targetCount()).isEqualTo(5);
        assertThat(counts.receivedCount()).isEqualTo(1);
        assertThat(counts.declinedCount()).isEqualTo(1);
        assertThat(counts.rejectedCount()).isEqualTo(3);
        assertThat(counts.pendingCount()).isZero();
    }

    @Test
    void rejectedRequestCannotReceiveNewDeliveryOrTimelyLateReplyOrReopen() {
        var unsent = pending();
        var sent = delivered();
        processing.changeRequest(70L, 10L, update(AdminMaintenanceProcessingStatus.REJECTED, "접수 불가", null));
        assertThatThrownBy(
                        () -> replies.recordDelivery(71L, unsent.getQuoteId(), now, MaintenanceDeliveryChannel.PHONE))
                .isInstanceOf(AdminException.class);
        assertThatThrownBy(() -> replies.recordResponse(71L, sent.getQuoteId(), response()))
                .isInstanceOf(AdminException.class);
        assertThatThrownBy(() -> processing.changeRequest(
                        71L, 10L, update(AdminMaintenanceProcessingStatus.WAITING, null, null)))
                .isInstanceOf(AdminException.class);
        assertThatThrownBy(() -> processing.changeRequest(
                        71L, 10L, update(AdminMaintenanceProcessingStatus.DELAYED, null, now.plusDays(4))))
                .isInstanceOf(AdminException.class);
    }

    @Test
    void individualRejectionBlocksOnlyThatQuoteAndOtherReplyRemainsImmediatelyPublic() {
        var rejected = pending();
        var other = delivered();
        processing.changeQuote(
                70L, rejected.getQuoteId(), update(AdminMaintenanceProcessingStatus.REJECTED, "범위 외", null));
        assertThatThrownBy(
                        () -> replies.recordDelivery(71L, rejected.getQuoteId(), now, MaintenanceDeliveryChannel.PHONE))
                .isInstanceOf(AdminException.class);
        assertThatThrownBy(() -> replies.recordResponse(71L, rejected.getQuoteId(), response()))
                .isInstanceOf(AdminException.class);
        replies.recordResponse(72L, other.getQuoteId(), response());
        assertThat(request.getStatus()).isEqualTo(AdminMaintenanceRequestStatus.COLLECTING);
        var published = AdminMaintenanceResponseAssembler.quote(request, other, now);
        assertThat(published.minAmount()).isEqualTo(100L);
        assertThat(published.processingStatus()).isNull();
        assertThat(AdminMaintenanceResponseAssembler.counts(
                                AdminMaintenanceResponseAssembler.quotes(request, rows, now))
                        .rejectedCount())
                .isEqualTo(1);
    }

    @Test
    void changingOnlyQuoteDeadlineUpdatesProcessingActorAndTimestamp() {
        var quote = delivered();
        var original = update(AdminMaintenanceProcessingStatus.DELAYED, "확인 중", now.plusDays(3));
        processing.changeQuote(70L, quote.getQuoteId(), original);
        var later = new AdminMaintenanceProcessingUpdater(loader(), quotes, Clock.offset(clock, Duration.ofHours(1)));

        later.changeQuote(
                80L, quote.getQuoteId(), update(AdminMaintenanceProcessingStatus.DELAYED, "확인 중", now.plusDays(4)));

        assertThat(request.getClosesAt()).isEqualTo(now.plusDays(4));
        assertThat(quote.getProcessingUpdatedByUserId()).isEqualTo(80L);
        assertThat(quote.getProcessingUpdatedAt()).isEqualTo(now.plusHours(1));
        assertThatThrownBy(() -> later.changeQuote(70L, quote.getQuoteId(), original))
                .isInstanceOf(AdminException.class);
    }

    @Test
    void identicalRetriesPreserveOriginalActorAndTimestampForRequestAndQuote() {
        var quote = delivered();
        var delayed = update(AdminMaintenanceProcessingStatus.DELAYED, "확인 중", now.plusDays(4));
        processing.changeQuote(70L, quote.getQuoteId(), delayed);
        var later =
                new AdminMaintenanceProcessingUpdater(loader(), quotes, Clock.offset(clock, Duration.ofMinutes(10)));
        later.changeQuote(99L, quote.getQuoteId(), delayed);
        assertThat(quote.getProcessingUpdatedByUserId()).isEqualTo(70L);
        assertThat(quote.getProcessingUpdatedAt()).isEqualTo(now);
        var rejection = update(AdminMaintenanceProcessingStatus.REJECTED, "접수 범위 외", null);
        processing.changeRequest(71L, 10L, rejection);
        later.changeRequest(99L, 10L, rejection);
        assertThat(request.getProcessingUpdatedByUserId()).isEqualTo(71L);
        assertThat(request.getProcessingUpdatedAt()).isEqualTo(now);
        assertThat(quote.getProcessingUpdatedByUserId()).isEqualTo(71L);
        assertThat(quote.getProcessingUpdatedAt()).isEqualTo(now);
    }

    @Test
    void effectiveExpiryClearsVisibleProcessingAndCannotBeExtendedOrChanged() {
        var quote = delivered();
        var delayed = update(AdminMaintenanceProcessingStatus.DELAYED, "확인 중", now.plusDays(4));
        processing.changeRequest(70L, 10L, delayed);
        processing.changeQuote(70L, quote.getQuoteId(), delayed);
        var expiredAt = now.plusDays(4);
        assertThat(AdminMaintenanceResponseAssembler.request(request, expiredAt).processingStatus())
                .isNull();
        var projected = AdminMaintenanceResponseAssembler.quote(request, quote, expiredAt);
        assertThat(projected.status()).isEqualTo(AdminMaintenanceQuoteStatus.EXPIRED);
        assertThat(projected.processingStatus()).isNull();
        assertThat(AdminMaintenanceResponseAssembler.counts(List.of(projected)).delayedCount())
                .isZero();
        var afterExpiry =
                new AdminMaintenanceProcessingUpdater(loader(), quotes, Clock.offset(clock, Duration.ofDays(4)));
        assertThatThrownBy(() -> afterExpiry.changeRequest(
                        71L, 10L, update(AdminMaintenanceProcessingStatus.DELAYED, "늦은 연장", now.plusDays(5))))
                .isInstanceOf(AdminException.class);
        assertThatThrownBy(() -> afterExpiry.changeQuote(
                        71L, quote.getQuoteId(), update(AdminMaintenanceProcessingStatus.WAITING, null, null)))
                .isInstanceOf(AdminException.class);
    }

    @Test
    void manualCloseCannotChangeRequestOrQuoteProcessing() {
        var quote = delivered();
        AdminMaintenanceOperationFixture.closedByUser(request, AdminMaintenanceCloseReason.MANUAL, now);
        assertThatThrownBy(() -> processing.changeRequest(
                        70L, 10L, update(AdminMaintenanceProcessingStatus.WAITING, null, null)))
                .isInstanceOf(AdminException.class);
        assertThatThrownBy(() -> processing.changeQuote(
                        70L, quote.getQuoteId(), update(AdminMaintenanceProcessingStatus.REJECTED, "종료 후", null)))
                .isInstanceOf(AdminException.class);
    }

    @Test
    void inactiveOwnerOrDraftCannotChangeProcessing() {
        when(owners.existsByUserIdAndDeletedAtIsNull(1L)).thenReturn(false);
        assertThatThrownBy(() -> processing.changeRequest(
                        70L, 10L, update(AdminMaintenanceProcessingStatus.REJECTED, "탈퇴 후", null)))
                .isInstanceOf(AdminException.class);
        when(owners.existsByUserIdAndDeletedAtIsNull(1L)).thenReturn(true);
        request = AdminMaintenanceOperationFixture.draftRequest(10L, 1L);
        assertThatThrownBy(() -> processing.changeRequest(
                        70L, 10L, update(AdminMaintenanceProcessingStatus.WAITING, null, null)))
                .isInstanceOf(AdminException.class);
    }

    @Test
    void lateResponsePreservesClosedParentAndOriginalRecorderOnRetry() {
        request = AdminMaintenanceOperationFixture.submittedRequest(10L, 1L, now.minusHours(50));
        request.startCollection(now.minusHours(49), now.minusHours(49));
        var quote = pending();
        quote.recordDelivery(
                now.minusHours(49), MaintenanceDeliveryChannel.PHONE, 3L, request.getSubmittedAt(), now.minusHours(49));
        var response = rangeResponse(100L, 200L, now.minusHours(2));
        replies.recordResponse(3L, quote.getQuoteId(), response);
        replies.recordResponse(4L, quote.getQuoteId(), response);
        assertThat(request.getStatus()).isEqualTo(AdminMaintenanceRequestStatus.CLOSED);
        assertThat(quote.getStatus()).isEqualTo(AdminMaintenanceQuoteStatus.RECEIVED);
        assertThat(quote.getRecordedByUserId()).isEqualTo(3L);
        assertThatThrownBy(() ->
                        replies.recordResponse(4L, quote.getQuoteId(), rangeResponse(200L, 300L, now.minusHours(2))))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void deadlineBlocksNewDeliveryButAllowsIdenticalPreviouslyRecordedDelivery() {
        request = AdminMaintenanceOperationFixture.submittedRequest(10L, 1L, now.minusHours(50));
        request.startCollection(now.minusHours(49), now.minusHours(49));
        var quote = pending();
        assertThatThrownBy(() -> replies.recordDelivery(
                        3L, quote.getQuoteId(), now.minusHours(2), MaintenanceDeliveryChannel.PHONE))
                .isInstanceOf(RuntimeException.class);
        var prior = pending();
        prior.recordDelivery(
                now.minusHours(49), MaintenanceDeliveryChannel.PHONE, 3L, request.getSubmittedAt(), now.minusHours(49));
        replies.recordDelivery(4L, prior.getQuoteId(), now.minusHours(49), MaintenanceDeliveryChannel.PHONE);
        assertThat(prior.getSentByUserId()).isEqualTo(3L);
        assertThatThrownBy(() -> replies.recordResponse(4L, prior.getQuoteId(), rangeResponse(100L, 200L, now)))
                .isInstanceOf(RuntimeException.class);
    }

    AdminMaintenanceOperationTargetLoader loader() {
        return new AdminMaintenanceOperationTargetLoader(requests, quotes, owners);
    }

    AdminMaintenanceQuoteOperation pending() {
        var quote = AdminMaintenanceOperationFixture.pendingQuote(30L + rows.size(), 10L);
        rows.add(quote);
        return quote;
    }

    AdminMaintenanceQuoteOperation delivered() {
        var quote = pending();
        if (request.getCollectionStartedAt() == null) request.startCollection(now.minusHours(1), now.minusHours(1));
        quote.recordDelivery(
                now.minusHours(1), MaintenanceDeliveryChannel.PHONE, 60L, request.getSubmittedAt(), now.minusHours(1));
        return quote;
    }

    MaintenanceProcessingUpdate update(AdminMaintenanceProcessingStatus status, String reason, LocalDateTime deadline) {
        return new MaintenanceProcessingUpdate(status, reason, deadline);
    }

    MaintenanceQuoteResponse response() {
        return new MaintenanceQuoteResponse(
                AdminMaintenanceQuoteStatus.RECEIVED,
                AdminMaintenanceQuoteType.RANGE,
                now,
                100L,
                200L,
                true,
                null,
                null,
                true,
                null,
                null,
                List.of(),
                "공개 조건",
                null,
                "운영 메모 비공개");
    }

    MaintenanceQuoteResponse declined() {
        return new MaintenanceQuoteResponse(
                AdminMaintenanceQuoteStatus.DECLINED,
                null,
                now,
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
                "업체 작업 불가",
                "운영 메모 비공개");
    }

    MaintenanceQuoteResponse rangeResponse(Long min, Long max, LocalDateTime respondedAt) {
        return new MaintenanceQuoteResponse(
                AdminMaintenanceQuoteStatus.RECEIVED,
                AdminMaintenanceQuoteType.RANGE,
                respondedAt,
                min,
                max,
                true,
                null,
                null,
                false,
                10L,
                20L,
                List.of(),
                "조건",
                null,
                "비공개");
    }
}
