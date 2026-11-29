package com.landy.admin.infra.geocoding;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import lombok.Getter;
import lombok.Setter;

/** 관리자 전체 좌표 조회의 서버 측 제한과 선택 인증값이다. 인증값은 로그나 응답으로 노출하지 않는다. */
@Component("adminGeocodingProperties")
@ConfigurationProperties("landy.admin.property-geocoding")
@Getter
@Setter
public class AdminGeocodingProperties {

    private String clientId = "";
    private String clientSecret = "";
    private Duration requestTimeout = Duration.ofSeconds(3);
    private Duration connectTimeout = Duration.ofSeconds(2);
    private Duration minimumRequestInterval = Duration.ofMillis(500);
}
