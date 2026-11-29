package com.landy.batch.notification.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.batch.notification.application.dto.PreparedDailyNotificationUser;
import com.landy.batch.notification.implementation.policy.BillingNotificationDecision;
import com.landy.core.notification.application.dto.PushContent;
import com.landy.core.notification.domain.entity.FcmToken;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.type.NotificationType;
import com.landy.core.notification.implementation.send.NotificationOutboxWriter;
import com.landy.core.notification.infra.persistence.FcmTokenRepository;
import com.landy.core.notification.infra.persistence.NotificationRepository;

/** 사용자 단위 알림과 기기별 집계 outbox를 같은 트랜잭션에서 기록한다. */
@Component
@RequiredArgsConstructor
public class DailyNotificationAppender {

    private final NotificationRepository notificationRepository;
    private final NotificationOutboxWriter notificationOutboxWriter;
    private final FcmTokenRepository fcmTokenRepository;
    private final Clock clock;

    /** 준비된 알림과 outbox를 저장하고 flush해 DB 제약 오류가 사용자 단위 저장 호출 안에서 드러나게 한다. */
    public int append(PreparedDailyNotificationUser prepared) {
        int count = persistForUser(prepared);
        notificationRepository.flush();
        return count;
    }

    /** 임차인별 알림 판단 결과를 수신함 기록으로 남기고 사용자 단위 발송 outbox를 구성한다. 반환값은 outbox가 아닌 생성 알림 수다. */
    private int persistForUser(PreparedDailyNotificationUser prepared) {
        List<Notification> createdNotifications = new ArrayList<>();
        for (Map.Entry<Long, List<BillingNotificationDecision>> entry :
                prepared.decisionsByTenant().entrySet()) {
            for (BillingNotificationDecision decision : entry.getValue()) {
                Notification notification = Notification.builder()
                        .userId(prepared.userId())
                        .tenantId(entry.getKey())
                        .title(decision.title())
                        .content(decision.content())
                        .type(decision.type())
                        .targetDate(decision.targetDate())
                        .daysAfterDueDate(decision.daysAfterDueDate())
                        .sentAt(LocalDateTime.now(clock))
                        .build();
                Notification savedNotification = notificationRepository.save(notification);
                createdNotifications.add(savedNotification);
            }
        }
        createOutboxes(prepared.userId(), createdNotifications);
        return createdNotifications.size();
    }

    /** 생성 시점의 등록 토큰을 발송 대상으로 고정한다. 알림이 여러 건이면 기기마다 집계 푸시 하나를 만들고 알림이나 토큰이 없으면 생략한다. */
    private void createOutboxes(Long userId, List<Notification> createdNotifications) {
        if (createdNotifications.isEmpty()) {
            return;
        }
        // 생성 시점의 활성 토큰마다 발송 대상을 고정해 이후 토큰 변경과 알림 이력을 분리한다.
        List<FcmToken> fcmTokens = fcmTokenRepository.findAllByUserIdAndDeletedAtIsNull(userId);
        if (fcmTokens.isEmpty()) {
            return;
        }

        Notification representative = representativeNotification(createdNotifications);
        if (createdNotifications.size() == 1) {
            // 별도 푸시 내용 없이 알림 제목·본문으로 보낸다.
            notificationOutboxWriter.write(representative, fcmTokens, null);
            return;
        }
        PushContent aggregatedContent = aggregatedPushContent(representative, createdNotifications);
        notificationOutboxWriter.write(representative, fcmTokens, aggregatedContent);
    }

    /** 집계 푸시의 이동 대상은 미납·납부일·계약 시작·계약 만료 우선순위로 선택하고 같은 유형이면 큰 알림 ID를 고른다. */
    private Notification representativeNotification(List<Notification> notifications) {
        Comparator<Notification> comparator = Comparator.comparingInt(
                        (Notification notification) -> pushPriority(notification.getType()))
                .thenComparing(Notification::getNotificationId, Comparator.nullsFirst(Comparator.naturalOrder()));
        return notifications.stream().max(comparator).orElseThrow();
    }

    /** 집계 푸시에서 당장 확인할 미납을 납부일과 계약 만료보다 우선하도록 유형별 선택 순위를 정한다. */
    private int pushPriority(NotificationType type) {
        return switch (type) {
            case OVERDUE -> 4;
            case DUE -> 3;
            case CONTRACT_STARTING -> 2;
            case CONTRACT_EXPIRING -> 1;
            default -> 0;
        };
    }

    /** 여러 수신함 알림을 한 번의 푸시로 안내하도록 대표 알림의 이동 정보와 총건수·유형별 요약을 조립한다. */
    private PushContent aggregatedPushContent(Notification representative, List<Notification> notifications) {
        Map<String, String> data = new HashMap<>();
        data.put("notificationId", representative.getNotificationId().toString());
        data.put("type", representative.getType().name());
        data.put("targetDate", representative.getTargetDate().toString());
        Integer daysAfterDueDate = representative.getEffectiveDaysAfterDueDate();
        if (daysAfterDueDate != null) {
            data.put("daysAfterDueDate", daysAfterDueDate.toString());
        }
        if (representative.getTenantId() != null) {
            data.put("tenantId", representative.getTenantId().toString());
        }
        data.put("aggregated", "true");
        data.put("notificationCount", String.valueOf(notifications.size()));
        String title = "새 알림이 %d건 있어요".formatted(notifications.size());
        String body = aggregatedPushBody(notifications);
        return PushContent.builder().title(title).body(body).data(data).build();
    }

    /** 납부일·미납·계약 시작·계약 만료 순서의 건수 요약을 한 문장으로 만들어 집계 푸시 본문에 사용한다. */
    private String aggregatedPushBody(List<Notification> notifications) {
        List<String> summaries = new ArrayList<>();
        addCountSummary(summaries, notifications, NotificationType.DUE, "납부일");
        addCountSummary(summaries, notifications, NotificationType.OVERDUE, "미납");
        addCountSummary(summaries, notifications, NotificationType.CONTRACT_STARTING, "계약 시작");
        addCountSummary(summaries, notifications, NotificationType.CONTRACT_EXPIRING, "계약 만료");
        return String.join(" · ", summaries) + "을 확인해 주세요.";
    }

    /** 해당 유형의 알림이 존재할 때만 건수 문구를 추가해 집계 본문에 0건인 유형이 노출되지 않게 한다. */
    private void addCountSummary(
            List<String> summaries, List<Notification> notifications, NotificationType type, String label) {
        long count = notifications.stream()
                .filter(notification -> notification.getType() == type)
                .count();
        if (count > 0) {
            summaries.add(label + " " + count + "건");
        }
    }
}
