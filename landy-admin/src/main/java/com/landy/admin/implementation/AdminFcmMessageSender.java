package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Map;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

import com.landy.admin.application.dto.AdminPushContent;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.infra.fcm.AdminFcmClient;

/**
 * 운영자가 지정한 토픽·토큰으로 직접 발송한다. DB 트랜잭션과 outbox를 만들지 않는다.
 *
 * <p>silent wakeup 점검 발송은 batch의 날짜별 발송({@code SilentWakeupSender})과 같은 type·식별자 규칙을 따로 갖는다.
 * 앱이 두 경로를 같은 웨이크업으로 처리해야 하므로 값을 바꾸면 양쪽을 함께 바꾸고, parity 테스트가 이를 확인한다.
 */
@Slf4j
@Component
public class AdminFcmMessageSender {

    static final String WAKEUP_TYPE = "SILENT_WAKEUP";
    static final String WAKEUP_ID_PREFIX = "SILENT_WAKEUP:";

    private final AdminFcmClient adminFcmClient;
    private final Clock clock;
    private final String silentWakeupTopic;

    public AdminFcmMessageSender(
            AdminFcmClient adminFcmClient,
            @Qualifier(AdminClockConfig.ADMIN_CLOCK) Clock clock,
            @Value("${fcm.silent-wakeup.topic}") String silentWakeupTopic) {
        this.adminFcmClient = adminFcmClient;
        this.clock = clock;
        this.silentWakeupTopic = silentWakeupTopic;
    }

    /** 운영자가 지정한 표시 알림을 토픽에 직접 전달하고 공급자 메시지 ID를 반환한다. 제품 알림이나 재시도 outbox는 만들지 않는다. */
    public String sendToTopic(String topic, AdminPushContent content) {
        return adminFcmClient.sendToTopic(topic, content);
    }

    /** 운영 점검용 데이터 페이로드를 토픽에 직접 전달하며 수신함 기록은 만들지 않는다. */
    public String sendSilentPushToTopic(String topic, Map<String, String> data) {
        return adminFcmClient.sendSilentPushToTopic(topic, data);
    }

    /** 운영 배치와 같은 토픽에 같은 날짜별 식별자로 보내 앱이 같은 날 웨이크업을 멱등 처리하게 한다. */
    public String sendSilentWakeup() {
        LocalDate targetDate = LocalDate.now(clock);
        Map<String, String> payload = Map.of(
                "type", WAKEUP_TYPE, "targetDate", targetDate.toString(), "wakeupId", WAKEUP_ID_PREFIX + targetDate);
        String messageId = adminFcmClient.sendSilentPushToTopic(silentWakeupTopic, payload);
        log.info(
                "silent wakeup 토픽 FCM 접수 완료: topic={}, date={}, messageId={}",
                silentWakeupTopic,
                targetDate,
                messageId);
        return messageId;
    }

    /** 등록 토큰 테스트에 사용할 제목·본문을 해당 기기에 직접 전달한다. */
    public String sendToToken(String token, String title, String body) {
        return adminFcmClient.sendToToken(token, title, body);
    }

    /** 전체 토픽 대신 한 기기의 wakeup 수신 동작을 점검한다. 토픽 전체에 영향을 주지 않는다. */
    public String sendSilentWakeupToToken(String token) {
        String messageId = adminFcmClient.sendSilentPushToToken(token, Map.of("type", WAKEUP_TYPE));
        log.info("silent wakeup 단건 발송 완료: messageId={}", messageId);
        return messageId;
    }
}
