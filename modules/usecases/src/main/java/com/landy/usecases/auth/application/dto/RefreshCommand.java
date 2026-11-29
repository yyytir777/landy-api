package com.landy.usecases.auth.application.dto;

/** HTTP 요청 형태와 독립적인 Refresh 업무 입력이다. */
public record RefreshCommand(String refreshToken) {}
