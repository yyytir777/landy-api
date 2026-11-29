package com.landy.admin.application.dto;

import java.util.Map;

import com.landy.admin.domain.type.AdminAlimtalkType;

public record AdminSendTestAlimtalkCommand(AdminAlimtalkType type, String phone, Map<String, String> variables) {}
