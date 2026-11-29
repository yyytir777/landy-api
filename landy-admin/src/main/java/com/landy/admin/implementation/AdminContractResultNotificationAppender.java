package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminNotification;
import com.landy.admin.domain.type.AdminNotificationType;
import com.landy.admin.domain.vo.AdminPushMessage;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.infra.persistence.AdminNotificationRepository;

/**
 * 계약서 job 결과 알림과 토큰별 outbox를 호출 중인 문서 결정 트랜잭션에 함께 적재한다.
 *
 * <p>관리자가 계약서 검수 결과를 확정하는 경로(계약서 결과 포트의 관리자 구현)가 쓰는 공개 작업이다. 알림 유형·문구·대상일과
 * 푸시 payload({@code type}, {@code notificationId}, {@code jobId}, 건수, 선택 {@code documentId}·{@code tenantId})는
 * 사용자 앱이 결과 화면을 여는 계약이므로 사용자 경로의 결과 알림과 같게 만든다. 같은 입력에서 같은 행이 되는지는 core 데이터
 * 계약 검증이 대조한다.
 *
 * <p>{@code MANDATORY}인 이유는 결과 알림이 문서 결정·결과 통지 표시와 한 커밋으로 확정돼야 하기 때문이다. 결정이 롤백되면
 * 알림·outbox도 남지 않는다. 발송은 커밋 뒤 호출자가 트랜잭션 밖에서
 * {@link AdminNotificationOutboxDispatcher#dispatchBatch(int)}로 요청한다.
 */
@Component
@RequiredArgsConstructor
public class AdminContractResultNotificationAppender {

    private final AdminNotificationRepository adminNotificationRepository;
    private final AdminNotificationOutboxWriter adminNotificationOutboxWriter;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /**
     * 작업 전체의 등록·실패 건수로 결과 알림을 만들고 알림 소유자의 활성 기기마다 outbox를 적재한다. 직접 외부 푸시를 보내지
     * 않는다. {@code tenantId}는 등록된 임차인이 한 명일 때만, {@code documentId}는 문서 하나의 결과일 때만 넘긴다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(
            Long userId, String jobId, int registeredCount, int failedCount, Long tenantId, String documentId) {
        appendResult(userId, jobId, registeredCount, failedCount, tenantId, documentId, null);
    }

    /** 직접 입력한 반려 문구는 문서별 실패 알림으로 보존하며 인앱 본문과 푸시 본문을 일치시킨다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void appendRejection(Long userId, String jobId, String documentId, String notificationMessage) {
        appendResult(userId, jobId, 0, 1, null, documentId, notificationMessage);
    }

    private void appendResult(
            Long userId,
            String jobId,
            int registeredCount,
            int failedCount,
            Long tenantId,
            String documentId,
            String notificationMessage) {
        AdminNotification newNotification = create(userId, tenantId, registeredCount, failedCount, notificationMessage);
        AdminNotification notification = adminNotificationRepository.save(newNotification);
        AdminPushMessage pushMessage = pushMessage(notification, jobId, registeredCount, failedCount, documentId);
        adminNotificationOutboxWriter.writeForActiveTokens(notification, pushMessage);
    }

    /** 일부라도 등록되면 등록 완료 유형으로 혼합 결과를 안내한다. 대상일·기록 시각은 결과 확정 시각이다. */
    private AdminNotification create(
            Long userId, Long tenantId, int registeredCount, int failedCount, String notificationMessage) {
        AdminNotificationType type =
                registeredCount > 0 ? AdminNotificationType.CONTRACT_REGISTERED : AdminNotificationType.CONTRACT_FAILED;
        String title = registeredCount > 0 ? "세입자 등록 완료" : "계약서 등록 실패";
        String content = notificationMessage == null ? content(registeredCount, failedCount) : notificationMessage;
        return AdminNotification.contractResult(userId, tenantId, type, title, content, LocalDateTime.now(clock));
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

    /** 앱이 작업 결과와 관련 상세 화면을 식별하도록 job ID와 집계 건수를 푸시에 담는다. 문서·임차인 식별자는 값이 있을 때만 포함한다. */
    private AdminPushMessage pushMessage(
            AdminNotification notification, String jobId, int registeredCount, int failedCount, String documentId) {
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
        return new AdminPushMessage(notification.getTitle(), notification.getContent(), data);
    }
}
