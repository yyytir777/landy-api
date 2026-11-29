package com.landy.admin.implementation;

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
import java.util.Map;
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
import org.springframework.beans.BeanUtils;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import tools.jackson.databind.json.JsonMapper;

import com.landy.admin.application.dto.AdminDispatchMessage;
import com.landy.admin.application.dto.AdminDispatchResult;
import com.landy.admin.application.dto.AdminPushSendResult;
import com.landy.admin.domain.entity.AdminNotification;
import com.landy.admin.domain.entity.AdminNotificationOutbox;
import com.landy.admin.domain.type.AdminNotificationDeliveryStatus;
import com.landy.admin.domain.type.AdminNotificationType;
import com.landy.admin.domain.vo.AdminPushMessage;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.fcm.AdminFcmClient;
import com.landy.admin.infra.persistence.AdminFcmTokenRepository;
import com.landy.admin.infra.persistence.AdminNotificationOutboxRepository;
import com.landy.admin.infra.persistence.AdminNotificationRepository;

/**
 * 관리자 발송의 선점·준비·결과 기록 규칙을 실제 recorder와 dispatcher로 엮어 확인한다. 트랜잭션 경계는 recorder의
 * {@code @Transactional}이 소유하므로 프록시 없이 로직만 검증한다.
 */
@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class AdminNotificationOutboxDispatcherTest {

    private static final ZoneId ZONE_ID = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 5, 5, 9, 0);
    private static final Clock CLOCK = Clock.fixed(Instant.from(NOW.atZone(ZONE_ID)), ZONE_ID);
    private static final int MAX_ATTEMPTS = 7;
    private static final int RETRY_DELAY_MINUTES = 10;

    private long nextOutboxId = 1L;

    @Mock
    private AdminNotificationOutboxRepository outboxRepository;

    @Mock
    private AdminNotificationRepository notificationRepository;

    @Mock
    private AdminFcmTokenRepository fcmTokenRepository;

    @Mock
    private AdminFcmClient fcmClient;

    @Captor
    private ArgumentCaptor<List<AdminDispatchMessage>> messagesCaptor;

    @Test
    void emptyTargetsDoNotOpenClaimTransactionOrCallFcm() {
        AdminNotificationOutboxRecorder recorder = mock(AdminNotificationOutboxRecorder.class);
        AdminFcmClient client = mock(AdminFcmClient.class);
        Clock clock = mock(Clock.class);
        AdminNotificationOutboxDispatcher dispatcher = new AdminNotificationOutboxDispatcher(recorder, client, clock);

        AdminDispatchResult result = dispatcher.dispatchSpecific(List.of());

        assertThat(result).isEqualTo(AdminDispatchResult.empty());
        verifyNoInteractions(recorder, client, clock);
    }

    @Test
    void dispatchBatchRejectsNonPositivePageSize() {
        assertThatThrownBy(() -> dispatcher().dispatchBatch(0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("notification.schedule.dispatch-size는 양수여야 합니다.");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsNonPositiveRetrySettings(int value) {
        assertThatThrownBy(() -> new AdminNotificationOutboxRecorder(
                        outboxRepository,
                        notificationRepository,
                        fcmTokenRepository,
                        JsonMapper.builder().build(),
                        MAX_ATTEMPTS,
                        value))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("notification.retry.delay-minutes는 양수여야 합니다.");
        assertThatThrownBy(() -> new AdminNotificationOutboxRecorder(
                        outboxRepository,
                        notificationRepository,
                        fcmTokenRepository,
                        JsonMapper.builder().build(),
                        value,
                        RETRY_DELAY_MINUTES))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("notification.retry.max-attempts는 양수여야 합니다.");
    }

    @Test
    void dispatchBatchSendsEachMessageAndMarksOutboxSent() {
        AdminNotificationOutbox outbox = outbox();
        givenSendable(notification(), outbox);

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(1);
        verify(fcmClient).sendEach(messagesCaptor.capture());
        List<AdminDispatchMessage> messages = messagesCaptor.getValue();
        assertThat(messages).extracting(AdminDispatchMessage::tokenValue).containsExactly("token-1");
        AdminPushMessage message = messages.getFirst().content();
        assertThat(message.title()).isEqualTo("납부일 알림");
        assertThat(message.body()).isEqualTo("홍길동님의 납부일입니다.");
        assertThat(message.data())
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "notificationId", "100",
                        "tenantId", "10",
                        "type", "DUE",
                        "targetDate", "2026-05-05",
                        "daysAfterDueDate", "0"));
        assertThat(outbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.SENT);
        assertThat(outbox.getAttempts()).isEqualTo(1);
        assertThat(outbox.getLastAttemptedAt()).isEqualTo(NOW);
        assertThat(outbox.getSentAt()).isEqualTo(NOW);
    }

    @Test
    void dispatchBatchUsesSnapshottedPayloadAndIgnoresUnknownKeys() {
        AdminNotificationOutbox outbox = outbox("""
                {"title":"세입자 등록 완료","body":"계약서 2건의 처리가 완료됐어요.",
                 "data":{"type":"CONTRACT_REGISTERED","notificationId":"100","jobId":"job-1"},
                 "imageUrl":"https://example.com/legacy.png"}
                """);
        givenSendable(notification(), outbox);

        dispatcher().dispatchBatch(100);

        verify(fcmClient).sendEach(messagesCaptor.capture());
        assertThat(messagesCaptor.getValue().getFirst().content())
                .isEqualTo(new AdminPushMessage(
                        "세입자 등록 완료",
                        "계약서 2건의 처리가 완료됐어요.",
                        Map.of("type", "CONTRACT_REGISTERED", "notificationId", "100", "jobId", "job-1")));
    }

    @Test
    void dispatchBatchSendsAggregatedPushWithoutDataAsEmptyData() {
        AdminNotificationOutbox outbox = outbox("{\"title\":\"새 알림이 2건 있어요\",\"body\":\"미납 2건을 확인해 주세요.\"}");
        givenSendable(notification(), outbox);

        dispatcher().dispatchBatch(100);

        verify(fcmClient).sendEach(messagesCaptor.capture());
        assertThat(messagesCaptor.getValue().getFirst().content())
                .isEqualTo(new AdminPushMessage("새 알림이 2건 있어요", "미납 2건을 확인해 주세요.", Map.of()));
    }

    @Test
    void unreadablePayloadFailsPreparationWithoutSending() {
        AdminNotificationOutbox outbox = outbox("{not-json");
        givenReadyOutboxes(outbox);
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(notification()));
        givenActiveTokens();

        AdminDispatchResult result = dispatcher().dispatchBatch(100).result();

        assertThat(result).isEqualTo(AdminDispatchResult.failures(1));
        assertThat(outbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.FAILED);
        assertThat(outbox.getAttempts()).isEqualTo(1);
        assertThat(outbox.getLastErrorCode()).isNull();
        assertThat(outbox.getLastErrorMessage()).isEqualTo("알림 outbox payload를 읽을 수 없습니다.");
        verifyNoInteractions(fcmClient);
    }

    @Test
    void dispatchBatchMarksOnlyFailedOutboxFromBatchResponse() {
        AdminNotificationOutbox firstOutbox = outbox(100L, 1L, 201L, "token-1");
        AdminNotificationOutbox secondOutbox = outbox(101L, 1L, 202L, "token-2");
        AdminNotificationOutbox thirdOutbox = outbox(102L, 1L, 203L, "token-3");
        givenReadyOutboxes(firstOutbox, secondOutbox, thirdOutbox);
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(notification(100L, 10L, "첫 번째 메시지")));
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(101L))
                .willReturn(Optional.of(notification(101L, 11L, "두 번째 메시지")));
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(102L))
                .willReturn(Optional.of(notification(102L, 12L, "세 번째 메시지")));
        givenActiveTokens();
        given(fcmClient.sendEach(any()))
                .willReturn(List.of(
                        AdminPushSendResult.success("message-id"),
                        AdminPushSendResult.retryableFailure("INTERNAL", "Internal server error."),
                        AdminPushSendResult.success("message-id")));

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(3);
        assertThat(firstOutbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.SENT);
        assertThat(secondOutbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.FAILED);
        assertThat(secondOutbox.getAttempts()).isEqualTo(1);
        assertThat(secondOutbox.getLastErrorCode()).isEqualTo("INTERNAL");
        assertThat(secondOutbox.getLastErrorMessage()).isEqualTo("Internal server error.");
        assertThat(thirdOutbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.SENT);
    }

    @Test
    void dispatchBatchRetriesFailedOutboxWhenRetryDelayHasPassed() {
        AdminNotificationOutbox outbox = failedOutbox();
        givenSendable(notification(), outbox);

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(1);
        assertThat(outbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.SENT);
        assertThat(outbox.getAttempts()).isEqualTo(2);
        assertThat(outbox.getLastErrorCode()).isNull();
        assertThat(outbox.getLastErrorMessage()).isNull();
    }

    @ParameterizedTest
    @CsvSource({"INVALID_ARGUMENT", "THIRD_PARTY_AUTH_ERROR"})
    void dispatchBatchSkipsAndReportsServerSidePermanentFcmFailure(String errorCode, CapturedOutput output) {
        AdminNotificationOutbox outbox = outbox();
        givenPrepared(notification(), outbox);
        given(fcmClient.sendEach(any()))
                .willReturn(List.of(AdminPushSendResult.permanentFailure(errorCode, "Invalid message payload.")));

        AdminDispatchResult result = dispatcher().dispatchBatch(100).result();

        assertThat(result).isEqualTo(new AdminDispatchResult(0, 0, 1, 0));
        assertThat(outbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.SKIPPED);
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
        AdminNotificationOutbox outbox = outbox();
        givenPrepared(notification(), outbox);
        given(fcmClient.sendEach(any()))
                .willReturn(
                        List.of(AdminPushSendResult.invalidToken("UNREGISTERED", "Requested entity was not found.")));

        dispatcher().dispatchBatch(100);

        assertThat(outbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.SKIPPED);
        assertThat(outbox.getLastErrorCode()).isEqualTo("UNREGISTERED");
        verify(fcmTokenRepository).deleteAllByValueIn(List.of("token-1"));
        assertThat(output.getOut()).doesNotContain("재시도 불가 발송 실패");
    }

    @Test
    void dispatchBatchDeletesEachInvalidTokenOnlyOnce() {
        // 같은 토큰으로 두 알림이 발송되면 무효 판정도 두 번 나온다
        AdminNotificationOutbox first = outbox(100L, 1L, 1000L, "token-1");
        AdminNotificationOutbox second = outbox(100L, 1L, 1000L, "token-1");
        givenPrepared(notification(), first, second);
        given(fcmClient.sendEach(any()))
                .willReturn(List.of(
                        AdminPushSendResult.invalidToken("UNREGISTERED", "Requested entity was not found."),
                        AdminPushSendResult.invalidToken("UNREGISTERED", "Requested entity was not found.")));

        dispatcher().dispatchBatch(100);

        verify(fcmTokenRepository).deleteAllByValueIn(List.of("token-1"));
    }

    @Test
    void dispatchBatchSendsEachInFirebaseSizedBatches() {
        List<AdminNotificationOutbox> outboxes = IntStream.range(0, 501)
                .mapToObj(index -> outbox(100L, 1L, 1000L + index, "token-" + index))
                .toList();
        givenPrepared(notification(), outboxes.toArray(AdminNotificationOutbox[]::new));
        given(fcmClient.sendEach(any())).willReturn(successBatch(500), successBatch(1));

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(501);
        verify(fcmClient, times(2)).sendEach(messagesCaptor.capture());
        assertThat(messagesCaptor.getAllValues()).extracting(List::size).containsExactly(500, 1);
        assertThat(outboxes)
                .allSatisfy(outbox -> assertThat(outbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.SENT));
    }

    @Test
    void resultCountMismatchMarksTheWholeBatchFailed() {
        AdminNotificationOutbox first = outbox(100L, 1L, 201L, "token-1");
        AdminNotificationOutbox second = outbox(100L, 1L, 202L, "token-2");
        givenPrepared(notification(), first, second);
        given(fcmClient.sendEach(any())).willReturn(successBatch(1));

        AdminDispatchResult result = dispatcher().dispatchBatch(100).result();

        assertThat(result).isEqualTo(AdminDispatchResult.failures(2));
        assertThat(List.of(first, second)).allSatisfy(outbox -> {
            assertThat(outbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.FAILED);
            assertThat(outbox.getLastErrorCode()).isNull();
            assertThat(outbox.getLastErrorMessage()).isEqualTo("발송 결과 수가 요청 메시지 수와 일치하지 않습니다.");
        });
    }

    @Test
    void dispatchBatchSkipsOutboxWhenFcmTokenIsNoLongerActiveForUser() {
        AdminNotificationOutbox outbox = outbox();
        givenReadyOutboxes(outbox);
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(notification()));
        given(fcmTokenRepository.existsByFcmTokenIdAndUserIdAndValueAndDeletedAtIsNull(201L, 1L, "token-1"))
                .willReturn(false);

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(1);
        verify(fcmClient, never()).sendEach(any());
        assertThat(outbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.SKIPPED);
        assertThat(outbox.getAttempts()).isZero();
        assertThat(outbox.getLastAttemptedAt()).isEqualTo(NOW);
        assertThat(outbox.getLastErrorCode()).isNull();
        assertThat(outbox.getLastErrorMessage()).isEqualTo("FCM 토큰 비활성 또는 소유자 변경");
    }

    @Test
    void dispatchBatchSkipsOutboxWhenNotificationTargetDateHasPassed() {
        AdminNotificationOutbox outbox = outbox();
        givenReadyOutboxes(outbox);
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(notification(
                        AdminNotificationType.DUE, NOW.toLocalDate().minusDays(1), null)));

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(1);
        verify(fcmClient, never()).sendEach(any());
        assertThat(outbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.SKIPPED);
        assertThat(outbox.getLastErrorMessage()).isEqualTo("발송일이 지난 알림");
    }

    @ParameterizedTest
    @EnumSource(
            value = AdminNotificationType.class,
            names = {"PAYMENT_RECORDED", "CONTRACT_REGISTERED", "CONTRACT_FAILED", "CUSTOM"})
    void recoversResultNotificationsOnTheNextDailyDispatch(AdminNotificationType type) {
        AdminNotificationOutbox outbox = failedOutbox();
        givenSendable(notification(type, NOW.toLocalDate().minusDays(1), null), outbox);

        dispatcher().dispatchBatch(100);

        assertThat(outbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.SENT);
        assertThat(outbox.getAttempts()).isEqualTo(2);
        verify(fcmClient).sendEach(any());
    }

    @ParameterizedTest
    @CsvSource({
        "CONTRACT_EXPIRING, 2026-08-05, SENT",
        "CONTRACT_EXPIRING, 2026-08-04, SKIPPED",
        "CONTRACT_STARTING, 2026-05-08, SENT",
        "CONTRACT_STARTING, 2026-05-07, SKIPPED"
    })
    void scheduledContractReminderExpiresAfterItsReminderDate(
            AdminNotificationType type, LocalDate contractEndDate, AdminNotificationDeliveryStatus expected) {
        AdminNotificationOutbox outbox = outbox();
        givenReadyOutboxes(outbox);
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(notification(type, contractEndDate, null)));
        if (expected == AdminNotificationDeliveryStatus.SENT) {
            givenActiveTokens();
            given(fcmClient.sendEach(any())).willReturn(successBatch(1));
        }

        dispatcher().dispatchBatch(100);

        assertThat(outbox.getStatus()).isEqualTo(expected);
        if (expected == AdminNotificationDeliveryStatus.SKIPPED) {
            verifyNoInteractions(fcmClient);
        }
    }

    @ParameterizedTest
    @CsvSource({"1, 1", "5, 5", "1, null"})
    void sendsTodaysOverdueNotificationUsingGenerationDate(int dueDaysAgo, String persistedDays) {
        AdminNotificationOutbox outbox = outbox();
        Integer days = "null".equals(persistedDays) ? null : Integer.valueOf(persistedDays);
        givenSendable(
                notification(AdminNotificationType.OVERDUE, NOW.toLocalDate().minusDays(dueDaysAgo), days), outbox);

        dispatcher().dispatchBatch(100);

        assertThat(outbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.SENT);
        verify(fcmClient).sendEach(messagesCaptor.capture());
        assertThat(messagesCaptor.getValue().getFirst().content().data())
                .containsEntry("daysAfterDueDate", Integer.toString(dueDaysAgo))
                .doesNotContainKey("tenantId");
    }

    @Test
    void skipsAnOverdueNotificationFromYesterdayEvenWhenRecreatedToday() {
        AdminNotificationOutbox outbox = outbox();
        givenReadyOutboxes(outbox);
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(notification(
                        AdminNotificationType.OVERDUE, NOW.toLocalDate().minusDays(5), 4)));

        dispatcher().dispatchBatch(100);

        assertThat(outbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.SKIPPED);
        verifyNoInteractions(fcmClient);
    }

    @Test
    void dispatchBatchSkipsPushWhenItsNotificationWasDeleted() {
        AdminNotificationOutbox outbox = outbox("{\"title\":\"새 알림이 2건 있어요\",\"body\":\"미납 2건을 확인해 주세요.\"}");
        givenReadyOutboxes(outbox);
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.empty());

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(1);
        assertThat(outbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.SKIPPED);
        assertThat(outbox.getLastErrorMessage()).isEqualTo("알림 없음");
        verify(fcmClient, never()).sendEach(any());
    }

    @Test
    void dispatchBatchLogsPrepareAndSendResultsTogether(CapturedOutput output) {
        AdminNotificationOutbox sentOutbox = outbox(100L, 1L, 201L, "token-1");
        AdminNotificationOutbox skippedOutbox = outbox(101L, 1L, 202L, "token-2");
        AdminNotificationOutbox failedOutbox = outbox(102L, 1L, 203L, "token-3");
        givenReadyOutboxes(sentOutbox, skippedOutbox, failedOutbox);
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(notification()));
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(101L))
                .willReturn(Optional.empty());
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(102L))
                .willThrow(new IllegalStateException("알림 조회 실패"));
        givenActiveTokens();
        given(fcmClient.sendEach(any())).willReturn(successBatch(1));

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(3);
        assertThat(sentOutbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.SENT);
        assertThat(skippedOutbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.SKIPPED);
        assertThat(failedOutbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.FAILED);
        assertThat(failedOutbox.getLastErrorMessage()).isEqualTo("알림 조회 실패");
        assertThat(output).contains("[NotificationDispatch] claimed=3, sent=1, failed=1, skipped=1");
    }

    @Test
    void dispatchBatchMarksOutboxFailedWhenFcmFails() {
        AdminNotificationOutbox outbox = outbox();
        givenPrepared(notification(), outbox);
        willThrow(AdminException.of(AdminErrorCode.FCM_FAILED)).given(fcmClient).sendEach(any());

        int processedCount = dispatcher().dispatchBatch(100).processedCount();

        assertThat(processedCount).isEqualTo(1);
        assertThat(outbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.FAILED);
        assertThat(outbox.getAttempts()).isEqualTo(1);
        assertThat(outbox.getLastErrorCode()).isNull();
        assertThat(outbox.getLastErrorMessage()).isEqualTo("FCM 메시지 발송에 실패했습니다.");
    }

    @Test
    void dispatchSpecificSkipsMarkForOutboxSoftDeletedAfterClaim() {
        AdminNotificationOutbox outbox = outbox();
        given(outboxRepository.findAllByNotificationOutboxEventIdInAndDeletedAtIsNull(
                        List.of(outbox.getNotificationOutboxEventId())))
                .willReturn(List.of(outbox), List.of());
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(notification()));
        givenActiveTokens();
        LocalDateTime deletedAt = NOW.plusSeconds(1);
        given(fcmClient.sendEach(any())).willAnswer(invocation -> {
            outbox.markDeleted(deletedAt);
            return successBatch(1);
        });

        AdminDispatchResult result = dispatcher().dispatchSpecific(List.of(outbox.getNotificationOutboxEventId()));

        assertThat(result).isEqualTo(new AdminDispatchResult(0, 0, 0, 0));
        assertThat(outbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.SENDING);
        assertThat(outbox.getAttempts()).isZero();
        assertThat(outbox.getDeletedAt()).isEqualTo(deletedAt);
        verify(outboxRepository, times(2))
                .findAllByNotificationOutboxEventIdInAndDeletedAtIsNull(List.of(outbox.getNotificationOutboxEventId()));
        verify(outboxRepository, never()).saveAll(any());
    }

    @Test
    void dispatchSpecificDoesNotResendOutboxesAlreadyClaimedOrSentByContinuousDispatcher() {
        AdminNotificationOutbox sendingOutbox = outbox(100L, 1L, 201L, "token-1");
        sendingOutbox.markSending(NOW.minusSeconds(1));
        AdminNotificationOutbox sentOutbox = outbox(101L, 1L, 202L, "token-2");
        sentOutbox.markSent(NOW.minusSeconds(1));
        List<Long> outboxIds =
                List.of(sendingOutbox.getNotificationOutboxEventId(), sentOutbox.getNotificationOutboxEventId());
        given(outboxRepository.findAllByNotificationOutboxEventIdInAndDeletedAtIsNull(outboxIds))
                .willReturn(List.of(sendingOutbox, sentOutbox));

        AdminDispatchResult result = dispatcher().dispatchSpecific(outboxIds);

        // 대상이 없어 못 보낸 것과 구분되도록 선점 건수로 센다.
        assertThat(result).isEqualTo(new AdminDispatchResult(0, 0, 0, 2));
        assertThat(sendingOutbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.SENDING);
        assertThat(sentOutbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.SENT);
        verifyNoInteractions(notificationRepository, fcmTokenRepository, fcmClient);
    }

    @Test
    void dispatchSpecificIgnoresOutboxesThatAreNoLongerVisible() {
        AdminNotificationOutbox outbox = outbox();
        given(outboxRepository.findAllByNotificationOutboxEventIdInAndDeletedAtIsNull(any()))
                .willAnswer(
                        invocation -> invocation.<List<Long>>getArgument(0).contains(1L) ? List.of(outbox) : List.of());
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(100L))
                .willReturn(Optional.of(notification()));
        givenActiveTokens();
        given(fcmClient.sendEach(any())).willReturn(successBatch(1));

        AdminDispatchResult result = dispatcher().dispatchSpecific(List.of(1L, 999L));

        assertThat(result).isEqualTo(new AdminDispatchResult(1, 0, 0, 0));
    }

    private AdminNotificationOutboxDispatcher dispatcher() {
        AdminNotificationOutboxRecorder recorder = new AdminNotificationOutboxRecorder(
                outboxRepository,
                notificationRepository,
                fcmTokenRepository,
                JsonMapper.builder().build(),
                MAX_ATTEMPTS,
                RETRY_DELAY_MINUTES);
        return new AdminNotificationOutboxDispatcher(recorder, fcmClient, CLOCK);
    }

    private void givenReadyOutboxes(AdminNotificationOutbox... outboxes) {
        given(outboxRepository.findAllReadyToDispatch(
                        eq(MAX_ATTEMPTS), eq(NOW.minusMinutes(RETRY_DELAY_MINUTES)), any(Pageable.class)))
                .willReturn(List.of(outboxes));
        lenient()
                .when(outboxRepository.findAllByNotificationOutboxEventIdInAndDeletedAtIsNull(any()))
                .thenAnswer(invocation -> {
                    List<Long> requestedIds = invocation.getArgument(0);
                    return List.of(outboxes).stream()
                            .filter(outbox -> requestedIds.contains(outbox.getNotificationOutboxEventId()))
                            .toList();
                });
    }

    /** 모든 outbox가 한 알림을 가리키고 활성 토큰으로 FCM까지 가는 준비 상태를 만든다. FCM 응답은 테스트가 정한다. */
    private void givenPrepared(AdminNotification notification, AdminNotificationOutbox... outboxes) {
        givenReadyOutboxes(outboxes);
        given(notificationRepository.findByNotificationIdAndDeletedAtIsNull(notification.getNotificationId()))
                .willReturn(Optional.of(notification));
        givenActiveTokens();
    }

    /** 준비 상태에 더해 FCM이 한 묶음 안에서 모두 성공하는 경우다. */
    private void givenSendable(AdminNotification notification, AdminNotificationOutbox... outboxes) {
        givenPrepared(notification, outboxes);
        given(fcmClient.sendEach(any())).willReturn(successBatch(outboxes.length));
    }

    private AdminNotificationOutbox outbox() {
        return outbox(100L, 1L, 201L, "token-1");
    }

    private AdminNotificationOutbox outbox(String payloadJson) {
        return outbox(100L, 1L, 201L, "token-1", payloadJson);
    }

    private AdminNotificationOutbox outbox(Long notificationId, Long userId, Long fcmTokenId, String tokenValue) {
        return outbox(notificationId, userId, fcmTokenId, tokenValue, null);
    }

    private AdminNotificationOutbox outbox(
            Long notificationId, Long userId, Long fcmTokenId, String tokenValue, String payloadJson) {
        AdminNotificationOutbox outbox =
                AdminNotificationOutbox.pending(notificationId, userId, fcmTokenId, tokenValue, payloadJson);
        ReflectionTestUtils.setField(outbox, "notificationOutboxEventId", nextOutboxId++);
        return outbox;
    }

    private AdminNotificationOutbox failedOutbox() {
        AdminNotificationOutbox outbox = outbox();
        outbox.markFailed(NOW.minusMinutes(RETRY_DELAY_MINUTES + 1L), "INTERNAL", "Internal server error.");
        return outbox;
    }

    private AdminNotification notification() {
        return notification(100L, 10L, "홍길동님의 납부일입니다.");
    }

    private AdminNotification notification(Long notificationId, Long tenantId, String content) {
        AdminNotification notification = notification(AdminNotificationType.DUE, LocalDate.of(2026, 5, 5), null);
        ReflectionTestUtils.setField(notification, "notificationId", notificationId);
        ReflectionTestUtils.setField(notification, "tenantId", tenantId);
        ReflectionTestUtils.setField(notification, "content", content);
        return notification;
    }

    /** 사용자 경로나 배치가 만든 알림 행이다. 관리자는 이 유형을 만들지 않으므로 저장 값을 그대로 채운다. */
    private AdminNotification notification(AdminNotificationType type, LocalDate targetDate, Integer daysAfterDueDate) {
        AdminNotification notification = BeanUtils.instantiateClass(AdminNotification.class);
        ReflectionTestUtils.setField(notification, "notificationId", 100L);
        ReflectionTestUtils.setField(notification, "userId", 1L);
        ReflectionTestUtils.setField(notification, "title", "납부일 알림");
        ReflectionTestUtils.setField(notification, "content", "알림 본문");
        ReflectionTestUtils.setField(notification, "type", type);
        ReflectionTestUtils.setField(notification, "targetDate", targetDate);
        ReflectionTestUtils.setField(notification, "daysAfterDueDate", daysAfterDueDate);
        ReflectionTestUtils.setField(notification, "sentAt", NOW);
        ReflectionTestUtils.setField(notification, "isRead", false);
        return notification;
    }

    private void givenActiveTokens() {
        given(fcmTokenRepository.existsByFcmTokenIdAndUserIdAndValueAndDeletedAtIsNull(
                        anyLong(), anyLong(), anyString()))
                .willReturn(true);
    }

    private List<AdminPushSendResult> successBatch(int size) {
        return IntStream.range(0, size)
                .mapToObj(index -> AdminPushSendResult.success("message-id"))
                .toList();
    }
}
