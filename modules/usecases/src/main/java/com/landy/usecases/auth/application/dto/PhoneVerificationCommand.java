package com.landy.usecases.auth.application.dto;

import com.landy.usecases.user.application.type.ExternalOAuthProvider;

/** HTTP 요청 형태와 독립적인 PhoneVerification 업무 입력이다. */
public record PhoneVerificationCommand(
        ExternalOAuthProvider provider, String token, String phone, String authorizationCode) {}
