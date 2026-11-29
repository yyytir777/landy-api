package com.landy.apis.sms.presentation.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import com.landy.usecases.sms.application.dto.UpdateSmsTemplateCommand;

/**
 * 부분 수정: 모든 필드가 optional이다. 생략하거나 null이면 기존 값을 유지한다.
 *
 * <p>값이 있을 때만 검증되도록 {@code @NotBlank} 대신 {@code @Pattern(".*\\S.*")}을 쓴다
 * ({@code UpdateTenantRequest.roomNumber}와 같은 관용구).
 */
public record UpdateSmsTemplateRequest(
        @Pattern(regexp = ".*\\S.*") @Size(max = 40) String name,
        @Pattern(regexp = ".*\\S.*") @Size(max = 1000) String body) {

    public UpdateSmsTemplateCommand toCommand() {
        return new UpdateSmsTemplateCommand(name, body);
    }
}
