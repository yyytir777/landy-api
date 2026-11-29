package com.landy.admin.application.dto;

import com.landy.admin.domain.type.AdminAlimtalkStatus;

public record AdminResolveAlimtalkCommand(AdminAlimtalkStatus status, String messageId) {}
