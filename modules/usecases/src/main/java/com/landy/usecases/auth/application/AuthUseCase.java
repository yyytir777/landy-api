package com.landy.usecases.auth.application;

import com.landy.usecases.auth.application.dto.ConfirmPhoneVerificationCommand;
import com.landy.usecases.auth.application.dto.LoginCommand;
import com.landy.usecases.auth.application.dto.LoginResponse;
import com.landy.usecases.auth.application.dto.PhoneVerificationCommand;
import com.landy.usecases.auth.application.dto.RefreshCommand;
import com.landy.usecases.auth.application.dto.TokenPair;

/** 로그인·전화번호 인증·세션 갱신과 요청자의 접근 자격 확인을 제공하는 공개 인증 계약이다. */
public interface AuthUseCase {

    /**
     * 공급자 토큰을 검증한 뒤 가입 상태에 맞는 계정과 로그인 응답을 결정한다.
     */
    LoginResponse login(LoginCommand command);

    /**
     * 외부 인증을 마친 신원으로 가입 초안을 준비하고 인증번호 발송이 끝난 뒤 임시 접근 토큰을 반환한다.
     */
    LoginResponse sendPhoneVerification(PhoneVerificationCommand command);

    /** 번호 확정과 세션 발급을 같은 트랜잭션에 묶어, 토큰 저장 실패 시 사용자 승격도 롤백한다. */
    LoginResponse confirmPhoneVerification(Long userId, ConfirmPhoneVerificationCommand command);

    /**
     * 사용자의 갱신 토큰과 기기 푸시 등록을 같은 트랜잭션에서 정리한다.
     */
    void logout(Long userId);

    /**
     * 갱신 요청을 토큰 검증·회전 작업에 전달해 기존 세션을 새 토큰 쌍으로 교체한다.
     */
    TokenPair refresh(RefreshCommand command);

    /** 토큰의 서명·만료·ACCESS 타입을 확인하고 현재 사용자의 접근 자격을 검사한다. */
    Long authenticate(String accessToken, boolean allowDraft);
}
