package com.landy.core.auth.infra.oauth;

import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

import com.fasterxml.jackson.annotation.JsonProperty;

@HttpExchange(url = "https://kapi.kakao.com/v2/user/me")
public interface KakaoApi {

    @GetExchange
    KakaoUserResponse fetchEmail(
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
            @RequestParam("property_keys") String propertyKeys);

    record KakaoUserResponse(@JsonProperty("kakao_account") KakaoAccount kakaoAccount) {}

    record KakaoAccount(
            String email, @JsonProperty("phone_number") String phoneNumber) {}
}
