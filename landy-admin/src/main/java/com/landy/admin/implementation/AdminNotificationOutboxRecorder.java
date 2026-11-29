package com.landy.admin.implementation;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import com.landy.admin.application.dto.AdminDispatchClaim;
import com.landy.admin.application.dto.AdminDispatchMessage;
import com.landy.admin.application.dto.AdminDispatchResult;
import com.landy.admin.application.dto.AdminPushSendResult;
import com.landy.admin.domain.entity.AdminNotification;
import com.landy.admin.domain.entity.AdminNotificationOutbox;
import com.landy.admin.domain.type.AdminNotificationDeliveryStatus;
import com.landy.admin.domain.vo.AdminPushMessage;
import com.landy.admin.infra.persistence.AdminFcmTokenRepository;
import com.landy.admin.infra.persistence.AdminNotificationOutboxRepository;
import com.landy.admin.infra.persistence.AdminNotificationRepository;

/**
 * 관리자 발송의 outbox 선점과 결과 기록을 각자 짧은 트랜잭션으로 커밋한다.
 *
 * <p>같은 행을 사용자 경로·배치의 발송기도 선점한다. 선점 조건, 선점 표시(SENDING·lastAttemptedAt을 FCM 호출 전에 커밋),
 * 준비 단계의 건너뜀 규칙(알림 삭제, 발송일 경과, 토큰 비활성·소유자 변경), 결과 기록과 무효 토큰 삭제, 재시도 설정
 * ({@code notification.retry.*})을 사용자 경로와 같게 둔다. 다르면 두 발송기가 같은 행을 이중 발송하거나 서로 놓친다.
 *
 * <p>별도 빈인 이유는 같은 클래스 안에서 부르면 프록시를 타지 않아 {@code @Transactional}이 무시되기 때문이다.
 * 발송({@link AdminNotificationOutboxDispatcher})은 이 두 커밋 <b>사이</b>에서 일어난다. FCM 왕복 동안 DB 커넥션을 붙들지
 * 않기 위해서다. 전파는 기본값(REQUIRED)이라 호출자가 트랜잭션을 열고 있으면 합류해 커밋이 미뤄지므로 <b>트랜잭션 밖에서</b>
 * 불러야 한다.
 */
@Slf4j
@Component
public class AdminNotificationOutboxRecorder {

    private static final String NO_NOTIFICATION = "알림 없음";
    private static final String INACTIVE_FCM_TOKEN = "FCM 토큰 비활성 또는 소유자 변경";
    private static final String TARGET_DATE_PASSED = "발송일이 지난 알림";
    private static final String PUSH_RESULT_SIZE_MISMATCH = "발송 결과 수가 요청 메시지 수와 일치하지 않습니다.";

    private final AdminNotificationOutboxRepository adminNotificationOutboxRepository;
    private final AdminNotificationRepository adminNotificationRepository;
    private final AdminFcmTokenRepository adminFcmTokenRepository;
    private final ObjectMapper objectMapper;
    private final int maxAttempts;
    private final int retryDelayMinutes;

    public AdminNotificationOutboxRecorder(
            AdminNotificationOutboxRepository adminNotificationOutboxRepository,
            AdminNotificationRepository adminNotificationRepository,
            AdminFcmTokenRepository adminFcmTokenRepository,
            ObjectMapper objectMapper,
            @Value("${notification.retry.max-attempts:2}") int maxAttempts,
            @Value("${notification.retry.delay-minutes:5}") int retryDelayMinutes) {
        this.adminNotificationOutboxRepository = adminNotificationOutboxRepository;
        this.adminNotificationRepository = adminNotificationRepository;
        this.adminFcmTokenRepository = adminFcmTokenRepository;
        this.objectMapper = objectMapper;
        if (maxAttempts <= 0) {
            // PENDING은 attempts=0이라 1 이상이어야 발송 대상 조회에 잡힌다.
            throw new IllegalArgumentException("notification.retry.max-attempts는 양수여야 합니다.");
        }
        if (retryDelayMinutes <= 0) {
            // 같은 drain에서 실패를 즉시 재선점하거나 아직 발송 중인 SENDING을 회수하면 안 된다.
            throw new IllegalArgumentException("notification.retry.delay-minutes는 양수여야 합니다.");
        }
        this.maxAttempts = maxAttempts;
        this.retryDelayMinutes = retryDelayMinutes;
    }

    /** 발송 대기 중인 outbox를 크기만큼 집어 SENDING으로 선점한다. */
    @Transactional
    public AdminDispatchClaim claimReady(int size, LocalDateTime now) {
        List<AdminNotificationOutbox> outboxes = adminNotificationOutboxRepository.findAllReadyToDispatch(
                maxAttempts, now.minusMinutes(retryDelayMinutes), PageRequest.of(0, size));

        List<AdminDispatchMessage> messages = new ArrayList<>();
        AdminDispatchResult result = AdminDispatchResult.empty();
        for (AdminNotificationOutbox outbox : outboxes) {
            AdminDispatchResult preparationResult = prepare(outbox, now, messages);
            result = result.plus(preparationResult);
        }
        return new AdminDispatchClaim(outboxes.size(), messages, result);
    }

    /**
     * 지목한 outbox만 선점한다.
     *
     * <p>그사이 다른 발송 경로가 먼저 선점했다면 다시 보내지 않고 {@code alreadyClaimed}로 센다. 대상이 없어 못 보낸 경우와
     * 구분해야 운영자가 재발송해 중복을 만들지 않는다. 삭제돼 보이지 않는 행은 어디에도 세지 않는다.
     */
    @Transactional
    public AdminDispatchClaim claimSpecific(List<Long> outboxIds, LocalDateTime now) {
        List<AdminDispatchMessage> messages = new ArrayList<>();
        AdminDispatchResult result = AdminDispatchResult.empty();
        Map<Long, AdminNotificationOutbox> activeOutboxes = lockActiveOutboxesByIds(outboxIds);
        for (Long outboxId : outboxIds) {
            AdminNotificationOutbox outbox = activeOutboxes.get(outboxId);
            if (outbox == null) {
                continue;
            }
            if (outbox.getStatus() == AdminNotificationDeliveryStatus.PENDING) {
                AdminDispatchResult preparationResult = prepare(outbox, now, messages);
                result = result.plus(preparationResult);
            } else {
                result = result.plus(AdminDispatchResult.oneAlreadyClaimed());
            }
        }
        return new AdminDispatchClaim(outboxIds.size(), messages, result);
    }

    /** FCM 응답을 건별로 반영한다. 그사이 soft delete된 행은 건너뛴다. */
    @Transactional
    public AdminDispatchResult markByResults(
            List<AdminDispatchMessage> batch, List<AdminPushSendResult> results, LocalDateTime now) {
        Map<Long, AdminNotificationOutbox> activeOutboxes = lockActiveOutboxes(batch);
        if (results.size() != batch.size()) {
            return markAll(batch, activeOutboxes, outbox -> outbox.markFailed(now, PUSH_RESULT_SIZE_MISMATCH));
        }

        int sent = 0;
        int failed = 0;
        int skipped = 0;
        List<String> invalidTokens = new ArrayList<>();
        for (int index = 0; index < results.size(); index++) {
            AdminDispatchMessage message = batch.get(index);
            AdminNotificationOutbox outbox = activeOutboxes.get(message.outboxId());
            if (outbox == null) {
                continue;
            }
            AdminPushSendResult result = results.get(index);
            if (result.isSuccess()) {
                outbox.markSent(now);
                sent++;
            } else if (result.isPermanentFailure()) {
                outbox.markSkippedAfterAttempt(now, result.errorCode(), result.errorMessage());
                skipped++;
                if (result.isInvalidToken()) {
                    invalidTokens.add(message.tokenValue());
                } else {
                    // SKIPPED는 재시도·잔여 점검에서 제외된다. 요청/인증 결함은 여기서 오류로 남겨
                    // 정상적인 토큰 폐기와 달리 운영자가 수정할 수 있게 한다. 토큰·본문은 기록하지 않는다.
                    log.error(
                            "[NotificationDispatch] 재시도 불가 발송 실패: outboxId={}, errorCode={}",
                            message.outboxId(),
                            result.errorCode());
                }
            } else {
                outbox.markFailed(now, result.errorCode(), result.errorMessage());
                failed++;
            }
        }
        deleteInvalidTokens(invalidTokens);
        return new AdminDispatchResult(sent, failed, skipped, 0);
    }

    /** FCM 호출 자체가 실패해 묶음 전체를 실패로 남긴다. */
    @Transactional
    public AdminDispatchResult markAllFailed(List<AdminDispatchMessage> batch, LocalDateTime now, String errorMessage) {
        Map<Long, AdminNotificationOutbox> activeOutboxes = lockActiveOutboxes(batch);
        return markAll(batch, activeOutboxes, outbox -> outbox.markFailed(now, errorMessage));
    }

    /** 외부 발송 후에도 남아 있는 outbox에만 실패 상태 변경을 적용한다. 그 사이 삭제된 행은 결과 집계에서 제외한다. */
    private AdminDispatchResult markAll(
            List<AdminDispatchMessage> batch,
            Map<Long, AdminNotificationOutbox> activeOutboxes,
            Consumer<AdminNotificationOutbox> mark) {
        int failed = 0;
        for (AdminDispatchMessage message : batch) {
            AdminNotificationOutbox outbox = activeOutboxes.get(message.outboxId());
            if (outbox != null) {
                mark.accept(outbox);
                failed++;
            }
        }
        return AdminDispatchResult.failures(failed);
    }

    /** 알림·발송 유효일·토큰 상태를 재확인하고 보낼 수 있는 행만 SENDING으로 전환한다. 무효 대상과 준비 오류를 구분해 후속 발송에서 제외한다. */
    private AdminDispatchResult prepare(
            AdminNotificationOutbox outbox, LocalDateTime now, List<AdminDispatchMessage> messages) {
        try {
            AdminNotification notification = adminNotificationRepository
                    .findByNotificationIdAndDeletedAtIsNull(outbox.getNotificationId())
                    .orElse(null);
            if (notification == null) {
                outbox.markSkipped(now, NO_NOTIFICATION);
                return AdminDispatchResult.oneSkipped();
            }

            // 상대 날짜를 안내하는 예약 알림만 생성 대상일이 지나면 끝낸다. 결과 알림은 다음 날
            // 일일 Job이 회수해야 하므로 생성 날짜가 지났다는 이유로 버리지 않는다.
            LocalDate dispatchDate = scheduledDispatchDate(notification);
            if (dispatchDate != null && dispatchDate.isBefore(now.toLocalDate())) {
                outbox.markSkipped(now, TARGET_DATE_PASSED);
                return AdminDispatchResult.oneSkipped();
            }

            if (!isActiveToken(outbox)) {
                outbox.markSkipped(now, INACTIVE_FCM_TOKEN);
                return AdminDispatchResult.oneSkipped();
            }

            outbox.markSending(now);
            AdminPushMessage pushMessage = toPushMessage(notification, outbox);
            messages.add(new AdminDispatchMessage(
                    outbox.getNotificationOutboxEventId(), outbox.getTokenValue(), pushMessage));
            return AdminDispatchResult.empty();
        } catch (RuntimeException e) {
            // 상태는 outbox 행에도 남지만, 알림이 안 나간 원인을 DB를 열지 않고 알 수 있어야 한다.
            log.warn(
                    "[NotificationDispatch] outbox 준비 실패: outboxId={}, userId={}",
                    outbox.getNotificationOutboxEventId(),
                    outbox.getUserId(),
                    e);
            outbox.markFailed(now, e.getMessage());
            return AdminDispatchResult.failures(1);
        }
    }

    /** 상대 날짜를 안내하는 예약 알림의 유효 발송일을 계산한다. 결과·수동 알림은 날짜 경과만으로 폐기하지 않도록 null을 반환한다. */
    private LocalDate scheduledDispatchDate(AdminNotification notification) {
        return switch (notification.getType()) {
            case DUE -> notification.getTargetDate();
            case OVERDUE -> notification.getTargetDate().plusDays(notification.getEffectiveDaysAfterDueDate());
            // targetDate는 종료일이다. "3개월 남았어요"가 유효한 날짜는 실제 종료일보다 앞선다.
            case CONTRACT_EXPIRING ->
                notification.getTargetDate().minusMonths(AdminNotification.CONTRACT_EXPIRY_REMINDER_MONTHS);
            case CONTRACT_STARTING ->
                notification.getTargetDate().minusDays(AdminNotification.CONTRACT_START_REMINDER_DAYS);
            case CUSTOM, PAYMENT_RECORDED, CONTRACT_REGISTERED, CONTRACT_FAILED -> null;
        };
    }

    /** 선점된 토큰의 ID·사용자·값이 현재 활성 등록과 일치하는지 확인해 해제되거나 다른 계정으로 이동한 토큰의 발송을 막는다. */
    private boolean isActiveToken(AdminNotificationOutbox outbox) {
        return adminFcmTokenRepository.existsByFcmTokenIdAndUserIdAndValueAndDeletedAtIsNull(
                outbox.getFcmTokenId(), outbox.getUserId(), outbox.getTokenValue());
    }

    /** 발송 목록에서 outbox ID를 중복 없이 추출해 결과 기록 대상 행을 잠금 조회한다. */
    private Map<Long, AdminNotificationOutbox> lockActiveOutboxes(List<AdminDispatchMessage> batch) {
        List<Long> outboxIds =
                batch.stream().map(AdminDispatchMessage::outboxId).distinct().toList();
        return lockActiveOutboxesByIds(outboxIds);
    }

    /** 결과를 기록할 활성 outbox를 비관적 잠금으로 조회하고 ID로 색인한다. 빈 목록은 DB 조회 없이 끝낸다. */
    private Map<Long, AdminNotificationOutbox> lockActiveOutboxesByIds(List<Long> outboxIds) {
        if (outboxIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, AdminNotificationOutbox> activeOutboxes = new HashMap<>();
        List<AdminNotificationOutbox> outboxes =
                adminNotificationOutboxRepository.findAllByNotificationOutboxEventIdInAndDeletedAtIsNull(outboxIds);
        outboxes.forEach(outbox -> activeOutboxes.put(outbox.getNotificationOutboxEventId(), outbox));
        return activeOutboxes;
    }

    /** 같은 토큰이 여러 알림에 물려 있을 수 있어 중복을 걷어내고 한 번만 지운다. */
    private void deleteInvalidTokens(List<String> invalidTokens) {
        if (invalidTokens.isEmpty()) {
            return;
        }
        List<String> distinctInvalidTokens = invalidTokens.stream().distinct().toList();
        adminFcmTokenRepository.deleteAllByValueIn(distinctInvalidTokens);
    }

    /** 저장된 payload가 있으면 발송 당시 내용으로 복원하고 없으면 알림 필드로 푸시를 구성해 과거 outbox와 호환한다. */
    private AdminPushMessage toPushMessage(AdminNotification notification, AdminNotificationOutbox outbox) {
        if (outbox.getPayloadJson() != null && !outbox.getPayloadJson().isBlank()) {
            try {
                return objectMapper.readValue(outbox.getPayloadJson(), AdminPushMessage.class);
            } catch (JacksonException exception) {
                throw new IllegalStateException("알림 outbox payload를 읽을 수 없습니다.", exception);
            }
        }
        Map<String, String> data = new HashMap<>();
        data.put("notificationId", notification.getNotificationId().toString());
        data.put("type", notification.getType().name());
        data.put("targetDate", notification.getTargetDate().toString());
        Integer daysAfterDueDate = notification.getEffectiveDaysAfterDueDate();
        if (daysAfterDueDate != null) {
            data.put("daysAfterDueDate", daysAfterDueDate.toString());
        }
        if (notification.getTenantId() != null) {
            data.put("tenantId", notification.getTenantId().toString());
        }
        return new AdminPushMessage(notification.getTitle(), notification.getContent(), data);
    }
}
