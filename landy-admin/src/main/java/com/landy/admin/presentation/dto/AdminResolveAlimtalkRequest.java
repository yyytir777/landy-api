package com.landy.admin.presentation.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import com.landy.admin.application.dto.AdminResolveAlimtalkCommand;
import com.landy.admin.domain.type.AdminAlimtalkStatus;

/**
 * 제출 전 좌초하거나 결과를 받지 못한 알림톡을 운영자가 종결한다.
 *
 * <p>제출 전 {@code READY}는 미발송을 뜻하는 {@code FAILED}로만 종료한다. 제출한 {@code PENDING}의
 * 종결 결과는 공급자 콘솔에서 확인한 사실이어야 하며, 확인이 되지 않으면 {@code UNKNOWN}이다.
 * 어떤 상태로 종결하든 같은 날 재요청은 열리지 않는다. 하루 중복 방지는 제출 결과와 별개인 요청 이력이 소유한다.
 *
 * <p>{@code messageId}는 콘솔에서 찾은 공급자 식별자다. 생략할 수 있지만, 적어 두면 나중에 이 종결이 무엇을 보고
 * 내린 판단인지 대조할 수 있다.
 */
public record AdminResolveAlimtalkRequest(
        @NotNull AdminAlimtalkStatus status,
        @Pattern(regexp = "[A-Za-z0-9_-]{1,100}") String messageId) {

    public AdminResolveAlimtalkCommand toCommand() {
        return new AdminResolveAlimtalkCommand(status, messageId);
    }
}
