package com.landy.core.auth.infra.oauth;

import com.landy.core.auth.application.dto.OAuthUserInfo;
import com.landy.core.user.domain.type.OAuthProvider;

public interface OAuthClient {

    /** 지원 여부는 빈 수명 동안 변하지 않으며 외부 호출이나 상태 변경 없이 판단한다. */
    boolean supports(OAuthProvider provider);

    OAuthUserInfo fetchUserInfo(String token);
}
