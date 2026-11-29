package com.landy.admin.application.dto;

public record AdminUpdateAlimtalkTemplateCommand(String pfId, String templateId, String body, Boolean enabled) {}
