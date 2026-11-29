package com.landy.core.global.infra.solapi;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.solapi.sdk.SolapiClient;
import com.solapi.sdk.message.service.DefaultMessageService;

/**
 * Solapi SDK 클라이언트를 등록한다.
 *
 * <p>전화번호 인증 문자와 세입자 알림톡이 같은 계정·같은 클라이언트를 쓰므로 어느 한 도메인이 소유하지 않는다.
 * 벤더 타입은 각 도메인의 infra adapter에서 종결하고, 여기서는 생성만 담당한다.
 */
@Configuration
public class SolapiConfig {

    @Bean
    public DefaultMessageService messageService(
            @Value("${solapi.api-key:}") String apiKey, @Value("${solapi.api-secret:}") String apiSecret) {
        return SolapiClient.INSTANCE.createInstance(apiKey, apiSecret);
    }
}
