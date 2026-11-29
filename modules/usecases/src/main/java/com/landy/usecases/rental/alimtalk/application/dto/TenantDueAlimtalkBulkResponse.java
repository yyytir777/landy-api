package com.landy.usecases.rental.alimtalk.application.dto;

/** {@code updatedCount}는 값이 실제로 바뀐 세입자 수다. 이미 같은 값이던 세입자는 세지 않는다. */
public record TenantDueAlimtalkBulkResponse(Boolean dueAlimtalkEnabled, int updatedCount) {}
