package com.landy.batch.notification.implementation.device;

import java.time.LocalDate;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

import com.landy.batch.notification.infra.batch.fcm.SilentWakeupFcmClient;

/**
 * 날짜별 멱등 식별자가 있는 silent wakeup payload를 구성해 웨이크업 토픽에 제출한다.
 *
 * <p>관리자 운영 점검 발송(landy-admin {@code AdminFcmMessageSender})이 같은 payload를 따로 갖는다. 앱이 두 경로를 같은
 * 웨이크업으로 처리해야 하므로 type·식별자 규칙을 바꾸면 양쪽을 함께 바꾸고, 관리자 모듈의 parity 테스트가 이를 확인한다.
 */
@Slf4j
@Component
public class SilentWakeupSender {

    static final String WAKEUP_TYPE = "SILENT_WAKEUP";
    static final String WAKEUP_ID_PREFIX = "SILENT_WAKEUP:";

    private final SilentWakeupFcmClient silentWakeupFcmClient;
    private final String topic;

    public SilentWakeupSender(
            SilentWakeupFcmClient silentWakeupFcmClient, @Value("${fcm.silent-wakeup.topic}") String topic) {
        this.silentWakeupFcmClient = silentWakeupFcmClient;
        this.topic = topic;
    }

    /**
     * 날짜별 Batch 발송이다. 같은 날짜 Job이 재시작되어 FCM 요청이 중복되더라도 앱이 {@code wakeupId}로
     * 동일한 백그라운드 작업을 멱등 처리할 수 있게 결정적 식별자를 함께 보낸다. 반환값은 FCM 접수 ID다.
     */
    public String sendWakeup(LocalDate targetDate) {
        Map<String, String> payload = Map.of(
                "type", WAKEUP_TYPE, "targetDate", targetDate.toString(), "wakeupId", WAKEUP_ID_PREFIX + targetDate);
        String messageId = silentWakeupFcmClient.sendSilentPushToTopic(topic, payload);
        log.info("silent wakeup 토픽 FCM 접수 완료: topic={}, date={}, messageId={}", topic, targetDate, messageId);
        return messageId;
    }
}
