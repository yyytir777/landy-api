package com.landy.admin.implementation;

import java.util.List;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminFcmTopicManagementResponse;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.fcm.AdminFcmClient;

/** 운영 토픽 구독을 변경하고 silent wakeup의 실패를 관리자 오류로 해석한다. */
@Component
@RequiredArgsConstructor
public class AdminFcmTopicManager {

    private final AdminFcmClient adminFcmClient;
    private final AdminSilentWakeupSubscriptions silentWakeupSubscriptions;

    /** 운영자가 지정한 토큰 묶음을 토픽에 구독시키고 공급자의 성공·실패 집계를 반환한다. */
    public AdminFcmTopicManagementResponse subscribe(List<String> tokens, String topic) {
        return adminFcmClient.subscribe(tokens, topic);
    }

    /** 운영자가 지정한 토큰 묶음을 토픽에서 해제하고 공급자의 성공·실패 집계를 반환한다. */
    public AdminFcmTopicManagementResponse unsubscribe(List<String> tokens, String topic) {
        return adminFcmClient.unsubscribe(tokens, topic);
    }

    /** 공용 wakeup 토픽 구독을 변경하며 실패하면 업무 오류를 던져 뒤따르는 DB 구독 상태 기록을 막는다. */
    public void changeSilentWakeupSubscription(String token, boolean subscribed) {
        boolean succeeded =
                subscribed ? silentWakeupSubscriptions.subscribe(token) : silentWakeupSubscriptions.unsubscribe(token);
        if (!succeeded) {
            throw AdminException.of(AdminErrorCode.FCM_TOPIC_SUBSCRIPTION_FAILED);
        }
    }
}
