package com.landy.usecases.rental.alimtalk.application.dto;

/** 한 명 또는 전체 임차인의 납부일 알림톡 설정을 변경할 입력이다. */
public record TenantDueAlimtalkCommand(Boolean dueAlimtalkEnabled) {}
