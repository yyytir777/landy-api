package com.landy.usecases.sms.application.dto;

import java.util.List;

/** 발송 이력의 입력이며 수신자 스냅샷은 application에서 소유권 확인 후 조회한다. */
public record CreateSmsHistoryCommand(Long smsTemplateId, String title, String body, List<Recipient> recipients) {

    public record Recipient(Long tenantId) {}
}
