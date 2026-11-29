package com.landy.admin.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminFcmSendResponse;
import com.landy.admin.application.dto.AdminFcmTokenTestSendCommand;
import com.landy.admin.application.dto.AdminUpdateSilentWakeupSubscriptionCommand;
import com.landy.admin.domain.entity.AdminFcmToken;
import com.landy.admin.implementation.AdminFcmMessageSender;
import com.landy.admin.implementation.AdminFcmTokenReader;
import com.landy.admin.implementation.AdminFcmTokenRecorder;
import com.landy.admin.implementation.AdminFcmTokenWriter;
import com.landy.admin.implementation.AdminFcmTopicManager;

@Service
@RequiredArgsConstructor
public class AdminFcmTokenService {

    private final AdminFcmTokenReader adminFcmTokenReader;
    private final AdminFcmTokenWriter adminFcmTokenWriter;
    private final AdminFcmMessageSender adminFcmMessageSender;
    private final AdminFcmTopicManager adminFcmTopicManager;
    private final AdminFcmTokenRecorder adminFcmTokenRecorder;

    /** 특정 등록 토큰을 이후 발송 대상에서 제외하고 토픽 정리 등 후속 처리에 필요한 비활성화 이벤트를 발행한다. */
    @Transactional
    public void deactivateFcmToken(Long fcmTokenId) {
        adminFcmTokenWriter.deactivate(fcmTokenId);
    }

    /** Android 토큰의 원격 wakeup 구독을 먼저 변경하고 성공한 결과만 별도 DB 트랜잭션으로 기록한다. */
    public void updateSilentWakeupSubscription(Long fcmTokenId, AdminUpdateSilentWakeupSubscriptionCommand command) {
        Boolean subscribed = command.subscribed();
        AdminFcmToken fcmToken = adminFcmTokenReader.requireAndroid(fcmTokenId);

        // FCM 토픽 구독 변경(외부 HTTP)은 DB 트랜잭션 밖에서 수행한다. 네트워크 대기 동안 커넥션을 잡지 않기 위해서다.
        adminFcmTopicManager.changeSilentWakeupSubscription(fcmToken.getValue(), subscribed);

        adminFcmTokenRecorder.recordSilentWakeupSubscription(fcmTokenId, subscribed);
    }

    /** 등록 토큰 테스트 발송: CUSTOM 알림은 먼저 커밋하고, outbox 없이 토큰에 직접 발송한다. */
    public AdminFcmSendResponse sendTestMessage(Long fcmTokenId, AdminFcmTokenTestSendCommand command) {
        String title = command.title();
        String body = command.body();
        AdminFcmToken fcmToken = adminFcmTokenReader.requireActive(fcmTokenId);
        adminFcmTokenRecorder.recordTestNotification(fcmToken.getUserId(), title, body);

        String messageId = adminFcmMessageSender.sendToToken(fcmToken.getValue(), title, body);
        return AdminFcmSendResponse.of(messageId);
    }

    /** 등록된 토큰(id)으로 silent push 테스트: 토픽 전체가 아닌 단일 디바이스만 깨운다 */
    public AdminFcmSendResponse sendSilentMessage(Long fcmTokenId) {
        AdminFcmToken fcmToken = adminFcmTokenReader.requireAndroid(fcmTokenId);
        String messageId = adminFcmMessageSender.sendSilentWakeupToToken(fcmToken.getValue());
        return AdminFcmSendResponse.of(messageId);
    }
}
