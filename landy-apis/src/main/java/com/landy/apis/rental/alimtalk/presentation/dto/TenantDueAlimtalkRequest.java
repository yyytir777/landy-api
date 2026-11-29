package com.landy.apis.rental.alimtalk.presentation.dto;

import jakarta.validation.constraints.NotNull;

import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkCommand;

/** 세입자 한 명과 전체 일괄 토글이 함께 쓰는 요청이다. */
public record TenantDueAlimtalkRequest(@NotNull Boolean dueAlimtalkEnabled) {

    public TenantDueAlimtalkCommand toCommand() {
        return new TenantDueAlimtalkCommand(dueAlimtalkEnabled);
    }
}
