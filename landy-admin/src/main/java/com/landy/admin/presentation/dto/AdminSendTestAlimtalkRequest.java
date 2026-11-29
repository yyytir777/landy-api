package com.landy.admin.presentation.dto;

import java.util.Map;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import com.landy.admin.application.dto.AdminSendTestAlimtalkCommand;
import com.landy.admin.domain.type.AdminAlimtalkType;

/**
 * 어드민이 직접 입력한 수신 번호와 변수값으로 실제 발송을 시도한다.
 *
 * <p>변수 키는 승인 템플릿에 있는 이름 그대로 넣는다. 어떤 키가 필요한지는 승인 템플릿 조회로 확인한다. 우리가 보관한
 * 본문 사본이 아니라 공급자 원본을 기준으로 검사한다.
 */
public record AdminSendTestAlimtalkRequest(
        @NotNull AdminAlimtalkType type,
        @NotNull @Pattern(regexp = "^010-?\\d{4}-?\\d{4}$") String phone,
        @NotNull Map<@NotNull String, @NotNull String> variables) {

    public AdminSendTestAlimtalkCommand toCommand() {
        return new AdminSendTestAlimtalkCommand(type, phone, variables);
    }
}
