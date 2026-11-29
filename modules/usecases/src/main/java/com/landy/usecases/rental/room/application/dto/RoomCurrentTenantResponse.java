package com.landy.usecases.rental.room.application.dto;

import java.time.LocalDate;

import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

/** 호실 목록에 함께 내려주는 현재 재실(계약 기간 중) 임차인 요약. 공실이면 응답에서 생략된다. */
public record RoomCurrentTenantResponse(
        Long tenantId, String name, LocalDate startDate, LocalDate endDate, ExternalContractType contractType) {

    public static RoomCurrentTenantResponse of(
            Long tenantId, String name, LocalDate startDate, LocalDate endDate, ExternalContractType contractType) {
        return new RoomCurrentTenantResponse(tenantId, name, startDate, endDate, contractType);
    }
}
