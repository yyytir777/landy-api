package com.landy.core.auth.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.core.auth.infra.apple.AppleTokenCipher;
import com.landy.core.auth.infra.apple.AppleTokenClient;

/** Apple 토큰 교환·암호화·철회와 공급자 오류 변환을 감춘다. 외부 호출은 트랜잭션 밖에서 실행한다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class AppleTokenManager {

    private final AppleTokenClient appleTokenClient;
    private final AppleTokenCipher appleTokenCipher;

    /**
     * 가입 시 받은 authorization code를 나중에 철회할 수 있는 Apple refresh token으로 교환한다.
     */
    public String exchange(String authorizationCode) {
        return appleTokenClient.exchange(authorizationCode);
    }

    /**
     * Apple refresh token을 저장소에 평문으로 남기지 않도록 암호화한다.
     */
    public String encrypt(String token) {
        return appleTokenCipher.encrypt(token);
    }

    /**
     * 계정 철회에 사용할 수 있도록 보관된 Apple refresh token을 복호화한다.
     */
    public String decrypt(String token) {
        return appleTokenCipher.decrypt(token);
    }

    /**
     * Apple에 토큰 철회를 요청한다. 실패는 호출자에게 전달해 본인 탈퇴의 로컬 삭제를 막을 수 있게 한다.
     */
    public void revoke(String token) {
        appleTokenClient.revoke(token);
    }

    /**
     * 이미 실패한 가입을 정리하는 철회라 어떤 실행 예외도 호출자의 원래 오류를 대신하지 않는다.
     * 공급자 응답이나 client secret 생성 오류 메시지에는 토큰·키 정보가 섞일 수 있어 예외 타입만 남긴다.
     */
    public void revokeBestEffort(String token) {
        try {
            appleTokenClient.revoke(token);
        } catch (RuntimeException e) {
            log.warn(
                    "Apple refresh token best-effort revoke failed; original enrollment failure is kept: cause={}",
                    e.getClass().getName());
        }
    }
}
