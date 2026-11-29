package com.landy.core.notification.implementation.send;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import com.landy.core.notification.application.dto.DispatchClaim;
import com.landy.core.notification.application.dto.DispatchMessage;
import com.landy.core.notification.application.dto.DispatchResult;
import com.landy.core.notification.application.dto.PushContent;
import com.landy.core.notification.application.dto.PushSendResult;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.entity.NotificationOutboxEvent;
import com.landy.core.notification.domain.type.NotificationDeliveryStatus;
import com.landy.core.notification.infra.persistence.FcmTokenRepository;
import com.landy.core.notification.infra.persistence.NotificationOutboxEventRepository;
import com.landy.core.notification.infra.persistence.NotificationRepository;

/**
 * outbox 선점과 결과 기록을 각자 짧은 트랜잭션으로 커밋한다.
 *
 * <p>별도 빈인 이유는 같은 클래스 안에서 부르면 프록시를 타지 않아 {@code @Transactional}이 무시되기 때문이다.
 * 발송({@link NotificationOutboxDispatcher})은 이 두 커밋 <b>사이</b>에서 일어난다. FCM 왕복 동안 DB 커넥션을
 * 붙들지 않기 위해서다.
 *
 * <p>선점이 커밋돼야 다른 발송 경로가 같은 행을 집지 못한다. 전파는 기본값(REQUIRED)이라 호출자가 트랜잭션을 열고
 * 있으면 합류해 커밋이 미뤄지므로, 이 빈은 <b>트랜잭션 밖에서</b> 불러야 한다.
 */
@Slf4j
@Component
public class NotificationOutboxRecorder {

    private static final String NO_NOTIFICATION = "알림 없음";
    private static final String INACTIVE_FCM_TOKEN = "FCM 토큰 비활성 또는 소유자 변경";
    private static final String TARGET_DATE_PASSED = "발송일이 지난 알림";
    private static final String PUSH_RESULT_SIZE_MISMATCH = "발송 결과 수가 요청 메시지 수와 일치하지 않습니다.";

    private final NotificationOutboxEventRepository notificationOutboxEventRepository;
    private final NotificationRepository notificationRepository;
    private final FcmTokenRepository fcmTokenRepository;
    private final ObjectMapper objectMapper;
    private final int maxAttempts;
    private final int retryDelayMinutes;

    public NotificationOutboxRecorder(
            NotificationOutboxEventRepository notificationOutboxEventRepository,
            NotificationRepository notificationRepository,
            FcmTokenRepository fcmTokenRepository,
            ObjectMapper objectMapper,
            @Value("${notification.retry.max-attempts:2}") int maxAttempts,
            @Value("${notification.retry.delay-minutes:5}") int retryDelayMinutes) {
        this.notificationOutboxEventRepository = notificationOutboxEventRepository;
        this.notificationRepository = notificationRepository;
        this.fcmTokenRepository = fcmTokenRepository;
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
    public DispatchClaim claimReady(int size, LocalDateTime now) {
        List<NotificationOutboxEvent> outboxes = notificationOutboxEventRepository.findAllReadyToDispatch(
                maxAttempts, now.minusMinutes(retryDelayMinutes), PageRequest.of(0, size));

        List<DispatchMessage> messages = new ArrayList<>();
        DispatchResult result = DispatchResult.empty();
        for (NotificationOutboxEvent outbox : outboxes) {
            DispatchResult preparationResult = prepare(outbox, now, messages);
            result = result.plus(preparationResult);
        }
        return new DispatchClaim(outboxes.size(), messages, result);
    }

    /**
     * 방금 만든 outbox만 선점한다.
     *
     * <p>그사이 다른 발송 경로가 먼저 선점했다면 다시 보내지 않고 {@code alreadyClaimed}로 센다. 대상이 없어 못 보낸
     * 경우와 구분해야 운영자가 재발송해 중복을 만들지 않는다.
     */
    @Transactional
    public DispatchClaim claimSpecific(List<Long> outboxIds, LocalDateTime now) {
        List<DispatchMessage> messages = new ArrayList<>();
        DispatchResult result = DispatchResult.empty();
        Map<Long, NotificationOutboxEvent> activeOutboxes = lockActiveOutboxesByIds(outboxIds);
        for (Long outboxId : outboxIds) {
            NotificationOutboxEvent outbox = activeOutboxes.get(outboxId);
            if (outbox == null) {
                continue;
            }
            if (outbox.getStatus() == NotificationDeliveryStatus.PENDING) {
                DispatchResult preparationResult = prepare(outbox, now, messages);
                result = result.plus(preparationResult);
            } else {
                result = result.plus(DispatchResult.oneAlreadyClaimed());
            }
        }
        return new DispatchClaim(outboxIds.size(), messages, result);
    }

    /** FCM 응답을 건별로 반영한다. 그사이 soft delete된 행은 건너뛴다. */
    @Transactional
    public DispatchResult markByResults(List<DispatchMessage> batch, List<PushSendResult> results, LocalDateTime now) {
        Map<Long, NotificationOutboxEvent> activeOutboxes = lockActiveOutboxes(batch);
        if (results.size() != batch.size()) {
            return markAll(batch, activeOutboxes, outbox -> outbox.markFailed(now, PUSH_RESULT_SIZE_MISMATCH));
        }

        int sent = 0;
        int failed = 0;
        int skipped = 0;
        List<String> invalidTokens = new ArrayList<>();
        for (int index = 0; index < results.size(); index++) {
            DispatchMessage message = batch.get(index);
            NotificationOutboxEvent outbox = activeOutboxes.get(message.outboxId());
            if (outbox == null) {
                continue;
            }
            PushSendResult result = results.get(index);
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
        return new DispatchResult(sent, failed, skipped, 0);
    }

    /** FCM 호출 자체가 실패해 배치 전체를 실패로 남긴다. */
    @Transactional
    public DispatchResult markAllFailed(List<DispatchMessage> batch, LocalDateTime now, String errorMessage) {
        Map<Long, NotificationOutboxEvent> activeOutboxes = lockActiveOutboxes(batch);
        return markAll(batch, activeOutboxes, outbox -> outbox.markFailed(now, errorMessage));
    }

    /** 외부 발송 후에도 남아 있는 outbox에만 실패 상태 변경을 적용한다. 그 사이 삭제된 행은 결과 집계에서 제외한다. */
    private DispatchResult markAll(
            List<DispatchMessage> batch,
            Map<Long, NotificationOutboxEvent> activeOutboxes,
            java.util.function.Consumer<NotificationOutboxEvent> mark) {
        int failed = 0;
        for (DispatchMessage message : batch) {
            NotificationOutboxEvent outbox = activeOutboxes.get(message.outboxId());
            if (outbox != null) {
                mark.accept(outbox);
                failed++;
            }
        }
        return DispatchResult.failures(failed);
    }

    /** 알림·발송 유효일·토큰 상태를 재확인하고 보낼 수 있는 행만 SENDING으로 전환한다. 무효 대상과 준비 오류를 구분해 후속 발송에서 제외한다. */
    private DispatchResult prepare(NotificationOutboxEvent outbox, LocalDateTime now, List<DispatchMessage> messages) {
        try {
            Notification notification = notificationRepository
                    .findByNotificationIdAndDeletedAtIsNull(outbox.getNotificationId())
                    .orElse(null);
            if (notification == null) {
                outbox.markSkipped(now, NO_NOTIFICATION);
                return DispatchResult.oneSkipped();
            }

            // 상대 날짜를 안내하는 예약 알림만 생성 대상일이 지나면 끝낸다. 결과 알림은 다음 날
            // 일일 Job이 회수해야 하므로 생성 날짜가 지났다는 이유로 버리지 않는다.
            LocalDate dispatchDate = scheduledDispatchDate(notification);
            if (dispatchDate != null && dispatchDate.isBefore(now.toLocalDate())) {
                outbox.markSkipped(now, TARGET_DATE_PASSED);
                return DispatchResult.oneSkipped();
            }

            if (!isActiveToken(outbox)) {
                outbox.markSkipped(now, INACTIVE_FCM_TOKEN);
                return DispatchResult.oneSkipped();
            }

            outbox.markSending(now);
            PushContent pushContent = toPushMessage(notification, outbox);
            messages.add(
                    new DispatchMessage(outbox.getNotificationOutboxEventId(), outbox.getTokenValue(), pushContent));
            return DispatchResult.empty();
        } catch (RuntimeException e) {
            // 상태는 outbox 행에도 남지만, 알림이 안 나간 원인을 DB를 열지 않고 알 수 있어야 한다.
            log.warn(
                    "[NotificationDispatch] outbox 준비 실패: outboxId={}, userId={}",
                    outbox.getNotificationOutboxEventId(),
                    outbox.getUserId(),
                    e);
            outbox.markFailed(now, e.getMessage());
            return DispatchResult.failures(1);
        }
    }

    /** 상대 날짜를 안내하는 예약 알림의 유효 발송일을 계산한다. 결과·수동 알림은 날짜 경과만으로 폐기하지 않도록 null을 반환한다. */
    private LocalDate scheduledDispatchDate(Notification notification) {
        return switch (notification.getType()) {
            case DUE -> notification.getTargetDate();
            case OVERDUE -> notification.getTargetDate().plusDays(notification.getEffectiveDaysAfterDueDate());
            // targetDate는 종료일이다. "3개월 남았어요"가 유효한 날짜는 실제 종료일보다 앞선다.
            case CONTRACT_EXPIRING ->
                notification.getTargetDate().minusMonths(Notification.CONTRACT_EXPIRY_REMINDER_MONTHS);
            case CONTRACT_STARTING -> notification.getTargetDate().minusDays(Notification.CONTRACT_START_REMINDER_DAYS);
            case CUSTOM, PAYMENT_RECORDED, CONTRACT_REGISTERED, CONTRACT_FAILED -> null;
        };
    }

    /** 선점된 토큰의 ID·사용자·값이 현재 활성 등록과 일치하는지 확인해 해제되거나 다른 계정으로 이동한 토큰의 발송을 막는다. */
    private boolean isActiveToken(NotificationOutboxEvent outbox) {
        return fcmTokenRepository.existsByFcmTokenIdAndUserIdAndValueAndDeletedAtIsNull(
                outbox.getFcmTokenId(), outbox.getUserId(), outbox.getTokenValue());
    }

    /** 발송 목록에서 outbox ID를 중복 없이 추출해 결과 기록 대상 행을 잠금 조회한다. */
    private Map<Long, NotificationOutboxEvent> lockActiveOutboxes(List<DispatchMessage> batch) {
        List<Long> outboxIds =
                batch.stream().map(DispatchMessage::outboxId).distinct().toList();
        return lockActiveOutboxesByIds(outboxIds);
    }

    /** 결과를 기록할 활성 outbox를 비관적 잠금으로 조회하고 ID로 색인한다. 빈 목록은 DB 조회 없이 끝낸다. */
    private Map<Long, NotificationOutboxEvent> lockActiveOutboxesByIds(List<Long> outboxIds) {
        if (outboxIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, NotificationOutboxEvent> activeOutboxes = new HashMap<>();
        List<NotificationOutboxEvent> outboxes =
                notificationOutboxEventRepository.findAllByNotificationOutboxEventIdInAndDeletedAtIsNull(outboxIds);
        outboxes.forEach(outbox -> activeOutboxes.put(outbox.getNotificationOutboxEventId(), outbox));
        return activeOutboxes;
    }

    /** 같은 토큰이 여러 알림에 물려 있을 수 있어 중복을 걷어내고 한 번만 지운다. */
    private void deleteInvalidTokens(List<String> invalidTokens) {
        if (invalidTokens.isEmpty()) {
            return;
        }
        List<String> distinctInvalidTokens = invalidTokens.stream().distinct().toList();
        fcmTokenRepository.deleteAllByValueIn(distinctInvalidTokens);
    }

    /** 저장된 payload가 있으면 발송 당시 내용으로 복원하고 없으면 기존 알림 필드로 푸시를 구성해 과거 outbox와 호환한다. */
    private PushContent toPushMessage(Notification notification, NotificationOutboxEvent outbox) {
        if (outbox.getPayloadJson() != null && !outbox.getPayloadJson().isBlank()) {
            try {
                return objectMapper.readValue(outbox.getPayloadJson(), PushContent.class);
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
        return PushContent.builder()
                .title(notification.getTitle())
                .body(notification.getContent())
                .data(data)
                .build();
    }
}
