package com.landy.usecases.sms.application.dto;

/** HTTP 요청 형태와 독립적인 CreateSmsTemplate 업무 입력이다. */
public record CreateSmsTemplateCommand(String name, String body) {}
