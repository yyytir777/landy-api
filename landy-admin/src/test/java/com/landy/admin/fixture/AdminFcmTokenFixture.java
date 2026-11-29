package com.landy.admin.fixture;

import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.admin.domain.entity.AdminFcmToken;
import com.landy.admin.domain.type.AdminPlatform;

/** 관리자는 FCM 토큰 행을 만들지 않으므로 생성 API가 없다. 단위 테스트용 행만 반사로 채운다. */
public final class AdminFcmTokenFixture {

    private AdminFcmTokenFixture() {}

    public static AdminFcmToken token(Long fcmTokenId, String value, AdminPlatform platform) {
        AdminFcmToken token = BeanUtils.instantiateClass(AdminFcmToken.class);
        ReflectionTestUtils.setField(token, "fcmTokenId", fcmTokenId);
        ReflectionTestUtils.setField(token, "userId", 1L);
        ReflectionTestUtils.setField(token, "value", value);
        ReflectionTestUtils.setField(token, "platform", platform);
        ReflectionTestUtils.setField(token, "silentWakeupSubscribed", false);
        return token;
    }
}
