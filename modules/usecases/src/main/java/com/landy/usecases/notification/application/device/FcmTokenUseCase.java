package com.landy.usecases.notification.application.device;

import com.landy.usecases.notification.application.dto.RegisterFcmTokenCommand;

/** 사용자의 기기를 푸시 알림 수신 대상으로 등록하는 공개 계약이다. */
public interface FcmTokenUseCase {

    /** 로그인한 사용자가 현재 기기로 푸시를 받도록 토큰 등록 작업에 위임한다. 소유자 갱신과 커밋 후 토픽 구독 예약은 구현 계층이 담당한다. */
    void registerFcmToken(Long userId, RegisterFcmTokenCommand command);
}
