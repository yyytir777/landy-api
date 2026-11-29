package com.landy.core.auth.implementation;

/**
 * 휴대폰 인증 문자 공급자를 애플리케이션 계층에서 숨기는 출력 포트다.
 */
public interface VerificationSmsGateway {

    /**
     * 인증번호를 지정한 전화번호로 전송한다. 실패는 코드 저장과 세션 발급을 중단하도록 호출자에게 전달한다.
     */
    void sendVerificationCode(String phone, String code);
}
