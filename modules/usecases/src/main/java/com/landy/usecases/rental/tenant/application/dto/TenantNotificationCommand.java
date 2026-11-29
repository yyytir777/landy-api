package com.landy.usecases.rental.tenant.application.dto;

/** 임차인 알림 수신 설정을 변경할 입력이다. */
public record TenantNotificationCommand(Boolean notifyEnabled) {}
