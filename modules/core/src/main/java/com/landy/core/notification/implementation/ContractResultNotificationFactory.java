package com.landy.core.notification.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.notification.application.dto.PushContent;
import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.type.NotificationType;

/** 계약 결과의 문구·수신 대상·푸시 payload를 동일한 규칙으로 만든다. */
@Component
@RequiredArgsConstructor
public class ContractResultNotificationFactory {

    private final Clock clock;

    /** 작업 전체의 등록·실패 건수로 결과 알림의 유형과 문구를 결정한다. 일부라도 등록되면 등록 완료 유형으로 혼합 결과를 안내한다. */
    public Notification create(Long userId, Long tenantId, int registeredCount, int failedCount) {
        NotificationType type =
                registeredCount > 0 ? NotificationType.CONTRACT_REGISTERED : NotificationType.CONTRACT_FAILED;
        String title = registeredCount > 0 ? "세입자 등록 완료" : "계약서 등록 실패";
        String notificationContent = content(registeredCount, failedCount);
        return createNotification(userId, tenantId, type, title, notificationContent);
    }

    /** 사용자 지정 안내문만 본문으로 사용하고 기존 반려 알림의 제목과 유형은 유지한다. */
    public Notification createRejection(Long userId, String notificationMessage) {
        return createNotification(userId, null, NotificationType.CONTRACT_FAILED, "계약서 등록 실패", notificationMessage);
    }

    /** 전체 성공·전체 실패·일부 성공을 구별하여 사용자가 계약서 작업의 최종 결과를 이해할 수 있는 문구를 만든다. */
    private String content(int registeredCount, int failedCount) {
        if (failedCount == 0) {
            return "계약서의 세입자 등록이 완료됐어요. 앱에서 확인해 보세요.";
        }
        if (registeredCount == 0) {
            return "계약서를 인식할 수 없었어요. 선명한 사진으로 다시 등록해 주세요.";
        }
        return "계약서 %d건 중 %d건 등록 완료, %d건 인식 불가".formatted(registeredCount + failedCount, registeredCount, failedCount);
    }

    /** 결과 확정 시각을 기준으로 알림의 날짜와 기록 시각을 채워 인앱 알림 저장용 객체를 만든다. */
    private Notification createNotification(
            Long userId, Long tenantId, NotificationType type, String title, String content) {
        LocalDateTime now = LocalDateTime.now(clock);
        return Notification.builder()
                .userId(userId)
                .tenantId(tenantId)
                .title(title)
                .content(content)
                .type(type)
                .targetDate(now.toLocalDate())
                .sentAt(now)
                .build();
    }

    /** 앱이 작업 결과와 관련 상세 화면을 식별하도록 job ID와 집계 건수를 푸시에 담는다. 문서·임차인 식별자는 값이 있을 때만 포함한다. */
    public PushContent pushContent(
            Notification notification, String jobId, int registeredCount, int failedCount, String documentId) {
        Map<String, String> data = new HashMap<>();
        data.put("type", notification.getType().name());
        data.put("notificationId", notification.getNotificationId().toString());
        data.put("jobId", jobId);
        data.put("registeredCount", String.valueOf(registeredCount));
        data.put("failedCount", String.valueOf(failedCount));
        if (documentId != null) {
            data.put("documentId", documentId);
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
