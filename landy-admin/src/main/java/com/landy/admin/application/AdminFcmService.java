package com.landy.admin.application;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminFcmSendResponse;
import com.landy.admin.application.dto.AdminFcmSilentPushSendCommand;
import com.landy.admin.application.dto.AdminFcmSubscriptionCommand;
import com.landy.admin.application.dto.AdminFcmTopicManagementResponse;
import com.landy.admin.application.dto.AdminFcmTopicSendCommand;
import com.landy.admin.implementation.AdminFcmMessageSender;
import com.landy.admin.implementation.AdminFcmTopicManager;

/**
 * FCM 인프라 테스트용 어드민 서비스. Notification/outbox를 남기지 않는 직접 발송이므로
 * 제품 알림 경로(AdminNotificationService)와 구분된다.
 */
@Service
@RequiredArgsConstructor
public class AdminFcmService {

    private final AdminFcmMessageSender adminFcmMessageSender;
    private final AdminFcmTopicManager adminFcmTopicManager;

    /** 지정 토픽의 알림 표시를 점검하기 위해 제품 알림 이력이나 outbox 없이 직접 발송하고 공급자 메시지 ID를 반환한다. */
    public AdminFcmSendResponse sendToTopic(String topic, AdminFcmTopicSendCommand command) {
        String messageId = adminFcmMessageSender.sendToTopic(topic, command.content());
        return AdminFcmSendResponse.of(messageId);
    }

    /** 지정 토픽의 데이터 수신을 점검하기 위해 표시 알림 없이 전달할 페이로드를 직접 발송한다. */
    public AdminFcmSendResponse sendSilentPushToTopic(String topic, AdminFcmSilentPushSendCommand command) {
        String messageId = adminFcmMessageSender.sendSilentPushToTopic(topic, command.data());
        return AdminFcmSendResponse.of(messageId);
    }

    /** 운영 배치와 동일한 토픽·페이로드로 발송하는 운영 경로 테스트 */
    public AdminFcmSendResponse sendSilentWakeup() {
        String messageId = adminFcmMessageSender.sendSilentWakeup();
        return AdminFcmSendResponse.of(messageId);
    }

    /** 여러 기기의 토픽 수신을 운영자가 구성할 수 있도록 구독 요청 결과를 제공한다. */
    public AdminFcmTopicManagementResponse subscribeTopic(AdminFcmSubscriptionCommand command, String topic) {
        return adminFcmTopicManager.subscribe(command.tokens(), topic);
    }

    /** 지정 기기들을 운영 토픽에서 해제하고 공급자의 처리 결과를 제공한다. */
    public AdminFcmTopicManagementResponse unsubscribeTopic(AdminFcmSubscriptionCommand command, String topic) {
        return adminFcmTopicManager.unsubscribe(command.tokens(), topic);
    }
}
