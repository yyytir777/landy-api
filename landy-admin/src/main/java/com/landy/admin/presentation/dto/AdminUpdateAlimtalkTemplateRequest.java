package com.landy.admin.presentation.dto;

import jakarta.validation.constraints.Size;

import com.landy.admin.application.dto.AdminUpdateAlimtalkTemplateCommand;

/**
 * 생략한 운영자 설정은 유지한다. ID가 바뀌면 공급자 원본을 가져와 함께 저장한다.
 *
 * <p>{@code body}는 구 관리자 화면의 변경 없는 roundtrip만 받는다. 새 입력은 ID·활성화만 보내며 승인 원본은 직접 편집하지 않는다.
 */
public record AdminUpdateAlimtalkTemplateRequest(
        @Size(max = 64) String pfId,
        @Size(max = 64) String templateId,
        @Size(max = 2000) String body,
        Boolean enabled) {

    public AdminUpdateAlimtalkTemplateCommand toCommand() {
        return new AdminUpdateAlimtalkTemplateCommand(pfId, templateId, body, enabled);
    }
}
