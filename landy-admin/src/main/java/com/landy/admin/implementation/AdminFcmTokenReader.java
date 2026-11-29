package com.landy.admin.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminFcmToken;
import com.landy.admin.domain.type.AdminPlatform;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminFcmTokenQueryRepository;

@Component
@RequiredArgsConstructor
public class AdminFcmTokenReader {

    private final AdminFcmTokenQueryRepository adminFcmTokenQueryRepository;

    /** silent wakeup이 지원되는 Android 등록 토큰만 허용하고 다른 플랫폼은 입력 오류로 거절한다. */
    public AdminFcmToken requireAndroid(Long fcmTokenId) {
        AdminFcmToken token = requireActive(fcmTokenId);
        if (token.getPlatform() != AdminPlatform.ANDROID) {
            throw AdminException.of(AdminErrorCode.INVALID_REQUEST);
        }
        return token;
    }

    /** 삭제되지 않은 등록 토큰을 확보하고 이미 비활성화되었거나 없는 ID는 토큰 없음 오류로 처리한다. */
    public AdminFcmToken requireActive(Long fcmTokenId) {
        return adminFcmTokenQueryRepository
                .findByFcmTokenIdAndDeletedAtIsNull(fcmTokenId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.FCM_TOKEN_NOT_FOUND));
    }
}
