package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;

import com.landy.admin.application.dto.AdminCreatedCustomNotification;
import com.landy.admin.domain.entity.AdminFcmToken;
import com.landy.admin.domain.entity.AdminNotification;
import com.landy.admin.domain.entity.AdminNotificationOutbox;
import com.landy.admin.domain.type.AdminNotificationDeliveryStatus;
import com.landy.admin.domain.type.AdminNotificationType;
import com.landy.admin.domain.type.AdminPlatform;
import com.landy.admin.domain.vo.AdminPushMessage;
import com.landy.admin.fixture.AdminFcmTokenFixture;
import com.landy.admin.infra.persistence.AdminFcmTokenRepository;
import com.landy.admin.infra.persistence.AdminNotificationOutboxQueryRepository;
import com.landy.admin.infra.persistence.AdminNotificationOutboxRepository;
import com.landy.admin.infra.persistence.AdminNotificationRepository;

/** 관리자가 적재하는 알림 행과 토큰별 outbox 행의 값을 확인한다. 사용자 앱과 다른 발송기가 같은 행을 그대로 읽는다. */
@ExtendWith(MockitoExtension.class)
class AdminNotificationAppendingTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 9, 30, 23, 30);
    private static final Clock CLOCK = Clock.fixed(NOW.atZone(SEOUL).toInstant(), SEOUL);

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final AtomicLong nextId = new AtomicLong(100);

    @Mock
    private AdminNotificationRepository notificationRepository;

    @Mock
    private AdminNotificationOutboxRepository outboxRepository;

    @Mock
    private AdminNotificationOutboxQueryRepository outboxQueryRepository;

    @Mock
    private AdminFcmTokenRepository fcmTokenRepository;

    @Captor
    private ArgumentCaptor<List<AdminNotificationOutbox>> outboxesCaptor;

    private AdminNotificationOutboxWriter outboxWriter;

    @BeforeEach
    void setUp() {
        outboxWriter = new AdminNotificationOutboxWriter(fcmTokenRepository, outboxRepository, jsonMapper);
    }

    @Test
    void customNotificationIsUnreadTodayWithoutTenantAndOutboxesCarryNoPayload() {
        givenSavedNotificationsGetIds();
        givenSavedOutboxesGetIds();
        AdminFcmToken android = AdminFcmTokenFixture.token(201L, "token-1", AdminPlatform.ANDROID);
        AdminFcmToken ios = AdminFcmTokenFixture.token(202L, "token-2", AdminPlatform.IOS);
        given(fcmTokenRepository.findAllByUserIdAndDeletedAtIsNull(1L)).willReturn(List.of(android, ios));
        AdminNotificationWriter writer =
                new AdminNotificationWriter(notificationRepository, outboxWriter, outboxQueryRepository, CLOCK);

        AdminCreatedCustomNotification created = writer.appendWithOutboxes(1L, "점검 안내", "오늘 밤 점검합니다.");

        ArgumentCaptor<AdminNotification> notificationCaptor = ArgumentCaptor.forClass(AdminNotification.class);
        verify(notificationRepository).save(notificationCaptor.capture());
        AdminNotification notification = notificationCaptor.getValue();
        assertThat(notification.getUserId()).isEqualTo(1L);
        assertThat(notification.getTenantId()).isNull();
        assertThat(notification.getTitle()).isEqualTo("점검 안내");
        assertThat(notification.getContent()).isEqualTo("오늘 밤 점검합니다.");
        assertThat(notification.getType()).isEqualTo(AdminNotificationType.CUSTOM);
        assertThat(notification.getTargetDate()).isEqualTo(LocalDate.of(2026, 9, 30));
        assertThat(notification.getSentAt()).isEqualTo(NOW);
        assertThat(notification.getDaysAfterDueDate()).isNull();
        assertThat(notification.getIsRead()).isFalse();

        verify(outboxRepository).saveAll(outboxesCaptor.capture());
        assertThat(outboxesCaptor.getValue()).hasSize(2).allSatisfy(outbox -> {
            assertThat(outbox.getNotificationId()).isEqualTo(created.notificationId());
            assertThat(outbox.getUserId()).isEqualTo(1L);
            assertThat(outbox.getPayloadJson()).isNull();
            assertThat(outbox.getStatus()).isEqualTo(AdminNotificationDeliveryStatus.PENDING);
            assertThat(outbox.getAttempts()).isZero();
            assertThat(outbox.getLastAttemptedAt()).isNull();
            assertThat(outbox.getSentAt()).isNull();
            assertThat(outbox.getLastErrorCode()).isNull();
            assertThat(outbox.getLastErrorMessage()).isNull();
        });
        assertThat(outboxesCaptor.getValue())
                .extracting(AdminNotificationOutbox::getFcmTokenId, AdminNotificationOutbox::getTokenValue)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(201L, "token-1"),
                        org.assertj.core.groups.Tuple.tuple(202L, "token-2"));
        assertThat(created.outboxIds())
                .containsExactlyElementsOf(outboxesCaptor.getValue().stream()
                        .map(AdminNotificationOutbox::getNotificationOutboxEventId)
                        .toList());
    }

    @Test
    void notificationWithoutActiveTokensKeepsOnlyTheInboxRow() {
        givenSavedNotificationsGetIds();
        given(fcmTokenRepository.findAllByUserIdAndDeletedAtIsNull(1L)).willReturn(List.of());
        AdminNotificationWriter writer =
                new AdminNotificationWriter(notificationRepository, outboxWriter, outboxQueryRepository, CLOCK);

        AdminCreatedCustomNotification created = writer.appendWithOutboxes(1L, "점검 안내", "오늘 밤 점검합니다.");

        assertThat(created.outboxIds()).isEmpty();
        verifyNoInteractions(outboxRepository);
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
                    2, 0, 77, CONTRACT_REGISTERED, 세입자 등록 완료, 계약서의 세입자 등록이 완료됐어요. 앱에서 확인해 보세요.
                    0, 3, , CONTRACT_FAILED, 계약서 등록 실패, 계약서를 인식할 수 없었어요. 선명한 사진으로 다시 등록해 주세요.
                    1, 2, , CONTRACT_REGISTERED, 세입자 등록 완료, '계약서 3건 중 1건 등록 완료, 2건 인식 불가'
                    """)
    void contractResultNotificationChoosesTypeTextAndPayloadFromTheJobCounts(
            int registered, int failed, Long tenantId, AdminNotificationType type, String title, String content)
            throws Exception {
        givenSavedNotificationsGetIds();
        givenSavedOutboxesGetIds();
        given(fcmTokenRepository.findAllByUserIdAndDeletedAtIsNull(1L))
                .willReturn(List.of(AdminFcmTokenFixture.token(201L, "token-1", AdminPlatform.ANDROID)));
        AdminContractResultNotificationAppender appender =
                new AdminContractResultNotificationAppender(notificationRepository, outboxWriter, CLOCK);

        appender.append(1L, "job-1", registered, failed, tenantId, tenantId == null ? null : "doc-1");

        ArgumentCaptor<AdminNotification> notificationCaptor = ArgumentCaptor.forClass(AdminNotification.class);
        verify(notificationRepository).save(notificationCaptor.capture());
        AdminNotification notification = notificationCaptor.getValue();
        assertThat(notification.getType()).isEqualTo(type);
        assertThat(notification.getTitle()).isEqualTo(title);
        assertThat(notification.getContent()).isEqualTo(content);
        assertThat(notification.getTenantId()).isEqualTo(tenantId);
        assertThat(notification.getTargetDate()).isEqualTo(NOW.toLocalDate());
        assertThat(notification.getSentAt()).isEqualTo(NOW);
        assertThat(notification.getDaysAfterDueDate()).isNull();

        verify(outboxRepository).saveAll(outboxesCaptor.capture());
        AdminPushMessage payload =
                jsonMapper.readValue(outboxesCaptor.getValue().getFirst().getPayloadJson(), AdminPushMessage.class);
        Map<String, String> expectedData = new java.util.HashMap<>(Map.of(
                "type", type.name(),
                "notificationId", notification.getNotificationId().toString(),
                "jobId", "job-1",
                "registeredCount", Integer.toString(registered),
                "failedCount", Integer.toString(failed)));
        if (tenantId != null) {
            expectedData.put("documentId", "doc-1");
            expectedData.put("tenantId", tenantId.toString());
        }
        assertThat(payload).isEqualTo(new AdminPushMessage(title, content, expectedData));
    }

    @Test
    void customRejectionPreservesTheBodyInInboxAndFcmPayload() throws Exception {
        givenSavedNotificationsGetIds();
        givenSavedOutboxesGetIds();
        given(fcmTokenRepository.findAllByUserIdAndDeletedAtIsNull(1L))
                .willReturn(List.of(AdminFcmTokenFixture.token(201L, "token-1", AdminPlatform.ANDROID)));
        AdminContractResultNotificationAppender appender =
                new AdminContractResultNotificationAppender(notificationRepository, outboxWriter, CLOCK);

        appender.appendRejection(1L, "job-1", "doc-1", "서명 부분을 다시 촬영해 주세요.");

        ArgumentCaptor<AdminNotification> notificationCaptor = ArgumentCaptor.forClass(AdminNotification.class);
        verify(notificationRepository).save(notificationCaptor.capture());
        AdminNotification notification = notificationCaptor.getValue();
        assertThat(notification.getType()).isEqualTo(AdminNotificationType.CONTRACT_FAILED);
        assertThat(notification.getTitle()).isEqualTo("계약서 등록 실패");
        assertThat(notification.getContent()).isEqualTo("서명 부분을 다시 촬영해 주세요.");
        verify(outboxRepository).saveAll(outboxesCaptor.capture());
        AdminPushMessage payload =
                jsonMapper.readValue(outboxesCaptor.getValue().getFirst().getPayloadJson(), AdminPushMessage.class);
        assertThat(payload.title()).isEqualTo(notification.getTitle());
        assertThat(payload.body()).isEqualTo(notification.getContent());
        assertThat(payload.data())
                .containsEntry("documentId", "doc-1")
                .containsEntry("jobId", "job-1")
                .containsEntry("registeredCount", "0")
                .containsEntry("failedCount", "1");
        Method append = AdminContractResultNotificationAppender.class.getMethod(
                "appendRejection", Long.class, String.class, String.class, String.class);
        assertThat(append.getAnnotation(Transactional.class).propagation()).isEqualTo(Propagation.MANDATORY);
    }

    @Test
    void contractResultNotificationJoinsTheCallersDecisionTransactionOnly() throws Exception {
        Method append = AdminContractResultNotificationAppender.class.getMethod(
                "append", Long.class, String.class, int.class, int.class, Long.class, String.class);

        assertThat(append.getAnnotation(Transactional.class).propagation()).isEqualTo(Propagation.MANDATORY);
    }

    @Test
    void payloadJsonUsesTheSameKeysAsTheUserPathFormat() {
        givenSavedOutboxesGetIds();
        given(fcmTokenRepository.findAllByUserIdAndDeletedAtIsNull(1L))
                .willReturn(List.of(AdminFcmTokenFixture.token(201L, "token-1", AdminPlatform.ANDROID)));
        AdminNotification notification = AdminNotification.custom(1L, "제목", "본문", NOW);
        ReflectionTestUtils.setField(notification, "notificationId", 5L);

        outboxWriter.writeForActiveTokens(notification, new AdminPushMessage("제목", "본문", Map.of("jobId", "job-1")));

        verify(outboxRepository).saveAll(outboxesCaptor.capture());
        assertThat(outboxesCaptor.getValue().getFirst().getPayloadJson())
                .isEqualTo("{\"title\":\"제목\",\"body\":\"본문\",\"data\":{\"jobId\":\"job-1\"}}");
    }

    @ParameterizedTest
    @CsvSource({"DUE, , 0", "OVERDUE, , 1", "OVERDUE, 4, 4", "CONTRACT_EXPIRING, , ", "CUSTOM, , "})
    void effectiveDaysAfterDueDateReadsLegacyNullRowsLikeTheUserPath(
            AdminNotificationType type, Integer stored, Integer expected) {
        AdminNotification notification = BeanUtils.instantiateClass(AdminNotification.class);
        ReflectionTestUtils.setField(notification, "type", type);
        ReflectionTestUtils.setField(notification, "daysAfterDueDate", stored);

        assertThat(notification.getEffectiveDaysAfterDueDate()).isEqualTo(expected);
    }

    private void givenSavedNotificationsGetIds() {
        given(notificationRepository.save(any())).willAnswer(invocation -> {
            AdminNotification notification = invocation.getArgument(0);
            ReflectionTestUtils.setField(notification, "notificationId", nextId.getAndIncrement());
            return notification;
        });
    }

    private void givenSavedOutboxesGetIds() {
        given(outboxRepository.saveAll(any())).willAnswer(invocation -> {
            Iterable<AdminNotificationOutbox> outboxes = invocation.getArgument(0);
            outboxes.forEach(outbox ->
                    ReflectionTestUtils.setField(outbox, "notificationOutboxEventId", nextId.getAndIncrement()));
            return outboxes;
        });
    }
}
