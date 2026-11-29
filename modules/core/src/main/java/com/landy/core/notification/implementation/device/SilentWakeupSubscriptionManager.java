package com.landy.core.notification.implementation.device;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

import com.landy.core.notification.application.dto.TopicSubscriptionResult;
import com.landy.core.notification.implementation.send.PushGateway;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** silent wakeup 전용 토픽의 구독·해제와 공급자 실패 해석을 수행한다. DB 트랜잭션을 열지 않는다. */
@Slf4j
@Component
public class SilentWakeupSubscriptionManager {

    private final PushGateway pushGateway;
    private final String topic;

    public SilentWakeupSubscriptionManager(PushGateway pushGateway, @Value("${fcm.silent-wakeup.topic}") String topic) {
        this.pushGateway = pushGateway;
        this.topic = topic;
    }

    /** 웨이크업 토픽 구독을 시도하고 FCM 구독 실패는 로그와 false로 표현한다. FCM 실패가 아닌 업무 예외는 호출자에게 전달한다. */
    public boolean subscribe(String token) {
        try {
            TopicSubscriptionResult result = pushGateway.subscribeTopic(List.of(token), topic);
            if (!result.hasFailure()) {
                // 사용자·기기 수만큼 발생하고 구독 상태는 DB에 남으므로 평소에는 남기지 않는다.
                log.debug("silent wakeup 토픽 구독 성공");
                return true;
            }
            log.warn("silent wakeup 토픽 구독 실패");
            return false;
        } catch (BusinessException e) {
            if (e.getErrorCode() != ErrorCode.FCM_FAILED) {
                throw e;
            }
            log.warn("silent wakeup 토픽 구독 실패", e);
            return false;
        }
    }

    /** 웨이크업 토픽 해제를 시도하고 FCM 해제 실패는 로그와 false로 표현해 이미 끝난 기기 정리 흐름과 구별한다. */
    public boolean unsubscribe(String token) {
        try {
            TopicSubscriptionResult result = pushGateway.unsubscribeTopic(List.of(token), topic);
            if (!result.hasFailure()) {
                log.debug("silent wakeup 토픽 구독 해제 성공");
                return true;
            }
            log.warn("silent wakeup 토픽 구독 해제 실패");
            return false;
        } catch (BusinessException e) {
            if (e.getErrorCode() != ErrorCode.FCM_FAILED) {
                throw e;
            }
            log.warn("silent wakeup 토픽 구독 해제 실패", e);
            return false;
        }
    }
}
