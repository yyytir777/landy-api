package com.landy.admin.application.dto;

public record AdminSendNotificationCommand(Long userId, String title, String body) {}
