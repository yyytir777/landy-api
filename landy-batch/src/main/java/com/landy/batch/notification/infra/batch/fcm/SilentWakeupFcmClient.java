package com.landy.batch.notification.infra.batch.fcm;

import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.google.firebase.messaging.AndroidConfig;
import com.google.firebase.messaging.AndroidFcmOptions;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * silent wakeup Job의 data-only 토픽 발송을 Firebase Admin SDK로 보낸다. FirebaseMessaging 빈은 core 설정이 만든다.
 *
 * <p>Android 설정(높은 우선순위·collapse key·TTL·분석 라벨)은 관리자 점검 발송({@code AdminFcmClient})과 같아야 한다.
 * 앱은 두 경로를 구분하지 않으므로 바꾸면 양쪽을 함께 바꾼다. 각 모듈의 FCM 클라이언트 테스트가 실제 메시지의 설정 값을
 * 확인하고, 통합 설정 테스트가 공유 설정 값의 일치를 검사한다.
 */
@Component
public class SilentWakeupFcmClient {

    private final FirebaseMessaging firebaseMessaging;
    private final long silentPushTtlMillis;
    private final String silentWakeupAnalyticsLabel;

    public SilentWakeupFcmClient(
            FirebaseMessaging firebaseMessaging,
            @Value("${fcm.silent-wakeup.ttl-millis}") long silentPushTtlMillis,
            @Value("${fcm.silent-wakeup.analytics-label}") String silentWakeupAnalyticsLabel) {
        this.firebaseMessaging = firebaseMessaging;
        this.silentPushTtlMillis = silentPushTtlMillis;
        this.silentWakeupAnalyticsLabel = silentWakeupAnalyticsLabel;
    }

    /** 사용자에게 표시하는 배너 대신 data-only 메시지로 토픽 구독 기기의 백그라운드 작업을 요청하고 접수 ID를 반환한다. */
    public String sendSilentPushToTopic(String topic, Map<String, String> data) {
        Message message = Message.builder()
                .setTopic(topic)
                .putAllData(data)
                .setAndroidConfig(silentPushAndroidConfig(topic))
                .build();
        try {
            return firebaseMessaging.send(message);
        } catch (FirebaseMessagingException e) {
            throw BusinessException.of(ErrorCode.FCM_FAILED, e);
        }
    }

    private AndroidConfig silentPushAndroidConfig(String collapseKey) {
        return AndroidConfig.builder()
                .setPriority(AndroidConfig.Priority.HIGH)
                .setCollapseKey(collapseKey)
                .setTtl(silentPushTtlMillis)
                .setFcmOptions(AndroidFcmOptions.withAnalyticsLabel(silentWakeupAnalyticsLabel))
                .build();
    }
}
