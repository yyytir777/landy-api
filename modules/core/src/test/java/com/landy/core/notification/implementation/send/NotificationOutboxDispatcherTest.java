package com.landy.core.notification.implementation.send;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.data.util.Pair;

import tools.jackson.databind.json.JsonMapper;

import com.landy.core.fixture.NotificationFixture;
import com.landy.core.fixture.NotificationOutboxEventFixture;
import com.landy.core.notification.application.dto.DispatchResult;
import com.landy.core.notification.application.dto.PushContent;
import com.landy.core.notification.application.dto.PushSendResult;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.entity.NotificationOutboxEvent;
import com.landy.core.notification.domain.type.NotificationDeliveryStatus;
import com.landy.core.notification.domain.type.NotificationType;
import com.landy.core.notification.infra.persistence.FcmTokenRepository;
import com.landy.core.notification.infra.persistence.NotificationOutboxEventRepository;
import com.landy.core.notification.infra.persistence.NotificationRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class NotificationOutboxDispatcherTest {

    private static final ZoneId ZONE_ID = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 5, 5, 9, 0);
    private static final Clock CLOCK = Clock.fixed(Instant.from(NOW.atZone(ZONE_ID)), ZONE_ID);
    private static final int MAX_ATTEMPTS = 7;
    private static final int RETRY_DELAY_MINUTES = 10;

    private long nextOutboxId = 1L;

    @Mock
    private NotificationOutboxEventRepository notificationOutboxRepository;

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private FcmTokenRepository fcmTokenRepository;

    @Mock
    private PushGateway pushGateway;

    @Captor
    private ArgumentCaptor<List<Pair<String, PushContent>>> messagesCaptor;

    @Test
    void emptyTargetsDoNotOpenClaimTransactionOrCallFcm() {
        NotificationOutboxRecorder recorder = mock(NotificationOutboxRecorder.class);
        PushGateway gateway = mock(PushGateway.class);
        Clock clock = mock(Clock.class);
        NotificationOutboxDispatcher dispatcher = new NotificationOutboxDispatcher(recorder, gateway, clock);

        DispatchResult result = dispatcher.dispatchSpecific(List.of());

        assertThat(result).isEqualTo(DispatchResult.empty());
        verifyNoInteractions(recorder, gateway, clock);
    }

    @Test
    void dispatchBatchRejectsNonPositivePageSize() {
        assertThatThrownBy(() -> dispatcher().dispatchBatch(0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("notification.schedule.dispatch-size는 양수여야 합니다.");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsNonPositiveRetryDelay(int retryDelayMinutes) {
        assertThatThrownBy(() -> new NotificationOutboxRecorder(
                        notificationOutboxRepository,
                        notificationRepository,
                        fcmTokenRepository,
                        JsonMapper.builder().build(),
                        MAX_ATTEMPTS,
                        retryDelayMinutes))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("notification.retry.delay-minutes는 양수여야 합니다.");
    }

    @Test
    void dispatchBatchSendsEachMessageAndMarksOutboxSent() {
        NotificationOutboxEvent outbox = outbox();
        givenSendable(notification(), outbox);

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(1);
        verify(pushGateway).sendEach(messagesCaptor.capture());
        List<Pair<String, PushContent>> messages = messagesCaptor.getValue();
        assertThat(messages).extracting(Pair::getFirst).containsExactly("token-1");
        PushContent message = messages.getFirst().getSecond();
        assertThat(message.title()).isEqualTo("납부일 알림");
        assertThat(message.body()).isEqualTo("홍길동님의 납부일입니다.");
        assertThat(message.data())
                .containsEntry("notificationId", "100")
                .containsEntry("tenantId", "10")
                .containsEntry("type", "DUE")
                .containsEntry("targetDate", "2026-05-05")
                .containsEntry("daysAfterDueDate", "0");
        assertThat(outbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SENT);
        assertThat(outbox.getAttempts()).isEqualTo(1);
    }

    @Test
    void dispatchBatchUsesSnapshottedContractPayload() throws Exception {
        PushContent snapshotted = PushContent.builder()
                .title("세입자 등록 완료")
                .body("계약서 2건의 처리가 완료됐어요.")
                .data(java.util.Map.of(
                        "type", "CONTRACT_REGISTERED",
                        "notificationId", "100",
                        "jobId", "job-1",
                        "registeredCount", "2",
                        "failedCount", "0"))
                .build();
        String payloadJson = JsonMapper.builder().build().writeValueAsString(snapshotted);
        NotificationOutboxEvent outbox = outbox(payloadJson);
        givenSendable(notification(), outbox);

        dispatcher().dispatchBatch(100);

        verify(pushGateway).sendEach(messagesCaptor.capture());
        PushContent sent = messagesCaptor.getValue().getFirst().getSecond();
        assertThat(sent).isEqualTo(snapshotted);
    }

    @Test
    void dispatchBatchSendsMultipleLegacyOutboxesForSameUserWithSendEach() {
        NotificationOutboxEvent firstOutbox = outbox(100L, 1L);
        NotificationOutboxEvent secondOutbox = outbox(101L, 1L);
        givenReadyOutboxes(firstOutbox, secondOutbox);
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(notification(100L, 10L, "홍길동님의 납부일입니다.")));
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(101L))
                .willReturn(Optional.of(notification(101L, 11L, "김철수님의 납부일입니다.")));
        givenActiveTokens();
        given(pushGateway.sendEach(any())).willReturn(successBatch(2));

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(2);
        verify(pushGateway).sendEach(messagesCaptor.capture());
        List<Pair<String, PushContent>> messages = messagesCaptor.getValue();
        assertThat(messages).hasSize(2);
        assertThat(messages).extracting(Pair::getFirst).containsExactly("token-1", "token-1");
        assertThat(messages)
                .extracting(pair -> pair.getSecond().data().get("notificationId"))
                .containsExactly("100", "101");
        assertThat(messages)
                .extracting(pair -> pair.getSecond().body())
                .containsExactly("홍길동님의 납부일입니다.", "김철수님의 납부일입니다.");
        assertThat(firstOutbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SENT);
        assertThat(secondOutbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SENT);
    }

    @Test
    void dispatchBatchMarksOnlyFailedOutboxFromBatchResponse() {
        NotificationOutboxEvent firstOutbox = outbox(100L, 1L, 201L, "token-1");
        NotificationOutboxEvent secondOutbox = outbox(101L, 1L, 202L, "token-2");
        NotificationOutboxEvent thirdOutbox = outbox(102L, 1L, 203L, "token-3");
        givenReadyOutboxes(firstOutbox, secondOutbox, thirdOutbox);
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(notification(100L, 10L, "첫 번째 메시지")));
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(101L))
                .willReturn(Optional.of(notification(101L, 11L, "두 번째 메시지")));
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(102L))
                .willReturn(Optional.of(notification(102L, 12L, "세 번째 메시지")));
        givenActiveTokens();
        given(pushGateway.sendEach(any()))
                .willReturn(List.of(
                        PushSendResult.success("message-id"),
                        PushSendResult.retryableFailure("INTERNAL", "Internal server error."),
                        PushSendResult.success("message-id")));

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(3);
        assertThat(firstOutbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SENT);
        assertThat(secondOutbox.getStatus()).isEqualTo(NotificationDeliveryStatus.FAILED);
        assertThat(secondOutbox.getLastErrorCode()).isEqualTo("INTERNAL");
        assertThat(secondOutbox.getLastErrorMessage()).isEqualTo("Internal server error.");
        assertThat(thirdOutbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SENT);
    }

    @Test
    void dispatchBatchRetriesFailedOutboxWhenRetryDelayHasPassed() {
        NotificationOutboxEvent outbox = failedOutbox();
        givenSendable(notification(), outbox);

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(1);
        assertThat(outbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SENT);
        assertThat(outbox.getAttempts()).isEqualTo(2);
    }

    @ParameterizedTest
    @CsvSource({"INVALID_ARGUMENT", "THIRD_PARTY_AUTH_ERROR"})
    void dispatchBatchSkipsAndReportsServerSidePermanentFcmFailure(String errorCode, CapturedOutput output) {
        NotificationOutboxEvent outbox = outbox();
        givenPrepared(notification(), outbox);
        given(pushGateway.sendEach(any()))
                .willReturn(List.of(PushSendResult.permanentFailure(errorCode, "Invalid message payload.")));

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(1);
        assertThat(outbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SKIPPED);
        assertThat(outbox.getAttempts()).isEqualTo(1);
        assertThat(outbox.getLastErrorCode()).isEqualTo(errorCode);
        assertThat(outbox.getLastErrorMessage()).isEqualTo("Invalid message payload.");
        // 토큰 탓이 아닌 실패라 토큰은 남긴다
        verify(fcmTokenRepository, never()).deleteAllByValueIn(any());
        assertThat(output.getOut()).contains("ERROR", "재시도 불가 발송 실패: outboxId=1, errorCode=" + errorCode);
        assertThat(output.getOut()).doesNotContain("token-1", "Invalid message payload.");
    }

    @Test
    void dispatchBatchDeletesTokenWhenFcmRejectsItAsInvalid(CapturedOutput output) {
        NotificationOutboxEvent outbox = outbox();
        givenPrepared(notification(), outbox);
        given(pushGateway.sendEach(any()))
                .willReturn(List.of(PushSendResult.invalidToken("UNREGISTERED", "Requested entity was not found.")));

        dispatcher().dispatchBatch(100);

        assertThat(outbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SKIPPED);
        assertThat(outbox.getLastErrorCode()).isEqualTo("UNREGISTERED");
        verify(fcmTokenRepository).deleteAllByValueIn(List.of("token-1"));
        assertThat(output.getOut()).doesNotContain("재시도 불가 발송 실패");
    }

    @Test
    void dispatchBatchDeletesEachInvalidTokenOnlyOnce() {
        // 같은 토큰으로 두 알림이 발송되면 무효 판정도 두 번 나온다
        NotificationOutboxEvent first = outbox(100L, 1L, 1000L, "token-1");
        NotificationOutboxEvent second = outbox(100L, 1L, 1000L, "token-1");
        givenPrepared(notification(), first, second);
        given(pushGateway.sendEach(any()))
                .willReturn(List.of(
                        PushSendResult.invalidToken("UNREGISTERED", "Requested entity was not found."),
                        PushSendResult.invalidToken("UNREGISTERED", "Requested entity was not found.")));

        dispatcher().dispatchBatch(100);

        verify(fcmTokenRepository).deleteAllByValueIn(List.of("token-1"));
    }

    @Test
    void dispatchBatchSendsEachInFirebaseSizedBatches() {
        List<NotificationOutboxEvent> outboxes = IntStream.range(0, 501)
                .mapToObj(index -> outbox(100L, 1L, 1000L + index, "token-" + index))
                .toList();
        givenPrepared(notification(), outboxes.toArray(NotificationOutboxEvent[]::new));
        given(pushGateway.sendEach(any())).willReturn(successBatch(500), successBatch(1));

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(501);
        verify(pushGateway, times(2)).sendEach(messagesCaptor.capture());
        assertThat(messagesCaptor.getAllValues()).extracting(List::size).containsExactly(500, 1);
        assertThat(outboxes)
                .allSatisfy(outbox -> assertThat(outbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SENT));
    }

    @Test
    void dispatchBatchSkipsOutboxWhenFcmTokenIsNoLongerActiveForUser() {
        NotificationOutboxEvent outbox = outbox();
        givenReadyOutboxes(outbox);
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(notification()));
        given(fcmTokenRepository.existsByFcmTokenIdAndUserIdAndValueAndDeletedAtIsNull(201L, 1L, "token-1"))
                .willReturn(false);

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(1);
        verify(pushGateway, never()).sendEach(any());
        assertThat(outbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SKIPPED);
        assertThat(outbox.getLastErrorMessage()).isEqualTo("FCM 토큰 비활성 또는 소유자 변경");
    }

    @Test
    void dispatchBatchSkipsOutboxWhenNotificationTargetDateHasPassed() {
        NotificationOutboxEvent outbox = outbox();
        givenReadyOutboxes(outbox);
        Notification yesterday = NotificationFixture.builder()
                .notificationId(100L)
                .userId(1L)
                .tenantId(10L)
                .title("납부일 알림")
                .content("홍길동님의 납부일입니다.")
                .type(NotificationType.DUE)
                .targetDate(NOW.toLocalDate().minusDays(1))
                .build();
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(yesterday));

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(1);
        verify(pushGateway, never()).sendEach(any());
        assertThat(outbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SKIPPED);
        assertThat(outbox.getLastErrorMessage()).isEqualTo("발송일이 지난 알림");
    }

    @ParameterizedTest
    @EnumSource(
            value = NotificationType.class,
            names = {"PAYMENT_RECORDED", "CONTRACT_REGISTERED", "CONTRACT_FAILED", "CUSTOM"})
    void recoversResultNotificationsOnTheNextDailyDispatch(NotificationType type) {
        NotificationOutboxEvent outbox = failedOutbox();
        givenSendable(
                NotificationFixture.builder()
                        .notificationId(100L)
                        .type(type)
                        .targetDate(NOW.toLocalDate().minusDays(1))
                        .build(),
                outbox);

        dispatcher().dispatchBatch(100);

        assertThat(outbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SENT);
        assertThat(outbox.getAttempts()).isEqualTo(2);
        verify(pushGateway).sendEach(any());
    }

    @ParameterizedTest
    @CsvSource({
        "CONTRACT_EXPIRING, 2026-08-05, SENT",
        "CONTRACT_EXPIRING, 2026-08-04, SKIPPED",
        "CONTRACT_STARTING, 2026-05-08, SENT",
        "CONTRACT_STARTING, 2026-05-07, SKIPPED"
    })
    void scheduledContractReminderExpiresAfterItsReminderDate(
            NotificationType type, LocalDate contractEndDate, NotificationDeliveryStatus expected) {
        NotificationOutboxEvent outbox = outbox();
        givenReadyOutboxes(outbox);
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(NotificationFixture.builder()
                        .notificationId(100L)
                        .type(type)
                        .targetDate(contractEndDate)
                        // 과거 날짜를 재실행해 오늘 저장돼도 안내 대상일을 기준으로 만료한다.
                        .createdAt(NOW)
                        .sentAt(NOW)
                        .build()));
        if (expected == NotificationDeliveryStatus.SENT) {
            givenActiveTokens();
            given(pushGateway.sendEach(any())).willReturn(successBatch(1));
        }

        dispatcher().dispatchBatch(100);

        assertThat(outbox.getStatus()).isEqualTo(expected);
        if (expected == NotificationDeliveryStatus.SKIPPED) {
            verifyNoInteractions(pushGateway);
        }
    }

    @ParameterizedTest
    @CsvSource({"1, 1", "5, 5", "1, null"})
    void sendsTodaysOverdueNotificationUsingGenerationDate(int dueDaysAgo, String persistedDays) {
        NotificationOutboxEvent outbox = outbox();
        Notification overdue = NotificationFixture.builder()
                .notificationId(100L)
                .type(NotificationType.OVERDUE)
                .targetDate(NOW.toLocalDate().minusDays(dueDaysAgo))
                .daysAfterDueDate("null".equals(persistedDays) ? null : Integer.valueOf(persistedDays))
                .build();
        givenSendable(overdue, outbox);

        dispatcher().dispatchBatch(100);

        assertThat(outbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SENT);
        verify(pushGateway).sendEach(any());
    }

    @Test
    void skipsAnOverdueNotificationFromYesterdayEvenWhenRecreatedToday() {
        NotificationOutboxEvent outbox = outbox();
        givenReadyOutboxes(outbox);
        Notification overdue = NotificationFixture.builder()
                .notificationId(100L)
                .type(NotificationType.OVERDUE)
                .targetDate(NOW.toLocalDate().minusDays(5))
                .daysAfterDueDate(4)
                .createdAt(NOW)
                .sentAt(NOW)
                .build();
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(overdue));

        dispatcher().dispatchBatch(100);

        assertThat(outbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SKIPPED);
        verifyNoInteractions(pushGateway);
    }

    @Test
    void sendsAggregatedPushWhoseRepresentativeIsTodaysOverdueNotification() {
        NotificationOutboxEvent outbox = outbox("{\"title\":\"새 알림이 2건 있어요\",\"body\":\"납부일 1건 · 미납 1건을 확인해 주세요.\"}");
        givenSendable(
                NotificationFixture.builder()
                        .notificationId(100L)
                        .type(NotificationType.OVERDUE)
                        .targetDate(NOW.toLocalDate().minusDays(5))
                        .daysAfterDueDate(5)
                        .build(),
                outbox);

        dispatcher().dispatchBatch(100);

        assertThat(outbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SENT);
        verify(pushGateway).sendEach(messagesCaptor.capture());
        assertThat(messagesCaptor.getValue().getFirst().getSecond().title()).isEqualTo("새 알림이 2건 있어요");
    }

    @Test
    void dispatchBatchSkipsAggregatedPushWhenItsRepresentativeNotificationWasDeleted() {
        NotificationOutboxEvent outbox = outbox("{\"title\":\"새 알림이 2건 있어요\",\"body\":\"미납 2건을 확인해 주세요.\"}");
        givenReadyOutboxes(outbox);
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.empty());

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(1);
        assertThat(outbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SKIPPED);
        assertThat(outbox.getLastErrorMessage()).isEqualTo("알림 없음");
        verify(pushGateway, never()).sendEach(any());
    }

    @Test
    void dispatchBatchLogsPrepareAndSendResultsTogether(CapturedOutput output) {
        NotificationOutboxEvent sentOutbox = outbox(100L, 1L, 201L, "token-1");
        NotificationOutboxEvent skippedOutbox = outbox(101L, 1L, 202L, "token-2");
        NotificationOutboxEvent failedOutbox = outbox(102L, 1L, 203L, "token-3");
        givenReadyOutboxes(sentOutbox, skippedOutbox, failedOutbox);
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(notification()));
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(101L))
                .willReturn(Optional.empty());
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(102L))
                .willThrow(new IllegalStateException("알림 조회 실패"));
        givenActiveTokens();
        given(pushGateway.sendEach(any())).willReturn(successBatch(1));

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(3);
        assertThat(sentOutbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SENT);
        assertThat(skippedOutbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SKIPPED);
        assertThat(failedOutbox.getStatus()).isEqualTo(NotificationDeliveryStatus.FAILED);
        assertThat(output).contains("claimed=3, sent=1, failed=1, skipped=1");
    }

    @Test
    void dispatchBatchMarksOutboxFailedWhenFcmFails() {
        NotificationOutboxEvent outbox = outbox();
        givenPrepared(notification(), outbox);
        willThrow(BusinessException.of(ErrorCode.FCM_FAILED)).given(pushGateway).sendEach(any());

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(1);
        assertThat(outbox.getStatus()).isEqualTo(NotificationDeliveryStatus.FAILED);
        assertThat(outbox.getAttempts()).isEqualTo(1);
        assertThat(outbox.getLastErrorMessage()).isEqualTo("FCM 메시지 발송에 실패했습니다.");
    }

    @Test
    void dispatchSpecificSkipsMarkForOutboxSoftDeletedAfterClaim() {
        NotificationOutboxEvent outbox = outbox();
        given(notificationOutboxRepository.findAllByNotificationOutboxEventIdInAndDeletedAtIsNull(
                        List.of(outbox.getNotificationOutboxEventId())))
                .willReturn(List.of(outbox), List.of());
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(notification()));
        givenActiveTokens();
        LocalDateTime deletedAt = NOW.plusSeconds(1);
        given(pushGateway.sendEach(any())).willAnswer(invocation -> {
            outbox.markDeleted(deletedAt);
            return successBatch(1);
        });

        DispatchResult result = dispatcher().dispatchSpecific(List.of(outbox));

        assertThat(result).isEqualTo(new DispatchResult(0, 0, 0, 0));
        assertThat(outbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SENDING);
        assertThat(outbox.getAttempts()).isZero();
        assertThat(outbox.getDeletedAt()).isEqualTo(deletedAt);
        verify(notificationOutboxRepository, times(2))
                .findAllByNotificationOutboxEventIdInAndDeletedAtIsNull(List.of(outbox.getNotificationOutboxEventId()));
        verify(notificationOutboxRepository, never()).saveAll(any());
    }

    @Test
    void dispatchSpecificDoesNotResendOutboxesAlreadyClaimedOrSentByContinuousDispatcher() {
        NotificationOutboxEvent sendingOutbox = outbox(100L, 1L, 201L, "token-1");
        sendingOutbox.markSending(NOW.minusSeconds(1));
        NotificationOutboxEvent sentOutbox = outbox(101L, 1L, 202L, "token-2");
        sentOutbox.markSent(NOW.minusSeconds(1));
        List<Long> outboxIds =
                List.of(sendingOutbox.getNotificationOutboxEventId(), sentOutbox.getNotificationOutboxEventId());
        given(notificationOutboxRepository.findAllByNotificationOutboxEventIdInAndDeletedAtIsNull(outboxIds))
                .willReturn(List.of(sendingOutbox, sentOutbox));

        DispatchResult result = dispatcher().dispatchSpecific(List.of(sendingOutbox, sentOutbox));

        // 대상이 없어 못 보낸 것과 구분되도록 선점 건수로 센다.
        assertThat(result).isEqualTo(new DispatchResult(0, 0, 0, 2));
        assertThat(sendingOutbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SENDING);
        assertThat(sentOutbox.getStatus()).isEqualTo(NotificationDeliveryStatus.SENT);
        verifyNoInteractions(notificationRepository, fcmTokenRepository, pushGateway);
    }

    private NotificationOutboxDispatcher dispatcher() {
        // 트랜잭션 경계는 NotificationOutboxRecorder의 @Transactional이 소유한다. 단위 테스트는 프록시 없이
        // 실제 객체를 그대로 엮어 선점·기록 로직을 검증한다.
        NotificationOutboxRecorder outboxRecorder = new NotificationOutboxRecorder(
                notificationOutboxRepository,
                notificationRepository,
                fcmTokenRepository,
                JsonMapper.builder().build(),
                MAX_ATTEMPTS,
                RETRY_DELAY_MINUTES);
        return new NotificationOutboxDispatcher(outboxRecorder, pushGateway, CLOCK);
    }

    private void givenReadyOutboxes(NotificationOutboxEvent... outboxes) {
        given(notificationOutboxRepository.findAllReadyToDispatch(
                        eq(MAX_ATTEMPTS), eq(NOW.minusMinutes(RETRY_DELAY_MINUTES)), any(Pageable.class)))
                .willReturn(List.of(outboxes));
        lenient()
                .when(notificationOutboxRepository.findAllByNotificationOutboxEventIdInAndDeletedAtIsNull(any()))
                .thenAnswer(invocation -> {
                    List<Long> requestedIds = invocation.getArgument(0);
                    return List.of(outboxes).stream()
                            .filter(outbox -> requestedIds.contains(outbox.getNotificationOutboxEventId()))
                            .toList();
                });
    }

    /** 모든 outbox가 한 알림을 가리키고 활성 토큰으로 FCM까지 가는 준비 상태를 만든다. FCM 응답은 테스트가 정한다. */
    private void givenPrepared(Notification notification, NotificationOutboxEvent... outboxes) {
        givenReadyOutboxes(outboxes);
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(notification.getNotificationId()))
                .willReturn(Optional.of(notification));
        givenActiveTokens();
    }

    /** 준비 상태에 더해 FCM이 한 묶음 안에서 모두 성공하는 경우다. */
    private void givenSendable(Notification notification, NotificationOutboxEvent... outboxes) {
        givenPrepared(notification, outboxes);
        given(pushGateway.sendEach(any())).willReturn(successBatch(outboxes.length));
    }

    private NotificationOutboxEvent outbox() {
        return outbox(100L, 1L);
    }

    private NotificationOutboxEvent outbox(Long notificationId, Long userId) {
        return outbox(notificationId, userId, 201L, "token-1");
    }

    private NotificationOutboxEvent outbox(Long notificationId, Long userId, Long fcmTokenId, String tokenValue) {
        return outbox(notificationId, userId, fcmTokenId, tokenValue, null);
    }

    private NotificationOutboxEvent outbox(String payloadJson) {
        return outbox(100L, 1L, 201L, "token-1", payloadJson);
    }

    private NotificationOutboxEvent outbox(
            Long notificationId, Long userId, Long fcmTokenId, String tokenValue, String payloadJson) {
        return NotificationOutboxEventFixture.builder()
                .notificationOutboxEventId(nextOutboxId++)
                .notificationId(notificationId)
                .userId(userId)
                .fcmTokenId(fcmTokenId)
                .tokenValue(tokenValue)
                .payloadJson(payloadJson)
                .build();
    }

    private NotificationOutboxEvent failedOutbox() {
        NotificationOutboxEvent outbox = outbox();
        outbox.markFailed(NOW.minusMinutes(RETRY_DELAY_MINUTES + 1L), "INTERNAL", "Internal server error.");
        return outbox;
    }

    private Notification notification() {
        return notification(100L, 10L, "홍길동님의 납부일입니다.");
    }

    private Notification notification(Long notificationId, Long tenantId, String content) {
        return NotificationFixture.builder()
                .notificationId(notificationId)
                .userId(1L)
                .tenantId(tenantId)
                .title("납부일 알림")
                .content(content)
                .type(NotificationType.DUE)
                .targetDate(LocalDate.of(2026, 5, 5))
                .sentAt(LocalDateTime.of(2026, 5, 5, 9, 0))
                .build();
    }

    private void givenActiveTokens() {
        given(fcmTokenRepository.existsByFcmTokenIdAndUserIdAndValueAndDeletedAtIsNull(
                        anyLong(), anyLong(), anyString()))
                .willReturn(true);
    }

    private List<PushSendResult> successBatch(int size) {
        return IntStream.range(0, size)
                .mapToObj(index -> PushSendResult.success("message-id"))
                .toList();
    }
}
