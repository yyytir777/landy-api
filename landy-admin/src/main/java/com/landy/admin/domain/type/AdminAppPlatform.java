package com.landy.admin.domain.type;

import java.util.Optional;

/** {@code app_release_policies.platform} 저장값이다. 사용자 앱의 시작 정책 조회와 같은 행을 쓰므로 상수와 해석을 core와 같게 둔다. */
public enum AdminAppPlatform {
    ANDROID,
    IOS;

    /** 대소문자와 앞뒤 공백을 무시하고 해석한다. 모르는 값이면 비어 있다. */
    public static Optional<AdminAppPlatform> from(String value) {
        if (value == null) {
            return Optional.empty();
        }
        for (AdminAppPlatform platform : values()) {
            if (platform.name().equalsIgnoreCase(value.trim())) {
                return Optional.of(platform);
            }
        }
        return Optional.empty();
    }
}
