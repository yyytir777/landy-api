package com.landy.core.auth.infra.apple;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.landy.core.auth.infra.oauth.AppleOauthClient;

/** Apple 로그인에만 필요한 identity token 검증과 공개키 캐시를 구성한다. */
@Configuration
public class AppleLoginConfig {

    @Bean
    AppleJwkCache appleJwkCache(AppleApi appleApi, Clock clock) {
        return new AppleJwkCache(appleApi, clock);
    }

    @Bean
    AppleOauthClient appleOauthClient(AppleJwkCache jwkCache, AppleProperties properties, Clock clock) {
        return new AppleOauthClient(jwkCache, properties, clock);
    }
}
