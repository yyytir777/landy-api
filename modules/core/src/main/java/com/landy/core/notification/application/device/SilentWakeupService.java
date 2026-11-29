package com.landy.core.notification.application.device;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.core.notification.implementation.device.SilentWakeupSubscriptionManager;

/**
 * 기기 등록·해제 이벤트에서 silent wakeup 토픽 구독 작업을 선택한다.
 *
 * <p>날짜별 웨이크업 토픽 발송은 landy-batch의 silent wakeup Job이 소유한다.
 */
@Service
@RequiredArgsConstructor
public class SilentWakeupService {

    private final SilentWakeupSubscriptionManager silentWakeupSubscriptionManager;

    /** 기기를 무음 웨이크업 대상에 넣기 위한 토픽 구독을 요청하고 성공 여부를 반환한다. */
    public boolean subscribe(String token) {
        return silentWakeupSubscriptionManager.subscribe(token);
    }

    /** 로그아웃·토큰 해제 후 웨이크업이 계속 전달되지 않도록 토픽 구독 해제를 요청한다. */
    public boolean unsubscribe(String token) {
        return silentWakeupSubscriptionManager.unsubscribe(token);
    }
}
