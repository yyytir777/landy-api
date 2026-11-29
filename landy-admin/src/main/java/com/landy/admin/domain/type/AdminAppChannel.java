package com.landy.admin.domain.type;

/**
 * 릴리즈 채널. {@code app_release_policies.channel} 저장값이며 정책은 {@code (platform, channel)}당 1행으로 관리한다.
 * 상수를 core와 같게 둔다.
 */
public enum AdminAppChannel {
    DEVELOPMENT,
    PREVIEW,
    PRODUCTION
}
