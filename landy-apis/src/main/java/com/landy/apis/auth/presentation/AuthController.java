package com.landy.apis.auth.presentation;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.apis.auth.presentation.dto.ConfirmPhoneVerificationRequest;
import com.landy.apis.auth.presentation.dto.LoginRequest;
import com.landy.apis.auth.presentation.dto.PhoneVerificationRequest;
import com.landy.apis.auth.presentation.dto.RefreshRequest;
import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.auth.application.dto.LoginResponse;
import com.landy.usecases.auth.application.dto.TokenPair;
import com.landy.web.auth.presentation.Auth;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/auth")
public class AuthController {

    private final AuthUseCase authUseCase;

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        LoginResponse loginResponse = authUseCase.login(request.toCommand());
        return ResponseEntity.ok().body(loginResponse);
    }

    // 휴대폰 번호 인증 요청
    @PostMapping("/phone-verifications")
    public ResponseEntity<LoginResponse> sendPhoneVerification(@Valid @RequestBody PhoneVerificationRequest request) {
        LoginResponse loginResponse = authUseCase.sendPhoneVerification(request.toCommand());
        return ResponseEntity.ok(loginResponse);
    }

    // 인증코드 검증
    @PostMapping("/phone-verifications/confirm")
    public ResponseEntity<LoginResponse> confirmPhoneVerification(
            @Auth Long userId, @Valid @RequestBody ConfirmPhoneVerificationRequest request) {
        LoginResponse loginResponse = authUseCase.confirmPhoneVerification(userId, request.toCommand());
        return ResponseEntity.ok(loginResponse);
    }

    @DeleteMapping("/logout")
    public ResponseEntity<Void> logout(@Auth Long userId) {
        authUseCase.logout(userId);
        return ResponseEntity.noContent().build();
    }

    // Access 토큰이 만료됐을 경우에도 Refresh 토큰으로 갱신이 가능해야 하므로 `@Auth`가 붙지 않는다
    @PostMapping("/refresh")
    public ResponseEntity<TokenPair> refresh(@Valid @RequestBody RefreshRequest request) {
        TokenPair tokenPair = authUseCase.refresh(request.toCommand());
        return ResponseEntity.ok().body(tokenPair);
    }
}
