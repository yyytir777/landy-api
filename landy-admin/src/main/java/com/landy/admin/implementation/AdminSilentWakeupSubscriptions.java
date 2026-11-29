package com.landy.admin.implementation;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

import com.landy.admin.application.dto.AdminFcmTopicManagementResponse;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.fcm.AdminFcmClient;

/**
 * silent wakeup 전용 토픽의 구독·해제와 공급자 실패 해석을 수행한다. DB 트랜잭션을 열지 않는다.
 *
 * <p>사용자 경로의 기기 등록·해제와 같은 토픽 키({@code fcm.silent-wakeup.topic})와 같은 실패 해석을 쓴다. 공급자가 일부 토큰을
 * 거절하거나 FCM 호출이 실패하면 경고를 남기고 false로 알린다. FCM 실패가 아닌 업무 예외는 호출자에게 그대로 전달한다.
 */
@Slf4j
@Component
public class AdminSilentWakeupSubscriptions {

    private final AdminFcmClient adminFcmClient;
    private final String topic;

    public AdminSilentWakeupSubscriptions(
            AdminFcmClient adminFcmClient, @Value("${fcm.silent-wakeup.topic}") String topic) {
        this.adminFcmClient = adminFcmClient;
        this.topic = topic;
    }

    /** 웨이크업 토픽 구독을 시도하고 FCM 구독 실패는 로그와 false로 표현한다. */
    public boolean subscribe(String token) {
        try {
            AdminFcmTopicManagementResponse result = adminFcmClient.subscribe(List.of(token), topic);
            if (result.failureCount() == 0) {
                // 기기 수만큼 발생하고 구독 상태는 DB에 남으므로 평소에는 남기지 않는다.
                log.debug("silent wakeup 토픽 구독 성공");
                return true;
            }
            log.warn("silent wakeup 토픽 구독 실패");
            return false;
        } catch (AdminException e) {
            if (e.getErrorCode() != AdminErrorCode.FCM_FAILED) {
                throw e;
            }
            log.warn("silent wakeup 토픽 구독 실패", e);
            return false;
        }
    }

    /** 웨이크업 토픽 해제를 시도하고 FCM 해제 실패는 로그와 false로 표현해 이미 끝난 기기 정리 흐름과 구별한다. */
    public boolean unsubscribe(String token) {
        try {
            AdminFcmTopicManagementResponse result = adminFcmClient.unsubscribe(List.of(token), topic);
            if (result.failureCount() == 0) {
                log.debug("silent wakeup 토픽 구독 해제 성공");
                return true;
            }
            log.warn("silent wakeup 토픽 구독 해제 실패");
            return false;
        } catch (AdminException e) {
            if (e.getErrorCode() != AdminErrorCode.FCM_FAILED) {
                throw e;
            }
            log.warn("silent wakeup 토픽 구독 해제 실패", e);
            return false;
        }
    }
}
