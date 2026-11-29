package com.landy.apis.sms.presentation.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.landy.usecases.sms.application.dto.CreateSmsHistoryCommand;

/**
 * 발송 이력 생성 요청.
 *
 * <p>수신자 스냅샷(이름·호실·건물명)은 클라이언트가 보내지 않는다. 서버가 {@code tenantId}로 조회해 저장한다.
 */
public record CreateSmsHistoryRequest(
        Long smsTemplateId,
        @NotBlank @Size(max = 60) String title,
        @NotBlank @Size(max = 1000) String body,
        @NotEmpty List<@NotNull @Valid Recipient> recipients) {

    public CreateSmsHistoryCommand toCommand() {
        return new CreateSmsHistoryCommand(
                smsTemplateId,
                title,
                body,
                recipients.stream().map(Recipient::toCommand).toList());
    }

    public record Recipient(@NotNull Long tenantId) {

        public CreateSmsHistoryCommand.Recipient toCommand() {
            return new CreateSmsHistoryCommand.Recipient(tenantId);
        }
    }
}
