package com.landy.core.auth.infra.oauth;

import java.util.Locale;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClientException;

import lombok.RequiredArgsConstructor;

import com.landy.core.auth.application.dto.OAuthUserInfo;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@Component
@RequiredArgsConstructor
public class KakaoOauthClient implements OAuthClient {

    private static final String ACCOUNT_PROPERTY_KEYS = "[\"kakao_account.email\",\"kakao_account.phone_number\"]";

    private final KakaoApi kakaoApi;

    @Override
    public boolean supports(OAuthProvider provider) {
        return provider == OAuthProvider.KAKAO;
    }

    @Override
    public OAuthUserInfo fetchUserInfo(String token) {
        KakaoApi.KakaoUserResponse response;
        try {
            response = kakaoApi.fetchEmail("Bearer " + token, ACCOUNT_PROPERTY_KEYS);
        } catch (RestClientException e) {
            throw BusinessException.of(ErrorCode.OAUTH_AUTHENTICATION_FAILED, "Kakao 토큰 검증에 실패했습니다");
        }
        KakaoApi.KakaoAccount account = response == null ? null : response.kakaoAccount();
        if (account == null || !StringUtils.hasText(account.email())) {
            throw BusinessException.of(ErrorCode.OAUTH_AUTHENTICATION_FAILED, "Kakao 이메일 정보를 가져오지 못했습니다");
        }
        String normalizedEmail = account.email().trim().toLowerCase(Locale.ROOT);
        String normalizedPhone = normalizePhone(account.phoneNumber());
        return OAuthUserInfo.of(normalizedEmail, normalizedPhone);
    }

    private String normalizePhone(String phone) {
        if (!StringUtils.hasText(phone)) {
            return null;
        }

        String digits = phone.replaceAll("\\D", "");
        if (digits.startsWith("82")) {
            String domesticNumber = digits.substring(2);
            digits = domesticNumber.startsWith("0") ? domesticNumber : "0" + domesticNumber;
        }
        if (digits.length() != 11 || !digits.startsWith("010")) {
            return null;
        }
        return digits.substring(0, 3) + "-" + digits.substring(3, 7) + "-" + digits.substring(7);
    }
}
