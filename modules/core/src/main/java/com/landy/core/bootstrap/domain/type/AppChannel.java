package com.landy.core.bootstrap.domain.type;

/**
 * 릴리즈 채널. 정책은 {@code (platform, channel)}당 1행으로 관리한다.
 * MVP는 {@link #PRODUCTION} 정책만 운영·조회한다(채널 분리는 Future Plan).
 */
public enum AppChannel {
    DEVELOPMENT,
    PREVIEW,
    PRODUCTION
}
