package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

import com.landy.admin.AdminCoreContractApplication;
import com.landy.admin.application.dto.AdminCreatedCustomNotification;
import com.landy.admin.application.dto.AdminDispatchClaim;
import com.landy.admin.application.dto.AdminDispatchMessage;
import com.landy.admin.application.dto.AdminDispatchResult;
import com.landy.admin.application.dto.AdminPushSendResult;
import com.landy.admin.infra.fcm.AdminFcmClient;
import com.landy.core.fixture.FirebaseTestConfiguration;
import com.landy.core.notification.application.dto.DispatchClaim;
import com.landy.core.notification.application.dto.DispatchMessage;
import com.landy.core.notification.application.dto.DispatchResult;
import com.landy.core.notification.application.dto.PushContent;
import com.landy.core.notification.application.dto.PushSendResult;
import com.landy.core.notification.domain.entity.FcmToken;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.entity.NotificationOutboxEvent;
import com.landy.core.notification.domain.type.NotificationType;
import com.landy.core.notification.domain.type.Platform;
import com.landy.core.notification.implementation.ContractResultNotificationAppender;
import com.landy.core.notification.implementation.ContractResultNotificationFactory;
import com.landy.core.notification.implementation.inbox.NotificationAppender;
import com.landy.core.notification.implementation.send.NotificationOutboxDispatcher;
import com.landy.core.notification.implementation.send.NotificationOutboxRecorder;
import com.landy.core.notification.implementation.send.NotificationOutboxWriter;
import com.landy.core.notification.implementation.send.PushGateway;
import com.landy.core.notification.infra.persistence.FcmTokenRepository;
import com.landy.core.notification.infra.persistence.NotificationOutboxEventRepository;
import com.landy.core.notification.infra.persistence.NotificationRepository;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.notification.application.NotificationUseCase;
import com.landy.usecases.notification.application.dto.NotificationResponse;

/**
 * 관리자가 적재·발송하는 notifications·notification_outbox 행이 사용자 경로(core)와 같은 데이터 계약을 지키는지 대조한다.
 *
 * <p>관리자와 사용자 경로·배치는 같은 대기열을 같은 상태 기계로 선점한다. 그래서 관리자가 쓴 행을 사용자 앱 수신함과 core 발송기가
 * 그대로 읽고 보내야 하고, core가 쓴 행을 관리자 발송기가 같은 푸시로 보내야 하며, 선점 표시가 서로를 배제해야 한다. 로직은
 * 공유하지 않으므로 core 규칙이 바뀌면 이 검증이 먼저 알린다. 외부 FCM 호출은 양쪽 모두 출력 경계에서 대체한다.
 */
@SpringBootTest(classes = AdminCoreContractApplication.class)
@Import(FirebaseTestConfiguration.class)
class AdminNotificationCoreContractTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired
    private AdminNotificationWriter adminNotificationWriter;

    @Autowired
    private AdminNotificationOutboxDispatcher adminNotificationOutboxDispatcher;

    @Autowired
    private AdminNotificationOutboxRecorder adminNotificationOutboxRecorder;

    @Autowired
    private AdminContractResultNotificationAppender adminContractResultNotificationAppender;

    @Autowired
    private NotificationOutboxDispatcher notificationOutboxDispatcher;

    @Autowired
    private NotificationOutboxRecorder notificationOutboxRecorder;

    @Autowired
    private NotificationOutboxWriter notificationOutboxWriter;

    @Autowired
    private NotificationAppender notificationAppender;

    @Autowired
    private ContractResultNotificationAppender contractResultNotificationAppender;

    @Autowired
    private ContractResultNotificationFactory contractResultNotificationFactory;

    @Autowired
    private NotificationUseCase notificationUseCase;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private NotificationOutboxEventRepository notificationOutboxEventRepository;

    @Autowired
    private FcmTokenRepository fcmTokenRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private PushGateway pushGateway;

    @MockitoBean
    private AdminFcmClient adminFcmClient;

    private final List<Long> userIds = new ArrayList<>();

    @AfterEach
    void deleteRows() {
        for (Long userId : userIds) {
            jdbcTemplate.update("delete from notification_outbox where user_id = ?", userId);
            jdbcTemplate.update("delete from notifications where user_id = ?", userId);
            jdbcTemplate.update("delete from fcm_tokens where user_id = ?", userId);
        }
    }

    @Test
    void adminCustomNotificationIsReadByTheUserInboxAndSentByTheUserPathDispatcher() {
        Long userId = newUser();
        String token = activeToken(userId);

        AdminCreatedCustomNotification created =
                adminNotificationWriter.appendWithOutboxes(userId, "점검 안내", "오늘 밤 점검합니다.");

        LocalDate today = LocalDate.now(SEOUL);
        List<NotificationResponse> inbox = notificationUseCase
                .getNotifications(userId, new PageQuery(0, 20))
                .items();
        assertThat(inbox).singleElement().satisfies(notification -> {
            assertThat(notification.notificationId()).isEqualTo(created.notificationId());
            assertThat(notification.type().name()).isEqualTo("CUSTOM");
            assertThat(notification.title()).isEqualTo("점검 안내");
            assertThat(notification.content()).isEqualTo("오늘 밤 점검합니다.");
            assertThat(notification.tenantId()).isNull();
            assertThat(notification.targetDate()).isEqualTo(today);
            assertThat(notification.daysAfterDueDate()).isNull();
            assertThat(notification.isRead()).isFalse();
        });
        assertThat(notificationUseCase.getUnreadNotificationCount(userId).unreadCount())
                .isEqualTo(1);

        given(pushGateway.sendEach(any())).willReturn(List.of(PushSendResult.success("message-id")));
        DispatchResult result = notificationOutboxDispatcher.dispatchSpecific(
                notificationOutboxEventRepository.findAllById(created.outboxIds()));

        assertThat(result).isEqualTo(new DispatchResult(1, 0, 0, 0));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<org.springframework.data.util.Pair<String, PushContent>>> sent =
                ArgumentCaptor.forClass(List.class);
        verify(pushGateway).sendEach(sent.capture());
        assertThat(sent.getValue()).singleElement().satisfies(pair -> {
            assertThat(pair.getFirst()).isEqualTo(token);
            assertThat(pair.getSecond())
                    .isEqualTo(new PushContent(
                            "점검 안내",
                            "오늘 밤 점검합니다.",
                            Map.of(
                                    "notificationId",
                                    created.notificationId().toString(),
                                    "type",
                                    "CUSTOM",
                                    "targetDate",
                                    today.toString())));
        });
        assertThat(outboxRow(created.outboxIds().getFirst()))
                .containsEntry("status", "SENT")
                .containsEntry("attempts", 1);
    }

    @Test
    void adminDispatcherSendsUserPathRowsWithTheSamePushAsTheUserPathDispatcher() {
        // 같은 내용의 행을 두 벌 만들어 한 벌은 core, 한 벌은 관리자 발송기로 보낸다.
        List<Long> coreRows = userPathRows();
        List<Long> adminRows = userPathRows();
        given(pushGateway.sendEach(any())).willAnswer(invocation -> successes(invocation.<List<?>>getArgument(0)));
        given(adminFcmClient.sendEach(any())).willAnswer(invocation -> adminSuccesses(invocation.getArgument(0)));

        DispatchResult coreResult =
                notificationOutboxDispatcher.dispatchSpecific(notificationOutboxEventRepository.findAllById(coreRows));
        AdminDispatchResult adminResult = adminNotificationOutboxDispatcher.dispatchSpecific(adminRows);

        assertThat(adminResult).usingRecursiveComparison().isEqualTo(coreResult);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<org.springframework.data.util.Pair<String, PushContent>>> coreSent =
                ArgumentCaptor.forClass(List.class);
        verify(pushGateway).sendEach(coreSent.capture());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AdminDispatchMessage>> adminSent = ArgumentCaptor.forClass(List.class);
        verify(adminFcmClient).sendEach(adminSent.capture());

        List<Map<String, Object>> corePushes = coreSent.getValue().stream()
                .map(pair -> normalized(
                        pair.getSecond().title(),
                        pair.getSecond().body(),
                        pair.getSecond().data()))
                .toList();
        List<Map<String, Object>> adminPushes = adminSent.getValue().stream()
                .map(message -> normalized(
                        message.content().title(),
                        message.content().body(),
                        message.content().data()))
                .toList();
        // 발송일이 지난 납부일·계약 시작 알림은 양쪽 모두 건너뛴다.
        assertThat(adminPushes).hasSize(3).containsExactlyInAnyOrderElementsOf(corePushes);
        for (int index = 0; index < coreRows.size(); index++) {
            Map<String, Object> coreRow = outboxRow(coreRows.get(index));
            Map<String, Object> adminRow = outboxRow(adminRows.get(index));
            assertThat(adminRow)
                    .containsEntry("status", coreRow.get("status"))
                    .containsEntry("attempts", coreRow.get("attempts"))
                    .containsEntry("last_error_code", coreRow.get("last_error_code"))
                    .containsEntry("last_error_message", coreRow.get("last_error_message"));
        }
    }

    @Test
    void claimsByOnePathExcludeTheRowFromTheOtherUntilTheRetryDelayPasses() {
        LocalDateTime now = LocalDateTime.of(2026, 10, 27, 12, 0);
        Long adminFirst = userPathRows(now).getFirst();

        AdminDispatchClaim adminClaim = adminNotificationOutboxRecorder.claimReady(500, now);
        assertThat(adminClaim.messages())
                .extracting(AdminDispatchMessage::outboxId)
                .contains(adminFirst);
        // 관리자가 SENDING으로 커밋한 행은 사용자 경로의 선점 조건에서 빠진다.
        DispatchClaim coreClaim = notificationOutboxRecorder.claimReady(500, now);
        assertThat(coreClaim.messages()).extracting(DispatchMessage::outboxId).doesNotContain(adminFirst);
        assertThat(outboxRow(adminFirst)).containsEntry("status", "SENDING").containsEntry("attempts", 0);

        Long coreOnly = userPathRows(now).getFirst();
        DispatchClaim coreClaimFirst = notificationOutboxRecorder.claimReady(500, now);
        assertThat(coreClaimFirst.messages())
                .extracting(DispatchMessage::outboxId)
                .contains(coreOnly);
        AdminDispatchClaim adminAfterCore = adminNotificationOutboxRecorder.claimReady(500, now);
        assertThat(adminAfterCore.messages())
                .extracting(AdminDispatchMessage::outboxId)
                .doesNotContain(coreOnly);

        // 재시도 지연이 지나면 크래시 복구로 서로의 SENDING을 같은 조건에서 다시 집는다.
        LocalDateTime afterRetryDelay = now.plusMinutes(6);
        assertThat(notificationOutboxRecorder.claimReady(500, afterRetryDelay).messages())
                .extracting(DispatchMessage::outboxId)
                .contains(adminFirst);
        assertThat(adminNotificationOutboxRecorder
                        .claimReady(500, afterRetryDelay.plusMinutes(6))
                        .messages())
                .extracting(AdminDispatchMessage::outboxId)
                .contains(coreOnly, adminFirst);
    }

    @Test
    void adminRequeuePutsAnExhaustedRowBackIntoTheUserPathClaim() {
        Long outboxId = userPathRows().getFirst();
        jdbcTemplate.update("""
                update notification_outbox
                set status = 'FAILED', attempts = 2, last_attempted_at = ?, last_error_code = 'INTERNAL',
                    last_error_message = 'Internal server error.'
                where notification_outbox_event_id = ?
                """, LocalDateTime.now(SEOUL).minusHours(1), outboxId);
        LocalDateTime now = LocalDateTime.now(SEOUL);
        assertThat(notificationOutboxRecorder.claimReady(500, now).messages())
                .extracting(DispatchMessage::outboxId)
                .doesNotContain(outboxId);

        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> adminNotificationWriter.requeueOutbox(outboxId));

        assertThat(outboxRow(outboxId))
                .containsEntry("status", "PENDING")
                .containsEntry("attempts", 0)
                .containsEntry("last_attempted_at", null)
                .containsEntry("last_error_code", null)
                .containsEntry("last_error_message", null);
        assertThat(notificationOutboxRecorder.claimReady(500, now).messages())
                .extracting(DispatchMessage::outboxId)
                .contains(outboxId);
    }

    @Test
    void adminContractResultNotificationStoresTheSameRowsAndPayloadAsTheUserPath() {
        Long adminUser = newUser();
        Long coreUser = newUser();
        activeToken(adminUser);
        activeToken(coreUser);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(
                status -> adminContractResultNotificationAppender.append(adminUser, "job-1", 1, 2, 77L, "doc-1"));
        transaction.executeWithoutResult(
                status -> contractResultNotificationAppender.append(coreUser, "job-1", 1, 2, 77L, "doc-1"));

        Map<String, Object> adminNotification = notificationRow(adminUser);
        Map<String, Object> coreNotification = notificationRow(coreUser);
        assertThat(withoutIdentity(adminNotification)).isEqualTo(withoutIdentity(coreNotification));

        Map<String, Object> adminOutbox = outboxRowOf(adminUser);
        Map<String, Object> coreOutbox = outboxRowOf(coreUser);
        assertThat(withoutOutboxIdentity(adminOutbox)).isEqualTo(withoutOutboxIdentity(coreOutbox));
        // payload는 사용자 경로가 같은 알림으로 만드는 JSON과 바이트가 같아야 한다.
        Long adminNotificationId = ((Number) adminNotification.get("notification_id")).longValue();
        Notification readByUserPath =
                notificationRepository.findById(adminNotificationId).orElseThrow();
        String userPathPayload = objectMapper.writeValueAsString(
                contractResultNotificationFactory.pushContent(readByUserPath, "job-1", 1, 2, "doc-1"));
        assertThat(adminOutbox.get("payload_json")).isEqualTo(userPathPayload);
    }

    @Test
    void customRejectionNotificationMatchesTheUserPathInboxAndOutbox() {
        Long adminUser = newUser();
        Long coreUser = newUser();
        activeToken(adminUser);
        activeToken(coreUser);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> adminContractResultNotificationAppender.appendRejection(
                adminUser, "job-custom", "doc-custom", "서명 부분을 다시 촬영해 주세요."));
        transaction.executeWithoutResult(status -> contractResultNotificationAppender.appendRejection(
                coreUser, "job-custom", "doc-custom", "서명 부분을 다시 촬영해 주세요."));

        assertThat(withoutIdentity(notificationRow(adminUser)))
                .isEqualTo(withoutIdentity(notificationRow(coreUser)))
                .containsEntry("content", "서명 부분을 다시 촬영해 주세요.");
        assertThat(withoutOutboxIdentity(outboxRowOf(adminUser)))
                .isEqualTo(withoutOutboxIdentity(outboxRowOf(coreUser)));
    }

    @Test
    void contractResultTextsMatchTheUserPathForEveryCountCombination() {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        for (int[] counts : new int[][] {{1, 0}, {0, 1}, {2, 3}, {3, 0}, {0, 2}}) {
            Long adminUser = newUser();
            Long coreUser = newUser();
            transaction.executeWithoutResult(status -> adminContractResultNotificationAppender.append(
                    adminUser, "job-2", counts[0], counts[1], null, null));
            transaction.executeWithoutResult(status ->
                    contractResultNotificationAppender.append(coreUser, "job-2", counts[0], counts[1], null, null));

            assertThat(withoutIdentity(notificationRow(adminUser)))
                    .as("등록 %d건, 실패 %d건", counts[0], counts[1])
                    .isEqualTo(withoutIdentity(notificationRow(coreUser)));
        }
    }

    /** core가 만든 납부일·계약 결과·계약 시작 알림과 지난 발송일의 예약 알림을 같은 발송기 두 벌로 대조한다. */
    private List<Long> userPathRows() {
        return userPathRows(LocalDateTime.now(Clock.system(SEOUL)));
    }

    /** 선점 시나리오와 같은 시각으로 행을 만들어 재시도 간격이 납부일의 날짜 경계와 섞이지 않게 한다. */
    private List<Long> userPathRows(LocalDateTime now) {
        Long userId = newUser();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        List<Long> outboxIds = new ArrayList<>();
        transaction.executeWithoutResult(status -> {
            FcmToken token = fcmTokenRepository.save(FcmToken.builder()
                    .userId(userId)
                    .value(UUID.randomUUID().toString())
                    .platform(Platform.ANDROID)
                    .build());
            Notification due = notificationAppender.append(Notification.builder()
                    .userId(userId)
                    .tenantId(10L)
                    .title("납부일 알림")
                    .content("홍길동님의 납부일입니다.")
                    .type(NotificationType.DUE)
                    .targetDate(now.toLocalDate())
                    .sentAt(now)
                    .build());
            outboxIds.addAll(ids(notificationOutboxWriter.write(due, List.of(token), null)));
            contractResultNotificationAppender.append(userId, "job-9", 2, 0, null, "doc-9");
            Notification result = notificationRepository.findAll().stream()
                    .filter(saved ->
                            userId.equals(saved.getUserId()) && saved.getType() == NotificationType.CONTRACT_REGISTERED)
                    .findFirst()
                    .orElseThrow();
            outboxIds.addAll(notificationOutboxEventRepository.findAll().stream()
                    .filter(outbox -> result.getNotificationId().equals(outbox.getNotificationId()))
                    .map(NotificationOutboxEvent::getNotificationOutboxEventId)
                    .toList());
            Notification overdue = notificationAppender.append(Notification.builder()
                    .userId(userId)
                    .title("미납 알림")
                    .content("미납 상태입니다.")
                    .type(NotificationType.OVERDUE)
                    .targetDate(now.toLocalDate().minusDays(5))
                    .daysAfterDueDate(3)
                    .sentAt(now)
                    .build());
            outboxIds.addAll(ids(notificationOutboxWriter.write(overdue, List.of(token), null)));
            for (int daysUntilStart : List.of(3, 2)) {
                Notification starting = notificationAppender.append(Notification.builder()
                        .userId(userId)
                        .tenantId(10L)
                        .title("입주 예정 알림")
                        .content("홍길동님의 입주까지 3일 남았어요.")
                        .type(NotificationType.CONTRACT_STARTING)
                        .targetDate(now.toLocalDate().plusDays(daysUntilStart))
                        .sentAt(now)
                        .build());
                outboxIds.addAll(ids(notificationOutboxWriter.write(starting, List.of(token), null)));
            }
        });
        return outboxIds;
    }

    private Long newUser() {
        Long userId = ThreadLocalRandom.current().nextLong(1_000_000_000L, 2_000_000_000L);
        userIds.add(userId);
        return userId;
    }

    private String activeToken(Long userId) {
        return fcmTokenRepository
                .save(FcmToken.builder()
                        .userId(userId)
                        .value(UUID.randomUUID().toString())
                        .platform(Platform.ANDROID)
                        .build())
                .getValue();
    }

    private Map<String, Object> outboxRow(Long outboxId) {
        return jdbcTemplate.queryForMap("""
                select status, attempts, last_attempted_at, last_error_code, last_error_message
                from notification_outbox where notification_outbox_event_id = ?
                """, outboxId);
    }

    private Map<String, Object> notificationRow(Long userId) {
        return jdbcTemplate.queryForMap("select * from notifications where user_id = ?", userId);
    }

    private Map<String, Object> outboxRowOf(Long userId) {
        return jdbcTemplate.queryForMap("select * from notification_outbox where user_id = ?", userId);
    }

    /** 사용자·식별자·감사 시각처럼 행마다 달라지는 값을 뺀 저장 값이다. 기록 시각은 날짜만 비교한다. */
    private static Map<String, Object> withoutIdentity(Map<String, Object> row) {
        Map<String, Object> values = new HashMap<>(row);
        values.remove("notification_id");
        values.remove("user_id");
        values.remove("created_at");
        values.remove("updated_at");
        values.put("sent_at", values.get("sent_at").toString().substring(0, 10));
        return values;
    }

    private static Map<String, Object> withoutOutboxIdentity(Map<String, Object> row) {
        Map<String, Object> values = new HashMap<>(row);
        values.remove("notification_outbox_event_id");
        values.remove("notification_id");
        values.remove("user_id");
        values.remove("fcm_token_id");
        values.remove("token_value");
        values.remove("payload_json");
        values.remove("created_at");
        values.remove("updated_at");
        return values;
    }

    /** 행마다 다른 알림 식별자를 빼고 푸시 내용을 비교한다. */
    private static Map<String, Object> normalized(String title, String body, Map<String, String> data) {
        Map<String, String> normalizedData = new HashMap<>(data);
        assertThat(normalizedData).containsKey("notificationId");
        normalizedData.put("notificationId", "*");
        return Map.of("title", title, "body", body, "data", normalizedData);
    }

    private static List<Long> ids(List<NotificationOutboxEvent> outboxes) {
        return outboxes.stream()
                .map(NotificationOutboxEvent::getNotificationOutboxEventId)
                .toList();
    }

    private static List<PushSendResult> successes(List<?> messages) {
        return IntStream.range(0, messages.size())
                .mapToObj(index -> PushSendResult.success("message-" + index))
                .toList();
    }

    private static List<AdminPushSendResult> adminSuccesses(List<AdminDispatchMessage> messages) {
        return IntStream.range(0, messages.size())
                .mapToObj(index -> AdminPushSendResult.success("message-" + index))
                .toList();
    }
}
