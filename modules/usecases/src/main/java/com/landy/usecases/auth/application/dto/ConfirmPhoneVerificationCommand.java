package com.landy.usecases.auth.application.dto;

/** HTTP 요청 형태와 독립적인 ConfirmPhoneVerification 업무 입력이다. */
public record ConfirmPhoneVerificationCommand(String code) {}
