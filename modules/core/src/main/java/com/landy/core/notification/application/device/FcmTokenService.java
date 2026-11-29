package com.landy.core.notification.application.device;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.core.notification.implementation.device.FcmTokenManager;
import com.landy.usecases.notification.application.device.FcmTokenUseCase;
import com.landy.usecases.notification.application.dto.RegisterFcmTokenCommand;

/** 기기 등록을 토큰 소유권·커밋 이벤트를 관리하는 작업에 연결한다. */
@Service
@RequiredArgsConstructor
public class FcmTokenService implements FcmTokenUseCase {

    private final FcmTokenManager fcmTokenManager;

    @Override
    public void registerFcmToken(Long userId, RegisterFcmTokenCommand command) {
        fcmTokenManager.registerFcmToken(userId, command);
    }
}
